package io.curiousfixes.testbranch.coordinator;

import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** A real owned PostgreSQL run, with instrumentation enabled before any acquisition. */
class CoordinatorPhaseIT {
    @TempDir Path directory;
    @Test void realAcquisitionAndJdbcInspectionHaveMatchingTypedMonotonicEvidence() throws Exception {
        Path file = directory.resolve("owned-phases.jfr");
        String token, password;
        String containerId;
        List<String> volumes;
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var recording = new Recording()) {
            recording.enable(InfrastructurePhase.EVENT_NAME).withThreshold(Duration.ZERO).withoutStackTrace();
            recording.setMaxSize(4 * 1024 * 1024); recording.start();
            try (var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);").start();
                 var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
                token = owner.testOnlyToken();
                var metadata = Protocol.decode(Files.readAllBytes(owner.manifestDirectory().resolve("owner.json")), Map.class);
                containerId = (String) metadata.get("postgresContainerId");
                var info = docker.inspectContainerCmd(containerId).exec();
                volumes = info.getMounts().stream().map(m -> m.getName()).filter(Objects::nonNull).toList();
                var lease = client.acquire("phase-private-request", "phase-private-worker", 1, 2);
                password = lease.password();
                try (var connection = java.sql.DriverManager.getConnection(lease.jdbcUrl(), lease.username(), lease.password()); var statement = connection.createStatement()) {
                    assertEquals(0, statement.executeUpdate("INSERT INTO sample SELECT 1 WHERE false"));
                }
                client.release(lease); client.release(lease);
                assertEquals("{\"leases\":[],\"closed\":false}", client.inspect());
            }
            recording.stop(); recording.dump(file);
        }
        assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(containerId).exec());
        for (String volume : volumes)
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
        var events = RecordingFile.readAllEvents(file).stream().filter(e -> e.getEventType().getName().equals(InfrastructurePhase.EVENT_NAME)).toList();
        var acquisition = events.stream().filter(e -> e.getString("phase").equals("CLIENT_ACQUIRE")).toList();
        assertEquals(1, acquisition.size());
        String trace = acquisition.getFirst().getString("traceId");
        var related = events.stream().filter(e -> e.getString("traceId").equals(trace)).toList();
        var phases = related.stream().map(e -> e.getString("phase")).collect(java.util.stream.Collectors.toSet());
        assertTrue(phases.containsAll(Set.of("CLIENT_ACQUIRE", "SERVER_ACQUIRE", "SERVER_QUEUE_ARRIVAL", "SERVER_QUEUE",
                "SERVER_POSTGRES", "SERVER_MANIFEST", "SERVER_RESPONSE", "POSTGRES_SOCKET_CONNECT", "POSTGRES_INCARNATION_INSPECT",
                "POSTGRES_JDBC_CONNECT", "POSTGRES_SERVER_IDENTITY", "POSTGRES_DATABASE_CLONE", "POSTGRES_HIKARI_INIT")), phases.toString());
        assertTrue(related.stream().allMatch(e -> !e.getDuration().isNegative() && e.getString("outcome").equals("completed")));
        assertTrue(related.stream().allMatch(e -> e.getStackTrace() == null));
        String bytes = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1);
        for (String secret : List.of(token, password, "phase-private-request", "phase-private-worker")) assertFalse(bytes.contains(secret));
    }
}
