# TestBranch infrastructure testing landscape

Research reviewed December 2, 2026. This is a feasibility assessment, not execution evidence. Product test results belong in `../PRODUCT_QUALIFICATION.md`.

Historical source snapshot: the implementation gaps below describe the repository inspected on December 2. The subsequent Maven extension, combined Spring adapter and patched images supersede those gaps; see the [current Maven guide](../guides/maven-environments.md), [qualification](../PRODUCT_QUALIFICATION.md) and [security results](../security-qualification.md).

## Corrections to the earlier research

The former landscape mixed proposals with implementation claims and contained unsupported API examples. In particular, Spring Boot does not supply the claimed `spring.datasource.template` feature; JUnit Jupiter parallel execution is configured with `@Execution` and `junit.jupiter.execution.parallel.*`, not an `@Parallelizable` annotation. Kafka administrative APIs must be checked against the selected Kafka client version. Failure to fetch an external project is not evidence that it does not exist. The prior claim that this repository contains no implementation is obsolete. [JUnit 5.13.4 parallel execution](https://docs.junit.org/5.13.4/user-guide/#writing-tests-parallel-execution).

Local source inspected for this assessment includes the provider modules, coordinator client/server, Spring customizer/runtime and Maven POMs. This assessment does not independently certify the existing test counts or CI outcomes.

## Existing mechanisms and the remaining product gap

| Mechanism | What it supplies | What TestBranch still has to implement and verify |
| --- | --- | --- |
| Testcontainers manual lifecycle | Explicit start/stop and a singleton-container pattern | Ownership across JVMs, worker provisioning, failure recovery and run-scoped cleanup |
| Maven Surefire/Failsafe forks | Multiple test JVMs and fork-number substitution | An owner outside those JVMs and a unique build/run identity |
| Maven Invoker | Independent consumer builds with staged artifacts and verification scripts | Assertions of actual shared infrastructure and isolated worker resources |
| Spring TestContext | Pre-refresh customization and context caching | Cache keys reflecting isolation scope and infrastructure release after dependent components stop |
| Kafka Admin | Per-topic asynchronous results, topic IDs, groups and ACL APIs | Atomic ownership bookkeeping and conservative handling of lost responses |
| Redis standalone instances | A separate server and command namespace | Container ownership and bounded client operations |
| Redis logical databases | Namespacing within one server | Authorization isolation; Cluster cannot use nonzero databases |

Testcontainers documents explicit and singleton lifecycles; neither pattern by itself coordinates separate test processes. [Manual lifecycle control](https://java.testcontainers.org/test_framework_integration/manual_lifecycle_control/).

Surefire provides `forkCount` and `reuseForks`; fork numbers are local execution slots, not globally unique run identities. Use a random build UUID plus process start identity and an opaque acquisition ID. A two-fork POM or two manually spawned JVMs does not establish shared infrastructure. [Surefire fork options](https://maven.apache.org/surefire/maven-surefire-plugin/examples/fork-options-and-parallel-execution.html).

## Maven coordination feasibility

Feasibility: practical, with lifecycle and crash handling work still required. A Maven core extension can implement session callbacks, while an ordinary plugin can offer explicit start/stop goals. A session owner can cover Surefire and Failsafe, including early Surefire assertion failures. Maven documents `afterProjectsRead` and `afterSessionEnd` callbacks; forced process termination still requires a separately tested recovery policy. [Maven lifecycle participant API](https://maven.apache.org/ref/3.9.11/maven-core/apidocs/org/apache/maven/AbstractMavenLifecycleParticipant.html).

Failsafe deliberately postpones assertion-failure reporting until `verify`, allowing `post-integration-test` cleanup. This makes phase-bound setup/teardown suitable for Failsafe alone, but insufficient for all Maven failures or Surefire early exits. [Failsafe lifecycle](https://maven.apache.org/surefire/maven-failsafe-plugin/).

Invoker can stage reactor artifacts in a test repository and execute independent project fixtures, including post-build checks. Use fixture builds for fork counts 2 and 4, simultaneous independent builds, failures and termination scenarios; retain each build log, XML reports and redacted resource evidence. [Invoker usage](https://maven.apache.org/plugins/maven-invoker-plugin/usage.html).

See [ADR: Maven session ownership](../decisions/adrs/004-maven-session-ownership.md) for the proposed contract.

## Spring integration feasibility

Feasibility: practical. The existing customizer is PostgreSQL-only. Extend it with a complete environment acquired before refresh and properties for Kafka and Redis. Spring includes context customizers in cache keys and caches contexts within one process. Infrastructure lifetime must therefore follow the cached context rather than a test method or class callback. [Spring context caching](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/ctx-management/caching.html).

The current disposable callback needs explicit dependency-order qualification. Spring's singleton registry permits dependencies to enforce destruction order; do not assume that a context-close event means every listener, producer and pool has already stopped. [Singleton registry API](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/beans/factory/support/DefaultSingletonBeanRegistry.html).

Property names should follow the repository's Spring Boot 3.5 baseline. This research does not recommend upgrading Spring as part of the lifecycle fix. [Boot 3.5 properties](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html).

See [ADR: Context-owned environments](../decisions/adrs/005-spring-environment-lifetime.md).

## Provider boundaries

Kafka operations are asynchronous and expose per-item results. Topic-name existence is not proof that the current acquisition created a topic. Store confirmed creation results and stable topic IDs; ambiguous results remain unresolved until safely reconciled or the owned broker is destroyed. [Kafka Admin API](https://kafka.apache.org/38/javadoc/org/apache/kafka/clients/admin/Admin.html).

Distinct topic/group names provide cooperative namespace separation. Authorization isolation additionally needs distinct authenticated principals and ACLs for topics, groups and transactional IDs, with negative cross-worker tests. [Kafka authorization](https://kafka.apache.org/38/security/authorization-and-acls/).

Redis documents selectable databases as namespacing and states that Redis Cluster supports only database zero. A separate Cluster mode needs dedicated worker clusters or a carefully qualified restricted ACL model; silently translating standalone database isolation to Cluster is unsafe. [Redis SELECT](https://redis.io/docs/latest/commands/select/), [Redis ACLs](https://redis.io/docs/latest/management/security/acl/).

## Security qualification feasibility

| Tool | Proposed evidence | Boundary |
| --- | --- | --- |
| CycloneDX Maven plugin | Aggregate JSON/XML dependency inventory | An SBOM is input to scanning, not vulnerability clearance |
| OSV-Scanner | Vulnerability findings for resolved dependencies/SBOM, exact scanner version and timestamp | Coverage and advisory freshness must be recorded |
| Trivy image scan | Findings for every runtime image, with immutable digest | Source-dependency scanning does not cover image OS packages |
| CodeQL | Java static analysis on pushes to main and a schedule | A successful build is not proof of a clean security analysis |

Primary tool documentation: [CycloneDX Maven plugin](https://github.com/CycloneDX/cyclonedx-maven-plugin), [OSV GitHub Action](https://google.github.io/osv-scanner/github-action/), [Trivy container scanning](https://trivy.dev/docs/latest/target/container_image/), [CodeQL Action](https://github.com/github/codeql-action).

Use a maintained JSON library with typed messages, strict validation and explicit body limits. Do not enable polymorphic type loading for protocol input. Jackson Core is one available maintained implementation; version selection must be covered by actual dependency scanning. [Jackson Core](https://github.com/FasterXML/jackson-core).

See [ADR: Coordinator trust and security evidence](../decisions/adrs/006-coordinator-trust-and-security.md). No scanner, model checker, fault suite or benchmark was executed as part of this research-only change.
