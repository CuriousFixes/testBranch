package io.curiousfixes.testbranch.junit5;

import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgreSqlExtensionIT {
    private static final CountDownLatch READY = new CountDownLatch(2);
    private static final ConcurrentHashMap<String, String> DATABASES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> SERVERS = new ConcurrentHashMap<>();

    @Test
    void parallelJUnitClassesReceiveIndependentDatabasesOnOneServer() {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(
                        DiscoverySelectors.selectClass(WorkerOne.class),
                        DiscoverySelectors.selectClass(WorkerTwo.class))
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
                .configurationParameter("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2")
                .build();
        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, listener);

        var summary = listener.getSummary();
        StringWriter report = new StringWriter();
        summary.printTo(new PrintWriter(report));
        assertEquals(2, summary.getTestsFoundCount(), report.toString());
        assertEquals(2, summary.getTestsSucceededCount(), report.toString());
        assertEquals(0, summary.getTotalFailureCount(), report.toString());

        assertNotEquals(DATABASES.get("one"), DATABASES.get("two"));
        assertEquals(SERVERS.get("one"), SERVERS.get("two"));
    }

    private static void rendezvous() throws InterruptedException {
        READY.countDown();
        if (!READY.await(20, TimeUnit.SECONDS)) {
            throw new AssertionError("Both isolated test classes did not reach the concurrency barrier.");
        }
    }

    private static String serverAddress(String jdbcUrl) {
        return jdbcUrl.substring(0, jdbcUrl.lastIndexOf('/') + 1);
    }

    @TestBranchPostgreSql(baselineScript = "/testbranch-baseline.sql")
    static class WorkerOne {
        @Test
        void commitsSamePrimaryKeyIndependently(PostgreSqlWorkerLease lease) throws Exception {
            rendezvous();
            commitAndVerify(lease, "one");
            DATABASES.put("one", lease.databaseName());
            SERVERS.put("one", serverAddress(lease.jdbcUrl()));
        }
    }

    @TestBranchPostgreSql(baselineScript = "/testbranch-baseline.sql")
    static class WorkerTwo {
        @Test
        void commitsSamePrimaryKeyIndependently(DataSource dataSource) throws Exception {
            rendezvous();
            commitAndVerify(dataSource, "two");
            try (Connection connection = dataSource.getConnection()) {
                DATABASES.put("two", connection.getCatalog());
                SERVERS.put("two", serverAddress(connection.getMetaData().getURL()));
            }
        }
    }

    private static void commitAndVerify(PostgreSqlWorkerLease lease, String value) throws Exception {
        commitAndVerify(lease.dataSource(), value);
    }

    private static void commitAndVerify(DataSource dataSource, String value) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO isolated_record(id, value) VALUES (7, '" + value + "')");
            }
            connection.commit();
            try (Statement statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT value FROM isolated_record WHERE id = 7")) {
                assertTrue(result.next());
                assertEquals(value, result.getString(1));
            }
        }
    }
}
