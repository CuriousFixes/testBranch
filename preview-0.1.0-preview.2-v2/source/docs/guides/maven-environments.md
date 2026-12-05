# Maven and Spring environments

Install the local reactor first. Add this core extension in the independent consumer's `.mvn/extensions.xml`:

```xml
<extensions><extension>
  <groupId>io.curiousfixes</groupId>
  <artifactId>testbranch-maven-extension</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</extension></extensions>
```

Use a core extension, which owns the Maven session and retains the appropriate Testcontainers classloader lifetime. Set project properties:

```xml
<testbranch.enabled>true</testbranch.enabled>
<testbranch.baseline>src/test/resources/testbranch-baseline.sql</testbranch.baseline>
<testbranch.kafka.topics>orders,orders.retry,orders.dlq</testbranch.kafka.topics>
<testbranch.redis>true</testbranch.redis>
```

The baseline path is relative to the top-level project. Private run state lives outside `target`, so `mvn clean` cannot delete discovery. The owner supplies `testbranch.discoveryFile` as a Maven user property. Configure Surefire/Failsafe system properties explicitly as in the independent example.

One owner spans Surefire/Failsafe. Session-end cleanup covers test failures that prevent later phases from executing. A shutdown hook adds a cleanup attempt; forced termination cannot guarantee hook execution.

Use `@TestBranchSpringEnvironment` or `@TestBranchEnvironment`. Annotation topic/Redis selection must match the owner. Spring receives datasource, Kafka bootstrap/group/transaction prefix, logical topic mappings and Redis properties before refresh. Applications must consume those properties; literal shared topics or overrides bypass cooperative isolation.

All Spring bean definitions depend on an environment lifetime anchor for destruction ordering. Managed lifecycle components stop before singleton destruction; dependent beans are destroyed before the lease. A class-specific customizer separates context-cache entries between classes.

When JPA and Kafka transaction managers coexist, qualify database service transactions with `@Transactional(transactionManager="transactionManager")` and use `KafkaTemplate.executeInTransaction` for Kafka. Separate transactions do not provide distributed atomicity; the reference application's README states that boundary.

Acquisition reserves request IDs atomically. Failed/released IDs are stale. Release with the correct lease token is idempotent, including lost HTTP responses. Unresolved resources remain inspectable. Private manifests omit worker credentials.

Invoker exercises actual fork counts 2/4, concurrent independent projects, intentional Surefire/Failsafe failures, forced worker termination and forced Maven-owner termination. The last scenario requires an external guardian that removes only recorded owned IDs. It does not demonstrate automatic SIGKILL cleanup. Independent concurrent Maven builds require independent working directories.
