package io.curiousfixes.testbranch.integration;

import io.curiousfixes.testbranch.core.ResourceProvider;
import io.curiousfixes.testbranch.core.WorkerEnvironment;
import io.curiousfixes.testbranch.kafka.KafkaTestBranch;
import io.curiousfixes.testbranch.kafka.KafkaWorkerLease;
import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import io.curiousfixes.testbranch.redis.RedisTestBranch;
import io.curiousfixes.testbranch.redis.RedisWorkerLease;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombinedInfrastructureIT {
    private static final String BASELINE_SQL = """
            CREATE TABLE combined_record (
                id integer PRIMARY KEY,
                value text NOT NULL
            );
            INSERT INTO combined_record(id, value) VALUES (1, 'baseline');
            """;

    @Test
    void acquiresAndCompensatesPostgresKafkaAndRedis() throws Exception {
        PostgreSqlTestBranch postgres = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .start();
        KafkaTestBranch kafka = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start();
        RedisTestBranch redis = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start();

        try {
            postgres.initializeBaseline(BASELINE_SQL);

            try (WorkerEnvironment environment = WorkerEnvironment.acquire(List.of(
                    (ResourceProvider) () -> postgres.acquire("combined-postgres"),
                    (ResourceProvider) () -> kafka.acquire("combined-kafka", "combined.events"),
                    (ResourceProvider) () -> redis.acquire("combined-redis")))) {

                PostgreSqlWorkerLease pg = environment.lease(0);
                KafkaWorkerLease kafkaLease = environment.lease(1);
                RedisWorkerLease redisLease = environment.lease(2);

                try (Connection connection = pg.dataSource().getConnection();
                     Statement statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE combined_record SET value = 'combined' WHERE id = 1");
                    assertTrue(connection.isValid(2));
                }

                redisLease.connection().sync().set("combined-key", "redis-value");
                assertEquals("redis-value", redisLease.connection().sync().get("combined-key"));

                Properties properties = new Properties();
                properties.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaLease.bootstrapServers());
                try (Admin admin = Admin.create(properties)) {
                    assertTrue(admin.describeTopics(List.of(kafkaLease.physicalTopic("combined.events")))
                            .allTopicNames().get(10, java.util.concurrent.TimeUnit.SECONDS)
                            .containsKey(kafkaLease.physicalTopic("combined.events")));
                }
            }
        } finally {
            try {
                redis.close();
            } finally {
                try {
                    kafka.close();
                } finally {
                    postgres.close();
                }
            }
        }
    }
}
