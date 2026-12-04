package qualification;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import org.testcontainers.DockerClientFactory;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/** Independent lifecycle attempts; no authentication payload or credential is recorded. */
public final class PostgresConnectionProbe {
    public static void main(String[] args) throws Exception {
        Path output = Path.of(args.length > 0 ? args[0] : ".audit/postgres-connections/summary.json");
        int iterations = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        if (iterations < 1 || iterations > 100) throw new IllegalArgumentException("Use 1..100 owned containers");
        Files.createDirectories(output.toAbsolutePath().getParent());
        var json = new ObjectMapper(); var results = new ArrayList<Map<String,Object>>();
        int failures = 0; long started = System.nanoTime();
        for (int index = 0; index < iterations; index++) {
            var row = new LinkedHashMap<String,Object>(); row.put("iteration", index + 1);
            try (var owner = PostgreSqlTestBranch.builder().operationTimeout(Duration.ofSeconds(5)).start()) {
                String id = owner.containerId(); row.put("containerId", id);
                var state = DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                row.put("imageId", state.getImageId());
                var bindings = state.getNetworkSettings().getPorts().getBindings()
                        .get(com.github.dockerjava.api.model.ExposedPort.tcp(5432));
                int port = Integer.parseInt(bindings[0].getHostPortSpec());
                row.put("hostBinding", bindings[0].getHostIp()); row.put("port", port);
                var responses = new ArrayList<Map<String,Integer>>(); row.put("sslRequests", responses);
                try {
                    for (int connection = 0; connection < 50; connection++) {
                        try (var socket = new Socket()) {
                            socket.connect(new InetSocketAddress("127.0.0.1", port), 2000); socket.setSoTimeout(2000);
                            // PostgreSQL SSLRequest (8 bytes), before authentication/startup parameters.
                            socket.getOutputStream().write(new byte[]{0,0,0,8,4,(byte)210,22,47});
                            socket.getOutputStream().flush(); int response = socket.getInputStream().read();
                            responses.add(Map.of("clientPort", socket.getLocalPort(), "firstByte", response));
                            if (response != 'N' && response != 'S') throw new AssertionError("Unexpected SSL negotiation byte: " + response);
                        }
                    }
                    owner.initializeBaseline("SELECT 1;");
                    row.put("initialized", true);
                } catch (Exception | AssertionError failure) {
                    row.put("failureClass", failure.getClass().getName());
                    row.put("message", failure.getMessage()); failures++;
                    // This probe executes no password-bearing SQL. Read only the exact owned server.
                    row.put("serverLogs", BoundedSoak.command("docker", "logs", "--tail", "80", id));
                    row.put("serverIdentity", BoundedSoak.command("docker", "exec", "--user", "postgres", id,
                            "psql", "-U", "postgres", "-d", "postgres", "-Atc", "SELECT system_identifier FROM pg_control_system()"));
                    var failed = DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                    row.put("runningAtFailure", failed.getState().getRunning()); row.put("oomKilled", failed.getState().getOOMKilled());
                }
            } catch (Exception failure) {
                failures++; row.put("lifecycleFailure", failure.getClass().getName()); row.put("lifecycleMessage", failure.getMessage());
            }
            results.add(row);
            json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), Map.of("expectedContainers", iterations,
                    "completedContainers", results.size(), "failureEvents", failures, "elapsedMillis", (System.nanoTime()-started)/1_000_000,
                    "results", results));
        }
        if (failures > 0) throw new AssertionError("Independent probe failures: " + failures + "; inspect " + output);
    }
}
