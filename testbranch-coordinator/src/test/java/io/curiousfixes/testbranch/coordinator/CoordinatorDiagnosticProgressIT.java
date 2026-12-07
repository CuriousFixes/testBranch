package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CoordinatorDiagnosticProgressIT {
    @Test void blockedDiagnosticSinkDoesNotHoldLifecycleOrLoseCleanupRetry() throws Exception { exercise(false); }
    @Test void unavailableDockerEnrichmentDoesNotHoldLifecycleAndKeepsBaseCause() throws Exception { exercise(true); }

    private void exercise(boolean blockedInspection) throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var builder = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);");
        if (blockedInspection) builder.diagnosticEnricher(body -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture enrichment gate timed out");
            throw new java.io.IOException("Injected unavailable Docker inspection");
        });
        else builder.diagnosticSink((path, body) -> {
            entered.countDown();
            try { if (!release.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture sink gate timed out"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(e); }
            PrivateFiles.writeAtomic(path, body);
        });
        var owner = builder.start();
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        var identity = Protocol.decode(Files.readAllBytes(owner.manifestDirectory().resolve("owner.json")), java.util.Map.class);
        String containerId = (String) identity.get("postgresContainerId");
        var original = docker.inspectContainerCmd(containerId).exec();
        var volumes = original.getMounts().stream().map(mount -> mount.getName()).filter(java.util.Objects::nonNull).toList();
        Path manifest = owner.manifestDirectory().resolve("lease-diagnostic-blocked.json"), blocker = manifest.resolve("blocker");
        try (var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken());
             var other = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken());
             var calls = Executors.newFixedThreadPool(2)) {
            var first = client.acquire("diagnostic-blocked", "first", 1, 2);
            var second = other.acquire("diagnostic-unrelated", "second", 1, 2);
            Files.delete(manifest); Files.createDirectory(manifest); Files.writeString(blocker, "owned fixture blocker");
            var failed = calls.submit(() -> assertThrows(CoordinatorException.class, () -> client.release(first)));
            assertTrue(entered.await(5, TimeUnit.SECONDS), "Diagnostic fault path must execute");
            String inspection = calls.submit(other::diagnostics).get(2, TimeUnit.SECONDS);
            assertTrue(inspection.contains("diagnostic-unrelated"));
            assertTrue(inspection.contains("activeCaptures\":1"));
            calls.submit(() -> { other.release(second); return true; }).get(5, TimeUnit.SECONDS);
            var failure = failed.get(5, TimeUnit.SECONDS);
            String correlation = failure.getMessage().split("correlationId=")[1];
            assertTrue(Files.exists(owner.manifestDirectory().resolve("owner.json")));
            assertEquals("owned fixture blocker", Files.readString(blocker));
            if (blockedInspection) {
                String base = Files.readString(owner.manifestDirectory().resolve("failure-" + correlation + ".json"));
                assertTrue(base.contains("DirectoryNotEmptyException"), "Store original cause before optional inspection");
                assertFalse(base.contains(first.password()));
            }
            release.countDown();
            Files.delete(blocker); Files.delete(manifest);
            client.release(first); client.release(first);
            assertFalse(Files.exists(manifest));
        } finally {
            release.countDown(); Files.deleteIfExists(blocker); Files.deleteIfExists(manifest); owner.close();
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(containerId).exec());
            for (String volume : volumes)
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
            Files.writeString(Path.of("target/diagnostic-progress-" + (blockedInspection ? "docker" : "sink") + ".json"),
                    Protocol.encode(java.util.Map.of("containerId", containerId, "imageId", original.getImageId(),
                            "created", original.getCreated(), "ownedVolumes", volumes, "containerAbsent", true, "volumesAbsent", true)));

        }
    }
}
