package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.common.Uuid;
import java.util.*;

public final class KafkaWorkerLease implements AutoCloseable {
    private final KafkaTestBranch owner;
    private final String requestId, workerName, leaseName, bootstrapServers, consumerGroup, transactionalIdPrefix;
    private final Map<String, String> mappings;
    final Map<String, Uuid> topicIds = new LinkedHashMap<>();
    final Set<String> ambiguousTopics = new LinkedHashSet<>();
    private volatile LeaseState state = LeaseState.OPEN;
    KafkaWorkerLease(KafkaTestBranch owner, String requestId, String workerName, String leaseName,
                     String bootstrapServers, Map<String, String> mappings, String consumerGroup, String transactionalIdPrefix) {
        this.owner = owner;
        this.requestId = requestId;
        this.workerName = workerName;
        this.leaseName = leaseName;
        this.bootstrapServers = bootstrapServers;
        this.mappings = Map.copyOf(mappings);
        this.consumerGroup = consumerGroup;
        this.transactionalIdPrefix = transactionalIdPrefix;
    }
    public String requestId() { return requestId; }
    public String workerName() { return workerName; }
    public String bootstrapServers() { return bootstrapServers; }
    public String consumerGroup() { return consumerGroup; }
    public String transactionalIdPrefix() { return transactionalIdPrefix; }
    public Map<String, String> topicMappings() { return mappings; }
    public String physicalTopic(String logical) {
        String physical = mappings.get(logical);
        if (physical == null) throw new KafkaTestBranchException("Unregistered logical Kafka topic: " + logical);
        return physical;
    }
    String leaseName() { return leaseName; }
    public boolean isClosed() { return state == LeaseState.CLEANED; }
    public boolean isCleanupPending() { return state == LeaseState.CLEANING || state == LeaseState.CLEANUP_FAILED; }
    void markCleanupStarted() { state = LeaseState.CLEANING; }
    void markCleaned() { state = LeaseState.CLEANED; }
    void markCleanupFailed() { state = LeaseState.CLEANUP_FAILED; }
    @Override public void close() { owner.closeLease(this); }
    enum LeaseState { OPEN, CLEANING, CLEANED, CLEANUP_FAILED }
}
