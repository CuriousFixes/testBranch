package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class HostPortCollisionIT {
    /** Simulates a daemon choosing a host-occupied port only when the library delegates allocation to it. */
    private static final class OccupiedDynamicPort extends GenericContainer<OccupiedDynamicPort> {
        private final int occupied;
        OccupiedDynamicPort(String image, int occupied) { super(image); this.occupied = occupied; }
        @Override protected void configure() {
            super.configure();
            withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    command.getHostConfig().getPortBindings().getBindings().entrySet().stream().flatMap(entry ->
                        java.util.Arrays.stream(entry.getValue()).map(binding -> new com.github.dockerjava.api.model.PortBinding(
                                binding.getHostPortSpec() == null || binding.getHostPortSpec().isEmpty()
                                        ? com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1", occupied) : binding, entry.getKey()))).toList()));
        }
    }

    @Test void hostOccupiedPortIsNeverDelegatedToTheDockerVmAllocator() throws Exception {
        var accepted = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
             var unrelated = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var peer = workers.submit(() -> {
                try {
                    while (!unrelated.isClosed()) try (var socket = unrelated.accept()) {
                        accepted.incrementAndGet(); socket.setSoTimeout(500);
                        int first;
                        try { first = socket.getInputStream().read(); }
                        catch (SocketTimeoutException readinessProbeWithoutPayload) { continue; }
                        if (first < 0) continue;
                        socket.getOutputStream().write(new byte[]{5, 0, 0, 0, 11, 8, 5, 26, 0});
                        socket.getOutputStream().flush();
                        try { while (socket.getInputStream().read() != -1) { } }
                        catch (SocketTimeoutException readinessProbeWithoutPayload) { /* Bound each independent fixture connection. */ }
                    }
                } catch (java.io.IOException closed) { if (!unrelated.isClosed()) throw closed; }
                return true;
            });
            try (var branch = RedisTestBranch.builder().containers(image -> new OccupiedDynamicPort(image, unrelated.getLocalPort())).start();
                 var lease = branch.acquire("host-port-collision")) {
                assertNotEquals(unrelated.getLocalPort(), lease.port());
                assertEquals("PONG", lease.connection().sync().ping());
                assertEquals(0, accepted.get(), "No library traffic may reach the independent host listener");
                assertTrue(unrelated.isBound() && !unrelated.isClosed());
            } finally { unrelated.close(); }
            assertTrue(peer.get(5, TimeUnit.SECONDS));
        }
    }
}
