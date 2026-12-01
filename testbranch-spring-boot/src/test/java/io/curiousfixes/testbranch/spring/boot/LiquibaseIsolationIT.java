package io.curiousfixes.testbranch.spring.boot;

import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class LiquibaseIsolationIT {
    private static final CountDownLatch READY = new CountDownLatch(2);
    private static final ConcurrentHashMap<String, String> DATABASES = new ConcurrentHashMap<>();

    @Test
    void liquibaseKeepsWorkerChangelogsAndValuesIndependent() {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(
                        DiscoverySelectors.selectClass(LiquibaseWorkerOne.class),
                        DiscoverySelectors.selectClass(LiquibaseWorkerTwo.class))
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
        assertNotEquals(DATABASES.get("liquibase-one"), DATABASES.get("liquibase-two"));
    }

    private static void rendezvous() throws InterruptedException {
        READY.countDown();
        if (!READY.await(30, TimeUnit.SECONDS)) {
            throw new AssertionError("Both Liquibase contexts did not reach the concurrency barrier.");
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class LiquibaseApplication {
    }

    @SpringBootTest(classes = LiquibaseApplication.class, properties = {
            "spring.flyway.enabled=false",
            "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml"
    })
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class LiquibaseWorkerOne {
        @Autowired JdbcTemplate jdbcTemplate;
        @Autowired DataSource dataSource;

        @Test
        void migratesAndCommitsIndependentValue() throws Exception {
            rendezvous();
            verifyLiquibaseAndCommit(jdbcTemplate, dataSource, "liquibase-one");
        }
    }

    @SpringBootTest(classes = LiquibaseApplication.class, properties = {
            "spring.flyway.enabled=false",
            "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml"
    })
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class LiquibaseWorkerTwo {
        @Autowired JdbcTemplate jdbcTemplate;
        @Autowired DataSource dataSource;

        @Test
        void migratesAndCommitsIndependentValue() throws Exception {
            rendezvous();
            verifyLiquibaseAndCommit(jdbcTemplate, dataSource, "liquibase-two");
        }
    }

    private static void verifyLiquibaseAndCommit(JdbcTemplate jdbcTemplate,
                                                 DataSource dataSource,
                                                 String key) throws Exception {
        Integer changelogCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM databasechangelog WHERE id = '001-create-liquibase-record'",
                Integer.class);
        assertEquals(1, changelogCount);

        jdbcTemplate.update("INSERT INTO liquibase_record(id, value) VALUES (?, ?)", 200L, key);
        assertEquals(key, jdbcTemplate.queryForObject(
                "SELECT value FROM liquibase_record WHERE id = ?", String.class, 200L));

        try (Connection connection = dataSource.getConnection()) {
            DATABASES.put(key, connection.getCatalog());
        }
    }
}
