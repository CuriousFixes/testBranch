package io.curiousfixes.testbranch.kafka;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class KafkaWorkerLease implements AutoCloseable {
    private final KafkaTestBranch owner;
    private final String requestId;
    private final String workerName;
    private final String leaseName;
    private final String bootstrapServers;
    private final Map<String, String> logicalToPhysicalTopics;
    private final String consumerGroup;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final java.util.Set<String> confirmedTopics;
    private volatile LeaseState leaseState = LeaseState.OPEN;

    KafkaWorkerLease(KafkaTestBranch owner, String requestId, String workerName, String leaseName,
                     String bootstrapServers,
                     Map<String, String> logicalToPhysicalTopics,
                     String consumerGroup,
                     java.util.Set<String> confirmedTopics) {
        this.owner = Objects.requireNonNull(owner);
        this.requestId = Objects.requireNonNull(requestId);
        this.workerName = Objects.requireNonNull(workerName);
        this.leaseName = Objects.requireNonNull(leaseName);
        this.bootstrapServers = Objects.requireNonNull(bootstrapServers);
        this.logicalToPhysicalTopics = Map.copyOf(logicalToPhysicalTopics);
        this.consumerGroup = Objects.requireNonNull(consumerGroup);
        this.confirmedTopics = java.util.Set.copyOf(confirmedTopics);
    }

    public String requestId() {
        return requestId;
    }

    public String workerName() {
        return workerName;
    }

    public String bootstrapServers() {
        return bootstrapServers;
    }

    public String consumerGroup() {
        return consumerGroup;
    }

    public String physicalTopic(String logicalTopic) {
        String physical = logicalToPhysicalTopics.get(logicalTopic);
        if (physical == null) {
            throw new KafkaTestBranchException("Logical Kafka topic '" + logicalTopic
                    + "' is not registered for worker '" + workerName + "'.");
        }
        return physical;
    }

    public Map<String, String> topicMappings() {
        return logicalToPhysicalTopics;
    }

    String leaseName() {
        return leaseName;
    }

    public boolean isClosed() {
        return leaseState == LeaseState.CLEANED;
    }

    public boolean isCleanupPending() {
        return leaseState == LeaseState.CLEANUP_FAILED;
    }

    java.util.Set<String> confirmedTopics() {
        return confirmedTopics;
    }

    void markCleanupStarted() {
        leaseState = LeaseState.CLEANING;
    }

    void markCleaned() {
        leaseState = LeaseState.CLEANED;
        closed.set(true);
    }

    void markCleanupFailed() {
        leaseState = LeaseState.CLEANUP_FAILED;
        closed.set(false);
    }

    @Override
    public void close() {
        if (leaseState == LeaseState.CLEANED) {
            return;
        }
        markCleanupStarted();
        owner.closeLease(this);
    }

    enum LeaseState {
        OPEN,
        CLEANING,
        CLEANED,
        CLEANUP_FAILED
    }
}
