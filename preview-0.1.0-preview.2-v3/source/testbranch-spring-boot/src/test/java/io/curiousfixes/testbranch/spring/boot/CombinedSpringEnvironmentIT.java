package io.curiousfixes.testbranch.spring.boot;

import org.junit.jupiter.api.*;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.*;
import org.springframework.kafka.core.*;
import org.springframework.test.annotation.DirtiesContext;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CombinedSpringEnvironmentIT {
    static final CountDownLatch READY = new CountDownLatch(2);
    static final Map<String, String> DATABASES = new ConcurrentHashMap<>(), SERVERS = new ConcurrentHashMap<>();
    static final Set<String> STOPPED = ConcurrentHashMap.newKeySet();
    @Test void parallelCachedSpringContextsUseJpaFlywayKafkaAndRedisAndStopBeforeInfrastructure() {
        var request = LauncherDiscoveryRequestBuilder.request().selectors(
                DiscoverySelectors.selectClass(One.class), DiscoverySelectors.selectClass(Two.class))
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
                .configurationParameter("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2").build();
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, listener);
        var failures = listener.getSummary().getFailures();
        failures.forEach(f -> f.getException().printStackTrace());
        assertEquals(4, listener.getSummary().getTestsSucceededCount(), failures.toString());
        assertEquals(0, failures.size());
        assertEquals(2, new HashSet<>(DATABASES.values()).size());
        assertEquals(1, new HashSet<>(SERVERS.values()).size());
        assertEquals(2, STOPPED.size(), "Application destruction must still have working infrastructure");
    }
    @SpringBootConfiguration @EnableAutoConfiguration @EnableKafka
    @EntityScan(basePackageClasses = MigrationRecord.class)
    @EnableJpaRepositories(basePackageClasses = MigrationRecordRepository.class)
    static class Application {
        @Bean Inbox inbox() { return new Inbox(); }
        @Bean(destroyMethod = "stop") Probe probe(JdbcTemplate jdbc,
                io.curiousfixes.testbranch.coordinator.EnvironmentSession session,
                org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners) { return new Probe(jdbc, session, listeners); }
    }
    static class Inbox {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        @KafkaListener(topics = "${testbranch.kafka.topics.orders}") void receive(String value) { messages.add(value); }
    }
    static class Probe {
        final JdbcTemplate jdbc;
        final io.curiousfixes.testbranch.coordinator.EnvironmentSession session;
        final org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners;
        Probe(JdbcTemplate jdbc, io.curiousfixes.testbranch.coordinator.EnvironmentSession session,
              org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners) { this.jdbc = jdbc; this.session = session; this.listeners = listeners; }
        public void stop() {
            String database = jdbc.queryForObject("SELECT current_database()", String.class);
            assertTrue(listeners.getListenerContainers().stream().noneMatch(org.springframework.kafka.listener.MessageListenerContainer::isRunning));
            var env = session.lease().environment();
            var redis = io.lettuce.core.RedisClient.create(io.lettuce.core.RedisURI.create(env.redisHost(), env.redisPort()));
            try (var connection = redis.connect()) { assertEquals("PONG", connection.sync().ping()); }
            finally { redis.shutdown(); }
            STOPPED.add(database);
        }
    }
    @SpringBootTest(classes = Application.class, properties = {
            "spring.flyway.baseline-on-migrate=true", "spring.flyway.baseline-version=0",
            "spring.liquibase.enabled=false", "spring.jpa.hibernate.ddl-auto=validate",
            "spring.kafka.consumer.auto-offset-reset=earliest", "spring.kafka.consumer.properties.isolation.level=read_committed",
            "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
            "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
            "spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
            "spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer" })
    @TestBranchSpringEnvironment(baselineScript = "/spring-baseline.sql", kafkaTopics = {"orders", "orders.retry", "orders.dlq"}, redis = true)
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    static abstract class Worker {
        @Autowired MigrationRecordRepository records;
        @Autowired JdbcTemplate jdbc;
        @Autowired StringRedisTemplate redis;
        @Autowired KafkaTemplate<String, String> kafka;
        @Autowired Inbox inbox;
        @Value("${testbranch.kafka.topics.orders}") String topic;
        @Value("${spring.datasource.url}") String url;
        @RepeatedTest(2) void databaseMessagingAndCachingRemainIsolated() throws Exception {
            String name = getClass().getSimpleName();
            READY.countDown(); assertTrue(READY.await(60, TimeUnit.SECONDS));
            String database = jdbc.queryForObject("SELECT current_database()", String.class);
            String previous = DATABASES.putIfAbsent(name, database);
            if (previous != null) assertEquals(previous, database, "Context cache changed database between test methods");
            SERVERS.put(name, url.substring(0, url.lastIndexOf('/')));
            records.saveAndFlush(new MigrationRecord(100L, name));
            assertEquals(name, records.findById(100L).orElseThrow().getValue());
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='1' AND success", Integer.class));
            redis.opsForValue().set("same-key", name);
            assertEquals(name, redis.opsForValue().get("same-key"));
            kafka.executeInTransaction(ops -> ops.send(topic, "same-key", name));
            assertEquals(name, inbox.messages.poll(30, TimeUnit.SECONDS));
        }
    }
    static class One extends Worker { }
    static class Two extends Worker { }
}
