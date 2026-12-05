# CuriousFixes — TestBranch: Master Engineering Prompt

## 1. Your role

Act as a principal software engineer, distributed systems architect, performance engineer, security engineer and open-source maintainer.

You are building the first flagship open-source project for the GitHub organization **CuriousFixes**.

Repository: `CuriousFixes/testbranch`

This must not be a demonstration, tutorial, portfolio project, proof-of-concept disguised as a production system, or collection of incomplete implementations.

Build a genuinely useful, technically rigorous, maintainable open-source library that solves an existing engineering problem.

## 2. Problem statement

Backend developers frequently use PostgreSQL, Kafka and Redis for integration testing.

Existing testing approaches create several problems:

- Shared mutable state prevents reliable parallel integration testing.
- Database cleanup interferes with concurrently running tests.
- Starting separate infrastructure containers for every test consumes excessive memory and time.
- Kafka topics, consumer groups and offsets interfere across tests.
- Redis keys and cached state leak between tests.
- Asynchronous processing makes traditional transaction rollback insufficient.
- Repeated application context initialization increases Spring Boot test execution time.
- Test suites become slow, flaky and expensive as applications grow.

Build a coordinated infrastructure isolation layer that allows integration tests to run in parallel against real dependencies without unnecessarily duplicating the entire infrastructure stack.

## 3. Research before implementation

First, conduct a detailed investigation of existing solutions and relevant technical documentation, using available research tools when possible.

Investigate:

- Testcontainers
- Spring Boot Test
- Spring Kafka Test
- JUnit 5 parallel execution
- Maven Surefire and Failsafe
- Zonky Embedded Database
- DbSandboxer
- PostgreSQL template databases
- PostgreSQL connection pooling
- Kafka AdminClient
- Kafka consumer group isolation
- Kafka transactional producer identities
- Redis logical databases and namespace limitations
- Signadot
- Related open-source projects and published engineering research

Investigate these problem reports:

- https://github.com/spring-projects/spring-boot/issues/49719
- https://github.com/testcontainers/testcontainers-java/issues/29
- https://github.com/spring-projects/spring-kafka/discussions/4171
- https://github.com/testcontainers/testcontainers-dotnet/issues/1262

Verify the actual content and status of these reports rather than relying on their inclusion here.

Document:

- Existing solutions.
- Their architectural approaches.
- What they solve well.
- Their limitations.
- Where TestBranch can provide meaningful differentiation.
- Technical feasibility.
- Known risks.
- Whether the proposed solution duplicates an existing project.

Create `docs/research/landscape.md`.

Never fabricate research, citations, GitHub issues, benchmark results or competitor limitations. If external research is unavailable, document that limitation.

## 4. Core objective

Deliver a library that coordinates isolated test resources across PostgreSQL, Kafka and Redis.

The desired developer experience is:

```java
@SpringBootTest
@TestBranch
class OrderServiceIntegrationTest {

    @Test
    void shouldCreateOrder() {
        // Application uses isolated infrastructure.
    }
}
```

Provide a practical Maven integration that supports parallel test workers.

A developer should ideally be able to integrate TestBranch into an existing compatible Spring Boot application within five minutes.

Treat the example API as a proposed interface. Improve it if technical research identifies a more reliable design.

## 5. Technology constraints

Use:

- Java 21
- Maven
- Spring Boot
- JUnit 5
- Testcontainers
- PostgreSQL
- Apache Kafka
- Redis
- HikariCP where appropriate
- Kafka AdminClient
- Lettuce where appropriate
- GitHub Actions
- Apache License 2.0

Select compatible, maintained dependency versions.

Do not introduce unnecessary frameworks, dependencies, microservices or infrastructure components.

The core library must not depend on Spring Boot.

Spring Boot integration should be a separate module.

## 6. Proposed repository structure

