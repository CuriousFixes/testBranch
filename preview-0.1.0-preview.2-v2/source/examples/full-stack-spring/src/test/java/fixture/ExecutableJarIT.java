package fixture;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.curiousfixes.testbranch.coordinator.RemoteWorkerLease;
import io.curiousfixes.testbranch.junit5.TestBranchEnvironment;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

@TestBranchEnvironment(baselineScript = "/testbranch-baseline.sql",
        kafkaTopics = {"orders", "orders.retry", "orders.dlq"}, redis = true)
class ExecutableJarIT {
    @Test void executableApplicationStartsWithRuntimeDependenciesOnly(RemoteWorkerLease lease) throws Exception {
        Path jar = Path.of("target/full-stack-spring-example-1.jar").toAbsolutePath();
        try (var archive = new ZipFile(jar.toFile())) {
            var libraries = archive.stream().map(entry -> entry.getName()).toList();
            assertTrue(libraries.stream().anyMatch(name -> name.startsWith("BOOT-INF/lib/postgresql-")),
                    "Executable JAR requires its PostgreSQL runtime driver");
            assertFalse(libraries.stream().anyMatch(name -> name.startsWith("BOOT-INF/lib/testbranch-")),
                    "TestBranch must remain test-only");
        }
        var environment = lease.environment();
        // This deliberately unmanaged runtime-only application has no TestBranch classes.
        // Validate the owned endpoint in the test JVM, then give this startup-only smoke test
        // a standard URL. Restart safety is qualified separately for managed test workers.
        try (var connection = java.sql.DriverManager.getConnection(lease.jdbcUrl(), lease.username(), lease.password())) {
            assertTrue(connection.isValid(2));
        }
        String runtimeUrl = lease.jdbcUrl().substring(0, lease.jdbcUrl().indexOf('?'));
        var settings = Map.of(
                "spring.datasource.url", runtimeUrl,
                "spring.datasource.username", lease.username(),
                "spring.datasource.password", lease.password(),
                "spring.flyway.baseline-on-migrate", "true",
                "spring.flyway.baseline-version", "0",
                "spring.kafka.bootstrap-servers", environment.kafkaBootstrapServers(),
                "spring.kafka.consumer.group-id", environment.consumerGroup() + "-jar",
                "testbranch.kafka.topics.orders", environment.topics().get("orders"),
                "spring.data.redis.host", environment.redisHost(),
                "spring.data.redis.port", Integer.toString(environment.redisPort()));
        String binary = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path log = Path.of("target/runtime-smoke.log").toAbsolutePath();
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", binary).toString(),
                "-Xmx256m", "-jar", jar.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        // Credentials stay out of process arguments and persisted test diagnostics.
        builder.environment().put("SPRING_APPLICATION_JSON", new ObjectMapper().writeValueAsString(settings));
        Process application = builder.start();
        try {
            boolean ready = false;
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            while (application.isAlive() && System.nanoTime() < deadline) {
                if (Files.exists(log) && Files.readString(log).contains("Started Application in")) {
                    ready = true;
                    break;
                }
                Thread.sleep(100);
            }
            assertTrue(ready, "Executable application did not start; inspect target/runtime-smoke.log");
        } finally {
            application.destroy();
            try {
                if (!application.waitFor(20, TimeUnit.SECONDS)) {
                    application.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
                    fail("Executable application did not terminate within the timeout");
                }
            } catch (InterruptedException interrupted) {
                application.destroyForcibly();
                Thread.currentThread().interrupt();
                throw interrupted;
            }
        }
    }
}
