package io.curiousfixes.testbranch.kafka;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class KafkaWorkerLease implements AutoCloseable {
    private final KafkaTestBranch owner;
    private final String workerName;
    private final String leaseName;
    private final String bootstrapServers;
    private final Map<String, String> logicalToPhysicalTopics;
    private final String consumerGroup;
    private final AtomicBoolean closed = new AtomicBoolean();

    KafkaWorkerLease(KafkaTestBranch owner, String workerName, String leaseName,
                     String bootstrapServers,
                     Map<String, String> logicalToPhysicalTopics,
                     String consumerGroup) {
        this.owner = Objects.requireNonNull(owner);
        this.workerName = Objects.requireNonNull(workerName);
        this.leaseName = Objects.requireNonNull(leaseName);
        this.bootstrapServers = Objects.requireNonNull(bootstrapServers);
        this.logicalToPhysicalTopics = Map.copyOf(logicalToPhysicalTopics);
        this.consumerGroup = Objects.requireNonNull(consumerGroup);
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
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            owner.closeLease(this);
        }
    }
}
