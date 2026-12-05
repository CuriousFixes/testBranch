package io.curiousfixes.testbranch.redis;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import static org.junit.jupiter.api.Assertions.*;

class DockerPortAllocationIT {
    /** Model a host-only exact-port guess colliding with a real, already owned Docker publication. */
    private static final class VmOccupiedPort extends GenericContainer<VmOccupiedPort> {
        private final int occupied;
        VmOccupiedPort(String image, int occupied) { super(image); this.occupied = occupied; }
        @Override protected void configure() {
            super.configure();
            withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    command.getHostConfig().getPortBindings().getBindings().entrySet().stream().flatMap(entry ->
                            java.util.Arrays.stream(entry.getValue()).map(binding -> {
                                String spec = binding.getHostPortSpec(); String[] range = spec == null ? new String[0] : spec.split("-");
                                boolean exact = range.length < 2 || range[0].equals(range[1]);
                                return new com.github.dockerjava.api.model.PortBinding(exact
                                        ? com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1", occupied) : binding, entry.getKey());
                            })).toList()));
        }
    }
    @Test void dockerChoosesAnAvailablePortInsteadOfAcceptingAVmBlindExactGuess() {
        try (var peerOwner = RedisTestBranch.builder().start(); var peer = peerOwner.acquire("vm-peer");
             var owner = RedisTestBranch.builder().containers(image -> new VmOccupiedPort(image, peer.port())).start();
             var lease = owner.acquire("vm-allocation")) {
            assertNotEquals(peer.port(), lease.port());
            peer.connection().sync().set("same-key", "peer"); lease.connection().sync().set("same-key", "worker");
            assertEquals("peer", peer.connection().sync().get("same-key"));
            assertEquals("worker", lease.connection().sync().get("same-key"));
        }
    }
}
