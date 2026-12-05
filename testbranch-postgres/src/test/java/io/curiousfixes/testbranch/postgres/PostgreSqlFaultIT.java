package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PostgreSqlFaultIT {
    @Test void changedPublishedPortInvalidatesOldWorkersBeforeConnectingToAnOwnedDecoy() throws Exception {
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var owner = PostgreSqlTestBranch.builder().operationTimeout(Duration.ofSeconds(1))
                .portBindings(command -> command.getHostConfig().withPortBindings(java.util.Arrays.stream(command.getExposedPorts())
                        .map(port -> new com.github.dockerjava.api.model.PortBinding(
                                com.github.dockerjava.api.model.Ports.Binding.bindIp("127.0.0.1"), port)).toList())).start()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var lease = owner.acquire("port-reuse");
            var original = docker.inspectContainerCmd(owner.containerId()).exec();
            int oldPort = Integer.parseInt(original.getNetworkSettings().getPorts().getBindings()
                    .get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec());
            docker.stopContainerCmd(owner.containerId()).withTimeout(1).exec();
            try (var decoy = new org.testcontainers.containers.PostgreSQLContainer<>(
                    org.testcontainers.utility.DockerImageName.parse(original.getImageId()).asCompatibleSubstituteFor("postgres"))
                    .withPassword("independent-decoy-password")
                    .withCommand("postgres", "-c", "log_connections=on")
                    .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                            new com.github.dockerjava.api.model.PortBinding(
                                    com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1", oldPort),
                                    com.github.dockerjava.api.model.ExposedPort.tcp(5432))))) {
                decoy.start();
                docker.startContainerCmd(owner.containerId()).exec();
                var restarted = docker.inspectContainerCmd(owner.containerId()).exec();
                int newPort = Integer.parseInt(restarted.getNetworkSettings().getPorts().getBindings()
                        .get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec());
                var evidence = new java.util.Properties();
                evidence.setProperty("ownedId", owner.containerId()); evidence.setProperty("decoyId", decoy.getContainerId());
                evidence.setProperty("oldPort", Integer.toString(oldPort)); evidence.setProperty("newPort", Integer.toString(newPort));
                evidence.setProperty("originalStartedAt", original.getState().getStartedAt());
                evidence.setProperty("restartedAt", restarted.getState().getStartedAt());
                try (var output = java.nio.file.Files.newOutputStream(java.nio.file.Path.of("target/restart-decoy.properties"))) {
                    evidence.store(output, "Actual owned endpoint identities before teardown; no credentials");
                }
                assertNotEquals(oldPort, newPort, "Decoy must hold the old endpoint for this regression");
                long acceptedBefore = decoy.getLogs().lines().filter(line -> line.contains("connection received:")).count();
                var rejected = assertThrows(SQLException.class, () -> java.sql.DriverManager.getConnection(
                        lease.jdbcUrl(), lease.dataSource().getUsername(), lease.dataSource().getPassword()));
                assertTrue(stack(rejected).contains("Owned PostgreSQL endpoint invalidated"), stack(rejected));
                lease.dataSource().getHikariPoolMXBean().softEvictConnections();
                var pooled = assertThrows(SQLException.class, () -> lease.dataSource().getConnection());
                assertTrue(stack(pooled).contains("Owned PostgreSQL endpoint invalidated"), stack(pooled));
                assertThrows(PostgreSqlTestBranchException.class, () -> owner.acquire("invalidated-run"));
                assertThrows(PostgreSqlTestBranchException.class, lease::close);
                assertThrows(PostgreSqlTestBranchException.class, owner::close);
                owner.close();
                assertEquals(acceptedBefore, decoy.getLogs().lines().filter(line -> line.contains("connection received:")).count(),
                        "Neither workers nor cleanup may connect to the service reusing the old port");
                assertTrue(docker.inspectContainerCmd(decoy.getContainerId()).exec().getState().getRunning());
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                        () -> docker.inspectContainerCmd(owner.containerId()).exec());
                // The decoy owns a fixed binding: a restart on the SAME port must also invalidate its old incarnation.
                var fixed = docker.inspectContainerCmd(decoy.getContainerId()).exec();
                String descriptor = fixed.getId() + "|" + fixed.getImageId() + "|" + fixed.getState().getStartedAt()
                        + "|" + decoy.getHost() + "|" + oldPort;
                String guarded = "jdbc:postgresql://" + decoy.getHost() + ":" + oldPort + "/" + decoy.getDatabaseName()
                        + "?socketFactory=" + OwnershipSocketFactory.class.getName() + "&socketFactoryArg="
                        + java.net.URLEncoder.encode(descriptor, java.nio.charset.StandardCharsets.UTF_8);
                try (var connection = java.sql.DriverManager.getConnection(guarded, decoy.getUsername(), decoy.getPassword())) {
                    assertTrue(connection.isValid(2));
                }
                docker.restartContainerCmd(decoy.getContainerId()).withTimeout(1).exec();
                var samePort = docker.inspectContainerCmd(decoy.getContainerId()).exec();
                assertEquals(Integer.toString(oldPort), samePort.getNetworkSettings().getPorts().getBindings()
                        .get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec());
                assertNotEquals(fixed.getState().getStartedAt(), samePort.getState().getStartedAt());
                var samePortRejected = assertThrows(SQLException.class,
                        () -> java.sql.DriverManager.getConnection(guarded, decoy.getUsername(), decoy.getPassword()));
                assertTrue(stack(samePortRejected).contains("Owned PostgreSQL endpoint invalidated"));
            }
        }
    }

    private static String stack(Throwable failure) {
        var text = new java.io.StringWriter(); failure.printStackTrace(new java.io.PrintWriter(text)); return text.toString();
    }
    @Test void interruptedPublicationRetainsItsWorkerForUninterruptedOwnerCleanup() throws Exception {
        var interrupt = new AtomicBoolean(true);
        var drops = new AtomicInteger();
        var role = new AtomicReference<String>(); var database = new AtomicReference<String>();
        var owner = PostgreSqlTestBranch.builder().resourceSuffixSupplier(() -> "fault00005")
                .beforePublication(() -> { if (interrupt.getAndSet(false)) Thread.currentThread().interrupt(); })
                .adminStatements((statement, sql) -> {
                    if (sql.startsWith("CREATE ROLE") && role.get() == null) role.set(identifier(sql));
                    if (sql.startsWith("CREATE DATABASE") && sql.contains("fault00005") && database.get() == null) database.set(identifier(sql));
                    if (sql.startsWith("DROP DATABASE IF EXISTS") && sql.contains("fault00005") && sql.contains("interrupted")) drops.incrementAndGet();
                    statement.execute(sql);
                }).start();
        String container = owner.containerId();
        try (var worker = Executors.newSingleThreadExecutor()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var result = worker.submit(() -> owner.acquire("interrupted"));
            var failure = assertThrows(ExecutionException.class, () -> result.get(15, TimeUnit.SECONDS));
            var provisioning = assertInstanceOf(PostgreSqlTestBranchException.class, failure.getCause());
            assertInstanceOf(SQLException.class, provisioning.getCause());
            assertTrue(provisioning.getMessage().contains("ownership retained"));
            assertFalse(Thread.currentThread().isInterrupted());
            assertTrue(owner.databaseExistsForTest(database.get())); assertTrue(owner.roleExistsForTest(role.get()));
            try (var peer = owner.acquire("peer")) { assertFalse(peer.isClosed()); }
            int before = drops.get(); owner.close();
            assertTrue(drops.get() > before, "Owner must retry the interrupted worker's retained handle");
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                    () -> org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(container).exec());
        } finally { owner.close(); }
    }

    @Test void ownedDatabaseRestartPreservesIsolatedDataAndContainsStaleEndpoints() throws Exception {
        try (var owner = PostgreSqlTestBranch.builder().operationTimeout(Duration.ofSeconds(3)).start()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var first = owner.acquire("restart-first"); var peer = owner.acquire("restart-peer");
            try (var old = first.dataSource().getConnection()) {
                try (var statement = old.createStatement()) { statement.executeUpdate("INSERT INTO fault_record VALUES (1)"); }
                var docker = org.testcontainers.DockerClientFactory.instance().client();
                String ownedId = owner.containerId();
                docker.restartContainerCmd(ownedId).withTimeout(5).exec();
                var state = docker.inspectContainerCmd(ownedId).exec();
                assertTrue(state.getState().getRunning(), "Owned server exited after restart: " + state.getState().getExitCodeLong());
                int port = Integer.parseInt(state.getNetworkSettings().getPorts().getBindings()
                        .get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec());
                var evidence = new java.util.Properties();
                evidence.setProperty("containerId", ownedId);
                evidence.setProperty("originalEndpoint", first.jdbcUrl());
                evidence.setProperty("restartedPort", Integer.toString(port));
                evidence.setProperty("imageId", state.getImageId());
                var output = java.nio.file.Path.of("target", "postgres-restart.properties");
                java.nio.file.Files.createDirectories(output.getParent());
                try (var stream = java.nio.file.Files.newOutputStream(output)) { evidence.store(stream, "Owned restart diagnostics; no credentials"); }
                assertThrows(SQLException.class, () -> {
                    try (var statement = old.createStatement()) { statement.execute("SELECT 1"); }
                });
                // Poll the actual restarted endpoint. Docker may reassign an ephemeral published port.
                String base = first.jdbcUrl().substring(0, first.jdbcUrl().lastIndexOf(':') + 1) + port + "/";
                awaitQuery(base + peer.databaseName(), peer);
                try (var connection = connect(base + first.databaseName(), first); var statement = connection.createStatement();
                     var result = statement.executeQuery("SELECT count(*) FROM fault_record")) {
                    assertTrue(result.next()); assertEquals(1, result.getInt(1));
                }
                try (var connection = connect(base + peer.databaseName(), peer); var statement = connection.createStatement();
                     var result = statement.executeQuery("SELECT count(*) FROM fault_record")) {
                    assertTrue(result.next()); assertEquals(0, result.getInt(1));
                }
                assertEquals(ownedId, owner.containerId());
                // The direct diagnostic connections above deliberately use the inspected endpoint.
                // Product URLs remain bound to the original incarnation, even if its port did not change.
                var invalidated = assertThrows(SQLException.class, () -> java.sql.DriverManager.getConnection(
                        first.jdbcUrl(), first.dataSource().getUsername(), first.dataSource().getPassword()));
                assertTrue(stack(invalidated).contains("Owned PostgreSQL endpoint invalidated"));
                assertThrows(PostgreSqlTestBranchException.class, first::close);
                assertThrows(PostgreSqlTestBranchException.class, peer::close);
                assertThrows(PostgreSqlTestBranchException.class, owner::close);
                owner.close();
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                        () -> docker.inspectContainerCmd(ownedId).exec());
            }
        }
    }

    private static java.sql.Connection connect(String url, PostgreSqlWorkerLease lease) throws SQLException {
        return java.sql.DriverManager.getConnection(url + "?connectTimeout=2&socketTimeout=2",
                lease.dataSource().getUsername(), lease.dataSource().getPassword());
    }

    private static void awaitQuery(String url, PostgreSqlWorkerLease lease) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        SQLException last = null;
        while (System.nanoTime() < deadline) {
            try (var connection = connect(url, lease); var statement = connection.createStatement()) {
                assertTrue(statement.execute("SELECT 1")); return;
            } catch (SQLException notReady) { last = notReady; }
            TimeUnit.MILLISECONDS.sleep(50); // Readiness polling interval, bounded by the deadline above.
        }
        throw new AssertionError("Owned PostgreSQL server did not recover before the readiness deadline", last);
    }

    @Test void ownedRoleConnectionExhaustionDoesNotExhaustItsPeer() throws Exception {
        try (var owner = PostgreSqlTestBranch.builder().maximumPoolSize(2)
                .adminStatements((statement, sql) -> statement.execute(sql.startsWith("CREATE ROLE")
                        ? sql + " CONNECTION LIMIT 2" : sql)).start()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            try (var first = owner.acquire("exhausted"); var peer = owner.acquire("unaffected");
                 var one = first.dataSource().getConnection(); var two = first.dataSource().getConnection()) {
                var rejected = assertThrows(SQLException.class, () -> java.sql.DriverManager.getConnection(
                        first.jdbcUrl(), first.dataSource().getUsername(), first.dataSource().getPassword()));
                assertEquals("53300", rejected.getSQLState());
                try (var connection = peer.dataSource().getConnection(); var statement = connection.createStatement()) {
                    assertTrue(statement.execute("SELECT 1"));
                }
            }
            try (var recovered = owner.acquire("recovered")) { assertFalse(recovered.isClosed()); }
        }
    }

    @Test void shutdownCompensationFailureMustRetainItsOriginalCause() throws Exception {
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var failDrop = new AtomicBoolean(true);
        var dropAttempts = new AtomicInteger();
        var owner = PostgreSqlTestBranch.builder().shutdownTimeout(Duration.ofSeconds(20))
                .resourceSuffixSupplier(() -> {
                    entered.countDown();
                    try { if (!resume.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Provisioning barrier timed out"); }
                    catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                    return "fault00001";
                })
                .adminStatements((statement, sql) -> {
                    if (sql.startsWith("DROP DATABASE IF EXISTS") && sql.contains("fault00001")) {
                        dropAttempts.incrementAndGet();
                        if (failDrop.getAndSet(false)) throw new SQLException("Injected compensation connection loss", "08006");
                    }
                    statement.execute(sql);
                }).start();
        try (var workers = Executors.newFixedThreadPool(2)) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var acquisition = workers.submit(() -> owner.acquire("shutdown-race"));
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var closing = workers.submit(owner::close);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!owner.isClosingForTest() && System.nanoTime() < deadline) Thread.onSpinWait();
            assertTrue(owner.isClosingForTest(), "Shutdown did not reach its lifecycle barrier");
            resume.countDown();
            var asynchronous = assertThrows(ExecutionException.class, () -> acquisition.get(30, TimeUnit.SECONDS));
            var failure = assertInstanceOf(PostgreSqlTestBranchException.class, asynchronous.getCause());
            var original = assertInstanceOf(SQLException.class, failure.getCause(), "Cleanup failure was discarded");
            assertEquals("08006", original.getSQLState());
            assertFalse(failure.getMessage().contains("new resource was released"), "Unverified cleanup must not be reported successful");
            closing.get(30, TimeUnit.SECONDS);
            assertEquals(2,dropAttempts.get(),"Shutdown must retry the retained worker instead of losing its handle");
        } finally { resume.countDown(); owner.close(); }
    }

    private static String identifier(String sql) {
        int start=sql.indexOf('"')+1;
        return sql.substring(start,sql.indexOf('"',start));
    }

    @Test void realConnectionLossBeforeCreateCompensatesTheAcknowledgedRole() throws Exception {
        var inject=new AtomicBoolean(true);var role=new AtomicReference<String>();var database=new AtomicReference<String>();
        try(var owner=PostgreSqlTestBranch.builder().resourceSuffixSupplier(()->"fault00002")
                .adminStatements((statement,sql)->{
                    if(sql.startsWith("CREATE ROLE")) role.compareAndSet(null,identifier(sql));
                    if(sql.startsWith("CREATE DATABASE") && sql.contains("fault00002") && inject.getAndSet(false)) {
                        database.set(identifier(sql));statement.getConnection().close();
                    }
                    statement.execute(sql);
                }).start()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var failure=assertThrows(PostgreSqlTestBranchException.class,()->owner.acquire("connection-loss"));
            assertInstanceOf(SQLException.class,failure.getCause());
            assertFalse(owner.databaseExistsForTest(database.get()));
            assertFalse(owner.roleExistsForTest(role.get()));
            try(var peer=owner.acquire("unaffected")) { assertFalse(peer.isClosed()); }
        }
    }

    @Test void successfulCreateWithLostResponseRemainsContainedUntilOwnedInfrastructureDestruction() throws Exception {
        var inject=new AtomicBoolean(true);var role=new AtomicReference<String>();var database=new AtomicReference<String>();
        var owner=PostgreSqlTestBranch.builder().resourceSuffixSupplier(()->"fault00003")
                .adminStatements((statement,sql)->{
                    if(sql.startsWith("CREATE ROLE")) role.compareAndSet(null,identifier(sql));
                    statement.execute(sql);
                    if(sql.startsWith("CREATE DATABASE") && sql.contains("fault00003") && inject.getAndSet(false)) {
                        database.set(identifier(sql));throw new SQLException("Injected lost successful DDL response","08006");
                    }
                }).start();
        String container=owner.containerId();
        try {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var failure=assertThrows(PostgreSqlTestBranchException.class,()->owner.acquire("lost-response"));
            var original=assertInstanceOf(SQLException.class,failure.getCause());
            assertEquals("08006",original.getSQLState());
            assertTrue(original.getSuppressed().length>0,"Ambiguous cleanup must remain visible");
            assertTrue(owner.databaseExistsForTest(database.get()));
            assertTrue(owner.roleExistsForTest(role.get()));
            try(var peer=owner.acquire("unaffected")) { assertFalse(peer.isClosed()); }
        } finally { owner.close(); }
        assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                ()->org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(container).exec());
    }

    @Test void failedWorkerCleanupCanRecoverWithoutTouchingItsPeer() throws Exception {
        var inject=new AtomicBoolean(true);
        try(var owner=PostgreSqlTestBranch.builder().resourceSuffixSupplier(()->"fault00004")
                .adminStatements((statement,sql)->{
                    if(sql.startsWith("DROP DATABASE IF EXISTS") && sql.contains("fault00004") && inject.getAndSet(false))
                        throw new SQLException("Injected cleanup transport failure","08006");
                    statement.execute(sql);
                }).start()) {
            owner.initializeBaseline("CREATE TABLE fault_record(id integer PRIMARY KEY)");
            var first=owner.acquire("first");var peer=owner.acquire("peer");
            try {
                assertThrows(PostgreSqlTestBranchException.class,first::close);
                assertTrue(owner.databaseExistsForTest(first.databaseName()));
                try(var connection=peer.dataSource().getConnection();var statement=connection.createStatement()) {
                    assertTrue(statement.execute("SELECT 1"));
                }
                first.close();assertFalse(owner.databaseExistsForTest(first.databaseName()));
                assertFalse(owner.roleExistsForTest(first.roleName()));
            } finally { first.close();peer.close(); }
        }
    }
}
