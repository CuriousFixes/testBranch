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
    private final Consumer<com.github.dockerjava.api.command.CreateContainerCmd> portBindings;
    private final Map<String, Resource> requests = new LinkedHashMap<>();
    private volatile boolean closing;

    private RedisTestBranch(Builder builder) {
        image = builder.image == null ? DefaultImage.name() : builder.image; timeout = builder.operationTimeout;
        startupTimeout = builder.startupTimeout;
        containers = builder.containers; stop = builder.stop; portBindings = builder.portBindings;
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
            resource.container = (containers == null ? new CreatedRedisContainer(image, createdId -> resource.containerId = createdId)
                    : containers.apply(image)).withExposedPorts(6379)
                    .withStartupAttempts(1).withStartupTimeout(startupTimeout)
                    .withCreateContainerCmdModifier(portBindings)
                    .withCreateContainerCmdModifier(command -> resource.createSubmitted = true);
            resource.container.start();
            resource.containerId = resource.container.getContainerId();
            resource.expectedRunId = insideRunId(resource.container);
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
            resource.actualRunId = runId(resource.connection.sync().info("server"));
            if (!resource.expectedRunId.equals(resource.actualRunId))
                throw new RedisTestBranchException("Redis server identity mismatch; endpoint did not reach the owned server.");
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
            var result = new RedisTestBranchException("Redis acquisition failed; unresolved resources remain tracked. requestId=" + id, failure);
            result.addSuppressed(evidence(resource, id, failure));
            try { cleanup(resource); } catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            throw result;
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
        RedisTestBranchException failure = null;
        if (!resource.connectionClosed) {
            try { if (resource.connection != null) resource.connection.close(); resource.connectionClosed = true; }
            catch (RuntimeException e) { failure = cleanupFailure(failure, e); }
        }
        if (!resource.clientClosed) {
            try { if (resource.client != null) resource.client.shutdown(Duration.ZERO, timeout); resource.clientClosed = true; }
            catch (RuntimeException e) { failure = cleanupFailure(failure, e); }
        }
        if (!resource.resourcesClosed) {
            try {
                if (resource.resources != null) resource.resources.shutdown(0, timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)
                        .get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
                resource.resourcesClosed = true;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                var shutdownFailure = new RedisTestBranchException("Redis client-resource shutdown pending.", e);
                failure = cleanupFailure(failure, shutdownFailure);
            }
        }
        if (failure != null) failure.addSuppressed(evidence(resource, "cleanup", failure.getCause()));
        if (!resource.containerDestroyed) {
            try {
                if (resource.container != null) {
                    if (resource.containerId == null) resource.containerId = resource.container.getContainerId();
                    if (resource.createSubmitted && resource.containerId == null)
                        throw new RedisTestBranchException("Docker creation outcome is unacknowledged; ownership remains unresolved for explicit recovery.");
                    if (resource.container.getContainerId() == null && resource.containerId != null) {
                        try { resource.container.getDockerClient().removeContainerCmd(resource.containerId).withForce(true).withRemoveVolumes(true).exec(); }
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
                failure = cleanupFailure(failure, e);
                failure.addSuppressed(evidence(resource, "container-cleanup", e));
            }
        }
        if (failure != null) {
            if (resource.lease != null) resource.lease.markCleanupFailed();
            throw failure;
        }
        resource.cleaned = true;
        if (resource.lease != null) resource.lease.markCleaned();
    }

    private static RedisTestBranchException cleanupFailure(RedisTestBranchException aggregate, RuntimeException cause) {
        if (aggregate == null) return new RedisTestBranchException("Redis cleanup pending; ownership retained for retry.", cause);
        aggregate.addSuppressed(cause); return aggregate;
    }

    private RuntimeException evidence(Resource resource, String operation, Throwable failure) {
        try { return capturedEvidence(resource, operation, failure); }
        catch (Throwable unavailable) {
            String type = unavailable.getClass().getName();
            return new RedisTestBranchException("Protected provider diagnostics unavailable; causeType=" + type.substring(0, Math.min(256, type.length())));
        }
    }

    private RuntimeException capturedEvidence(Resource resource, String operation, Throwable failure) {
        var details = new LinkedHashMap<String, String>();
        details.put("operation", operation);
        if (image.matches("sha256:[a-f0-9]{64}")) details.put("imageId", image);
        if (resource.createSubmitted && resource.containerId == null) details.put("state", "creation-outcome-unacknowledged");
        if (resource.expectedRunId != null) details.put("expectedRedisRunId", resource.expectedRunId);
        if (resource.actualRunId != null) details.put("actualRedisRunId", resource.actualRunId);
        if (resource.capture != null) details.putAll(resource.capture.snapshot());
        try {
            String id = resource.containerId;
            if (id == null && resource.container != null) id = resource.container.getContainerId();
            if (id != null) {
                details.put("containerId", id);
                // Testcontainers' completed-start snapshot is a local field read. Label its age explicitly.
                var state = resource.container.getContainerInfo();
                details.put("metadataSource", "startup snapshot; not refreshed at failure");
                if (state != null) {
                details.put("containerId", state.getId()); details.put("imageId", state.getImageId());
                details.put("state", state.getState().getStatus()); details.put("startedAt", state.getState().getStartedAt());
                details.put("publishedPorts", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                        state.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
                }
            }
        } catch (NotFoundException verifiedAbsent) { details.put("state", "absent-after-startup-compensation"); }
        catch (Throwable inspection) { details.put("metadataSource", "startup snapshot unavailable; causeType=" + inspection.getClass().getName()); }
        try {
            var collector = resource.container == null ? null : optionalEvidence(resource.container.getDockerClient(), timeout.toMillis());
            var path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("redis", failure, details, List.of(), collector);
            return new RedisTestBranchException("Protected pre-teardown failure evidence: " + path);
        } catch (Exception diagnostic) {
            String summary = io.curiousfixes.testbranch.core.internal.ThrowableSnapshot.capture(diagnostic, List.of()).toString();
            return new RedisTestBranchException("Protected provider diagnostics unavailable: " + summary.substring(0, Math.min(2048, summary.length())));
        }
    }

    private static io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.Enricher optionalEvidence(
            com.github.dockerjava.api.DockerClient client, long timeoutMillis) {
        // Capture only the Docker client and a scalar, never the resource, manager or original failure.
        return id -> {
            var details = new LinkedHashMap<String, String>();
            try {
                var state = client.inspectContainerCmd(id).exec();
                details.put("containerId", state.getId()); details.put("imageId", state.getImageId());
                details.put("state", state.getState().getStatus()); details.put("startedAt", state.getState().getStartedAt());
                details.put("publishedPorts", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                        state.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
            } catch (NotFoundException absent) { details.put("state", "absent-at-optional-inspection"); }
            var tail = new StringBuffer();
            try (var callback = new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
                @Override public void onNext(com.github.dockerjava.api.model.Frame frame) {
                    String text = new String(frame.getPayload(), java.nio.charset.StandardCharsets.UTF_8);
                    synchronized (tail) { if (tail.length() < 16384) tail.append(text, 0, Math.min(16384 - tail.length(), text.length())); }
                }
            }) {
                client.logContainerCmd(id).withStdOut(true).withStdErr(true).withTail(80).withFollowStream(false).exec(callback);
                if (!callback.awaitCompletion(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS))
                    throw new java.io.IOException("Optional Docker log capture remains incomplete");
            }
            details.put("serverLogs", tail.toString()); return details;
        };
    }

    private String insideRunId(GenericContainer<?> owned) {
        var output = new StringBuilder();
        var command = owned.getDockerClient().execCreateCmd(owned.getContainerId()).withAttachStdout(true).withAttachStderr(true)
                .withCmd("redis-cli", "-h", "127.0.0.1", "-p", "6379", "--raw", "INFO", "server").exec();
        try (var callback = new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
            @Override public void onNext(com.github.dockerjava.api.model.Frame frame) {
                String text = new String(frame.getPayload(), java.nio.charset.StandardCharsets.UTF_8);
                if (output.length() < 16384) output.append(text, 0, Math.min(text.length(), 16384 - output.length()));
            }
        }) {
            owned.getDockerClient().execStartCmd(command.getId()).exec(callback);
            if (!callback.awaitCompletion(startupTimeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
                throw new RedisTestBranchException("Owned Redis identity command exceeded the startup deadline.");
            if (!Long.valueOf(0).equals(owned.getDockerClient().inspectExecCmd(command.getId()).exec().getExitCodeLong()))
                throw new RedisTestBranchException("Owned Redis identity command failed.");
            return runId(output.toString());
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt(); throw new RedisTestBranchException("Interrupted while verifying owned Redis identity.", failure);
        } catch (java.io.IOException failure) { throw new RedisTestBranchException("Cannot verify owned Redis identity.", failure); }
    }
    private static String runId(String info) {
        return info.lines().filter(line -> line.matches("run_id:[a-f0-9]{40}")).map(line -> line.substring(7))
                .findFirst().orElseThrow(() -> new RedisTestBranchException("Redis server identity is unavailable."));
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
        String expectedRunId, actualRunId;
        RedisClient client;
        io.lettuce.core.resource.DefaultClientResources resources;
        HandshakeCapture capture;
        StatefulRedisConnection<String, String> connection;
        RedisWorkerLease lease;
        boolean failed, cleaned, connectionClosed, clientClosed, resourcesClosed, containerDestroyed, createSubmitted;
        Resource(String worker) { this.worker = worker; }
    }
    private static final class CreatedRedisContainer extends GenericContainer<CreatedRedisContainer> {
        private final Consumer<String> created;
        CreatedRedisContainer(String image, Consumer<String> created) { super(image); this.created = created; }
        @Override protected void containerIsCreated(String id) { created.accept(id); super.containerIsCreated(id); }
    }
    public static final class Builder {
        private Consumer<com.github.dockerjava.api.command.CreateContainerCmd> portBindings = command ->
                io.curiousfixes.testbranch.core.internal.HostPorts.withAvailableRange(command.getExposedPorts().length,
                        selected -> command.getHostConfig().withPortBindings(java.util.stream.IntStream.range(0, command.getExposedPorts().length)
                                .mapToObj(index -> new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                                        .bindIpAndPortRange("127.0.0.1", selected.first(), selected.last()), command.getExposedPorts()[index])).toList()));
        Builder portBindings(Consumer<com.github.dockerjava.api.command.CreateContainerCmd> value) {
            portBindings = Objects.requireNonNull(value); return this;
        }
        private String image;
        private Duration operationTimeout = Duration.ofSeconds(10);
        private Duration startupTimeout = Duration.ofSeconds(30);
        private Function<String, GenericContainer<?>> containers;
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
