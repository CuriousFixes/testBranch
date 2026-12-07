package io.curiousfixes.testbranch.redis;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.LogContainerCmd;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Existing provider API, real owned Redis and a controlled protocol failure; only optional Docker logs are blocked. */
class RedisDiagnosticBlockingIT {
    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }
    private static final class BlockedLogsContainer extends GenericContainer<BlockedLogsContainer> {
        private final int endpoint;
        private final CountDownLatch entered, release;
        private final AtomicReference<String> identity;
        private final AtomicReference<List<String>> volumes;
        private boolean ready;
        BlockedLogsContainer(String image, int endpoint, CountDownLatch entered, CountDownLatch release, AtomicReference<String> identity, AtomicReference<List<String>> volumes) {
            super(image); this.endpoint = endpoint; this.entered = entered; this.release = release; this.identity = identity; this.volumes = volumes;
        }
        @Override public void start() {
            super.start(); identity.set(getContainerId());
            var info = getContainerInfo();
            volumes.set(info.getMounts().stream().map(m -> m.getName()).filter(Objects::nonNull).toList());
            var evidence = new Properties(); evidence.setProperty("containerId", getContainerId()); evidence.setProperty("imageId", info.getImageId());
            evidence.setProperty("created", info.getCreated()); evidence.setProperty("startedAt", info.getState().getStartedAt());
            evidence.setProperty("volumes", String.join(",", volumes.get()));
            try (var out = Files.newBufferedWriter(Path.of("target/blocked-log-owned.properties"))) { evidence.store(out, "Controlled owned-container identity before teardown; no credentials"); }
            catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
            ready = true;
        }
        @Override public Integer getMappedPort(int port) { return ready && port == 6379 ? endpoint : super.getMappedPort(port); }
        @Override public DockerClient getDockerClient() {
            DockerClient actual = super.getDockerClient();
            return (DockerClient) java.lang.reflect.Proxy.newProxyInstance(DockerClient.class.getClassLoader(), new Class<?>[]{DockerClient.class}, (proxy, method, args) -> {
                Object value = invoke(actual, method, args);
                if (!ready || !method.getName().equals("logContainerCmd")) return value;
                return java.lang.reflect.Proxy.newProxyInstance(LogContainerCmd.class.getClassLoader(), new Class<?>[]{LogContainerCmd.class}, (command, operation, parameters) -> {
                    if (operation.getName().equals("exec")) {
                        entered.countDown();
                        if (!release.await(20, TimeUnit.SECONDS)) throw new java.io.IOException("Controlled optional-log gate expired");
                    }
                    Object result = invoke(value, operation, parameters);
                    return result == value ? command : result;
                });
            });
        }
    }
    @Test void optionalDockerLogCollectionCannotHoldFailedAcquisitionAndCleanup() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var identity = new AtomicReference<String>();
        var volumes = new AtomicReference<List<String>>(List.of());
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var endpoint = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); var tasks = Executors.newFixedThreadPool(2);
             var owner = RedisTestBranch.builder().containers(image -> new BlockedLogsContainer(image, endpoint.getLocalPort(), entered, release, identity, volumes)).start()) {
            endpoint.setSoTimeout(15000);
            var reply = tasks.submit(() -> {
                try (var socket = endpoint.accept()) {
                    socket.setSoTimeout(15000); assertTrue(socket.getInputStream().read() >= 0);
                    socket.getOutputStream().write(5); socket.getOutputStream().flush();
                    while (socket.getInputStream().read() != -1) { }
                }
                return true;
            });
            var failed = tasks.submit(() -> assertThrows(RedisTestBranchException.class, () -> owner.acquire("blocked-diagnostic")));
            try {
                assertTrue(entered.await(20, TimeUnit.SECONDS), "Optional log path must execute");
                var failure = failed.get(5, TimeUnit.SECONDS);
                assertTrue(failure.getMessage().contains("Redis acquisition failed"));
                assertTrue(owner.unresolvedRequestIds().isEmpty(), "Failed owned resource must finish cleanup while logs remain blocked");
                assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(identity.get()).exec());
            } finally {
                release.countDown();
                failed.get(15, TimeUnit.SECONDS); owner.close();
                if (identity.get() != null) assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(identity.get()).exec());
                for (String volume : volumes.get()) assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
                var evidence = new Properties(); Path file = Path.of("target/blocked-log-owned.properties");
                try (var input = Files.newBufferedReader(file)) { evidence.load(input); }
                evidence.setProperty("containerAbsent", "true"); evidence.setProperty("volumesAbsent", "true");
                try (var output = Files.newBufferedWriter(file)) { evidence.store(output, "Exact controlled ownership cleanup verified"); }
            }
            assertTrue(reply.get(5, TimeUnit.SECONDS));
        } finally { release.countDown(); }
    }
}
