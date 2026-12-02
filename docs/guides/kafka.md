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
# Ownership corrections (December 2, 2026)

Every acquisition, physical topic, consumer group and transactional producer prefix uses an independent opaque identity. Display names and logical topic names never determine ownership. `acquireByRequestId` atomically reserves a request and returns the same live lease for identical arguments; released or failed requests are rejected as stale. A run retains up to 4096 request tombstones.

The private broker must support topic IDs (the qualified image is `confluentinc/cp-kafka:7.7.1`). Cleanup deletes only immutable IDs returned by successful topic creation and verifies their disappearance. `TopicExistsException` confers no ownership. Lost creation responses remain ambiguous and visible through `unresolvedRequestIds()` until the manager destroys its private broker. Cleanup and broker-stop failures retain ownership for retry. `isClosed()` reports verified cleanup, not merely a close attempt.

Provisioning is serialized with lifecycle transitions, uses an overall administrative deadline, and bounds admin-client closure. This favors correctness over provisioning throughput. Kafka namespaces are cooperative isolation; this API does not configure ACLs or authenticate worker principals.

Local verification: `mvn -pl testbranch-kafka -am verify` passed 14 Failsafe tests, zero failures/errors/skips. `KafkaOwnershipIT` covers name collisions, concurrent duplicate requests, partial creation with existing topics, cleanup retry, topic replacement after a lost delete response, ambiguous creation, shutdown races and failed broker destruction. Response-loss and stop-failure tests inject faults around real broker operations; these are not network-proxy qualification.

