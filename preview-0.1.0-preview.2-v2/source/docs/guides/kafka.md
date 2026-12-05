# Kafka isolation

KafkaTestBranch owns one private broker and atomically reserves opaque acquisition identities. Display names and logical topic names never establish ownership. Each lease receives independent physical topics, a consumer group and a transactional producer prefix. Retry/DLQ topics exist only when explicitly listed; application retry routing is not automated.

```java
try (var branch = KafkaTestBranch.builder().start();
     var worker = branch.acquire("orders-worker", "orders", "orders.retry", "orders.dlq")) {
    String physicalTopic = worker.physicalTopic("orders");
    String group = worker.consumerGroup();
    String transactionPrefix = worker.transactionalIdPrefix();
}
```

Identical live request IDs/arguments return the same lease. Failed/released IDs are stale. Cleanup deletes only immutable topic IDs returned by successful creation and verifies disappearance. Existing topics confer no ownership. Lost creation responses remain ambiguous and observable through unresolvedRequestIds() until the private broker is destroyed. Failed cleanup/broker destruction remains retryable.

Provisioning and cleanup serialize lifecycle transitions. Administrative operations use an overall deadline and bounded client closure. Metadata readiness is checked separately from ownership proof. isClosed() reports verified release.

Packaged defaults use a patched Apache Kafka 4.3.2 JVM image, selected by the immutable build response ID. Each broker gets a distinct cluster ID and loopback host bindings. Custom image overrides require separate compatibility/security qualification.

Maven and Spring environments share a broker across real forks and configure bootstrap/group/transaction properties before refresh. Applications must use physical topic mappings; literal logical names are not rewritten. See the Maven environment guide.

KafkaOwnershipIT and KafkaTestBranchIT cover collisions, concurrent duplicate requests/names, partial creation, existing topics, lost responses, replacement-topic preservation, retries, transactions and shutdown. Broker-backed injected faults are distinct from real network-proxy failures.

Kafka namespaces are cooperative. Authentication/ACL isolation is unsupported; selecting an authorization-enforced Maven mode is rejected. Group/transaction metadata can remain until broker destruction; no name-based deletion is inferred for it. Consumer rebalance policy and retry/DLQ application behavior follow the application's own Kafka configuration.
