package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import static org.junit.jupiter.api.Assertions.*;

class RedisServerIdentityIT {
    @Test void failedStartupKeepsItsAcknowledgedIdentityAfterTestcontainersCompensation() throws Exception {
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var peerOwner = RedisTestBranch.builder().start(); var peer = peerOwner.acquire("startup-peer");
             var owner = RedisTestBranch.builder().portBindings(command -> command.getHostConfig().withPortBindings(
                     new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                             .bindIpAndPort("127.0.0.1", peer.port()), com.github.dockerjava.api.model.ExposedPort.tcp(6379)))).start()) {
            var failure = assertThrows(RedisTestBranchException.class, () -> owner.acquire("failed-start"));
            var trace = new java.io.StringWriter(); failure.printStackTrace(new java.io.PrintWriter(trace));
            var match = java.util.regex.Pattern.compile("Protected pre-teardown failure evidence: ([^\\r\\n]+)").matcher(trace.toString());
            assertTrue(match.find(), "Failed startup must retain protected evidence");
            var evidence = new java.util.Properties();
            try (var input = java.nio.file.Files.newInputStream(java.nio.file.Path.of(match.group(1).strip()))) { evidence.load(input); }
            String id = evidence.getProperty("containerId");
            assertNotNull(id); assertTrue(id.matches("[a-f0-9]{64}"));
            assertNotEquals(peer.containerId(), id);
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(id).exec());
            assertTrue(owner.unresolvedRequestIds().isEmpty());
            assertEquals("PONG", peer.connection().sync().ping());
        }
    }
    private static final class RedirectedContainer extends GenericContainer<RedirectedContainer> {
        private final int peerPort;
        private boolean ready;
        RedirectedContainer(String image, int peerPort) { super(image); this.peerPort = peerPort; }
        @Override public void start() { super.start(); ready = true; }
        @Override public Integer getMappedPort(int port) { return ready && port == 6379 ? peerPort : super.getMappedPort(port); }
    }
    @Test void aHealthyRedisReplyFromAnotherOwnedServerCannotPublishALease() {
        try (var peerOwner = RedisTestBranch.builder().start(); var peer = peerOwner.acquire("independent-server");
             var owner = RedisTestBranch.builder().containers(image -> new RedirectedContainer(image, peer.port())).start()) {
            var failure = assertThrows(RedisTestBranchException.class, () -> owner.acquire("misrouted-server"));
            var text = new java.io.StringWriter(); failure.printStackTrace(new java.io.PrintWriter(text));
            assertTrue(text.toString().contains("Redis server identity mismatch"));
            assertEquals("PONG", peer.connection().sync().ping());
            assertTrue(owner.unresolvedRequestIds().isEmpty());
        }
    }
}