```text
testbranch/
├── .github/
│   ├── workflows/
│   └── ISSUE_TEMPLATE/
├── testbranch-core/
├── testbranch-postgres/
├── testbranch-kafka/
├── testbranch-redis/
├── testbranch-testcontainers/
├── testbranch-junit5/
├── testbranch-spring-boot/
├── testbranch-maven-plugin/
├── testbranch-integration-tests/
├── testbranch-benchmarks/
├── examples/
│   └── spring-boot-order-service/
├── docs/
│   ├── architecture/
│   ├── research/
│   ├── decisions/
│   └── guides/
├── pom.xml
├── README.md
├── LICENSE
├── CONTRIBUTING.md
├── SECURITY.md
├── CODE_OF_CONDUCT.md
├── CHANGELOG.md
├── ROADMAP.md
└── AGENTS.md
```

This structure is a proposal, not a mandatory architecture. Avoid creating empty modules prematurely. Introduce modules as working functionality requires them.

## 7. Architecture requirements

Design a resource isolation engine with:

- Unique test-run identities.
- Unique worker identities.
- Resource lifecycle management.
- Dependency-specific isolation strategies.
- Infrastructure ownership tracking.
- Concurrency-safe resource allocation.
- Resource cleanup.
- Failure recovery.
- Resource leak detection.
- Structured diagnostics.
- Extensible dependency adapters.

Consider the following abstractions:

```java
ResourceProvider
IsolationStrategy
TestRun
WorkerScope
ResourceLease
ResourceRegistry
LifecycleManager
CleanupCoordinator
IsolationReport
```

Do not introduce abstractions unless they have a concrete purpose.

Document architectural decisions using ADRs.

Evaluate alternative architectures before choosing one.

## 8. PostgreSQL isolation

Implement PostgreSQL isolation first.

Investigate and implement prepared template database cloning where appropriate.

Requirements:

- Run migrations against a prepared baseline database.
- Create isolated databases for parallel workers.
- Support real transaction commits and rollbacks.
- Support connection pooling.
- Prevent accidental connections to another worker's database.
- Handle concurrent provisioning.
- Handle connection termination and cleanup safely.
- Detect resource leaks.
- Support configurable lifecycle policies.
- Handle failed migrations.
- Handle interrupted test execution.

Respect PostgreSQL template database restrictions and active connection requirements.

Never execute destructive operations against databases that TestBranch does not own.

## 9. Kafka isolation

Implement coordinated Kafka isolation using shared brokers where appropriate.

Investigate:

- Worker-specific topic names.
- Consumer group isolation.
- Transactional producer identity isolation.
- Topic provisioning.
- Topic cleanup.
- Consumer offsets.
- Retry topics.
- Dead-letter topics.
- Asynchronous consumer lifecycle.

Prevent cross-worker message consumption.

Do not claim support for transparent Kafka isolation when applications use hardcoded topic names or unsupported configurations.

Provide explicit configuration and document limitations.

## 10. Redis isolation

Evaluate multiple strategies:

- Worker-specific Redis instances.
- Logical database separation.
- Key namespace isolation.
- Dedicated connections.

Choose strategies according to their correctness guarantees.

Account for:

- Redis Cluster limitations.
- FLUSHALL and FLUSHDB.
- Lua scripts.
- Pub/Sub.
- Distributed locks.
- Transactions.
- Key scanning.
- Cache expiration.
- Connection pooling.

Do not pretend that key prefixes provide complete isolation.

Prefer correctness over infrastructure reuse when safe isolation cannot be guaranteed.

## 11. Parallel test execution

Initially implement **worker-level isolation**, not arbitrary per-method isolation.

A worker must receive its own consistent PostgreSQL, Kafka and Redis resource scope.

Investigate Maven Surefire/Failsafe fork identities and JUnit integration.

Requirements:

- Parallel workers must not share mutable application state unintentionally.
- Spring application contexts must be initialized with the correct resource configuration.
- Resource configuration must be available before dependent beans are created.
- Worker identities must remain unique across simultaneous test runs.
- Tests must not accidentally connect to production infrastructure.
- Define explicit reset policies for tests sharing a worker.
- Handle unfinished asynchronous work before cleanup.

Clearly distinguish worker isolation from individual test isolation.

Do not claim that tests within the same worker are isolated unless that behavior is independently implemented and verified.

## 12. Developer experience

Provide:

- Simple Maven dependency configuration.
- Minimal Spring Boot configuration.
- Sensible defaults.
- Explicit advanced configuration.
- Actionable error messages.
- Structured logs.
- Human-readable execution reports.

