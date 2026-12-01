# Implementation Plan

## Current Phase

**Phase 2 - JUnit and Spring Boot PostgreSQL integration**

Status: Experimental same-JVM adapters implemented; the current full reactor build is pending.

## Verified Scope

- PostgreSQL worker databases with roles and independent Hikari pools.
- JUnit root-test-plan runtime with one database per annotated test class.
- Spring Boot datasource properties installed by `ContextCustomizer` before context refresh.
- Spring JDBC sample proving two parallel class contexts commit the same key independently.
- No shared runtime across Maven forks or separate JVMs.

## Phase 0 Acceptance Criteria

- [ ] `docs/research/landscape.md` contains source-verified research and records unavailable evidence explicitly.
- [ ] `docs/decisions/adr-001-initial-approach.md` defines ownership, isolation scope, lifecycle, and limitations.
- [ ] `docs/STATUS.md` distinguishes verified work from pending implementation.
- [ ] Repository contains no claim that a library, test suite, or benchmark exists when it does not.

### Phase 0 Verification

```powershell
Test-Path docs/research/landscape.md
(Get-Content docs/research/landscape.md | Measure-Object -Line).Lines -gt 50
Test-Path docs/decisions/adr-001-initial-approach.md
Test-Path docs/IMPLEMENTATION_PLAN.md
```

## Phase 1: PostgreSQL Worker Isolation

### Scope

Create the smallest Maven library surface that allocates an owned PostgreSQL database or schema to each JUnit worker. The initial implementation must be core-only and contain no Spring Boot dependency.

### Acceptance Criteria

1. A worker run has a unique, collision-resistant identity.
2. No database or schema outside the allocated resource can be dropped or altered.
3. Concurrent leases in the same JVM are allocated exactly once.
4. Concurrent leases in separate processes cannot select the same worker database where the configured pool has no duplicate capacity.
5. A lease cleanup is idempotent and repeatable.
6. Cleanup is scoped to resources owned by the current test run.
7. PostgreSQL active connections are terminated only for resources owned by the current test run.
8. A failed migration leaves no lease marked successfully provisioned.
9. Interrupted cleanup can be retried safely.
10. Real PostgreSQL verification proves isolation and concurrent allocation behavior.
11. Unit tests use focused deterministic assertions; mocks do not replace infrastructure verification.

### Out of Scope for Phase 1

- Per-method isolation
- Kafka isolation
- Redis isolation
- Spring application-context integration
- Maven plugin integration
- Benchmarks
- Per-test snapshots

### Phase 1 Implementation Steps

1. Add a root Maven reactor and Java 21 toolchain.
2. Add `testbranch-core` with worker identity and lease ownership primitives.
3. Add `testbranch-postgres` with PostgreSQL template provisioning and cleanup.
4. Add Testcontainers-based integration tests.
5. Add concurrent allocation and cleanup-failure tests.
6. Run unit tests and real PostgreSQL tests.
7. Document exact guarantees and unsupported configurations.

### Phase 1 Independent Exit Gate

Phase 1 remains **NEEDS HARDENING** until these evidence items are complete:

- Concurrent baseline initialization is regression-tested and lifecycle state is explicit.
- Cleanup ownership is verified under active connections and partial cleanup failures.
- Docker-backed integration and 2/4/8/16-worker stress suites pass repeatedly.
- Benchmark smoke numbers are separated from statistical performance claims.
- Generated build artifacts are excluded from Git.
- Cross-JVM identity and resource ownership are not claimed without forked-process verification.

The remaining gate is cross-process reservation and failure-injection coverage. Framework integration has begun experimentally, but it does not claim shared resources between Maven forks.

## Phase 2 Remaining Acceptance

- [x] Re-run `mvn clean verify` with PostgreSQL, JUnit, and Spring modules.
- [ ] Verify datasource shutdown occurs after Spring-managed connections and consumers stop.
- [x] Qualify JPA, Hibernate, and Flyway migration behavior with real tests.
- [ ] Qualify Liquibase migration behavior and custom datasource combinations.
- [ ] Execute the JUnit and Spring suites repeatedly under parallel class execution.
- [ ] Implement and verify multi-process ownership before supporting shared infrastructure across Surefire/Failsafe forks.
- [ ] Update supported configuration and lifecycle docs from actual evidence.

## Later Product Work

1. Cross-JVM execution coordination and forked-process tests.
2. Kafka isolation with real brokers and Spring Kafka clients.
3. Redis isolation with a documented safe strategy and real Redis tests.
4. Combined multi-resource acquisition with compensation and leak diagnostics.
5. Equivalent-workload repeated benchmarks, security scanning, CI, and release preparation.
