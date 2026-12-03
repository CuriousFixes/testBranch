package io.curiousfixes.testbranch.redis;
import io.lettuce.core.*;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.*;
import org.testcontainers.utility.DockerImageName;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class RedisNetworkIT {
    @Test void realToxiproxyConnectionCutTimesOutAndRecoversWithoutCrossWorkerDamage() {
        try (Network network = Network.newNetwork();
             ToxiproxyContainer proxy = new ToxiproxyContainer(DockerImageName.parse(PackagedImage.build("toxiproxy"))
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
