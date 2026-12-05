package io.curiousfixes.testbranch.spring.boot;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringBootIsolationIT {
    private static final CountDownLatch READY = new CountDownLatch(2);
    private static final ConcurrentHashMap<String, String> DATABASES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> SERVERS = new ConcurrentHashMap<>();

    @Test
    void springBootGetsIsolatedPropertiesBeforeDataSourceAndJpaLifecycle() {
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
        if (!READY.await(30, TimeUnit.SECONDS)) {
            throw new AssertionError("Both Spring contexts did not reach the concurrent test barrier.");
        }
    }

    private static String serverAddress(String jdbcUrl) {
        return jdbcUrl.substring(0, jdbcUrl.lastIndexOf('/') + 1);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
    }

    @SpringBootTest(classes = TestApplication.class, properties = "spring.flyway.enabled=false")
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class WorkerOne {
        @Autowired
        JdbcTemplate jdbcTemplate;

        @Autowired
        DataSource dataSource;

        @Test
        void commitsIndependentRecord() throws Exception {
            rendezvous();
            commitAndVerify(jdbcTemplate, "one");
            try (Connection connection = dataSource.getConnection()) {
                DATABASES.put("one", connection.getCatalog());
                SERVERS.put("one", serverAddress(connection.getMetaData().getURL()));
            }
        }
    }

    @SpringBootTest(classes = TestApplication.class, properties = "spring.flyway.enabled=false")
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class WorkerTwo {
        @Autowired
        JdbcTemplate jdbcTemplate;

        @Autowired
        DataSource dataSource;

        @Test
        void commitsIndependentRecord() throws Exception {
            rendezvous();
            commitAndVerify(jdbcTemplate, "two");
            try (Connection connection = dataSource.getConnection()) {
                DATABASES.put("two", connection.getCatalog());
                SERVERS.put("two", serverAddress(connection.getMetaData().getURL()));
            }
        }
    }

    private static void commitAndVerify(JdbcTemplate jdbcTemplate, String value) {
        jdbcTemplate.update("INSERT INTO spring_record(id, value) VALUES (?, ?)", 7, value);
        assertEquals(value, jdbcTemplate.queryForObject(
                "SELECT value FROM spring_record WHERE id = ?", String.class, 7));
        assertEquals("baseline", jdbcTemplate.queryForObject(
                "SELECT value FROM spring_record WHERE id = ?", String.class, 1));
    }
}
