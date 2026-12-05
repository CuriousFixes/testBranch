package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class CoordinatorOwnershipIT {
    @Test void stoppedOwnedProviderRetainsReleaseCauseAndOwnershipUntilConcurrentOwnerCleanup() throws Exception {
        var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);")
                .operationTimeout(java.time.Duration.ofSeconds(1)).start();
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            var lease = client.acquire("provider-diagnostic", "worker", 1, 2);
            var ownership = Protocol.decode(Files.readAllBytes(owner.manifestDirectory().resolve("owner.json")), Map.class);
            String id = (String) ownership.get("postgresContainerId");
            docker.stopContainerCmd(id).withTimeout(1).exec();
            var failure = assertThrows(CoordinatorException.class, () -> client.release(lease));
            String correlation = failure.getMessage().split("correlationId=")[1];
            String report = Files.readString(owner.manifestDirectory().resolve("failure-" + correlation + ".json"));
            assertTrue(report.contains("org.postgresql.util.PSQLException"));
            assertTrue(report.contains("SQLSTATE=08001"));
            assertTrue(report.contains("publishedPorts"));
            assertTrue(report.contains("exited"));
            assertTrue(report.contains(id));
            assertFalse(report.contains(lease.password()));
            String manifest = Files.readString(owner.manifestDirectory().resolve("lease-provider-diagnostic.json"));
            assertTrue(manifest.contains("CLEANUP_PENDING"));
            assertTrue(manifest.contains(correlation));
            assertNotNull(docker.inspectContainerCmd(id).exec(), "Failed release must retain owned infrastructure");
            try (var closers = Executors.newFixedThreadPool(2)) {
                var start = new CountDownLatch(1);
                var tasks = new ArrayList<Future<Boolean>>();
                for (int n = 0; n < 2; n++) tasks.add(closers.submit(() -> {
                    start.await();
                    try { owner.close(); return true; } catch (CoordinatorException expected) { return false; }
                }));
                start.countDown();
                int completed = 0;
                for (var task : tasks) if (task.get(30, TimeUnit.SECONDS)) completed++;
                assertEquals(1, completed, "First close preserves provider failure; repeated close verifies cleanup");
            }
            owner.close();
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(id).exec());
            assertTrue(Files.exists(owner.manifestDirectory().resolve("failure-" + correlation + ".json")),
                    "Successful cleanup must preserve the failed attempt's evidence");
        } finally { owner.close(); }
    }
    @Test void failedManifestRemovalHasCorrelationAndProtectedCauseAndCanBeRetried() throws Exception {
        try (var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);").start();
             var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            var lease = client.acquire("release-diagnostic", "worker", 1, 2);
            Path manifest = owner.manifestDirectory().resolve("lease-release-diagnostic.json");
            Files.delete(manifest);
            Files.createDirectory(manifest);
            Path blocker = Files.writeString(manifest.resolve("blocker"), "deterministic deletion failure");
            try {
                var failure = assertThrows(CoordinatorException.class, () -> client.release(lease));
                var match = java.util.regex.Pattern.compile("correlationId=([a-f0-9-]{36})").matcher(failure.getMessage());
                assertTrue(match.find(), "Release failures must expose an actionable correlation ID: " + failure.getMessage());
                Path evidence = owner.manifestDirectory().resolve("failure-" + match.group(1) + ".json");
                String report = Files.readString(evidence);
                assertTrue(report.contains("DirectoryNotEmptyException"));
                assertTrue(report.contains("release-diagnostic"));
                assertTrue(report.contains(owner.manifestDirectory().toString().replace("\\", "\\\\")));
                assertFalse(report.contains(lease.password()));
                assertFalse(report.contains(lease.leaseToken()));
                assertFalse(report.contains(owner.testOnlyToken()));
                assertTrue(Files.exists(owner.manifestDirectory().resolve("owner.json")));
            } finally { Files.delete(blocker); Files.delete(manifest); }
            client.release(lease);
            client.release(lease);
            assertFalse(Files.exists(manifest));
        }
    }
    @Test void mismatchedBaselineIsRejectedBeforeReservingOrAllocating() throws Exception {
        try(var client=client()){
            String before=client.inspect();
            assertThrows(CoordinatorException.class,()->client.acquire("baseline-check","worker",1,2,Protocol.baselineHash("different SQL")));
            assertEquals(before,client.inspect());
            var lease=client.acquire("baseline-check","worker",1,2,Protocol.baselineHash("CREATE TABLE sample(id int);"));
            client.release(lease);
        }
    }
    @Test void stalledAuthenticatedBodyIsClosedAndRequestCapacityRecovers() throws Exception {
        try (var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);")
                .requestThreads(1).requestQueueCapacity(1).requestBodyTimeout(java.time.Duration.ofMillis(500)).start();
             var socket = new Socket("127.0.0.1", owner.port());
             var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            socket.setSoTimeout(3000);
            String headers = "POST /acquire HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
                    + owner.testOnlyToken() + "\r\nContent-Length: 10000\r\n\r\n{";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            assertEquals(-1, socket.getInputStream().read(), "Stalled body must not hold a request worker indefinitely");
            assertEquals("{\"leases\":[],\"closed\":false}", client.inspect());
        }
    }
    private static PostgreSqlCoordinator coordinator;
    @BeforeAll static void start() throws Exception {
        coordinator = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);").start();
    }
    @AfterAll static void stop() { coordinator.close(); }
    private static CoordinatorClient client() { return new CoordinatorClient(coordinator.coordinatorUrl(), coordinator.testOnlyToken()); }

    @Test void concurrentDuplicatesAreAtomicAndProcessCollisionsCannotReadCredentials() throws Exception {
        try (var client = client(); var executor = Executors.newFixedThreadPool(12)) {
            List<Future<RemoteWorkerLease>> futures = new ArrayList<>();
            for (int n = 0; n < 12; n++) futures.add(executor.submit(() -> client.acquire("duplicate", "worker", 100, 200)));
            var first = futures.getFirst().get(30, TimeUnit.SECONDS);
            for (var future : futures) assertEquals(first, future.get(30, TimeUnit.SECONDS));
            assertThrows(CoordinatorException.class, () -> client.acquire("duplicate", "worker", 101, 200));
            assertThrows(CoordinatorException.class, () -> client.acquire("duplicate", "worker", 100, 201));
            assertThrows(CoordinatorException.class, () -> client.acquire("duplicate", "different", 100, 200));
            String manifest = Files.readString(coordinator.manifestDirectory().resolve("lease-duplicate.json"));
            assertFalse(manifest.contains(first.password()));
            assertFalse(manifest.contains(first.leaseToken()));
            assertFalse(manifest.contains("password"));
            client.release(first); client.release(first);
            assertThrows(CoordinatorException.class, () -> client.acquire("duplicate", "worker", 100, 200));
        }
    }

    @Test void differentProcessRacingSameRequestHasOneWinner() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2); var client = client()) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<RemoteWorkerLease>> futures = new ArrayList<>();
            for (int pid : List.of(501, 502)) futures.add(executor.submit(() -> {
                start.await(); return client.acquire("process-collision", "worker", pid, 1000);
            }));
            start.countDown();
            int successes = 0, conflicts = 0;
            for (var future : futures) {
                try { client.release(future.get(30, TimeUnit.SECONDS)); successes++; }
                catch (ExecutionException failure) { assertInstanceOf(CoordinatorException.class, failure.getCause()); conflicts++; }
            }
            assertEquals(1, successes); assertEquals(1, conflicts);
        }
    }

    @Test void malformedOversizedTraversalAndDuplicateJsonRequestsAllocateNothing() throws Exception {
        try (var http = HttpClient.newHttpClient(); var client = client()) {
            String before = client.inspect();
            for (String invalid : List.of("{", "{} {}", "x".repeat(17_000),
                    "{\"requestId\":\"../escape\",\"workerName\":\"worker\",\"processId\":1,\"processStartMillis\":1}",
                    "{\"requestId\":\"a\",\"requestId\":\"b\",\"workerName\":\"worker\",\"processId\":1,\"processStartMillis\":1}")) {
                var request = HttpRequest.newBuilder(URI.create(coordinator.coordinatorUrl() + "/acquire"))
                        .header("Authorization", "Bearer " + coordinator.testOnlyToken())
                        .POST(HttpRequest.BodyPublishers.ofString(invalid)).build();
                assertEquals(400, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            assertEquals(before, client.inspect());
        }
    }

    @Test void releaseRetryAfterLostHttpResponseIsIdempotent() throws Exception {
        try (var client = client()) {
            var lease = client.acquire("lost-release", "worker", 1, 2);
            byte[] body = Protocol.encode(new Protocol.Release(lease.requestId(), lease.leaseToken())).getBytes(StandardCharsets.UTF_8);
            try (var socket = new Socket("127.0.0.1", coordinator.port())) {
                String headers = "POST /release HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
                        + coordinator.testOnlyToken() + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
                socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().write(body); socket.getOutputStream().flush();
                socket.shutdownOutput(); // Close without consuming any response.
            }
            client.release(lease); client.release(lease);
            assertFalse(client.inspect().contains("lost-release"));
        }
    }

    @Test void failedManifestPublicationCompensatesAndRetainsStaleRequest() throws Exception {
        AtomicBoolean fail = new AtomicBoolean(true);
        try (var owner = PostgreSqlCoordinator.builder().baselineSql("CREATE TABLE sample(id int);")
                .writer((path, body) -> {
                    if (path.getFileName().toString().startsWith("lease-") && fail.getAndSet(false)) throw new java.io.IOException("injected manifest failure");
                    PrivateFiles.writeAtomic(path, body);
                }).start(); var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            assertThrows(CoordinatorException.class, () -> client.acquire("manifest-failure", "worker", 1, 2));
            assertFalse(client.inspect().contains("manifest-failure"));
            assertThrows(CoordinatorException.class, () -> client.acquire("manifest-failure", "worker", 1, 2));
            assertTrue(Files.readString(owner.manifestDirectory().resolve("lease-manifest-failure.json")).contains("FAILED"));
        }
    }
}
