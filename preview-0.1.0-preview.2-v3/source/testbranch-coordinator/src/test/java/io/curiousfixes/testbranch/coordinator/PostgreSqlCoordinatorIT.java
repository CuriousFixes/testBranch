package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgreSqlCoordinatorIT {
    private static final String BASELINE_SQL = """
            CREATE TABLE account (
                id integer PRIMARY KEY,
                value text NOT NULL
            );
            INSERT INTO account(id, value) VALUES (1, 'baseline');
            """;

    @Test
    void independentJvmProcessesShareOneCoordinatorAndCommitIndependently() throws Exception {
        Path manifestDirectory = Files.createTempDirectory("testbranch-coordinator-it-");
        try (PostgreSqlCoordinator coordinator = PostgreSqlCoordinator.builder()
                .baselineSql(BASELINE_SQL)
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .manifestDirectory(manifestDirectory)
                .requestThreads(4)
                .start()) {
            coordinator.writeDiscoveryFile();

            Process first = startWorker(coordinator, "first-request", "worker-a", "value-'a", false);
            Process second = startWorker(coordinator, "second-request", "worker-b", "value-b", false);

            boolean firstFinished = first.waitFor(30, TimeUnit.SECONDS);
            boolean secondFinished = second.waitFor(30, TimeUnit.SECONDS);
            String firstOutput = firstFinished
                    ? new String(first.getInputStream().readAllBytes(), StandardCharsets.UTF_8) : "TIMEOUT";
            String secondOutput = secondFinished
                    ? new String(second.getInputStream().readAllBytes(), StandardCharsets.UTF_8) : "TIMEOUT";
            assertEquals(0, firstFinished ? first.exitValue() : -1,
                    "First worker process failed: " + firstOutput);
            assertEquals(0, secondFinished ? second.exitValue() : -1,
                    "Second worker process failed: " + secondOutput);

            String inspect = new CoordinatorClient(coordinator.coordinatorUrl(), coordinator.testOnlyToken()).inspect();
            assertEquals("{\"leases\":[],\"closed\":false}", inspect);

            Path manifest = coordinator.manifestDirectory().resolve("coordinator.json");
            assertTrue(Files.exists(manifest));
        }
    }

    @Test
    void forceKilledWorkerLeaseRemainsVisibleUntilExplicitRecovery() throws Exception {
        Path manifestDirectory = Files.createTempDirectory("testbranch-coordinator-hold-");
        try (PostgreSqlCoordinator coordinator = PostgreSqlCoordinator.builder()
                .baselineSql(BASELINE_SQL)
                .operationTimeout(Duration.ofSeconds(30))
                .shutdownTimeout(Duration.ofSeconds(30))
                .manifestDirectory(manifestDirectory)
                .requestThreads(4)
                .start()) {
            coordinator.writeDiscoveryFile();

            Process held = startWorker(coordinator, "held-request", "held-worker", "held-value", true);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            String output = "";
            java.util.concurrent.CountDownLatch holdLatch = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<String> holdOutput =
                    new java.util.concurrent.atomic.AtomicReference<>("");
            Thread outputReader = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(held.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder captured = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        captured.append(line).append('\n');
                        if (line.startsWith("HOLD:")) {
                            holdOutput.set(captured.toString());
                            holdLatch.countDown();
                        }
                    }
                    if (captured.length() > 0 && holdOutput.get().isEmpty()) {
                        holdOutput.set(captured.toString());
                    }
                    holdLatch.countDown();
                } catch (Exception ignored) {
                    holdLatch.countDown();
                }
            }, "coordinator-held-worker-output");
            outputReader.setDaemon(true);
            outputReader.start();
            assertTrue(holdLatch.await(20, TimeUnit.SECONDS));
            output = holdOutput.get();
            assertTrue(output.contains("HOLD:"), "Held worker never reached HOLD:\n" + output);

            String inspect = new CoordinatorClient(coordinator.coordinatorUrl(), coordinator.testOnlyToken()).inspect();
            assertTrue(inspect.contains("held-worker"), "Unexpected inspect state: " + inspect);

            held.destroyForcibly();
            assertTrue(held.waitFor(10, TimeUnit.SECONDS));

            String stillVisible = new CoordinatorClient(coordinator.coordinatorUrl(), coordinator.testOnlyToken()).inspect();
            assertTrue(stillVisible.contains("held-worker"), "Unexpected post-kill inspect state: " + stillVisible);
            try (var files = Files.list(coordinator.manifestDirectory())) {
                assertTrue(files.anyMatch(path -> path.getFileName().toString().startsWith("lease-held-request")));
            }
        }
    }

    private Process startWorker(PostgreSqlCoordinator coordinator,
                                String requestId, String workerName,
                                String value, boolean hold) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(ProcessHandle.current().info().command()
                .orElseThrow(() -> new IllegalStateException("Java executable unavailable.")));
        command.add("-cp");
        command.add(System.getProperty("java.class.path")
                + java.io.File.pathSeparator
                + "testbranch-postgres/target/classes"
                + java.io.File.pathSeparator
                + "testbranch-coordinator/target/classes"
                + java.io.File.pathSeparator
                + "testbranch-postgres/target/test-classes");
        command.add(CoordinatorWorkerMain.class.getName());
        command.add(coordinator.coordinatorUrl());
        command.add(coordinator.testOnlyToken());
        command.add(requestId);
        command.add(workerName);
        command.add(value);
        if (hold) {
            command.add("hold");
        } else {
            command.add("release");
        }
        return new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();
    }
}
