package io.curiousfixes.testbranch.spring.boot;

import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class JpaFlywayIsolationIT {
    private static final CountDownLatch READY = new CountDownLatch(2);
    private static final ConcurrentHashMap<String, String> DATABASES = new ConcurrentHashMap<>();

    @Test
    void jpaAndFlywayStayOnIndependentWorkerDatabases() {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(
                        DiscoverySelectors.selectClass(FlywayWorkerOne.class),
                        DiscoverySelectors.selectClass(FlywayWorkerTwo.class))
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
        assertNotEquals(DATABASES.get("flyway-one"), DATABASES.get("flyway-two"));
    }

    private static void rendezvous() throws InterruptedException {
        READY.countDown();
        if (!READY.await(30, TimeUnit.SECONDS)) {
            throw new AssertionError("Both JPA/Flyway contexts did not reach the concurrency barrier.");
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = MigrationRecord.class)
    @EnableJpaRepositories(basePackageClasses = MigrationRecordRepository.class)
    @ComponentScan(basePackageClasses = MigrationRecord.class)
    static class JpaApplication {
    }

    @SpringBootTest(classes = JpaApplication.class, properties = {
            "spring.flyway.baseline-on-migrate=true",
            "spring.flyway.baseline-version=0",
            "spring.jpa.hibernate.ddl-auto=validate"
    })
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class FlywayWorkerOne {
        @Autowired MigrationRecordRepository repository;
        @Autowired JdbcTemplate jdbcTemplate;
        @Autowired DataSource dataSource;

        @Test
        void migratesAndCommitsIndependentRecord() throws Exception {
            rendezvous();
            verifyMigrationAndCommit(repository, jdbcTemplate, dataSource, "flyway-one");
        }
    }

    @SpringBootTest(classes = JpaApplication.class, properties = {
            "spring.flyway.baseline-on-migrate=true",
            "spring.flyway.baseline-version=0",
            "spring.jpa.hibernate.ddl-auto=validate"
    })
    @TestBranchSpringPostgreSql(baselineScript = "/spring-baseline.sql")
    static class FlywayWorkerTwo {
        @Autowired MigrationRecordRepository repository;
        @Autowired JdbcTemplate jdbcTemplate;
        @Autowired DataSource dataSource;

        @Test
        void migratesAndCommitsIndependentRecord() throws Exception {
            rendezvous();
            verifyMigrationAndCommit(repository, jdbcTemplate, dataSource, "flyway-two");
        }
    }

    private static void verifyMigrationAndCommit(MigrationRecordRepository repository,
                                                 JdbcTemplate jdbcTemplate,
                                                 DataSource dataSource,
                                                 String key) throws Exception {
        Integer migrationCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true",
                Integer.class);
        assertEquals(2, migrationCount);

        Integer migrationV1Count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success = true",
                Integer.class);
        assertEquals(1, migrationV1Count);

        repository.saveAndFlush(new MigrationRecord(100L, key));
        assertEquals(key, repository.findById(100L).orElseThrow().getValue());

        try (Connection connection = dataSource.getConnection()) {
            DATABASES.put(key, connection.getCatalog());
        }
    }
}
