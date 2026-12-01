# Kafka Isolation

## Current Scope

TestBranch creates one Confluent Kafka broker container per `KafkaTestBranch` runtime. Each acquired worker lease receives:

- A unique opaque acquisition identity independent of the display name.
- A unique consumer group.
- A physical topic name for each explicitly registered logical topic.
- Retry and dead-letter topic names only when registered explicitly.
- The runtime bootstrap servers.

The broker is shared by worker leases inside one runtime, but physical topics and consumer groups are distinct. There is no Kafka ACL implementation and no claim of security isolation.

## API

```java
try (KafkaTestBranch branch = KafkaTestBranch.builder().start()) {
    try (KafkaWorkerLease worker = branch.acquire("orders-worker", "orders", "orders.retry", "orders.dlq")) {
        String ordersTopic = worker.physicalTopic("orders");
        String bootstrap = worker.bootstrapServers();
        String group = worker.consumerGroup();
    }
}
```

Applications must configure producers and consumers with the returned physical topic and bootstrap servers. Hardcoded logical topic names are not transparently rewritten.

## Verified Behavior

- Real Kafka broker startup.
- Physical topic creation and description.
- Identical logical topics mapped to separate physical topics.
- Independent consumer groups and offsets.
- Transactional producer commit.
- Retry/dead-letter physical topics.
- Concurrent worker provisioning and cleanup.
- Three repeated concurrent-provisioning runs.
- Duplicate display names and duplicate request IDs.
- Retryable lease cleanup after failure.

## Limitations

- No Spring Kafka integration yet.
- No Kafka ACL authentication or authorization.
- No consumer rebalance recovery policy beyond ordinary Kafka client behavior.
- No cross-JVM broker sharing.
- No retry/DLQ application workflow automation.
- Hardcoded application topic names are unsupported unless their code is changed to use the returned mapping.
