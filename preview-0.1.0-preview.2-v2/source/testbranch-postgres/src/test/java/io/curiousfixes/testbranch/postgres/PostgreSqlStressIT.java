package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgreSqlStressIT {
    private static final String BASELINE_SQL = """
            CREATE TABLE stress_order (
                id integer PRIMARY KEY,
                value text NOT NULL
            );
            INSERT INTO stress_order(id, value) VALUES (1, 'baseline');
            """;

    @Test
    void repeatedConcurrentProvisioningAndCleanupAtSupportedWorkerCounts() throws Exception {
        try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(30))
                .maximumPoolSize(4)
                .start()) {
            branch.initializeBaseline(BASELINE_SQL);

            for (int cycle = 1; cycle <= 3; cycle++) {
                final int cycleIndex = cycle;
                for (int workers : List.of(2, 4, 8, 16)) {
                    ExecutorService executor = Executors.newFixedThreadPool(workers);
                    CountDownLatch ready = new CountDownLatch(workers);
                    CountDownLatch start = new CountDownLatch(1);
                    List<Future<PostgreSqlWorkerLease>> acquisitions = new ArrayList<>();
                    List<PostgreSqlWorkerLease> leases = new ArrayList<>();
                    try {
                        for (int worker = 0; worker < workers; worker++) {
                            int workerIndex = worker;
                            acquisitions.add(executor.submit(() -> {
                                ready.countDown();
                                start.await(5, TimeUnit.SECONDS);
                                return branch.acquire("stress-c" + cycleIndex + "-w" + workers + "-" + workerIndex);
                            }));
                        }
                        assertTrue(ready.await(5, TimeUnit.SECONDS));
                        start.countDown();

                        for (Future<PostgreSqlWorkerLease> acquisition : acquisitions) {
                            leases.add(acquisition.get(30, TimeUnit.SECONDS));
                        }
                        assertEquals(workers, leases.stream().map(PostgreSqlWorkerLease::databaseName).distinct().count());
                        for (PostgreSqlWorkerLease lease : leases) {
                            try (Connection connection = lease.dataSource().getConnection()) {
                                try (var statement = connection.createStatement();
                                     var result = statement.executeQuery("SELECT value FROM stress_order WHERE id = 1")) {
                                    assertTrue(result.next());
                                    assertEquals("baseline", result.getString(1));
                                }
                            }
                        }

                        CountDownLatch cleanupReady = new CountDownLatch(workers);
                        CountDownLatch cleanupStart = new CountDownLatch(1);
                        List<Future<?>> cleanups = new ArrayList<>();
                        for (PostgreSqlWorkerLease lease : leases) {
                            cleanups.add(executor.submit(() -> {
                                cleanupReady.countDown();
                                cleanupStart.await(5, TimeUnit.SECONDS);
                                lease.close();
                                return null;
                            }));
                        }
                        assertTrue(cleanupReady.await(5, TimeUnit.SECONDS));
                        cleanupStart.countDown();
                        for (Future<?> cleanup : cleanups) {
                            cleanup.get(30, TimeUnit.SECONDS);
                        }
                        for (PostgreSqlWorkerLease lease : leases) {
                            assertFalse(branch.databaseExistsForTest(lease.databaseName()));
                        }
                    } finally {
                        leases.forEach(PostgreSqlWorkerLease::close);
                        executor.shutdownNow();
                        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
                    }
                }
            }
        }
    }

    @Test
    void acquisitionShutdownRaceHasNoUnexpectedSuccessAfterClosing() throws Exception {
        PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(30))
                .maximumPoolSize(4)
                .start();
        branch.initializeBaseline(BASELINE_SQL);

        ExecutorService executor = Executors.newFixedThreadPool(9);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PostgreSqlWorkerLease>> acquisitions = new ArrayList<>();
        try {
            for (int index = 0; index < 8; index++) {
                int workerIndex = index;
                acquisitions.add(executor.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return branch.acquire("race-" + workerIndex);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Future<?> shutdown = executor.submit(branch::close);
            shutdown.get(40, TimeUnit.SECONDS);

            for (Future<PostgreSqlWorkerLease> acquisition : acquisitions) {
                try {
                    PostgreSqlWorkerLease lease = acquisition.get(30, TimeUnit.SECONDS);
                    lease.close();
                } catch (ExecutionException exception) {
                    assertTrue(exception.getCause() instanceof PostgreSqlTestBranchException);
                }
            }
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> branch.acquire("after-race-shutdown"));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void connectionPoolExhaustionFailsClearlyAtConfiguredTimeout() throws Exception {
        try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(2))
                .shutdownTimeout(Duration.ofSeconds(10))
                .maximumPoolSize(2)
                .start()) {
            branch.initializeBaseline(BASELINE_SQL);
            try (PostgreSqlWorkerLease lease = branch.acquire("pool-exhaustion")) {
                Connection first = lease.dataSource().getConnection();
                Connection second = lease.dataSource().getConnection();
                try {
                    assertThrows(java.sql.SQLException.class,
                            () -> lease.dataSource().getConnection());
                } finally {
                    first.close();
                    second.close();
                }
            }
        }
    }
}
