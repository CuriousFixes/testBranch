package io.curiousfixes.testbranch.postgres;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class PostgreSqlTestBranch implements AutoCloseable {
    private final PostgreSQLContainer<?> container;
    private final String containerId;
    private final String endpointParameters;
    private final String endpointHost;
    private final int endpointPort;
    private final String serverIdentity;
    private final String runId;
    private final String baselineDatabaseName;
    private final Duration shutdownTimeout;
    private final Duration operationTimeout;
    private final int maximumPoolSize;
    private final Supplier<String> resourceSuffixSupplier;
    private final AdminStatementExecutor adminStatements;
    private final Runnable beforePublication;

    @FunctionalInterface
    interface AdminStatementExecutor {
        void execute(Statement statement, String sql) throws SQLException;
    }

    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final Condition provisioningFinished = lifecycleLock.newCondition();
    private final Map<String, PostgreSqlWorkerLease> ownedLeases = new LinkedHashMap<>();

    private enum LifecycleState {
        NEW,
        INITIALIZING,
        READY,
        CLOSING,
        CLOSED,
        FAILED
    }

    private LifecycleState lifecycleState = LifecycleState.NEW;
    private boolean baselineResourceCreated;
    private boolean baselineInitialized;
    private boolean shutdown;
    private boolean containerStopped;
    private int activeProvisioning;
    private int activeInitialization;

    private PostgreSqlTestBranch(Builder builder) {
        this.runId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        this.baselineDatabaseName = validateName(builder.baselineDatabaseName, "baselineDatabaseName");
        this.shutdownTimeout = builder.shutdownTimeout;
        this.operationTimeout = builder.operationTimeout;
        this.maximumPoolSize = builder.maximumPoolSize;
        this.resourceSuffixSupplier = builder.resourceSuffixSupplier;
        this.adminStatements = builder.adminStatements;
        this.beforePublication = builder.beforePublication;

        var acknowledged = new java.util.concurrent.atomic.AtomicReference<String>();
        this.container = new CreatedPostgres(builder.image == null
                ? org.testcontainers.utility.DockerImageName.parse(DefaultImage.name()).asCompatibleSubstituteFor("postgres")
                : org.testcontainers.utility.DockerImageName.parse(builder.image), acknowledged::set)
                .withDatabaseName("postgres")
                .withUsername("postgres")
                .withPassword(builder.adminPassword)
                .withCreateContainerCmdModifier(builder.portBindings);
        try { this.container.start(); }
        catch (RuntimeException failure) {
            String id = acknowledged.get();
            var result = new PostgreSqlTestBranchException("PostgreSQL startup failed; acknowledgedContainerId=" + Objects.toString(id, "unacknowledged"), failure);
            var details = new LinkedHashMap<String, String>(); details.put("operation", "startup");
            if (id != null) details.put("containerId", id);
            try {
                var path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("postgres-startup", failure,
                        details, List.of(builder.adminPassword));
                result.addSuppressed(new PostgreSqlTestBranchException("Protected startup evidence: " + path));
            } catch (Exception diagnostic) { result.addSuppressed(diagnostic); }
            try {
                container.stop();
                if (id != null) {
                    try {
                        var state = container.getDockerClient().inspectContainerCmd(id).exec();
                        if (!id.equals(state.getId())) throw new PostgreSqlTestBranchException("Acknowledged startup identity changed.");
                        container.getDockerClient().removeContainerCmd(id).withForce(true).withRemoveVolumes(true).exec();
                        try { container.getDockerClient().inspectContainerCmd(id).exec();
                            throw new PostgreSqlTestBranchException("Acknowledged PostgreSQL container remains; explicit recovery required: " + id);
                        } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
                    } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
                }
            } catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            throw result;
        }
        this.containerId = container.getContainerId();
        try {
            this.endpointHost = container.getHost();
            this.endpointPort = container.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT);
            var identity = container.getDockerClient().inspectContainerCmd(containerId).exec();
            String descriptor = containerId + "|" + identity.getImageId() + "|" + identity.getState().getStartedAt()
                    + "|" + endpointHost + "|" + endpointPort;
            this.endpointParameters = "socketFactory=" + OwnershipSocketFactory.class.getName() + "&socketFactoryArg="
                    + java.net.URLEncoder.encode(descriptor, java.nio.charset.StandardCharsets.UTF_8);
            this.serverIdentity = builder.expectedIdentity.apply(insideServerIdentity());
        } catch (RuntimeException failure) {
            var result = new PostgreSqlTestBranchException("PostgreSQL endpoint identity capture failed; ownedContainerId=" + containerId, failure);
            try {
                var evidence = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("postgres", failure,
                        Map.of("operation", "capture-started-identity", "containerId", containerId), List.of(builder.adminPassword));
                result.addSuppressed(new PostgreSqlTestBranchException("Protected startup evidence: " + evidence));
            } catch (Exception diagnostic) { result.addSuppressed(diagnostic); }
            try {
                container.stop();
                try {
                    container.getDockerClient().inspectContainerCmd(containerId).exec();
                    result.addSuppressed(new PostgreSqlTestBranchException("Owned container remains after startup compensation: " + containerId));
                } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
            } catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            throw result;
        }
    }

    public static Builder builder() {
        return new Builder();
    }
    private static final class CreatedPostgres extends PostgreSQLContainer<CreatedPostgres> {
        private final java.util.function.Consumer<String> created;
        CreatedPostgres(org.testcontainers.utility.DockerImageName image, java.util.function.Consumer<String> created) {
            super(image); this.created = created;
        }
        @Override protected void containerIsCreated(String id) { created.accept(id); super.containerIsCreated(id); }
    }

    /** Opaque infrastructure identity for diagnostics and resource measurements; not a credential. */
    public String containerId() { return containerId; }
    private static final class DefaultImage {
        private static String cached;
        static synchronized String name() {
        if (cached == null) cached = PackagedImage.build();
        return cached;
        }
    }

    public void initializeBaseline(String schemaAndSeedSql) {
        Objects.requireNonNull(schemaAndSeedSql, "schemaAndSeedSql");
        if (schemaAndSeedSql.isBlank()) {
            throw new PostgreSqlTestBranchException("Baseline initialization SQL is empty.");
        }

        lifecycleLock.lock();
        try {
            if (lifecycleState == LifecycleState.CLOSING
                    || lifecycleState == LifecycleState.CLOSED
                    || lifecycleState == LifecycleState.FAILED) {
                throw new PostgreSqlTestBranchException("Cannot initialize the baseline in lifecycle state "
                        + lifecycleState + ".");
            }
            if (lifecycleState == LifecycleState.READY && baselineInitialized) {
                throw new PostgreSqlTestBranchException("The baseline has already been initialized. It cannot be initialized twice.");
            }
            if (lifecycleState == LifecycleState.INITIALIZING) {
                throw new PostgreSqlTestBranchException("Baseline initialization is already in progress.");
            }
            lifecycleState = LifecycleState.INITIALIZING;
            activeInitialization++;
        } finally {
            lifecycleLock.unlock();
        }

        boolean databaseCreated = false;
        try {
            executeAdmin("CREATE DATABASE " + quoteIdentifier(baselineDatabaseName) + " OWNER postgres");
            databaseCreated = true;
            lifecycleLock.lock();
            try {
                baselineResourceCreated = true;
            } finally {
                lifecycleLock.unlock();
            }
            executeAdmin("REVOKE ALL ON DATABASE " + quoteIdentifier(baselineDatabaseName) + " FROM PUBLIC");
            executeAdmin("GRANT CONNECT ON DATABASE " + quoteIdentifier(baselineDatabaseName) + " TO postgres");

            try (Connection connection = openBaselineConnection();
                 Statement statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.execute(schemaAndSeedSql);
                connection.commit();
            } catch (SQLException exception) {
                var result = new PostgreSqlTestBranchException(
                        "Failed to initialize baseline database '" + baselineDatabaseName
                                + "'. Partial baseline resources were cleaned when possible; no worker can clone this baseline.", exception);
                result.addSuppressed(failureEvidence(exception, "baseline-initialization", List.of()));
                try {
                    dropDatabaseAndRole(baselineDatabaseName, null, false);
                } catch (SQLException cleanupException) {
                    result.addSuppressed(cleanupException);
                }
                lifecycleLock.lock();
                try {
                    activeInitialization--;
                    baselineResourceCreated = false;
                    baselineInitialized = false;
                    lifecycleState = LifecycleState.FAILED;
                    provisioningFinished.signalAll();
                } finally {
                    lifecycleLock.unlock();
                }
                throw result;
            }

            lifecycleLock.lock();
            try {
                baselineInitialized = true;
                activeInitialization--;
                lifecycleState = shutdown ? LifecycleState.CLOSING : LifecycleState.READY;
                provisioningFinished.signalAll();
            } finally {
                lifecycleLock.unlock();
            }
        } catch (SQLException exception) {
            var result = new PostgreSqlTestBranchException(
                    "Failed to create or initialize baseline database '" + baselineDatabaseName
                            + "'. No worker databases were created.", exception);
            if (databaseCreated) {
                try {
                    dropDatabaseAndRole(baselineDatabaseName, null, false);
                } catch (SQLException cleanupException) {
                    result.addSuppressed(cleanupException);
                }
            }
            lifecycleLock.lock();
            try {
                activeInitialization--;
                baselineResourceCreated = false;
                baselineInitialized = false;
                lifecycleState = LifecycleState.FAILED;
                provisioningFinished.signalAll();
            } finally {
                lifecycleLock.unlock();
            }
            throw result;
        }
    }

    boolean awaitActiveProvisioning(Duration timeout) {
        lifecycleLock.lock();
        try {
            long deadline = System.nanoTime() + timeout.toNanos();
            while (activeProvisioning == 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                try {
                    provisioningFinished.await(remaining, TimeUnit.NANOSECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        } finally {
            lifecycleLock.unlock();
        }
    }

    boolean isClosingForTest() {
        lifecycleLock.lock();
        try { return shutdown; }
        finally { lifecycleLock.unlock(); }
    }

    public PostgreSqlWorkerLease acquire(String workerName) {
        Objects.requireNonNull(workerName, "workerName");
        if (workerName.isBlank()) {
            throw new PostgreSqlTestBranchException("Worker name must not be blank.");
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new PostgreSqlTestBranchException("Cannot acquire worker resource '" + workerName
                    + "' because the calling thread is interrupted.");
        }

        lifecycleLock.lock();
        try {
            if (lifecycleState == LifecycleState.CLOSING
                    || lifecycleState == LifecycleState.CLOSED
                    || lifecycleState == LifecycleState.FAILED
                    || shutdown) {
                throw new PostgreSqlTestBranchException("Cannot acquire worker resource '" + workerName
                        + "' in lifecycle state " + lifecycleState + ".");
            }
            if (lifecycleState != LifecycleState.READY || !baselineInitialized) {
                throw new PostgreSqlTestBranchException("Baseline database '" + baselineDatabaseName
                        + "' is not initialized. Call initializeBaseline(...) before acquire(...).");
            }
            activeProvisioning++;
            provisioningFinished.signalAll();
        } finally {
            lifecycleLock.unlock();
        }

        ProvisionResult result = null;
        PostgreSqlTestBranchException failure = null;
        try {
            result = provision(workerName);
        } catch (PostgreSqlTestBranchException exception) {
            failure = exception;
        } finally {
            lifecycleLock.lock();
            try {
                activeProvisioning--;
                if (result != null) {
                    if (Thread.currentThread().isInterrupted()) {
                        try {
                            releaseProvisioned(result.lease());
                        } catch (Exception cleanupException) {
                            result.lease().dataSource().close();
                            ownedLeases.put(result.databaseName(), result.lease());
                            failure = new PostgreSqlTestBranchException(
                                    "A worker was provisioned by an interrupted thread and cleanup remains pending; ownership retained.",
                                    cleanupException);
                        }
                        result = null;
                        if (failure == null) {
                            failure = new PostgreSqlTestBranchException("Worker '" + workerName
                                    + "' was provisioned by an interrupted thread and was released.");
                        }
                    } else if (shutdown) {
                        try {
                            releaseProvisioned(result.lease());
                        } catch (Exception cleanupException) {
                            result.lease().dataSource().close();
                            ownedLeases.put(result.databaseName(), result.lease());
                            failure = new PostgreSqlTestBranchException(
                                    "A worker was provisioned while shutdown was in progress and cleanup remains pending; ownership retained.",
                                    cleanupException);
                        }
                        result = null;
                        if (failure == null) {
                            failure = new PostgreSqlTestBranchException("Worker '" + workerName
                                    + "' was provisioned while shutdown was in progress. The new resource was released.");
                        }
                    } else {
                        ownedLeases.put(result.databaseName(), result.lease());
                    }
                }
                provisioningFinished.signalAll();
            } finally {
                lifecycleLock.unlock();
            }
        }

        if (failure != null) {
            throw failure;
        }
        return result == null ? null : result.lease();
    }

    public String baselineDatabaseName() {
        return baselineDatabaseName;
    }

    boolean databaseExistsForTest(String databaseName) {
        try (Connection connection = openAdminConnection();
             Statement statement = connection.createStatement();
             java.sql.ResultSet resultSet = statement.executeQuery(
                     "SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = "
                             + quoteLiteral(databaseName) + ")")) {
            return resultSet.next() && resultSet.getBoolean(1);
        } catch (SQLException exception) {
            throw new PostgreSqlTestBranchException(
                    "Could not verify cleanup state for database '" + databaseName + "'.", exception);
        }
    }

    boolean roleExistsForTest(String roleName) {
        try (Connection connection = openAdminConnection();
             java.sql.PreparedStatement statement = connection.prepareStatement("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ?)")) {
            statement.setString(1, roleName);
            try (java.sql.ResultSet result = statement.executeQuery()) { return result.next() && result.getBoolean(1); }
        } catch (SQLException failure) { throw new PostgreSqlTestBranchException("Could not inspect owned test role.", failure); }
    }

    void closeLease(PostgreSqlWorkerLease lease) {
        lifecycleLock.lock();
        try {
            PostgreSqlWorkerLease owned = ownedLeases.get(lease.databaseName());
            if (owned != lease) {
                return;
            }
            owned.dataSource().close();
            try {
                dropDatabaseAndRole(owned.databaseName(), owned.roleName(), true);
                ownedLeases.remove(owned.databaseName());
            } catch (SQLException exception) {
                throw new PostgreSqlTestBranchException(
                        "Cleanup failed for worker database '" + owned.databaseName()
                                + "'. The resource remains tracked and close() can be retried.", exception);
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    @Override
    public void close() {
        lifecycleLock.lock();
        try {
            if (containerStopped) {
                return;
            }
            shutdown = true;
            if (lifecycleState != LifecycleState.CLOSED) {
                lifecycleState = LifecycleState.CLOSING;
            }
            long deadline = System.nanoTime() + shutdownTimeout.toNanos();
            while (activeInitialization > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new PostgreSqlTestBranchException("Shutdown timed out after " + shutdownTimeout
                            + " because baseline initialization is still active.");
                }
                try {
                    provisioningFinished.await(remaining, TimeUnit.NANOSECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new PostgreSqlTestBranchException("Shutdown was interrupted while waiting for baseline initialization.", exception);
                }
            }
            while (activeProvisioning > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new PostgreSqlTestBranchException("Shutdown timed out after " + shutdownTimeout
                            + " because " + activeProvisioning + " worker provisioning operation(s) are still active.");
                }
                try {
                    provisioningFinished.await(remaining, TimeUnit.NANOSECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new PostgreSqlTestBranchException("Shutdown was interrupted while waiting for worker provisioning.", exception);
                }
            }

            PostgreSqlTestBranchException firstFailure = null;
            List<Map.Entry<String, PostgreSqlWorkerLease>> snapshot =
                    new ArrayList<>(ownedLeases.entrySet());
            for (Map.Entry<String, PostgreSqlWorkerLease> entry : snapshot) {
                PostgreSqlWorkerLease lease = entry.getValue();
                lease.dataSource().close();
                try {
                    dropDatabaseAndRole(lease.databaseName(), lease.roleName(), true);
                    ownedLeases.remove(entry.getKey());
                } catch (SQLException exception) {
                    PostgreSqlTestBranchException failure = new PostgreSqlTestBranchException(
                            "Cleanup failed for worker database '" + lease.databaseName()
                                    + "'. Container shutdown was continued and close() can be retried.", exception);
                    if (firstFailure == null) {
                        firstFailure = failure;
                    } else {
                        firstFailure.addSuppressed(failure);
                    }
                }
            }

            try {
                if (baselineResourceCreated) {
                    dropDatabaseAndRole(baselineDatabaseName, null, false);
                    baselineResourceCreated = false;
                    baselineInitialized = false;
                }
            } catch (SQLException exception) {
                PostgreSqlTestBranchException failure = new PostgreSqlTestBranchException(
                        "Cleanup failed for baseline database '" + baselineDatabaseName
                                + "'. Container shutdown was continued and close() can be retried.", exception);
                if (firstFailure == null) {
                    firstFailure = failure;
                } else {
                    firstFailure.addSuppressed(failure);
                }
            }

            try {
                if (container.getContainerId() == null) {
                    try { container.getDockerClient().removeContainerCmd(containerId).withForce(true).withRemoveVolumes(true).exec(); }
                    catch (com.github.dockerjava.api.exception.NotFoundException alreadyRemoved) { }
                }
                container.stop();
                try {
                    container.getDockerClient().inspectContainerCmd(containerId).exec();
                    throw new PostgreSqlTestBranchException("Owned PostgreSQL container still exists after stop.");
                } catch (com.github.dockerjava.api.exception.NotFoundException verifiedRemoved) { }
            } catch (RuntimeException stopException) {
                if (firstFailure == null) {
                    firstFailure = new PostgreSqlTestBranchException("PostgreSQL container shutdown failed.", stopException);
                } else {
                    firstFailure.addSuppressed(stopException);
                }
                throw firstFailure;
            }
            containerStopped = true;
            lifecycleState = LifecycleState.CLOSED;
            ownedLeases.clear();
            baselineResourceCreated = false;
            baselineInitialized = false;
            if (firstFailure != null) {
                throw firstFailure;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    private ProvisionResult provision(String workerName) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new PostgreSqlTestBranchException("Worker provisioning for '" + workerName
                        + "' was interrupted before resource creation.");
            }
            String suffix = resourceSuffixSupplier.get();
            if (suffix == null || !suffix.matches("[a-zA-Z0-9]{10}")) {
                throw new PostgreSqlTestBranchException("Resource suffix supplier must return exactly 10 alphanumeric characters.");
            }
            String databaseName = makeDatabaseName(workerName, suffix);
            String roleName = makeRoleName(workerName, suffix);
            String password = UUID.randomUUID().toString().replace("-", "")
                    + UUID.randomUUID().toString().replace("-", "");

            boolean roleCreated = false;
            boolean databaseCreated = false;
            HikariDataSource pool = null;
            try {
                executeAdmin("CREATE ROLE " + quoteIdentifier(roleName)
                        + " LOGIN PASSWORD " + quoteLiteral(password));
                roleCreated = true;

                io.curiousfixes.testbranch.core.internal.InfrastructurePhase.sql(
                        io.curiousfixes.testbranch.core.internal.InfrastructurePhase.Phase.POSTGRES_DATABASE_CLONE, () -> {
                            executeAdmin("CREATE DATABASE " + quoteIdentifier(databaseName)
                                    + " WITH TEMPLATE " + quoteIdentifier(baselineDatabaseName)
                                    + " OWNER " + quoteIdentifier(roleName));
                            return null;
                        });
                databaseCreated = true;

                executeAdmin("REVOKE ALL ON DATABASE " + quoteIdentifier(databaseName) + " FROM PUBLIC");
                executeAdmin("GRANT CONNECT ON DATABASE " + quoteIdentifier(databaseName)
                        + " TO " + quoteIdentifier(roleName));
                grantWorkerPrivileges(databaseName, roleName);

                HikariConfig config = new HikariConfig();
                config.setPoolName("testbranch-" + suffix);
                config.setJdbcUrl("jdbc:postgresql://" + endpointHost + ":"
                        + endpointPort
                        + "/" + databaseName + "?" + endpointParameters + phaseTraceParameter());
                config.setUsername(roleName);
                config.setPassword(password);
                config.setMaximumPoolSize(maximumPoolSize);
                config.setMinimumIdle(0);
                config.setInitializationFailTimeout(operationTimeout.toMillis());
                config.setConnectionTimeout(operationTimeout.toMillis());
                config.addDataSourceProperty("loginTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
                config.addDataSourceProperty("connectTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
                config.addDataSourceProperty("socketTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
                try (var phase = io.curiousfixes.testbranch.core.internal.InfrastructurePhase.start(null,
                        io.curiousfixes.testbranch.core.internal.InfrastructurePhase.Phase.POSTGRES_HIKARI_INIT)) {
                    try { pool = new HikariDataSource(config); phase.success(); }
                    catch (RuntimeException | Error original) { phase.failure(original); throw original; }
                }

                try (Connection connection = pool.getConnection()) {
                    // Hikari's connectionTimeout and initializationFailTimeout bound pool setup.
                } catch (SQLException exception) {
                    throw new PostgreSqlTestBranchException(
                            "Worker database '" + databaseName + "' was cloned but its dedicated pool could not connect.",
                            exception);
                }

                beforePublication.run();
                PostgreSqlWorkerLease lease = new PostgreSqlWorkerLease(
                        this, workerName, databaseName, roleName, pool);
                return new ProvisionResult(databaseName, roleName, lease);
            } catch (SQLException exception) {
                var diagnostic = failureEvidence(exception, "worker-provisioning", List.of(password));
                if (pool != null) {
                    pool.close();
                }
                String sqlState = exception.getSQLState();
                SQLException cleanupFailure = tryCleanupPartial(
                        databaseName, roleName, databaseCreated, roleCreated);
                if (("42P04".equals(sqlState) || "42710".equals(sqlState)) && attempt < 3) {
                    if (cleanupFailure == null) {
                        continue;
                    }
                }
                var result = new PostgreSqlTestBranchException(
                        "Failed to provision worker '" + workerName
                                + "' on attempt " + attempt + " of 3. SQL state="
                                + sqlState + ". Resource database=" + databaseName
                                + ", role=" + roleName + ".", exception);
                result.addSuppressed(diagnostic);
                if (cleanupFailure != null) result.addSuppressed(cleanupFailure);
                throw result;
            } catch (RuntimeException exception) {
                var diagnostic = failureEvidence(exception, "worker-provisioning", List.of(password));
                if (pool != null) {
                    pool.close();
                }
                SQLException cleanupFailure = tryCleanupPartial(
                        databaseName, roleName, databaseCreated, roleCreated);
                var result = new PostgreSqlTestBranchException(
                        "Failed to provision worker '" + workerName + "' at resource database='"
                                + databaseName + "' and role='" + roleName + "'.", exception);
                result.addSuppressed(diagnostic);
                if (cleanupFailure != null) result.addSuppressed(cleanupFailure);
                throw result;
            }
        }
        throw new PostgreSqlTestBranchException("Worker resource names collided three times for worker '" + workerName + "'.");
    }

    private void grantWorkerPrivileges(String databaseName, String roleName) throws SQLException {
        String url = "jdbc:postgresql://" + endpointHost + ":"
                + endpointPort
                + "/" + databaseName;
        try (Connection connection = connectOwned(appendJdbcParameters(url),
                     jdbcProperties(container.getUsername(), container.getPassword()));
             Statement statement = connection.createStatement()) {
            statement.execute("GRANT USAGE ON SCHEMA public TO " + quoteIdentifier(roleName));
            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO "
                    + quoteIdentifier(roleName));
            statement.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "
                    + quoteIdentifier(roleName));
        }
    }

    private void releaseProvisioned(PostgreSqlWorkerLease lease) throws SQLException {
        lease.dataSource().close();
        dropDatabaseAndRole(lease.databaseName(), lease.roleName(), true);
    }

    private SQLException tryCleanupPartial(String databaseName, String roleName,
                                           boolean databaseCreated, boolean roleCreated) {
        if (!databaseCreated && !roleCreated) {
            return null;
        }
        try {
            if (databaseCreated) {
                dropDatabaseAndRole(databaseName, roleName, roleCreated);
            } else {
                executeAdmin("DROP ROLE IF EXISTS " + quoteIdentifier(roleName));
            }
            return null;
        } catch (SQLException exception) {
            return exception;
        }
    }

    private void dropDatabaseAndRole(String databaseName, String roleName, boolean dropRole) throws SQLException {
        try (Connection connection = openAdminConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            adminStatements.execute(statement, "SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                    + "WHERE datname = " + quoteLiteral(databaseName) + " AND pid <> pg_backend_pid()");
            adminStatements.execute(statement, "DROP DATABASE IF EXISTS " + quoteIdentifier(databaseName));
        } catch (SQLException failure) { throw sqlFailure(failure, "drop-database", List.of()); }
        if (dropRole && roleName != null) {
            executeAdmin("DROP ROLE IF EXISTS " + quoteIdentifier(roleName));
        }
    }

    private Connection openAdminConnection() throws SQLException {
        java.util.Properties adminProperties = jdbcProperties(container.getUsername(), container.getPassword());
        Connection connection = connectOwned(
                appendJdbcParameters("jdbc:postgresql://" + endpointHost + ":" + endpointPort + "/postgres"), adminProperties);
        configureConnection(connection);
        return connection;
    }

    private Connection openBaselineConnection() throws SQLException {
        java.util.Properties baselineProperties = jdbcProperties(container.getUsername(), container.getPassword());
        Connection connection = connectOwned(
                "jdbc:postgresql://" + endpointHost + ":"
                        + endpointPort
                        + "/" + baselineDatabaseName + jdbcSocketParameters() + "&" + endpointParameters,
                baselineProperties);
        configureConnection(connection);
        return connection;
    }

    private void configureConnection(Connection connection) {
        // PostgreSQL URLs add socket limits in openAdminConnection/openBaselineConnection.
    }

    private Connection connectOwned(String url, java.util.Properties properties) throws SQLException {
        try {
            String trace = io.curiousfixes.testbranch.core.internal.InfrastructurePhase.currentTraceId();
            if (trace != null) properties.setProperty("testbranchPhaseTrace", trace);
            Connection connection = io.curiousfixes.testbranch.core.internal.InfrastructurePhase.sql(
                    io.curiousfixes.testbranch.core.internal.InfrastructurePhase.Phase.POSTGRES_JDBC_CONNECT,
                    () -> DriverManager.getConnection(url, properties));
            try {
                return io.curiousfixes.testbranch.core.internal.InfrastructurePhase.sql(
                        io.curiousfixes.testbranch.core.internal.InfrastructurePhase.Phase.POSTGRES_SERVER_IDENTITY, () -> {
                            try (Statement statement = connection.createStatement(); var result = statement.executeQuery("SELECT system_identifier FROM pg_control_system()")) {
                                String actual = result.next() ? result.getString(1) : "missing";
                                if (!serverIdentity.equals(actual))
                                    throw new SQLException("PostgreSQL server identity mismatch; administrative SQL refused. expected="
                                            + serverIdentity + ", actual=" + actual, "08006");
                                return connection;
                            }
                        });
            } catch (SQLException failure) {
                var result = sqlFailure(failure, "server-identity", List.of(properties.getProperty("password", "")));
                try { connection.close(); } catch (SQLException cleanup) { result.addSuppressed(cleanup); }
                throw result;
            }
        }
        catch (SQLException failure) {
            throw sqlFailure(failure, "connect", List.of(properties.getProperty("password", "")));
        }
    }

    private static String phaseTraceParameter() {
        String trace = io.curiousfixes.testbranch.core.internal.InfrastructurePhase.currentTraceId();
        return trace == null ? "" : "&testbranchPhaseTrace=" + trace;
    }

    private SQLException sqlFailure(SQLException failure, String operation, List<String> secrets) {
        // Copy only bounded, safe JDBC metadata. Keep the exact backend exception as cause;
        // never attach our diagnostics or cleanup failures to an exception owned by a driver.
        var snapshot = io.curiousfixes.testbranch.core.internal.ThrowableSnapshot.capture(failure, secrets);
        var result = new SQLException("PostgreSQL " + operation + " failed: " + Objects.toString(snapshot.get("message"), "[unavailable]"),
                (String) snapshot.get("sqlState"), ((Number) snapshot.getOrDefault("vendorCode", 0)).intValue(), failure);
        result.addSuppressed(failureEvidence(failure, operation, secrets));
        return result;
    }

    private RuntimeException failureEvidence(Throwable failure, String operation, List<String> additionalSecrets) {
        try { return captureFailureEvidence(failure, operation, additionalSecrets); }
        catch (Throwable diagnostic) {
            String type = diagnostic.getClass().getName();
            return new PostgreSqlTestBranchException("Diagnostic capture unavailable: " + type.substring(0, Math.min(256, type.length())));
        }
    }

    private RuntimeException captureFailureEvidence(Throwable failure, String operation, List<String> additionalSecrets) {
        var details = new LinkedHashMap<String, String>();
        details.put("operation", operation); details.put("containerId", containerId);
        details.put("issuedHost", endpointHost);
        details.put("expectedPostgresSystemId", serverIdentity);
        details.put("issuedPort", Integer.toString(endpointPort));
        try {
            var state = container.getContainerInfo();
            details.put("metadataSource", "startup snapshot; not refreshed at failure");
            if (state != null) {
            details.put("imageId", state.getImageId()); details.put("state", state.getState().getStatus());
            details.put("startedAt", state.getState().getStartedAt());
            details.put("publishedPorts", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                    state.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
            }
        } catch (Throwable inspection) {
            String type = inspection.getClass().getName();
            details.put("metadataSource", "startup snapshot unavailable; causeType=" + type.substring(0, Math.min(256, type.length())));
        }
        var secrets = new ArrayList<>(additionalSecrets); secrets.add(container.getPassword());
        try {
            var path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("postgres", failure, details, secrets,
                    optionalEvidence(container.getDockerClient()));
            return new PostgreSqlTestBranchException("Protected pre-teardown failure evidence: " + path);
        } catch (Exception diagnostic) {
            String type = diagnostic.getClass().getName();
            return new PostgreSqlTestBranchException("Diagnostic storage unavailable: " + type.substring(0, Math.min(256, type.length())));
        }
    }

    private static io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.Enricher optionalEvidence(
            com.github.dockerjava.api.DockerClient client) {
        return id -> {
            var details = new LinkedHashMap<String, String>();
            try {
                var state = client.inspectContainerCmd(id).exec();
                details.put("containerId", state.getId()); details.put("imageId", state.getImageId());
                details.put("state", state.getState().getStatus()); details.put("startedAt", state.getState().getStartedAt());
                details.put("publishedPorts", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                        state.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
            } catch (com.github.dockerjava.api.exception.NotFoundException absent) { details.put("state", "absent-at-optional-inspection"); }
            return details;
        };
    }

    private String insideServerIdentity() {
        var output = new StringBuilder();
        var command = container.getDockerClient().execCreateCmd(containerId).withAttachStdout(true).withAttachStderr(true)
                .withCmd("psql", "-U", "postgres", "-d", "postgres", "-At", "-v", "ON_ERROR_STOP=1", "-c",
                        "SELECT system_identifier FROM pg_control_system()").exec();
        try (var callback = new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
            @Override public void onNext(com.github.dockerjava.api.model.Frame frame) {
                String text = new String(frame.getPayload(), java.nio.charset.StandardCharsets.UTF_8);
                if (output.length() < 4096) output.append(text, 0, Math.min(text.length(), 4096 - output.length()));
            }
        }) {
            container.getDockerClient().execStartCmd(command.getId()).exec(callback);
            if (!callback.awaitCompletion(operationTimeout.toMillis(), TimeUnit.MILLISECONDS))
                throw new PostgreSqlTestBranchException("Owned PostgreSQL identity command exceeded its deadline.");
            if (!Long.valueOf(0).equals(container.getDockerClient().inspectExecCmd(command.getId()).exec().getExitCodeLong()))
                throw new PostgreSqlTestBranchException("Owned PostgreSQL identity command failed.");
            String identity = output.toString().strip();
            if (!identity.matches("[0-9]{1,20}")) throw new PostgreSqlTestBranchException("Owned PostgreSQL identity is unavailable.");
            return identity;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt(); throw new PostgreSqlTestBranchException("Interrupted while verifying owned PostgreSQL identity.", failure);
        } catch (java.io.IOException failure) { throw new PostgreSqlTestBranchException("Cannot verify owned PostgreSQL identity.", failure); }
    }

    private java.util.Properties jdbcProperties(String username, String password) {
        java.util.Properties properties = new java.util.Properties();
        properties.setProperty("user", username);
        properties.setProperty("password", password);
        properties.setProperty("loginTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
        properties.setProperty("connectTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
        properties.setProperty("socketTimeout", String.valueOf(Math.max(1, operationTimeout.toSeconds())));
        return properties;
    }

    private String appendJdbcParameters(String url) {
        return url + (url.contains("?") ? "&" : "?")
                + "connectTimeout=" + Math.max(1, operationTimeout.toSeconds())
                + "&socketTimeout=" + Math.max(1, operationTimeout.toSeconds()) + "&" + endpointParameters;
    }

    private String jdbcSocketParameters() {
        long seconds = Math.max(1, operationTimeout.toSeconds());
        return "?connectTimeout=" + seconds + "&socketTimeout=" + seconds;
    }

    private void executeAdmin(String sql) throws SQLException {
        try (Connection connection = openAdminConnection(); Statement statement = connection.createStatement()) {
            adminStatements.execute(statement, sql);
        } catch (SQLException failure) { throw sqlFailure(failure, "admin-statement", List.of()); }
    }

    private String makeDatabaseName(String workerName, String suffix) {
        String label = sanitizeName(workerName, 18);
        return ("tb_" + runId + "_" + label + "_" + suffix).toLowerCase(Locale.ROOT);
    }

    private String makeRoleName(String workerName, String suffix) {
        String label = sanitizeName(workerName, 18);
        return ("tbr_" + runId + "_" + label + "_" + suffix).toLowerCase(Locale.ROOT);
    }

    private static String sanitizeName(String value, int maximumLength) {
        String sanitized = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (sanitized.isBlank()) {
            sanitized = "worker";
        }
        if (sanitized.length() > maximumLength) {
            sanitized = sanitized.substring(0, maximumLength);
        }
        return sanitized;
    }

    private static String validateName(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName);
        if (!value.matches("[A-Za-z_][A-Za-z0-9_$]*")) {
            throw new IllegalArgumentException(fieldName + " must contain only PostgreSQL identifier characters.");
        }
        if (value.length() > 63) {
            throw new IllegalArgumentException(fieldName + " must not exceed 63 characters.");
        }
        return value;
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static String quoteLiteral(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    public static final class Builder {
        private java.util.function.UnaryOperator<String> expectedIdentity = java.util.function.UnaryOperator.identity();
        Builder expectedIdentity(java.util.function.UnaryOperator<String> value) { expectedIdentity = Objects.requireNonNull(value); return this; }
        private java.util.function.Consumer<com.github.dockerjava.api.command.CreateContainerCmd> portBindings = command ->
                io.curiousfixes.testbranch.core.internal.HostPorts.withAvailableRange(command.getExposedPorts().length,
                        selected -> command.getHostConfig().withPortBindings(java.util.stream.IntStream.range(0, command.getExposedPorts().length)
                                .mapToObj(index -> new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                                        .bindIpAndPortRange("127.0.0.1", selected.first(), selected.last()), command.getExposedPorts()[index])).toList()));
        Builder portBindings(java.util.function.Consumer<com.github.dockerjava.api.command.CreateContainerCmd> value) {
            portBindings = Objects.requireNonNull(value); return this;
        }
        private String image;
        private String baselineDatabaseName = "testbranch_baseline";
        private String adminPassword = UUID.randomUUID().toString()
            + UUID.randomUUID().toString().replace("-", "");
        private Duration shutdownTimeout = Duration.ofSeconds(30);
        private Duration operationTimeout = Duration.ofSeconds(30);
        private int maximumPoolSize = 10;
        private Supplier<String> resourceSuffixSupplier = () ->
            UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        private AdminStatementExecutor adminStatements = (statement, sql) -> { statement.execute(sql); };
        private Runnable beforePublication = () -> { };

        private Builder() {
        }

        public Builder image(String image) {
            this.image = Objects.requireNonNull(image);
            return this;
        }

        public Builder baselineDatabaseName(String baselineDatabaseName) {
            this.baselineDatabaseName = Objects.requireNonNull(baselineDatabaseName);
            return this;
        }

        public Builder adminPassword(String adminPassword) {
            this.adminPassword = Objects.requireNonNull(adminPassword);
            if (adminPassword.isBlank()) {
                throw new IllegalArgumentException("adminPassword must not be blank.");
            }
            return this;
        }

        public Builder shutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = Objects.requireNonNull(shutdownTimeout);
            if (shutdownTimeout.isNegative() || shutdownTimeout.isZero()) {
                throw new IllegalArgumentException("shutdownTimeout must be positive.");
            }
            return this;
        }

        public Builder operationTimeout(Duration operationTimeout) {
            this.operationTimeout = Objects.requireNonNull(operationTimeout);
            if (operationTimeout.isNegative() || operationTimeout.isZero()) {
                throw new IllegalArgumentException("operationTimeout must be positive.");
            }
            return this;
        }

        public Builder maximumPoolSize(int maximumPoolSize) {
            if (maximumPoolSize < 1) {
                throw new IllegalArgumentException("maximumPoolSize must be at least 1.");
            }
            this.maximumPoolSize = maximumPoolSize;
            return this;
        }

        Builder resourceSuffixSupplier(Supplier<String> resourceSuffixSupplier) {
            this.resourceSuffixSupplier = Objects.requireNonNull(resourceSuffixSupplier);
            return this;
        }

        Builder adminStatements(AdminStatementExecutor executor) {
            adminStatements = Objects.requireNonNull(executor);
            return this;
        }

        Builder beforePublication(Runnable action) {
            beforePublication = Objects.requireNonNull(action);
            return this;
        }

        public PostgreSqlTestBranch start() {
            return new PostgreSqlTestBranch(this);
        }
    }

    private record ProvisionResult(String databaseName, String roleName, PostgreSqlWorkerLease lease) {
    }
}
