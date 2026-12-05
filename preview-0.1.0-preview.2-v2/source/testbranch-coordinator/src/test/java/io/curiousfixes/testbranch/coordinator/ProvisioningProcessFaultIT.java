package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.DockerClientFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class ProvisioningProcessFaultIT {
    @Test void killedWorkerDuringCreateCanBeRecoveredByExactIdWithoutAnotherAllocation() throws Exception {
        Path base = PrivateFiles.runDirectory(Path.of("target/fault-evidence/worker"));
        Process worker = null; OwnedExec blocker = null;
        try (var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id integer PRIMARY KEY)").start();
             var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            String container = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(owner.manifestDirectory().resolve("owner.json")))
                    .get("postgresContainerId").asText();
            Path discovery = owner.writeDiscoveryFile();
            writeReady(base, discovery);
            var process = ProcessHandle.current();
            var peer = client.acquire("surviving-peer", "peer", process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
            String marker = "tb-fault-" + UUID.randomUUID();
            blocker = block(container, marker, base);
            long backend = awaitBackend(container, marker);
            worker = child("worker", base);
            Properties identity = awaitProperties(base.resolve("worker.properties"));
            awaitCreate(container);
            assertFalse(Files.exists(base.resolve("returned.properties")), "Worker must still be acquiring");
            worker.destroyForcibly(); assertTrue(worker.waitFor(10, TimeUnit.SECONDS));
            assertFalse(ProcessHandle.of(Long.parseLong(identity.getProperty("pid"))).map(ProcessHandle::isAlive).orElse(false));
            assertEquals("t", sql(container, "SELECT pg_terminate_backend(" + backend + ")").trim());
            assertTrue(blocker.await(10));
            var entries = new com.fasterxml.jackson.databind.ObjectMapper().readTree(client.inspect()).get("leases");
            assertEquals(2, entries.size(), "Dead worker acquisition must remain inspectable alongside its live peer");
            var recovered = client.acquire("provisioning-victim", "fault-worker", Long.parseLong(identity.getProperty("pid")),
                    Long.parseLong(identity.getProperty("start")));
            assertNotEquals(peer.databaseName(), recovered.databaseName());
            query(peer); query(recovered);
            client.release(recovered); client.release(peer);
            assertTrue(new com.fasterxml.jackson.databind.ObjectMapper().readTree(client.inspect()).get("leases").isEmpty());
            assertThrows(CoordinatorException.class, () -> client.acquire("provisioning-victim", "fault-worker",
                    Long.parseLong(identity.getProperty("pid")), Long.parseLong(identity.getProperty("start"))));
            PrivateFiles.writeAtomic(base.resolve("result.properties"), "workerKilledDuringCreate=true\nrecoveredExactRequest=true\npeerUsable=true\nautomaticWorkerDeathRelease=false\n");
        } finally { stop(worker); if (blocker != null) blocker.close(); }
    }

    @Test void killedOwnerDuringCreateRequiresExplicitGuardianForRecordedContainer() throws Exception {
        Path base = PrivateFiles.runDirectory(Path.of("target/fault-evidence/owner"));
        Process owner = null, worker = null; OwnedExec blocker = null;
        String owned = null, image = null; Path discovery = null;
        try {
            owner = child("owner", base);
            Properties ready = awaitProperties(base.resolve("ready.properties"));
            owned = ready.getProperty("containerId"); image = ready.getProperty("imageId");
            discovery = Path.of(ready.getProperty("discovery"));
            var ownership = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(discovery.getParent().resolve("owner.json")));
            assertEquals(owned, ownership.get("postgresContainerId").asText());
            String marker = "tb-fault-" + UUID.randomUUID();
            blocker = block(owned, marker, base); awaitBackend(owned, marker);
            worker = child("worker", base); awaitProperties(base.resolve("worker.properties"));
            awaitCreate(owned);
            assertFalse(Files.exists(base.resolve("returned.properties")));
            owner.destroyForcibly(); assertTrue(owner.waitFor(10, TimeUnit.SECONDS));
            var state = DockerClientFactory.instance().client().inspectContainerCmd(owned).exec();
            assertTrue(state.getState().getRunning(), "With child Ryuk explicitly disabled, abrupt owner death does not destroy infrastructure");
            assertEquals(image, state.getImageId());
            assertTrue(Files.exists(discovery), "Abrupt death must leave recovery evidence");
            PrivateFiles.writeAtomic(base.resolve("result.properties"), "ownerKilledDuringCreate=true\nautomaticCleanup=false\ncontainerId="
                    + owned + "\nguardian=explicit-parent-test\n");
        } finally {
            stop(worker); stop(owner);
            if (owned != null) {
                var docker = DockerClientFactory.instance().client();
                try {
                    var state = docker.inspectContainerCmd(owned).exec();
                    assertEquals(image, state.getImageId(), "Guardian refuses changed recorded image identity");
                    docker.removeContainerCmd(owned).withForce(true).withRemoveVolumes(true).exec();
                } catch (com.github.dockerjava.api.exception.NotFoundException absent) { }
                String removed = owned;
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(removed).exec());
                if (discovery != null) Files.deleteIfExists(discovery); // Exact recorded descriptor; infrastructure absence established.
            }
            if (blocker != null) blocker.close();
        }
    }

    private static void query(RemoteWorkerLease lease) throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(lease.jdbcUrl(), lease.username(), lease.password());
             var statement = connection.createStatement(); var result = statement.executeQuery("SELECT count(*) FROM sample")) {
            assertTrue(result.next()); assertEquals(0, result.getInt(1));
        }
    }
    private static Process child(String mode, Path base) throws Exception {
        String java = ProcessHandle.current().info().command().orElseThrow();
        var builder = new ProcessBuilder(java, "-Xmx256m", "-XX:ActiveProcessorCount=2", "-Dapi.version=1.44", "-cp",
                System.getProperty("java.class.path"), ProvisioningFaultProcess.class.getName(), mode, base.toString())
                .redirectErrorStream(true).redirectOutput(base.resolve(mode + ".log").toFile());
        builder.environment().put("TESTCONTAINERS_RYUK_DISABLED", "true");
        return builder.start();
    }
    private static void writeReady(Path base, Path discovery) throws Exception {
        PrivateFiles.writeAtomic(base.resolve("ready.properties"), "discovery="
                + discovery.toString().replace("\\", "\\\\").replace(":", "\\:") + "\n");
    }
    private static Properties awaitProperties(Path path) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35);
        while (!Files.exists(path) && System.nanoTime() < deadline) TimeUnit.MILLISECONDS.sleep(25);
        assertTrue(Files.exists(path), "Child did not publish " + path.getFileName());
        Properties result = new Properties(); try (var input = Files.newInputStream(path)) { result.load(input); } return result;
    }
    private static OwnedExec block(String id, String marker, Path base) {
        return new OwnedExec(id, "testbranch_baseline", "/*" + marker + "*/ SELECT pg_sleep(60)", base.resolve("blocker.log"));
    }
    private static long awaitBackend(String id, String marker) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            String result = sql(id, "SELECT pid FROM pg_stat_activity WHERE datname='testbranch_baseline' AND state='active' AND query LIKE '/*"
                    + marker + "*/%'").trim();
            if (!result.isEmpty()) return Long.parseLong(result);
            TimeUnit.MILLISECONDS.sleep(25);
        }
        throw new AssertionError("Owned template blocker was not observed");
    }
    private static void awaitCreate(String id) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (sql(id, "SELECT count(*) FROM pg_stat_activity WHERE datname='postgres' AND state='active' AND lower(query) LIKE 'create database %'").trim().equals("1")) return;
            TimeUnit.MILLISECONDS.sleep(25);
        }
        throw new AssertionError("Worker CREATE DATABASE was not observed while its template was blocked");
    }
    private static String sql(String id, String query) throws Exception {
        try (var execution = new OwnedExec(id, "postgres", query, null)) {
            assertTrue(execution.await(5), "Owned diagnostic query timed out");
            String result = execution.text();
            assertEquals(0L, execution.exitCode(), result); return result;
        }
    }
    /** Docker API execution avoids host PATH lookup and a Docker CLI prerequisite. */
    private static final class OwnedExec implements AutoCloseable {
        private final java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        private final com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame> callback =
                new com.github.dockerjava.api.async.ResultCallback.Adapter<>() {
                    @Override public void onNext(com.github.dockerjava.api.model.Frame frame) { output.writeBytes(frame.getPayload()); }
                };
        private final String executionId;
        private final Path log;
        OwnedExec(String container, String database, String query, Path log) {
            this.log = log;
            var docker = DockerClientFactory.instance().client();
            executionId = docker.execCreateCmd(container).withAttachStdout(true).withAttachStderr(true).withUser("postgres")
                    .withCmd("psql", "-U", "postgres", "-d", database, "-Atc", query).exec().getId();
            docker.execStartCmd(executionId).exec(callback);
        }
        boolean await(long seconds) throws InterruptedException { return callback.awaitCompletion(seconds, TimeUnit.SECONDS); }
        String text() { return output.toString(java.nio.charset.StandardCharsets.UTF_8); }
        long exitCode() {
            Long code = DockerClientFactory.instance().client().inspectExecCmd(executionId).exec().getExitCodeLong();
            assertNotNull(code, "Owned diagnostic execution has no exit status"); return code;
        }
        @Override public void close() throws java.io.IOException {
            callback.close();
            if (log != null) Files.write(log, output.toByteArray());
        }
    }
    private static void stop(Process process) throws Exception {
        if (process != null && process.isAlive()) { process.destroyForcibly(); assertTrue(process.waitFor(10, TimeUnit.SECONDS)); }
    }
}
