package io.curiousfixes.testbranch.redis;

import com.github.dockerjava.api.exception.NotFoundException;
import io.lettuce.core.*;
import io.lettuce.core.api.StatefulRedisConnection;
import org.testcontainers.containers.GenericContainer;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/** Dedicated-container isolation. All lifecycle transitions serialize on this manager. */
public final class RedisTestBranch implements AutoCloseable {
    private final String image;
    private final Duration timeout;
    private final Duration startupTimeout;
    private final Function<String, GenericContainer<?>> containers;
    private final Consumer<GenericContainer<?>> stop;
    private final Map<String, Resource> requests = new LinkedHashMap<>();
    private volatile boolean closing;

    private RedisTestBranch(Builder builder) {
        image = builder.image == null ? DefaultImage.name() : builder.image; timeout = builder.operationTimeout;
        startupTimeout = builder.startupTimeout;
        containers = builder.containers; stop = builder.stop;
    }
    public static Builder builder() { return new Builder(); }
    private static final class DefaultImage {
        private static String cached;
        static synchronized String name() {
        if (cached == null) cached = PackagedImage.build();
        return cached;
        }
    }
    public RedisWorkerLease acquire(String worker) { return acquireByRequestId(UUID.randomUUID().toString(), worker); }

    public synchronized RedisWorkerLease acquireByRequestId(String id, String worker) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}")) throw new RedisTestBranchException("Invalid Redis request ID.");
        if (worker == null || worker.isBlank()) throw new RedisTestBranchException("Worker name is required.");
        if (closing) throw new RedisTestBranchException("Cannot acquire Redis resources after shutdown starts.");
        Resource previous = requests.get(id);
        if (previous != null) {
            if (!previous.worker.equals(worker)) throw new RedisTestBranchException("Request ID belongs to another worker.");
            if (previous.failed || previous.cleaned || previous.lease == null || previous.lease.isCleanupPending())
                throw new RedisTestBranchException("Stale Redis acquisition request; use a new request ID.");
            return previous.lease;
        }
        if (requests.size() >= 4096) throw new RedisTestBranchException("Run request capacity exhausted.");
        Resource resource = new Resource(worker);
        requests.put(id, resource); // Reservation precedes container/client creation.
        try {
            resource.container = containers.apply(image).withExposedPorts(6379)
                    .withStartupAttempts(1).withStartupTimeout(startupTimeout)
                    .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                            Arrays.stream(command.getExposedPorts()).map(port -> new com.github.dockerjava.api.model.PortBinding(
                                    com.github.dockerjava.api.model.Ports.Binding.bindIp("127.0.0.1"), port)).toList()));
            resource.container.start();
            resource.containerId = resource.container.getContainerId();
            RedisURI uri = RedisURI.builder().withHost(resource.container.getHost())
                    .withPort(resource.container.getMappedPort(6379)).withTimeout(timeout).build();
            resource.capture = new HandshakeCapture();
            resource.resources = io.lettuce.core.resource.DefaultClientResources.builder().nettyCustomizer(resource.capture).build();
            resource.client = RedisClient.create(resource.resources, uri);
            resource.client.setDefaultTimeout(timeout);
            resource.client.setOptions(ClientOptions.builder()
                    .socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                    .timeoutOptions(TimeoutOptions.enabled(timeout)).build());
            resource.connection = resource.client.connect();
            resource.connection.setTimeout(timeout);
            if (!"PONG".equals(resource.connection.sync().ping())) throw new RedisTestBranchException("Redis ping failed.");
            if (resource.connection.sync().info("cluster").contains("cluster_enabled:1"))
                throw new RedisTestBranchException("Redis Cluster is unsupported; dedicated standalone containers are required.");
            resource.lease = new RedisWorkerLease(this, id, worker, "tb-lease-" + UUID.randomUUID(),
                    resource.container, resource.container.getHost(), resource.container.getMappedPort(6379),
                    resource.client, resource.connection);
            if (closing) throw new RedisTestBranchException("Redis provisioning raced with shutdown.");
            return resource.lease;
        } catch (RuntimeException failure) {
            resource.failed = true;
            evidence(resource, id, failure); // Capture the failing channel and exact server before cleanup.
            try { cleanup(resource); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw new RedisTestBranchException("Redis acquisition failed; unresolved resources remain tracked. requestId=" + id, failure);
        }
    }

    synchronized void closeLease(RedisWorkerLease lease) {
        Resource resource = requests.get(lease.requestId());
        if (resource == null || resource.lease != lease) throw new RedisTestBranchException("Lease is not owned by this manager.");
        cleanup(resource);
    }

    private void cleanup(Resource resource) {
        if (resource.cleaned) return;
        if (resource.lease != null) resource.lease.markCleanupStarted();
        RuntimeException failure = null;
        if (!resource.connectionClosed) {
            try { if (resource.connection != null) resource.connection.close(); resource.connectionClosed = true; }
            catch (RuntimeException e) { failure = e; }
        }
        if (!resource.clientClosed) {
            try { if (resource.client != null) resource.client.shutdown(Duration.ZERO, timeout); resource.clientClosed = true; }
            catch (RuntimeException e) { if (failure == null) failure = e; else failure.addSuppressed(e); }
        }
        if (!resource.resourcesClosed) {
            try {
                if (resource.resources != null) resource.resources.shutdown(0, timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)
                        .get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
                resource.resourcesClosed = true;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                var shutdownFailure = new RedisTestBranchException("Redis client-resource shutdown pending.", e);
                if (failure == null) failure = shutdownFailure; else failure.addSuppressed(shutdownFailure);
            }
        }
        if (failure != null) evidence(resource, "cleanup", failure);
        if (!resource.containerDestroyed) {
            try {
                if (resource.container != null) {
                    if (resource.containerId == null) resource.containerId = resource.container.getContainerId();
                    if (resource.container.getContainerId() == null && resource.containerId != null) {
                        try { resource.container.getDockerClient().removeContainerCmd(resource.containerId).withForce(true).exec(); }
                        catch (NotFoundException alreadyRemoved) { }
                    }
                    stop.accept(resource.container);
                    if (resource.containerId != null) {
                        try {
                            resource.container.getDockerClient().inspectContainerCmd(resource.containerId).exec();
                            throw new RedisTestBranchException("Redis container still exists after stop.");
                        } catch (NotFoundException verifiedRemoved) { /* Verified destruction. */ }
                    }
                }
                resource.containerDestroyed = true;
            } catch (RuntimeException e) {
                evidence(resource, "container-cleanup", e);
                if (failure == null) failure = e; else failure.addSuppressed(e);
            }
        }
        if (failure != null) {
            if (resource.lease != null) resource.lease.markCleanupFailed();
            throw new RedisTestBranchException("Redis cleanup pending; ownership retained for retry.", failure);
        }
        resource.cleaned = true;
        if (resource.lease != null) resource.lease.markCleaned();
    }

    private void evidence(Resource resource, String operation, Throwable failure) {
        var details = new LinkedHashMap<String, String>();
        details.put("operation", operation);
        if (resource.capture != null) details.putAll(resource.capture.snapshot());
        try {
            String id = resource.containerId;
            if (id == null && resource.container != null) id = resource.container.getContainerId();
            if (id != null) {
                var state = resource.container.getDockerClient().inspectContainerCmd(id).exec();
                details.put("containerId", state.getId()); details.put("imageId", state.getImageId());
                details.put("state", state.getState().getStatus()); details.put("startedAt", state.getState().getStartedAt());
                details.put("publishedPorts", state.getNetworkSettings().getPorts().toString());
            }
        } catch (RuntimeException inspection) { failure.addSuppressed(inspection); }
        try {
            var path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("redis", failure, details, List.of());
            failure.addSuppressed(new RedisTestBranchException("Protected pre-teardown failure evidence: " + path));
        } catch (Exception diagnostic) { failure.addSuppressed(diagnostic); }
    }

    public synchronized Set<String> unresolvedRequestIds() {
        Set<String> ids = new LinkedHashSet<>();
        requests.forEach((id, resource) -> { if (!resource.cleaned) ids.add(id); });
        return Set.copyOf(ids);
    }
    /** Owned container IDs for diagnostics/recovery; never inferred from display names. */
    public synchronized Map<String,String> unresolvedContainers() {
        Map<String,String> containers = new LinkedHashMap<>();
        requests.forEach((id, resource) -> {
            if (!resource.cleaned) {
                String containerId = resource.containerId;
                if (containerId == null && resource.container != null) containerId = resource.container.getContainerId();
                containers.put(id, containerId == null ? "unknown" : containerId);
            }
        });
        return Map.copyOf(containers);
    }
    @Override public void close() {
        closing = true;
        synchronized (this) {
            RuntimeException first = null;
            for (Resource resource : requests.values()) {
                try { cleanup(resource); }
                catch (RuntimeException failure) { if (first == null) first = failure; else first.addSuppressed(failure); }
            }
            if (first != null) throw first;
        }
    }
    private static final class Resource {
        final String worker;
        GenericContainer<?> container;
        String containerId;
        RedisClient client;
        io.lettuce.core.resource.DefaultClientResources resources;
        HandshakeCapture capture;
        StatefulRedisConnection<String, String> connection;
        RedisWorkerLease lease;
        boolean failed, cleaned, connectionClosed, clientClosed, resourcesClosed, containerDestroyed;
        Resource(String worker) { this.worker = worker; }
    }
    public static final class Builder {
        private String image;
        private Duration operationTimeout = Duration.ofSeconds(10);
        private Duration startupTimeout = Duration.ofSeconds(30);
        private Function<String, GenericContainer<?>> containers = GenericContainer::new;
        private Consumer<GenericContainer<?>> stop = GenericContainer::stop;
        public Builder image(String image) { this.image = Objects.requireNonNull(image); return this; }
        public Builder operationTimeout(Duration timeout) {
            Objects.requireNonNull(timeout);
            if (timeout.toMillis() < 1 || timeout.toMillis() > Integer.MAX_VALUE) throw new IllegalArgumentException("Timeout out of range.");
            operationTimeout = timeout; return this;
        }
        Builder containers(Function<String, GenericContainer<?>> factory) { containers = factory; return this; }
        public Builder startupTimeout(Duration timeout) {
            if (Objects.requireNonNull(timeout).toMillis() < 1) throw new IllegalArgumentException("Startup timeout must be positive.");
            startupTimeout = timeout; return this;
        }
        Builder stop(Consumer<GenericContainer<?>> action) { stop = action; return this; }
        public RedisTestBranch start() { return new RedisTestBranch(this); }
    }
}
