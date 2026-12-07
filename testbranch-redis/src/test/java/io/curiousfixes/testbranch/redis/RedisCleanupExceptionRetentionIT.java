package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

/** Real owned Redis; repeated cleanup failures must not mutate a backend-owned reusable cause. */
class RedisCleanupExceptionRetentionIT {
    @Test void repeatedCleanupPreservesOriginalCauseWithoutGrowingItsSuppressedGraph() throws Exception {
        var rejecting = new AtomicBoolean(true);
        var original = new IllegalStateException("controlled reusable backend stop failure");
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        var owner = RedisTestBranch.builder().stop(container -> {
            if (rejecting.get()) throw original;
            container.stop();
        }).start();
        String id = null; List<String> volumes = List.of();
        try {
            var lease = owner.acquireByRequestId("retained-cause", "retained-cause-worker");
            id = lease.containerId();
            var state = docker.inspectContainerCmd(id).exec();
            volumes = state.getMounts().stream().map(m -> m.getName()).filter(Objects::nonNull).toList();
            var evidence = new Properties(); evidence.setProperty("containerId", id); evidence.setProperty("imageId", state.getImageId());
            evidence.setProperty("daemonId", docker.infoCmd().exec().getId()); evidence.setProperty("volumes", String.join(",", volumes));
            try (var output = Files.newBufferedWriter(Path.of("target/cleanup-retention-owned.properties"))) { evidence.store(output, "Controlled immutable ownership before failures"); }
            for (int attempt=0;attempt<100;attempt++) {
                var failure = assertThrows(RedisTestBranchException.class, lease::close);
                assertSame(original, failure.getCause(), "Preserve the original backend cause identity");
                assertTrue(lease.isCleanupPending());
                assertEquals(Set.of("retained-cause"), owner.unresolvedRequestIds(), "Ownership must survive every failed cleanup");
            }
            assertEquals(0, original.getSuppressed().length, "Provider diagnostics must not grow a backend-owned cause across cleanup retries");
        } finally {
            rejecting.set(false); owner.close(); owner.close();
            assertTrue(owner.unresolvedRequestIds().isEmpty());
            if (id != null) {
                String ownedId = id;
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(ownedId).exec());
                for (String volume : volumes) assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
                var file = Path.of("target/cleanup-retention-owned.properties"); var evidence = new Properties();
                try (var input=Files.newBufferedReader(file)) { evidence.load(input); }
                assertEquals(evidence.getProperty("daemonId"), docker.infoCmd().exec().getId());
                evidence.setProperty("containerAbsent", "true"); evidence.setProperty("volumesAbsent", "true");
                try (var output=Files.newBufferedWriter(file)) { evidence.store(output, "Exact controlled cleanup verified after retry"); }
            }
        }
    }
}
