package io.curiousfixes.testbranch.redis;

import io.lettuce.core.RedisCommandTimeoutException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class RedisOwnershipIT {
    @Test void cleanupWithALostTestcontainersHandleAlsoRemovesItsOwnedAnonymousVolume() throws Exception {
        var docker = org.testcontainers.DockerClientFactory.instance().client(); var loseHandle = new AtomicBoolean();
        try (var peerOwner = RedisTestBranch.builder().start(); var peer = peerOwner.acquire("volume-peer");
             var branch = RedisTestBranch.builder().stop(container -> {
                 if (loseHandle.getAndSet(false)) {
                     try { var field = GenericContainer.class.getDeclaredField("containerId"); field.setAccessible(true); field.set(container, null); }
                     catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                     throw new IllegalStateException("Docker removal failed after Testcontainers cleared its handle");
                 }
                 container.stop();
             }).start(); var lease = branch.acquire("lost-handle-volume")) {
            var owned = docker.inspectContainerCmd(lease.containerId()).exec();
            var mount = owned.getMounts().stream().filter(item -> "/data".equals(item.getDestination().getPath())).findFirst().orElseThrow();
            String volume = mount.getName(); assertTrue(volume.matches("[a-f0-9]{64}"));
            var original = docker.inspectVolumeCmd(volume).exec();
            Object created = original.getRawValues().get("CreatedAt"); assertNotNull(created, "Require a volume incarnation before recovery");
            var ledger = new Properties(); ledger.setProperty("containerId", owned.getId()); ledger.setProperty("imageId", owned.getImageId());
            ledger.setProperty("containerCreated", owned.getCreated()); ledger.setProperty("daemonId", docker.infoCmd().exec().getId());
            ledger.setProperty("observedAt", java.time.Instant.now().toString());
            ledger.setProperty("creatorSession", owned.getConfig().getLabels().get("org.testcontainers.sessionId"));
            ledger.setProperty("volume", volume); ledger.setProperty("volumeCreated", created.toString());
            ledger.setProperty("volumeDriver", original.getDriver()); ledger.setProperty("volumeMountpoint", original.getMountpoint());
            try {
                loseHandle.set(true); assertThrows(RedisTestBranchException.class, lease::close);
                assertTrue(lease.isCleanupPending()); assertTrue(branch.unresolvedRequestIds().contains(lease.requestId()));
                lease.close(); lease.close(); assertTrue(lease.isClosed());
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(owned.getId()).exec());
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
                ledger.setProperty("volumeRemovedWithContainer", "true");
            } finally {
                branch.close();
                // Negative controls may expose a leaked volume. Recovery uses its captured owned-container mount
                // and exact volume incarnation, never a name/prefix guess, and never forces removal of an in-use volume.
                try {
                    var remaining = docker.inspectVolumeCmd(volume).exec();
                    assertEquals(created, remaining.getRawValues().get("CreatedAt"));
                    assertEquals(original.getDriver(), remaining.getDriver()); assertEquals(original.getMountpoint(), remaining.getMountpoint());
                    assertEquals(original.getLabels(), remaining.getLabels()); assertEquals(original.getOptions(), remaining.getOptions());
                    assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(owned.getId()).exec());
                    docker.removeVolumeCmd(volume).exec(); ledger.setProperty("explicitOwnedVolumeRecovery", "true");
                } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
                try (var output = java.nio.file.Files.newOutputStream(java.nio.file.Path.of("target/lost-handle-volume.properties"))) {
                    ledger.store(output, "Owned mount provenance and incarnation verified; no credentials");
                }
                assertEquals("PONG", peer.connection().sync().ping());
            }
        }
    }
    @Test void clusterEnabledServerIsRejectedAndItsOwnedContainerIsRemoved() {
        try (var branch = RedisTestBranch.builder().containers(image -> new GenericContainer<>(image)
                .withCommand("redis-server", "--cluster-enabled", "yes")).start()) {
            var failure = assertThrows(RedisTestBranchException.class, () -> branch.acquire("unsupported-cluster"));
            assertTrue(failure.getCause().getMessage().contains("Redis Cluster is unsupported"));
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        }
    }
    private static class TestContainer extends GenericContainer<TestContainer> {
        TestContainer(String image) { super(image); }
    }
    @Test void failedStopIsRetainedAfterClientClosureAndRetriedByManager() {
        AtomicInteger stops = new AtomicInteger();
        var branch = RedisTestBranch.builder().stop(container -> {
            if (stops.incrementAndGet() == 1) throw new IllegalStateException("Docker stop unavailable");
            container.stop();
        }).start();
        try {
            var lease = branch.acquire("duplicate");
            assertThrows(RedisTestBranchException.class, lease::close);
            assertFalse(lease.connection().isOpen());
            assertFalse(lease.isClosed());
            assertTrue(lease.isCleanupPending());
            assertEquals(Set.of(lease.requestId()), branch.unresolvedRequestIds());
            branch.close();
            assertTrue(lease.isClosed());
            assertTrue(branch.unresolvedRequestIds().isEmpty());
            branch.close();
            assertEquals(2, stops.get());
        } finally { branch.close(); }
    }

    @Test void failedManagerShutdownCanBeRetriedAndRejectsAcquisition() {
        AtomicBoolean fail = new AtomicBoolean(true);
        var branch = RedisTestBranch.builder().stop(container -> {
            if (fail.getAndSet(false)) throw new IllegalStateException("stop failure");
            container.stop();
        }).start();
        try {
            var lease = branch.acquire("worker");
            assertThrows(RedisTestBranchException.class, branch::close);
            assertFalse(lease.isClosed());
            assertThrows(RedisTestBranchException.class, () -> branch.acquire("after-shutdown"));
            branch.close();
            assertTrue(lease.isClosed());
        } finally { branch.close(); }
    }

    @Test void partialStartupFailureRetainsContainerUntilStopSucceeds() {
        AtomicInteger stops = new AtomicInteger();
        var branch = RedisTestBranch.builder().containers(image -> new TestContainer(image) {
            @Override public void start() { super.start(); throw new IllegalStateException("post-start failure"); }
        }).stop(container -> {
            if (stops.incrementAndGet() == 1) throw new IllegalStateException("cleanup unavailable");
            container.stop();
        }).start();
        try {
            assertThrows(RedisTestBranchException.class, () -> branch.acquireByRequestId("partial", "worker"));
            assertEquals(Set.of("partial"), branch.unresolvedRequestIds());
            assertThrows(RedisTestBranchException.class, () -> branch.acquireByRequestId("partial", "worker"));
            branch.close();
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        } finally { branch.close(); }
    }

    @Test void concurrentDuplicateRequestIsIdempotentAndDistinctRequestsWithSameNameAreIndependent() throws Exception {
        try (var branch = RedisTestBranch.builder().start(); var executor = Executors.newFixedThreadPool(8)) {
            List<Future<RedisWorkerLease>> futures = new ArrayList<>();
            for (int n = 0; n < 8; n++) futures.add(executor.submit(() -> branch.acquireByRequestId("same", "duplicate")));
            var first = futures.getFirst().get(30, TimeUnit.SECONDS);
            for (var future : futures) assertSame(first, future.get(30, TimeUnit.SECONDS));
            futures.clear();
            for (int n = 0; n < 4; n++) futures.add(executor.submit(() -> branch.acquire("duplicate")));
            Set<String> containers = new HashSet<>();
            for (var future : futures) {
                var lease = future.get(30, TimeUnit.SECONDS);
                assertTrue(containers.add(lease.container().getContainerId()));
                lease.connection().sync().set("same-key", lease.requestId());
            }
            assertEquals(0L, first.connection().sync().exists("same-key"));
            first.close();
            assertThrows(RedisTestBranchException.class, () -> branch.acquireByRequestId("same", "duplicate"));
        }
    }

    @Test void commandTimeoutBoundsBlockedRedisCommandWithoutServerIdleTimeoutConfiguration() {
        try (var branch = RedisTestBranch.builder().operationTimeout(Duration.ofMillis(500)).start();
             var lease = branch.acquire("timeout")) {
            assertEquals("0", lease.connection().sync().configGet("timeout").get("timeout"));
            long start = System.nanoTime();
            assertThrows(RedisCommandTimeoutException.class, () -> lease.connection().sync().blpop(0, "never-present"));
            assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(3)) < 0);
        }
    }

    @Test void shutdownDuringProvisioningCompensatesBeforeReturning() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
        var branch = RedisTestBranch.builder().containers(image -> new TestContainer(image) {
            @Override public void start() {
                super.start(); entered.countDown();
                try { if (!resume.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("barrier timed out"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }
        }).start();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var acquire = executor.submit(() -> branch.acquire("racing"));
            assertTrue(entered.await(20, TimeUnit.SECONDS));
            var closeStarted = new CountDownLatch(1);
            var shutdown = executor.submit(() -> { closeStarted.countDown(); branch.close(); });
            assertTrue(closeStarted.await(5, TimeUnit.SECONDS));
            resume.countDown();
            try { assertTrue(acquire.get(30, TimeUnit.SECONDS).isClosed() || !shutdown.isDone()); }
            catch (ExecutionException e) { assertInstanceOf(RedisTestBranchException.class, e.getCause()); }
            shutdown.get(30, TimeUnit.SECONDS);
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        } finally { resume.countDown(); branch.close(); }
    }
}
