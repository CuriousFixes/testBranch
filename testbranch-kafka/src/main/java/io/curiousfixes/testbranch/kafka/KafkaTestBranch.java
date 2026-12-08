package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.ListTopicsOptions;
import org.apache.kafka.common.TopicCollection;
import org.apache.kafka.common.Uuid;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownTopicIdException;
import org.testcontainers.kafka.ConfluentKafkaContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.Consumer;

/** Owns a private broker. Namespaces isolate cooperating tests, not hostile broker clients. */
public final class KafkaTestBranch implements AutoCloseable {
    private final GenericContainer<?> container;
    private final String bootstrapServers;
    private final String containerId;
    private final Duration timeout;
    private final Function<Properties, Admin> adminFactory;
    private final Supplier<String> topicNames;
    private final Consumer<GenericContainer<?>> stop;
    // Provisioning and cleanup serialize on the manager, giving shutdown a single linearization point.
    private final Map<String, Request> requests = new LinkedHashMap<>();
    private final Map<String, KafkaWorkerLease> owned = new LinkedHashMap<>();
    private volatile boolean closing;
    private boolean destroyed;

    private KafkaTestBranch(Builder builder) {
        timeout = builder.operationTimeout;
        adminFactory = builder.adminFactory;
        topicNames = builder.topicNames;
        stop = builder.stop;
        String clusterId = Uuid.randomUuid().toString();
        DockerImageName image = builder.image == null
                ? DockerImageName.parse(DefaultImage.name()).asCompatibleSubstituteFor("apache/kafka")
                : DockerImageName.parse(builder.image);
        var acknowledged = new java.util.concurrent.atomic.AtomicReference<String>();
        container = image.isCompatibleWith(DockerImageName.parse("confluentinc/cp-kafka"))
                ? new ConfluentKafkaContainer(image) {
                    @Override protected void containerIsCreated(String id) { acknowledged.set(id); super.containerIsCreated(id); }
                } : new KafkaContainer(image) {
                    @Override protected void containerIsCreated(String id) { acknowledged.set(id); super.containerIsCreated(id); }
                };
        container.withEnv("CLUSTER_ID", clusterId);
        container.withCreateContainerCmdModifier(command -> io.curiousfixes.testbranch.core.internal.HostPorts.withAvailableRange(
                command.getExposedPorts().length, selected -> command.getHostConfig().withPortBindings(
                        java.util.stream.IntStream.range(0, command.getExposedPorts().length).mapToObj(index ->
                                new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                                        .bindIpAndPortRange("127.0.0.1", selected.first(), selected.last()), command.getExposedPorts()[index])).toList())));
        try {
            builder.configureForTest.accept(container);
            container.start();
            bootstrapServers = container instanceof KafkaContainer apache ? apache.getBootstrapServers()
                    : ((ConfluentKafkaContainer) container).getBootstrapServers();
            try (AdminScope scope = admin()) {
                String actual = scope.client.describeCluster().clusterId().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                if (!clusterId.equals(actual)) throw new KafkaTestBranchException("Broker identity does not match this manager.");
            }
        }
        catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            String id = acknowledged.get();
            var result = new KafkaTestBranchException("Owned Kafka broker did not become ready; acknowledgedContainerId="
                    + Objects.toString(id, "unacknowledged"), failure);
            var details = new LinkedHashMap<String, String>(); details.put("operation", "startup");
            if (id != null) details.put("containerId", id);
            try {
                var path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("kafka-startup", failure, details, List.of());
                result.addSuppressed(new KafkaTestBranchException("Protected startup evidence: " + path));
            } catch (Exception diagnostic) { result.addSuppressed(diagnostic); }
            try { container.stop(); } catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            if (id != null) try {
                var state = container.getDockerClient().inspectContainerCmd(id).exec();
                if (!id.equals(state.getId())) throw new KafkaTestBranchException("Acknowledged broker identity changed.");
                container.getDockerClient().removeContainerCmd(id).withForce(true).withRemoveVolumes(true).exec();
                try { container.getDockerClient().inspectContainerCmd(id).exec();
                    throw new KafkaTestBranchException("Acknowledged broker remains; explicit recovery required: " + id);
                } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
            } catch (com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
            catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            throw result;
        }
        containerId = container.getContainerId();
    }

    public static Builder builder() { return new Builder(); }
    public String containerId() { return containerId; }
    private static final class DefaultImage {
        private static String cached;
        static synchronized String name() {
        if (cached == null) cached = PackagedImage.build();
        return cached;
        }
    }
    public KafkaWorkerLease acquire(String worker, String... topics) {
        return acquireByRequestId(UUID.randomUUID().toString(), worker, topics);
    }

    public synchronized KafkaWorkerLease acquireByRequestId(String id, String worker, String... topics) {
        validate(id, worker, topics);
        if (closing) throw new KafkaTestBranchException("Cannot acquire Kafka resources after shutdown starts.");
        Set<String> logical = new LinkedHashSet<>(Arrays.asList(topics));
        Request previous = requests.get(id);
        if (previous != null) {
            if (!previous.worker.equals(worker) || !previous.topics.equals(logical))
                throw new KafkaTestBranchException("Request ID was already used with different arguments.");
            if (previous.lease == null || previous.failed || previous.lease.isClosed() || previous.lease.isCleanupPending())
                throw new KafkaTestBranchException("Stale acquisition request; use a new request ID.");
            return previous.lease;
        }
        if (requests.size() >= 4096) throw new KafkaTestBranchException("Run request capacity exhausted.");
        Request request = new Request(worker, logical);
        requests.put(id, request); // Atomic reservation precedes every administrative operation.
        Map<String, String> mappings = new LinkedHashMap<>();
        for (String topic : logical) {
            String name = topicNames.get();
            if (mappings.containsValue(name)) {
                request.failed = true;
                throw new KafkaTestBranchException("Physical topic identity collision before provisioning.");
            }
            mappings.put(topic, name);
        }
        KafkaWorkerLease lease = new KafkaWorkerLease(this, id, worker, "tb-lease-" + opaque(),
                bootstrapServers, mappings, "tb-group-" + opaque(), "tb-tx-" + opaque());
        request.lease = lease;
        owned.put(lease.leaseName(), lease); // Includes partially provisioned and ambiguous resources.
        long deadline = System.nanoTime() + timeout.toNanos();
        try (AdminScope scope = admin()) {
            Admin admin = scope.client;
            for (String name : mappings.values()) {
                lease.ambiguousTopics.add(name);
                try {
                    var result = admin.createTopics(List.of(new NewTopic(name, 1, (short) 1)));
                    Uuid topicId = result.topicId(name).get(remaining(deadline), TimeUnit.NANOSECONDS);
                    if (topicId == null || Uuid.ZERO_UUID.equals(topicId))
                        throw new KafkaTestBranchException("Broker returned no topic ID; ownership is ambiguous.");
                    lease.topicIds.put(name, topicId);
                    lease.ambiguousTopics.remove(name);
                } catch (ExecutionException failure) {
                    if (failure.getCause() instanceof TopicExistsException) lease.ambiguousTopics.remove(name);
                    throw failure;
                }
            }
            for (var topic : lease.topicIds.entrySet()) {
                boolean ready = false;
                while (!ready) {
                    try {
                        var metadata = admin.describeTopics(TopicCollection.ofTopicIds(List.of(topic.getValue())))
                                .topicIdValues().get(topic.getValue()).get(remaining(deadline), TimeUnit.NANOSECONDS);
                        if (!metadata.name().equals(topic.getKey())) throw new KafkaTestBranchException("Owned topic identity mismatch.");
                        ready = true;
                    } catch (ExecutionException failure) {
                        if (!(failure.getCause() instanceof UnknownTopicIdException)
                                && !(failure.getCause() instanceof org.apache.kafka.common.errors.UnknownTopicOrPartitionException)) throw failure;
                        TimeUnit.MILLISECONDS.sleep(25);
                    }
                }
            }
            if (closing) throw new KafkaTestBranchException("Kafka provisioning raced with shutdown.");
            return lease;
        } catch (Exception failure) {
            request.failed = true;
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            var result = new KafkaTestBranchException("Kafka acquisition failed; unresolved resources remain tracked. requestId=" + id, failure);
            try { closeLease(lease); } catch (RuntimeException cleanup) { result.addSuppressed(cleanup); }
            throw result;
        }
    }

    synchronized void closeLease(KafkaWorkerLease lease) {
        if (lease.isClosed()) return;
        if (owned.get(lease.leaseName()) != lease) throw new KafkaTestBranchException("Lease is not owned by this manager.");
        lease.markCleanupStarted();
        var failures = new ArrayList<Exception>();
        long deadline = System.nanoTime() + timeout.toNanos();
        try (AdminScope scope = admin()) {
            Admin admin = scope.client;
            for (var topic : new ArrayList<>(lease.topicIds.entrySet())) {
                try {
                    // Immutable IDs prevent deleting same-name replacements, including delete-response loss races.
                    try {
                        admin.deleteTopics(TopicCollection.ofTopicIds(List.of(topic.getValue())))
                                .topicIdValues().get(topic.getValue()).get(remaining(deadline), TimeUnit.NANOSECONDS);
                    } catch (ExecutionException failure) {
                        if (failure.getCause() instanceof UnknownTopicIdException) {
                            lease.topicIds.remove(topic.getKey()); continue;
                        }
                        throw failure;
                    }
                    verifyDeleted(admin, topic.getValue(), deadline);
                    lease.topicIds.remove(topic.getKey());
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                    failures.add(failure);
                }
            }
        } catch (RuntimeException failure) {
            failures.add(failure);
        }
        if (!failures.isEmpty() || !lease.ambiguousTopics.isEmpty()) {
            lease.markCleanupFailed();
            var result = new KafkaTestBranchException("Kafka cleanup pending; retry close() or destroy the owned broker. requestId="
                    + lease.requestId() + ", ambiguous=" + lease.ambiguousTopics.size(), failures.isEmpty() ? null : failures.get(0));
            for (int index = 1; index < failures.size(); index++) result.addSuppressed(failures.get(index));
            throw result;
        }
        owned.remove(lease.leaseName());
        lease.markCleaned();
    }

    /** Requests whose resource cleanup is unverified. Does not expose credentials. */
    public synchronized Set<String> unresolvedRequestIds() {
        Set<String> result = new LinkedHashSet<>();
        owned.values().forEach(lease -> result.add(lease.requestId()));
        return Set.copyOf(result);
    }

    @Override public void close() {
        closing = true;
        synchronized (this) {
        if (destroyed) return;
        // Destroying our entire private broker also resolves uncertain administrative outcomes.
        try {
            String brokerId = containerId;
            if (container.getContainerId() == null) {
                try { container.getDockerClient().removeContainerCmd(containerId).withForce(true).withRemoveVolumes(true).exec(); }
                catch (com.github.dockerjava.api.exception.NotFoundException alreadyRemoved) { }
            }
            stop.accept(container);
            if (brokerId != null) {
                try {
                    container.getDockerClient().inspectContainerCmd(brokerId).exec();
                    throw new KafkaTestBranchException("Owned broker still exists after stop.");
                } catch (com.github.dockerjava.api.exception.NotFoundException verifiedDestroyed) { }
            }
            destroyed = true;
            owned.values().forEach(KafkaWorkerLease::markCleaned);
            owned.clear();
        } catch (RuntimeException failure) {
            owned.values().forEach(KafkaWorkerLease::markCleanupFailed);
            throw new KafkaTestBranchException("Broker destruction failed; ownership retained for retry.", failure);
        }
        }
    }

    private long remaining(long deadline) throws java.util.concurrent.TimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new java.util.concurrent.TimeoutException("Kafka operation deadline expired.");
        return nanos;
    }
    private void verifyDeleted(Admin admin, Uuid id, long deadline) throws Exception {
        while (true) {
            // Metadata by ID can hit Kafka's zero-ID decoder while a deletion propagates.
            // List the private broker's complete metadata and compare immutable IDs instead;
            // names never authorize deletion, and invalid/incomplete identities cannot prove absence.
            var topics = admin.listTopics(new ListTopicsOptions().listInternal(true)).listings()
                    .get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (topics.stream().anyMatch(topic -> topic.topicId() == null || Uuid.ZERO_UUID.equals(topic.topicId())))
                throw new KafkaTestBranchException("Kafka metadata snapshot contains an unidentified topic; cleanup remains pending.");
            if (topics.stream().noneMatch(topic -> id.equals(topic.topicId()))) return;
            TimeUnit.MILLISECONDS.sleep(Math.min(25, Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining(deadline)))));
        }
    }
    private final class AdminScope implements AutoCloseable {
        final Admin client;
        AdminScope(Admin client) { this.client = client; }
        @Override public void close() { client.close(timeout); }
    }
    private AdminScope admin() {
        Properties properties = new Properties();
        properties.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        properties.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) timeout.toMillis());
        properties.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, (int) timeout.toMillis());
        return new AdminScope(adminFactory.apply(properties));
    }
    private static void validate(String id, String worker, String[] topics) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}")) throw new KafkaTestBranchException("Invalid Kafka request ID.");
        if (worker == null || worker.isBlank()) throw new KafkaTestBranchException("Worker name is required.");
        if (topics == null || topics.length == 0 || topics.length > 256) throw new KafkaTestBranchException("Supply 1-256 logical topics.");
        Set<String> seen = new HashSet<>();
        for (String topic : topics)
            if (topic == null || topic.isBlank() || !seen.add(topic)) throw new KafkaTestBranchException("Logical topics must be nonblank and distinct.");
    }
    private static String opaque() { return UUID.randomUUID().toString().replace("-", ""); }
    private static final class Request {
        final String worker;
        final Set<String> topics;
        KafkaWorkerLease lease;
        boolean failed;
        Request(String worker, Set<String> topics) { this.worker = worker; this.topics = Set.copyOf(topics); }
    }
    public static final class Builder {
        private String image;
        private Duration operationTimeout = Duration.ofSeconds(30);
        private Function<Properties, Admin> adminFactory = Admin::create;
        private Supplier<String> topicNames = () -> "tb-topic-" + opaque();
        private Consumer<GenericContainer<?>> stop = GenericContainer::stop;
        private Consumer<GenericContainer<?>> configureForTest = container -> { };
        public Builder image(String image) { this.image = Objects.requireNonNull(image); return this; }
        public Builder operationTimeout(Duration timeout) {
            Objects.requireNonNull(timeout);
            if (timeout.toMillis() < 1 || timeout.toMillis() > Integer.MAX_VALUE) throw new IllegalArgumentException("operationTimeout must be 1..2147483647 milliseconds.");
            operationTimeout = timeout;
            return this;
        }
        // Package-private fault seams; never a public arbitrary-resource management API.
        Builder adminFactory(Function<Properties, Admin> factory) { adminFactory = factory; return this; }
        Builder topicNames(Supplier<String> names) { topicNames = names; return this; }
        Builder stop(Consumer<GenericContainer<?>> action) { stop = action; return this; }
        Builder configureForTest(Consumer<GenericContainer<?>> action) { configureForTest = Objects.requireNonNull(action); return this; }
        public KafkaTestBranch start() { return new KafkaTestBranch(this); }
    }
}
