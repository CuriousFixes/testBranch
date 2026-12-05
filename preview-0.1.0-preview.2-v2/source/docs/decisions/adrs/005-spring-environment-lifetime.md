# ADR 005: Cached Spring contexts own complete worker environments

Status: Proposed; existing PostgreSQL behavior remains experimental.

Date: December 2, 2026.

Historical proposal and source snapshot. The combined adapter now implements the proposed lifetime; current implementation and executed evidence are tracked in [qualification](../../PRODUCT_QUALIFICATION.md) and the [Maven guide](../../guides/maven-environments.md). The context below describes the earlier PostgreSQL-only adapter.

## Context

The current Spring customizer injects PostgreSQL properties before refresh and registers a disposable lease. Spring Kafka and Spring Data Redis are not yet integrated. A class-end callback can release resources while a cached context still contains active consumers, producers, a connection pool or Redis clients.

## Proposed decision

Acquire the complete worker environment before refresh. Publish these properties before infrastructure auto-configuration or migration beans initialize:

- `spring.datasource.url`, `.username` and `.password`.
- `spring.kafka.bootstrap-servers`, `spring.kafka.consumer.group-id` and `spring.kafka.producer.transaction-id-prefix`.
- An explicit `testbranch.kafka.topics` logical-to-physical map, consumed by the reference application's topic declarations, producers, listeners and retry/DLQ configuration.
- `spring.data.redis.host`, `.port`, credentials where configured and actual client command/connect timeouts.

Use the Boot 3.5 property contract already selected by the repository. Do not rely on a prefix rewrite to catch arbitrary hard-coded topic names. Qualify annotation-based listener properties and retry/DLQ mappings separately. [Boot property reference](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html).

The customizer's equality/hash contract must include the intended worker isolation scope and provider configuration so distinct workers cannot share one cached context accidentally. Acquire once for each actual context creation and release once after its dependents stop. Spring includes customizers in the cache key and caches within a JVM. [Context caching](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/ctx-management/caching.html).

Register infrastructure as an owned environment bean and explicit dependencies from infrastructure-consuming beans. The singleton registry can enforce dependent destruction order. Kafka listeners must stop, producer factories must close and Redis/DataSource clients must be destroyed before environment release. A close-event listener alone is insufficient proof of that ordering. Failed context refresh must also compensate, retaining failures for retry. [Singleton dependency destruction](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/beans/factory/support/DefaultSingletonBeanRegistry.html).

## Required verification

Build a real application with transactional JPA writes, Flyway and Liquibase qualification in separate configurations, Kafka send/listen/transaction flows, and Redis caching. Run parallel classes with the same logical record IDs, topic names and Redis keys. Verify no cross-worker results. Assert infrastructure remains alive while shutdown callbacks execute, then closes after listeners, producers and connection clients.

Exercise a cache hit, eviction, `@DirtiesContext`, failed refresh, concurrent class completion and complete test-plan closure. Re-run the application as actual Maven consumer forks through the session owner. Same-JVM tests do not qualify this final case.

## Consequences

The public annotation/configuration surface grows and must make provider selection explicit. Context lifetime can outlive a test class. The reference application should demonstrate property-driven resource names, while documentation must state that arbitrary custom connection beans and hard-coded resource names need integration work.
