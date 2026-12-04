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
                if (!first.jdbcUrl().startsWith(base)) {
                    assertThrows(PostgreSqlTestBranchException.class, first::close);
                    assertThrows(PostgreSqlTestBranchException.class, peer::close);
                    assertThrows(PostgreSqlTestBranchException.class, owner::close);
                } else { first.close(); peer.close(); }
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
