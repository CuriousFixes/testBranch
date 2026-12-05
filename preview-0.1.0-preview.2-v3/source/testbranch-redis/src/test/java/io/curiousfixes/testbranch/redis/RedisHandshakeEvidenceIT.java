package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class RedisHandshakeEvidenceIT {
    private static final class RedirectedContainer extends GenericContainer<RedirectedContainer> {
        private final int target;
        private final AtomicReference<String> identity;
        private boolean ready;
        RedirectedContainer(String image, int target, AtomicReference<String> identity) {
            super(image); this.target = target; this.identity = identity;
        }
        @Override public void start() { super.start(); identity.set(getContainerId()); ready = true; }
        @Override public Integer getMappedPort(int port) { return ready && port == 6379 ? target : super.getMappedPort(port); }
    }
    @Test void invalidHandshakeBytesCaptureTheActualChannelBeforeOwnedContainerDestruction() throws Exception {
        for (int wireByte : new int[]{5, 53}) {
            var ownedId = new AtomicReference<String>();
            try (var endpoint = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                 var worker = Executors.newSingleThreadExecutor()) {
                endpoint.setSoTimeout(5000);
                var response = worker.submit(() -> {
                    try (var socket = endpoint.accept()) {
                        socket.setSoTimeout(5000);
                        assertTrue(socket.getInputStream().read() >= 0, "Client must send a handshake");
                        socket.getOutputStream().write(wireByte); socket.getOutputStream().flush();
                        // Let the decoder consume the reply before the fixture closes its channel.
                        while (socket.getInputStream().read() != -1) { }
                    }
                    return true;
                });
                try (var owner = RedisTestBranch.builder().containers(image -> new RedirectedContainer(image, endpoint.getLocalPort(), ownedId)).start()) {
                    var failure = assertThrows(RedisTestBranchException.class, () -> owner.acquire("handshake-evidence"));
                    var pending = new ArrayDeque<Throwable>(); pending.add(failure);
                    Path evidence = null;
                    while (!pending.isEmpty()) {
                        Throwable next = pending.removeFirst();
                        if (next.getMessage() != null && next.getMessage().startsWith("Protected pre-teardown failure evidence: "))
                            evidence = Path.of(next.getMessage().substring("Protected pre-teardown failure evidence: ".length()));
                        if (next.getCause() != null) pending.add(next.getCause());
                        pending.addAll(List.of(next.getSuppressed()));
                    }
                    assertNotNull(evidence, "Acquisition failure lost its pre-teardown evidence");
                    var report = new Properties(); try (var input = Files.newBufferedReader(evidence)) { report.load(input); }
                    assertEquals(Integer.toString(wireByte), report.getProperty("firstInboundByte"));
                    assertTrue(report.getProperty("remoteSocket").endsWith(":" + endpoint.getLocalPort()));
                    assertEquals(ownedId.get(), report.getProperty("containerId"));
                    assertTrue(Files.readString(evidence.getParent().resolve(report.getProperty("exceptionFile")))
                            .contains("RedisProtocolException: Invalid first byte: " + wireByte));
                    assertNotNull(report.getProperty("publishedPorts")); assertNotNull(report.getProperty("timestamp"));
                    assertTrue(report.getProperty("publishedPorts").matches(".*6379/tcp=\\[127\\.0\\.0\\.1:[0-9]+\\].*"),
                            "Published bindings must contain addresses and numeric ports, not array object identities");
                    assertTrue(owner.unresolvedRequestIds().isEmpty());
                    assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                            () -> org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(ownedId.get()).exec());
                }
                assertTrue(response.get(10, TimeUnit.SECONDS));
            }
        }
    }
}
