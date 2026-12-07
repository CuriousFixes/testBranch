package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

/** Uses only the pre-correction public API so this regression also executes against the old source. */
class CoordinatorFailureRetentionIT {
    @Test void repeatedRealReleaseFailuresRetainFirstLatestWithoutGrowingFiles() throws Exception {
        var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);").start();
        Path manifest = owner.manifestDirectory().resolve("lease-retention-repeated.json"), blocker = manifest.resolve("blocker");
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        var metadata = Protocol.decode(Files.readAllBytes(owner.manifestDirectory().resolve("owner.json")), java.util.Map.class);
        String containerId = (String) metadata.get("postgresContainerId");
        var original = docker.inspectContainerCmd(containerId).exec();
        var volumes = original.getMounts().stream().map(mount -> mount.getName()).filter(java.util.Objects::nonNull).toList();
        try (var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            var lease = client.acquire("retention-repeated", "worker", 1, 2);
            Files.delete(manifest); Files.createDirectory(manifest); Files.writeString(blocker, "owned fixture");
            String first = null, latest = null;
            for (int i = 0; i < 20; i++) {
                var failure = assertThrows(CoordinatorException.class, () -> client.release(lease));
                latest = failure.getMessage().split("correlationId=")[1];
                if (first == null) first = latest;
            }
            try (var files = Files.list(owner.manifestDirectory())) {
                assertEquals(2, files.filter(path -> path.getFileName().toString().startsWith("failure-")).count(),
                        "Repeated failures must retain bounded first/latest evidence");
            }
            assertTrue(Files.readString(owner.manifestDirectory().resolve("failure-" + first + ".json")).contains("DirectoryNotEmptyException"));
            assertTrue(Files.readString(owner.manifestDirectory().resolve("failure-" + latest + ".json")).contains("DirectoryNotEmptyException"));
            assertEquals("owned fixture", Files.readString(blocker));
            assertTrue(Files.exists(owner.manifestDirectory().resolve("owner.json")));
            Files.delete(blocker); Files.delete(manifest);
            client.release(lease); client.release(lease);
        } finally {
            Files.deleteIfExists(blocker); Files.deleteIfExists(manifest); owner.close();
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(containerId).exec());
            for (String volume : volumes)
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
        }
    }
}
