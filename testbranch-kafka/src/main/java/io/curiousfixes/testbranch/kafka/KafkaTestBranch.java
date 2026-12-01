package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.DeleteTopicsResult;
import org.apache.kafka.clients.admin.NewTopic;
import org.testcontainers.kafka.ConfluentKafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public final class KafkaTestBranch implements AutoCloseable {
    private final ConfluentKafkaContainer container;
    private final String runId;
    private final Duration operationTimeout;
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final Map<String, KafkaWorkerLease> ownedLeases = new LinkedHashMap<>();
    private final ConcurrentMap<String, KafkaWorkerLease> acquiredByRequest = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, KafkaReservation> reservations = new ConcurrentHashMap<>();
    private boolean closed;

    private KafkaTestBranch(Builder builder) {
        this.runId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        this.operationTimeout = builder.operationTimeout;
        this.container = new ConfluentKafkaContainer(builder.image);
        this.container.start();
    }

    public static Builder builder() {
        return new Builder();
    }

    public KafkaWorkerLease acquire(String workerName, String... logicalTopics) {
        return acquireByRequestId(UUID.randomUUID().toString(), workerName, logicalTopics);
    }

    public KafkaWorkerLease acquireByRequestId(String requestId, String workerName, String... logicalTopics) {
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new KafkaTestBranchException("Kafka request ID must contain 1-128 letters, digits, '_' or '-'.");
        }
        KafkaWorkerLease existing = acquiredByRequest.get(requestId);
        if (existing != null) {
            if (!existing.workerName().equals(workerName)
                    || !existing.topicMappings().keySet().equals(java.util.Set.of(logicalTopics))) {
                throw new KafkaTestBranchException("Kafka request ID '" + requestId
                        + "' was already used with a different worker or logical topic set.");
            }
            return existing;
        }
        Objects.requireNonNull(workerName, "workerName");
        if (workerName.isBlank()) {
            throw new KafkaTestBranchException("Worker name must not be blank.");
        }
        if (logicalTopics == null || logicalTopics.length == 0) {
            throw new KafkaTestBranchException("At least one logical Kafka topic is required for worker '"
                    + workerName + "'.");
        }

        lifecycleLock.lock();
        try {
            if (closed) {
                throw new KafkaTestBranchException("Cannot acquire Kafka worker '" + workerName
                        + "' after shutdown has started.");
            }
            if (reservations.putIfAbsent(requestId, new KafkaReservation(requestId, workerName,
                    java.util.Set.of(logicalTopics))) != null) {
                throw new KafkaTestBranchException("Kafka acquisition request '" + requestId
                        + "' is already reserved.");
            }
        } finally {
            lifecycleLock.unlock();
        }

        String opaqueLease = UUID.randomUUID().toString().replace("-", "");
        String leaseName = "tb-lease-" + opaqueLease;
        String consumerGroup = "tb-group-" + leaseName;
        Map<String, String> mappings = new LinkedHashMap<>();
        List<String> topics = new ArrayList<>();
        for (String logicalTopic : logicalTopics) {
            if (logicalTopic == null || logicalTopic.isBlank()) {
                throw new KafkaTestBranchException("Logical Kafka topic names must not be blank.");
            }
            String physicalTopic = "tb-topic-" + opaqueLease + "-" + sanitize(logicalTopic, 36);
            String previous = mappings.putIfAbsent(logicalTopic, physicalTopic);
            if (previous != null) {
                throw new KafkaTestBranchException("Duplicate logical Kafka topic '" + logicalTopic
                        + "' for worker '" + workerName + "'.");
            }
            topics.add(physicalTopic);
        }

        try (Admin admin = admin()) {
            List<NewTopic> newTopics = topics.stream()
                    .map(topic -> new NewTopic(topic, 1, (short) 1))
                    .toList();
            var createResult = admin.createTopics(newTopics);
            createResult.all().get(operationTimeout.toMillis(), TimeUnit.MILLISECONDS);

            long deadline = System.nanoTime() + operationTimeout.toNanos();
            List<String> missing = new ArrayList<>(topics);
            while (!missing.isEmpty()) {
                if (System.nanoTime() >= deadline) {
                    throw new KafkaTestBranchException("Kafka topic metadata did not propagate before timeout. "
                            + "Unverified topics=" + missing + ".");
                }
                try {
                    var described = admin.describeTopics(missing).allTopicNames().get(
                            operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    missing.removeIf(described::containsKey);
                } catch (java.util.concurrent.ExecutionException exception) {
                    if (!(exception.getCause() instanceof org.apache.kafka.common.errors.UnknownTopicOrPartitionException)) {
                        throw exception;
                    }
                }
                if (!missing.isEmpty()) {
                    Thread.sleep(50);
                }
            }

            KafkaWorkerLease lease = new KafkaWorkerLease(
                    this, requestId, workerName, leaseName, container.getBootstrapServers(), mappings,
                    consumerGroup, java.util.Set.copyOf(topics));

            lifecycleLock.lock();
            try {
                if (closed) {
                    lease.close();
                    throw new KafkaTestBranchException("Kafka worker '" + workerName
                            + "' was provisioned during shutdown and was released.");
                }
                ownedLeases.put(leaseName, lease);
                acquiredByRequest.put(requestId, lease);
                reservations.remove(requestId);
            } finally {
                lifecycleLock.unlock();
            }
            return lease;
        } catch (RuntimeException | java.util.concurrent.TimeoutException |
                 java.util.concurrent.ExecutionException |
                 InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            try {
                java.util.Set<String> confirmedOwned = new java.util.LinkedHashSet<>();
                try (Admin verify = admin()) {
                    var described = verify.describeTopics(topics).allTopicNames().get(
                            operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    confirmedOwned.addAll(described.keySet());
                } catch (java.util.concurrent.ExecutionException unknown) {
                    // An ambiguous outcome contributes no confirmed ownership; do not delete anything.
                }
                if (!confirmedOwned.isEmpty()) {
                    try (Admin cleanup = admin()) {
                        cleanup.deleteTopics(new ArrayList<>(confirmedOwned)).all().get(
                                operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    } catch (Exception cleanupException) {
                        if (exception instanceof Exception original) {
                            original.addSuppressed(cleanupException);
                        }
                    }
                }
            } catch (Exception cleanupException) {
                if (exception instanceof Exception original) {
                    original.addSuppressed(cleanupException);
                }
            }
            reservations.remove(requestId);
            if (exception instanceof KafkaTestBranchException kafkaException) {
                throw kafkaException;
            }
            throw new KafkaTestBranchException("Failed to provision Kafka worker '" + workerName
                    + "'. Topics=" + topics + ".", exception);
        }
    }

    void closeLease(KafkaWorkerLease lease) {
        lifecycleLock.lock();
        try {
            KafkaWorkerLease owned = ownedLeases.get(lease.leaseName());
            if (owned != lease) {
                return;
            }
            List<String> topics = new ArrayList<>(owned.topicMappings().values());
            try (Admin admin = admin()) {
                DeleteTopicsResult result = admin.deleteTopics(topics);
                result.all().get(operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
                ownedLeases.remove(owned.leaseName());
                acquiredByRequest.remove(owned.requestId(), owned);
                owned.markCleaned();
            } catch (RuntimeException | InterruptedException |
                     java.util.concurrent.TimeoutException |
                     java.util.concurrent.ExecutionException exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                owned.markCleanupFailed();
                throw new KafkaTestBranchException("Cleanup failed for Kafka worker '"
                        + owned.workerName() + "'. Resource remains tracked and close() can be retried.", exception);
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    @Override
    public void close() {
        lifecycleLock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            KafkaTestBranchException firstFailure = null;
            List<KafkaWorkerLease> snapshot;
            lifecycleLock.lock();
            try {
                snapshot = new ArrayList<>(ownedLeases.values());
            } finally {
                lifecycleLock.unlock();
            }
            for (KafkaWorkerLease lease : snapshot) {
                try {
                    closeLease(lease);
                } catch (KafkaTestBranchException exception) {
                    if (firstFailure == null) {
                        firstFailure = exception;
                    } else {
                        firstFailure.addSuppressed(exception);
                    }
                }
            }
            container.stop();
            if (firstFailure != null) {
                throw firstFailure;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    private Admin admin() {
        Properties properties = new Properties();
        properties.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, container.getBootstrapServers());
        properties.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG,
                Math.max(1_000, (int) operationTimeout.toMillis()));
        properties.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG,
                (int) operationTimeout.toMillis());
        return Admin.create(properties);
    }

    private static String sanitize(String value, int maximumLength) {
        String sanitized = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        if (sanitized.isBlank()) {
            sanitized = "worker";
        }
        if (sanitized.length() > maximumLength) {
            sanitized = sanitized.substring(0, maximumLength);
        }
        return sanitized;
    }

    private record KafkaReservation(String requestId, String workerName,
                                    java.util.Set<String> logicalTopics) {
    }

    public static final class Builder {
        private String image = "confluentinc/cp-kafka:7.7.1";
        private Duration operationTimeout = Duration.ofSeconds(30);

        public Builder image(String image) {
            this.image = Objects.requireNonNull(image);
            return this;
        }

        public Builder operationTimeout(Duration operationTimeout) {
            this.operationTimeout = Objects.requireNonNull(operationTimeout);
            if (operationTimeout.isNegative() || operationTimeout.isZero()) {
                throw new IllegalArgumentException("operationTimeout must be positive.");
            }
            return this;
        }

        public KafkaTestBranch start() {
            return new KafkaTestBranch(this);
        }
    }
}
