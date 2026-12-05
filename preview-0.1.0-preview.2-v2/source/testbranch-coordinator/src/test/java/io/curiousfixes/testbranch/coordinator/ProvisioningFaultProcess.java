package io.curiousfixes.testbranch.coordinator;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Child process for abrupt-termination qualification. Never prints a capability. */
public final class ProvisioningFaultProcess {
    public static void main(String[] args) throws Exception {
        Path base = Path.of(args[1]);
        if (args[0].equals("owner")) {
            try (var owner = PostgreSqlCoordinator.builder().manifestDirectory(base.resolve("manifests"))
                    .baselineSql("CREATE TABLE sample(id integer PRIMARY KEY)").start()) {
                Path discovery = owner.writeDiscoveryFile();
                var identity = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(owner.manifestDirectory().resolve("owner.json")));
                String id = identity.get("postgresContainerId").asText();
                var image = org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec().getImageId();
                PrivateFiles.writeAtomic(base.resolve("ready.properties"), "discovery=" + escape(discovery.toString())
                        + "\ncontainerId=" + id + "\nimageId=" + escape(image) + "\n");
                new java.util.concurrent.CountDownLatch(1).await(90, TimeUnit.SECONDS);
            }
        } else {
            Properties ready = new Properties();
            try (var input = Files.newInputStream(base.resolve("ready.properties"))) { ready.load(input); }
            var process = ProcessHandle.current();
            long start = process.info().startInstant().orElseThrow().toEpochMilli();
            PrivateFiles.writeAtomic(base.resolve("worker.properties"), "pid=" + process.pid() + "\nstart=" + start + "\n");
            try (var client = CoordinatorClient.fromDiscovery(Path.of(ready.getProperty("discovery")))) {
                var lease = client.acquire("provisioning-victim", "fault-worker", process.pid(), start);
                PrivateFiles.writeAtomic(base.resolve("returned.properties"), "database=" + lease.databaseName() + "\n");
            }
        }
    }
    private static String escape(String value) { return value.replace("\\", "\\\\").replace(":", "\\:"); }
}
