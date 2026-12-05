package io.curiousfixes.testbranch.redis;
import io.lettuce.core.*;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.*;
import org.testcontainers.utility.DockerImageName;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class RedisNetworkIT {
    @Test void stoppedOwnedToxiproxyControlListenerPreservesFailureEvidenceBeforeTeardown() throws Exception {
        try (Network network = Network.newNetwork();
             var proxy = new OwnedToxiproxy(DockerImageName.parse(PackagedImage.build("toxiproxy"))
                     .asCompatibleSubstituteFor("ghcr.io/shopify/toxiproxy")).withNetwork(network);
             var branch = RedisTestBranch.builder().containers(image -> new GenericContainer<>(image).withNetwork(network)).start();
             var lease = branch.acquire("control-refusal")) {
            proxy.start();
            var route = proxy.getProxy(lease.container(), 6379);
            route.toxics().slicer("valid-zero-variation", eu.rekawek.toxiproxy.model.ToxicDirection.DOWNSTREAM, 5, 100)
                    .setSizeVariation(2).remove();
            String id = proxy.getContainerId(); int controlPort = proxy.getMappedPort(8474);
            proxy.getDockerClient().stopContainerCmd(id).withTimeout(1).exec();
            var original = assertThrows(java.io.IOException.class, () -> route.toxics().slicer("stopped-control",
                    eu.rekawek.toxiproxy.model.ToxicDirection.DOWNSTREAM, 5, 100));
            var state = proxy.getDockerClient().inspectContainerCmd(id).exec();
            assertFalse(state.getState().getRunning());
            var details = java.util.Map.of("containerId", id, "imageId", state.getImageId(),
                    "state", state.getState().getStatus(), "startedAt", state.getState().getStartedAt(),
                    "controlPort", Integer.toString(controlPort), "publishedPorts", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(state.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()),
                    "serverLogs", proxy.getLogs());
            var report = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("toxiproxy-control", original, details, java.util.List.of());
            var recorded = new java.util.Properties(); try (var reader = java.nio.file.Files.newBufferedReader(report)) { recorded.load(reader); }
            assertEquals(id, recorded.getProperty("containerId"));
            // Docker Desktop may retain a host forwarder and return EOF instead of TCP refusal.
            assertTrue(java.nio.file.Files.readString(report.getParent().resolve(recorded.getProperty("exceptionFile")))
                    .contains(original.getClass().getName()));
            assertNotNull(proxy.getDockerClient().inspectContainerCmd(id).exec(), "Capture precedes owned-container destruction");
        }
    }
    @Test void realToxiproxyConnectionCutTimesOutAndRecoversWithoutCrossWorkerDamage() {
        try (Network network = Network.newNetwork();
             ToxiproxyContainer proxy = new OwnedToxiproxy(DockerImageName.parse(PackagedImage.build("toxiproxy"))
                     .asCompatibleSubstituteFor("ghcr.io/shopify/toxiproxy")).withNetwork(network);
             var branch = RedisTestBranch.builder().containers(image -> new GenericContainer<>(image).withNetwork(network)).start();
             var lease = branch.acquire("network-worker");
             var unaffected = branch.acquire("unaffected")) {
            proxy.start();
            var connectionProxy = proxy.getProxy(lease.container(),6379);
            RedisClient client = RedisClient.create(RedisURI.builder().withHost(proxy.getHost())
                    .withPort(connectionProxy.getProxyPort()).withTimeout(Duration.ofMillis(500)).build());
            client.setOptions(ClientOptions.builder().timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(500))).build());
            try (var connection = client.connect()) {
                connection.sync().set("network", "preserved");
                unaffected.connection().sync().set("network", "independent");
                connectionProxy.setConnectionCut(true);
                assertThrows(RedisCommandTimeoutException.class, () -> connection.sync().get("network"));
                assertEquals("independent", unaffected.connection().sync().get("network"));
                connectionProxy.setConnectionCut(false);
                assertEquals("preserved", connection.sync().get("network"));
            } finally { client.shutdown(); }
        }
    }
}