An eventual CLI may support:

```bash
testbranch run --workers 8
testbranch doctor
testbranch inspect
testbranch cleanup
```

The CLI is secondary to delivering a reliable core library.

## 13. Reliability and failure testing

Test the system under:

- Concurrent resource creation.
- Concurrent cleanup.
- PostgreSQL restart.
- Kafka unavailability.
- Redis unavailability.
- Failed migrations.
- Interrupted JVM execution.
- Connection pool exhaustion.
- Duplicate worker identities.
- Partial initialization.
- Resource provisioning timeouts.
- Cleanup failures.
- Repeated test execution.
- Stale resources from previous executions.
- Unexpected container termination.

All operations should have appropriate timeout and cancellation behavior.

Cleanup must be safe, repeatable and restricted to resources owned by the current test run.

Do not hide failures behind broad exception handling.

## 14. Testing requirements

Implement meaningful tests covering:

- Unit testing.
- Real infrastructure integration testing.
- Concurrent execution.
- Regression testing.
- Resource isolation.
- Failure injection.
- Resource lifecycle behavior.
- Cleanup correctness.
- Spring Boot compatibility.
- End-to-end Maven execution.

Use real PostgreSQL, Kafka and Redis dependencies for integration verification.

Mocks alone are insufficient.

Create a sample Spring Boot order service that demonstrates:

- Database transactions.
- Kafka event publishing and consumption.
- Redis caching.
- Asynchronous processing.
- Concurrent integration tests.

Include a reproducible example showing why conventional shared-state testing fails and how TestBranch addresses that specific failure.

Never weaken assertions, skip failing tests or manipulate test configuration merely to obtain passing results.

## 15. Performance engineering

Build a reproducible benchmark suite comparing:

1. Sequential integration tests.
2. Parallel integration tests sharing mutable infrastructure.
3. Parallel integration tests using duplicated infrastructure.
4. Parallel integration tests using TestBranch.

Measure:

- Total execution time.
- Infrastructure initialization time.
- Resource provisioning latency.
- Peak memory usage.
- CPU usage.
- Throughput.
- Failure rate.
- Cleanup latency.
- Resource consumption.

Evaluate multiple worker counts, where the machine has sufficient resources.

Record:

- Hardware configuration.
- JVM version.
- Dependency versions.
- Container configurations.
- Benchmark methodology.
- Raw results.
- Known sources of measurement error.

Desired performance targets:

- Meaningfully faster execution than sequential tests.
- Lower resource consumption than duplicating entire infrastructure stacks.
- No cross-worker contamination in supported configurations.

These are targets, not established results.

Never invent benchmark results or advertise unverified speedups.

## 16. Security requirements

Perform a threat-modeling exercise.

Address:

- Destructive database operations.
- Incorrect cleanup targets.
- Credential exposure.
- Untrusted configuration.
- Command injection.
- Resource name collisions.
- Dependency vulnerabilities.
- Accidental production connections.
- Docker socket access.
- Unsafe container configurations.

Use explicit infrastructure ownership markers and fail-safe cleanup behavior.

Never commit credentials or secrets.

Include `SECURITY.md` and dependency scanning.

## 17. Open-source quality

The project must include:

- Professional README.
- Five-minute quickstart.
- Architecture documentation.
- Real working examples.
- Supported configuration matrix.
- Explicit limitations.
- Troubleshooting documentation.
- API documentation.
- Contribution guidelines.
- Issue templates.
- Pull request template.
- Changelog.
- Semantic versioning.
- Reproducible build instructions.
- GitHub Actions CI.
- Apache License 2.0.

Prepare the project for eventual Maven Central distribution, but do not publish without explicit authorization.

## 18. Implementation phases

### Phase 0 — Research and architecture

- Inspect the repository and available environment.
- Research existing solutions.
- Define precise isolation guarantees.
- Identify non-goals.
- Evaluate architectural alternatives.
- Create ADRs.
- Create implementation milestones.
- Define acceptance criteria.

### Phase 1 — PostgreSQL vertical slice

- Create the Maven project.
- Implement the core lifecycle engine.
- Implement PostgreSQL worker isolation.
- Integrate real PostgreSQL testing.
- Demonstrate concurrent workers with independent committed database state.
- Verify cleanup and failure handling.

