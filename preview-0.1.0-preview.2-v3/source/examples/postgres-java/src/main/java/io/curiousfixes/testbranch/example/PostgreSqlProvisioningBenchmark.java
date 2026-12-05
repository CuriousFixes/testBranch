package io.curiousfixes.testbranch.example;

import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class PostgreSqlProvisioningBenchmark {
    private static final String BASELINE_SQL = """
            CREATE TABLE account (id integer PRIMARY KEY, value text NOT NULL);
            INSERT INTO account(id, value) VALUES (1, 'baseline');
            """;

    public static void main(String[] args) throws Exception {
        System.out.printf("hardware,os=%s,arch=%s,processors=%d,max_heap_mb=%d%n",
                System.getProperty("os.name"),
                System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / 1024 / 1024);
        System.out.println("scenario,workers,provision_ms,total_ms,cleanup_ms,max_heap_mb");

        for (int workers : List.of(1, 2, 4, 8)) {
            runSequentialClones(workers);
            runSeparateContainers(workers);
            runParallelClones(workers);
        }
    }

    private static void runSequentialClones(int workers) throws Exception {
        Instant started = Instant.now();
        Instant provisioned = started;
        Instant cleaned = started;
        try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .start()) {
            branch.initializeBaseline(BASELINE_SQL);
            provisioned = Instant.now();
            for (int index = 0; index < workers; index++) {
                try (PostgreSqlWorkerLease lease = branch.acquire("sequential-" + index)) {
                    lease.dataSource().getConnection().close();
                }
            }
            cleaned = Instant.now();
        }
        print("sequential-clones", workers, started, provisioned, cleaned);
    }

    private static void runSeparateContainers(int workers) throws Exception {
        List<PostgreSQLContainer<?>> containers = new ArrayList<>();
        Instant started = Instant.now();
        Instant provisioned = started;
        Instant cleaned = started;
        try {
            for (int index = 0; index < workers; index++) {
                PostgreSQLContainer<?> container = new PostgreSQLContainer<>("postgres:16-alpine");
                container.start();
                containers.add(container);
            }
            provisioned = Instant.now();
        } finally {
            for (PostgreSQLContainer<?> container : containers) {
                container.stop();
            }
            cleaned = Instant.now();
        }
        print("separate-containers", workers, started, provisioned, cleaned);
    }

    private static void runParallelClones(int workers) throws Exception {
        Instant started = Instant.now();
        Instant provisioned = started;
        Instant cleaned = started;
        try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .start()) {
            branch.initializeBaseline(BASELINE_SQL);
            ExecutorService provisioner = Executors.newFixedThreadPool(workers);
            try {
                List<Future<PostgreSqlWorkerLease>> futures = new ArrayList<>();
                for (int index = 0; index < workers; index++) {
                    int workerIndex = index;
                    futures.add(provisioner.submit(() -> branch.acquire("parallel-" + workerIndex)));
                }
                List<PostgreSqlWorkerLease> leases = new ArrayList<>();
                for (Future<PostgreSqlWorkerLease> future : futures) {
                    leases.add(future.get());
                }
                provisioned = Instant.now();

                ExecutorService cleaner = Executors.newFixedThreadPool(workers);
                try {
                    List<Future<?>> cleanups = new ArrayList<>();
                    for (PostgreSqlWorkerLease lease : leases) {
                        cleanups.add(cleaner.submit(lease::close));
                    }
                    for (Future<?> cleanup : cleanups) {
                        cleanup.get();
                    }
                } finally {
                    cleaner.shutdownNow();
                }
            } finally {
                provisioner.shutdownNow();
            }
            cleaned = Instant.now();
        }
        print("parallel-clones", workers, started, provisioned, cleaned);
    }

    private static void print(String scenario, int workers, Instant started,
                              Instant provisioned, Instant cleaned) {
        long provisionMs = Duration.between(started, provisioned).toMillis();
        long totalMs = Duration.between(started, cleaned).toMillis();
        long cleanupMs = Duration.between(provisioned, cleaned).toMillis();
        long heapMb = Runtime.getRuntime().maxMemory() / 1024 / 1024;
        System.out.printf("%s,%d,%d,%d,%d,%d%n",
                scenario, workers, provisionMs, totalMs, cleanupMs, heapMb);
    }

    private PostgreSqlProvisioningBenchmark() {
    }
}
