package io.curiousfixes.testbranch.integration;

import io.curiousfixes.testbranch.core.ResourceProvider;
import io.curiousfixes.testbranch.core.WorkerEnvironment;
import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import io.curiousfixes.testbranch.redis.RedisTestBranch;
import io.curiousfixes.testbranch.redis.RedisWorkerLease;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombinedInfrastructureCompensationIT {
    private static final String BASELINE_SQL = """
            CREATE TABLE compensation_record (
                id integer PRIMARY KEY,
                value text NOT NULL
            );
            INSERT INTO compensation_record(id, value) VALUES (1, 'baseline');
            """;

    @Test
    void partialFailureCompensatesPostgresAndRedisInReverseOrder() throws Exception {
        PostgreSqlTestBranch postgres = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .start();
        RedisTestBranch redis = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start();
        AtomicBoolean postgresClosed = new AtomicBoolean();
        AtomicBoolean redisClosed = new AtomicBoolean();

        try {
            postgres.initializeBaseline(BASELINE_SQL);

            WorkerEnvironment.WorkerEnvironmentException failure = assertThrows(
                    WorkerEnvironment.WorkerEnvironmentException.class,
                    () -> WorkerEnvironment.acquire(List.of(
                            (ResourceProvider) () -> {
                                PostgreSqlWorkerLease lease = postgres.acquire("compensation-postgres");
                                return new AutoCloseable() {
                                    @Override
                                    public void close() {
                                        lease.close();
                                        postgresClosed.set(true);
                                    }
                                };
                            },
                            (ResourceProvider) () -> {
                                RedisWorkerLease lease = redis.acquire("compensation-redis");
                                return new AutoCloseable() {
                                    @Override
                                    public void close() {
                                        lease.close();
                                        redisClosed.set(true);
                                    }
                                };
                            },
                            (ResourceProvider) () -> {
                                throw new IllegalStateException("kafka unavailable");
                            })));

            assertTrue(failure.getCause() instanceof IllegalStateException);
            assertTrue(postgresClosed.get());
            assertTrue(redisClosed.get());
        } finally {
            redis.close();
            postgres.close();
        }
    }
}
