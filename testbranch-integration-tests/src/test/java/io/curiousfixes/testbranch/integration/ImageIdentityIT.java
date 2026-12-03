package io.curiousfixes.testbranch.integration;

import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.kafka.KafkaTestBranch;
import io.curiousfixes.testbranch.redis.RedisTestBranch;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import static org.junit.jupiter.api.Assertions.*;

class ImageIdentityIT {
    @Test void defaultContainersUseImmutableBuildResponseIdsAndLoopbackPorts() throws Exception {
        try(var postgres=PostgreSqlTestBranch.builder().start();var kafka=KafkaTestBranch.builder().start();
            var redis=RedisTestBranch.builder().start();var cache=redis.acquire("image-identity")){
            for(String id:java.util.List.of(postgres.containerId(),kafka.containerId(),cache.containerId())){
                var container=DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                assertTrue(container.getConfig().getImage().matches("sha256:[a-f0-9]{64}"));
                assertEquals(container.getImageId(),container.getConfig().getImage());
                var image=DockerClientFactory.instance().client().inspectImageCmd(container.getImageId()).exec();
                assertTrue(image.getConfig().getLabels().get("io.curiousfixes.testbranch.image.source-sha256").matches("[a-f0-9]{64}"));
                for(var bindings:container.getNetworkSettings().getPorts().getBindings().values())
                    if(bindings!=null) for(var binding:bindings) assertEquals("127.0.0.1",binding.getHostIp());
            }
        }
    }
}
