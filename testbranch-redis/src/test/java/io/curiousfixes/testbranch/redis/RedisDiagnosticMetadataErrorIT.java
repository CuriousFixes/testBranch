package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class RedisDiagnosticMetadataErrorIT {
    private static final class MetadataContainer extends org.testcontainers.containers.GenericContainer<MetadataContainer> {
        private final AtomicBoolean armed;
        MetadataContainer(String image, AtomicBoolean armed) { super(image); this.armed=armed; }
        @Override public com.github.dockerjava.api.command.InspectContainerResponse getContainerInfo() {
            if (armed.get()) throw new AssertionError("controlled optional metadata getter failure");
            return super.getContainerInfo();
        }
    }
    @Test void optionalMetadataErrorCannotReplaceTheProviderCauseOrPreventCleanupRetry() throws Exception {
        var armed = new AtomicBoolean();
        var original = new IllegalStateException("controlled original stop failure before metadata error");
        var owner = RedisTestBranch.builder().containers(image -> new MetadataContainer(image, armed)).stop(container -> { if (armed.get()) throw original; container.stop(); }).start();
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        String id = null; List<String> volumes = List.of();
        try {
            var lease = owner.acquireByRequestId("metadata-error", "metadata-error-worker");
            id = lease.containerId(); var state = docker.inspectContainerCmd(id).exec();
            volumes = state.getMounts().stream().map(m -> m.getName()).filter(Objects::nonNull).toList();
            var evidence = new Properties(); evidence.setProperty("containerId", id); evidence.setProperty("imageId", state.getImageId());
            evidence.setProperty("daemonId", docker.infoCmd().exec().getId()); evidence.setProperty("volumes", String.join(",", volumes));
            try (var output=Files.newBufferedWriter(Path.of("target/metadata-error-owned.properties"))) { evidence.store(output, "Controlled immutable ownership before diagnostic error"); }
            armed.set(true);
            var failure = assertThrows(RedisTestBranchException.class, lease::close);
            assertSame(original, failure.getCause()); assertEquals(0, original.getSuppressed().length);
            assertTrue(lease.isCleanupPending()); assertEquals(Set.of("metadata-error"), owner.unresolvedRequestIds());
            var marker = Arrays.stream(failure.getSuppressed()).map(Throwable::getMessage)
                    .filter(message -> message != null && message.startsWith("Protected pre-teardown failure evidence: ")).findFirst().orElseThrow();
            Path index = Path.of(marker.substring("Protected pre-teardown failure evidence: ".length()));
            assertTrue(Files.readString(index).contains("AssertionError"));
            assertTrue(Files.readString(index.getParent().resolve("exception.log")).contains("controlled original stop failure"));
        } finally {
            armed.set(false); owner.close(); owner.close(); assertTrue(owner.unresolvedRequestIds().isEmpty());
            if (id != null) {
                String owned = id;
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(owned).exec());
                for (String volume : volumes) assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
                var file = Path.of("target/metadata-error-owned.properties"); var evidence = new Properties();
                try (var input=Files.newBufferedReader(file)) { evidence.load(input); }
                assertEquals(evidence.getProperty("daemonId"), docker.infoCmd().exec().getId());
                evidence.setProperty("containerAbsent", "true"); evidence.setProperty("volumesAbsent", "true");
                try (var output=Files.newBufferedWriter(file)) { evidence.store(output, "Exact cleanup verified after metadata error"); }
            }
        }
    }
}
