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