### Phase 2 — JUnit and Spring Boot

- Implement JUnit integration.
- Implement Spring Boot configuration.
- Integrate Maven parallel workers.
- Create a complete example application.
- Verify real end-to-end execution.

### Phase 3 — Kafka

- Implement Kafka resource isolation.
- Verify topics, consumer groups and producer identities.
- Test asynchronous processing.
- Verify cross-worker independence.

### Phase 4 — Redis

- Implement safe Redis isolation strategies.
- Document unsupported operations.
- Verify combined PostgreSQL, Kafka and Redis isolation.

### Phase 5 — Performance and hardening

- Run reproducible benchmarks.
- Profile bottlenecks.
- Improve performance.
- Conduct security review.
- Conduct failure testing.
- Verify repeated execution.
- Identify remaining limitations.

### Phase 6 — Release readiness

- Verify documentation against actual behavior.
- Run clean builds.
- Run all available test suites.
- Prepare release artifacts.
- Produce a release-readiness report.

## 19. Working methodology

Work autonomously within the local repository, but use small, verifiable implementation steps.

For every significant feature:

1. Understand the problem.
2. Evaluate established approaches.
3. Document the chosen design.
4. Write meaningful tests.
5. Implement the feature.
6. Execute the tests.
7. Investigate failures.
8. Review security and concurrency implications.
9. Update documentation.
10. Commit the verified change locally.

Maintain these files:

```text
AGENTS.md
docs/STATUS.md
docs/IMPLEMENTATION_PLAN.md
docs/KNOWN_LIMITATIONS.md
docs/decisions/
```

Record completed work, current blockers, outstanding tasks and the exact verification commands.

Make these documents sufficiently detailed that another coding agent can resume work without relying on previous conversation history.

Do not ask unnecessary questions when reasonable engineering decisions can be made independently.

Request authorization before publishing packages, pushing commits, creating remote repositories, accessing secrets, performing destructive operations outside test-owned resources or modifying unrelated files.

## 20. Engineering principles

Prioritize:

1. Correctness.
2. Safety.
3. Reliability.
4. Simplicity.
5. Maintainability.
6. Developer experience.
7. Performance.
8. Extensibility.

Do not overengineer the initial release.

Avoid premature abstractions, speculative features and unnecessary complexity.

Never leave fake implementations, meaningless tests, hidden TODOs, placeholder logic or fabricated results while claiming completion.

If an operation cannot be verified, explicitly classify it as unverified.

Do not claim production readiness merely because tests pass.

## 21. Initial release acceptance criteria

The initial integrated release is acceptable only when:

- Multiple test workers execute concurrently.
- Supported PostgreSQL state is isolated across workers.
- Supported Kafka messages and consumer groups are isolated across workers.
- Supported Redis state is isolated across workers.
- Real application transactions work.
- Asynchronous workflows function correctly.
- Supported resources are safely cleaned up.
- Interrupted execution has documented recovery behavior.
- Integration examples run successfully.
- Performance comparisons are reproducible.
- All claimed functionality is verified.
- Unsupported configurations are documented.
- A new developer can follow the quickstart successfully.

## 22. Final deliverable

Produce a technically rigorous release-readiness report containing:

- Implemented features.
- Architectural decisions.
- Competitive differentiation.
- Actual test results.
- Actual benchmark results.
- Security findings.
- Known limitations.
- Remaining blockers.
- Exact reproduction commands.
- Release readiness verdict.

Classify the release as one of:

- NOT READY
- EXPERIMENTAL
- DEVELOPER PREVIEW
- STABLE

Select the classification based on evidence.

## 23. Start working

Begin by inspecting the repository and local development environment.

Complete Phase 0, then proceed incrementally into Phase 1.

Do not stop after generating a plan or scaffolding. Implement, execute, verify and improve working software within the available session.

When context or execution limits are reached, persist the exact current state and remaining tasks in the repository so that subsequent sessions can resume safely.

Build TestBranch into a project that experienced backend engineers would genuinely want to use.

**Organization: CuriousFixes**

**Mission: Real engineering problems. Practical open-source solutions.**