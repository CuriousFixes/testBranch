# TestBranch - Milestone Status

## Current Milestone

**Phase 2 - JUnit and Spring Boot PostgreSQL integration**

Status: Experimental PostgreSQL, JUnit, and Spring JDBC adapters implemented; clean full-reactor verification passed.

Verified on: December 1, 2026

## Implemented Functionality

- Dedicated Testcontainers-managed PostgreSQL server per `PostgreSqlTestBranch` instance.
- Baseline database creation and one-time schema/seed initialization.
- Worker databases cloned with `CREATE DATABASE ... WITH TEMPLATE ...`.
- Dedicated PostgreSQL login role and HikariCP pool per worker lease.
- Concurrent provisioning and cleanup-aware lifecycle state.
- Ownership-tracked database and role cleanup.
- Repeated worker lease cleanup.
- Shutdown rejection for acquisitions started after shutdown.
- Provisioning wait during shutdown.
- Failed baseline initialization cleanup.
- Runnable Java example and reproducible benchmark.
- Redis dedicated-container isolation with opaque request IDs, Lettuce operation timeouts, and real-container ownership tests.
- Kafka broker isolation with physical topic/group mappings and real Confluent broker tests.
- Coherent same-JVM provider orchestration with reverse-order partial-failure compensation and real PostgreSQL/Redis cleanup verification.
- JUnit Jupiter extension with one PostgreSQL runtime per root TestPlan and one database per annotated test class.
- Spring Boot TestContext customizer that supplies worker datasource properties before context refresh.
- Same-JVM runtime sharing and lease lifecycle for Spring test contexts.
- Deterministic regressions for generated-role collisions and attempts to reuse/drop the existing `postgres` database.
- Loopback-authenticated cross-JVM PostgreSQL coordinator with independent Java-process and forced-worker retention tests.
- Independent Java-process PID verification repeated three times; Maven fork infrastructure sharing remains unimplemented.

## Public API

- `PostgreSqlTestBranch.builder()`
- `PostgreSqlTestBranch.Builder.image(...)`
- `Builder.baselineDatabaseName(...)`
- `Builder.adminPassword(...)`
- `Builder.operationTimeout(...)`
- `Builder.shutdownTimeout(...)`
- `Builder.maximumPoolSize(...)`
- `Builder.start()`
- `initializeBaseline(String)`
- `acquire(String)`
- `close()`
- `PostgreSqlWorkerLease.workerName()`
- `databaseName()`
- `roleName()`
- `jdbcUrl()`
- `dataSource()`
- `isClosed()`
- `close()`

## Architectural Decisions

- Worker-level isolation is the supported scope.
- Database-level isolation is stronger than schema-only isolation for this vertical slice.
- Dedicated worker roles provide a PostgreSQL-enforced boundary instead of relying only on JDBC database names.
- The core is intentionally unbounded by Spring Boot and is contained in `testbranch-postgres`.
- The implementation does not use per-test isolation or distributed coordination.
- JUnit and Spring adapters are separate modules; neither shares infrastructure across JVM processes.

See `docs/decisions/adr-001-initial-approach.md` and `docs/ADR-002-OWNERSHIP.md`.

## Docker and Test Evidence

Toolchain verified:

- Java 21.0.9
- Maven 3.9.16
- Docker 29.9.3
- Docker Desktop Linux/WSL2 engine
- Docker Desktop reported 16 CPUs and 7.41 GiB memory

Docker-backed Failsafe suite:

- Test class: `PostgreSqlTestBranchIT`
- Latest targeted class count: 16
- Stress test count: 3
- Failures: 0
- Errors: 0
- Skipped: 0
- Repeated suite run: 3 successful invocations
- Final clean `mvn clean verify` reactor duration: 1 minute 11 seconds
- Earlier repeated report durations: 24.40 seconds and 15.80 seconds in repeated runs
- Docker API compatibility: `-Dapi.version=1.44`

Final `mvn clean verify` report totals:

Environment: Windows 11 amd64, Java 21.0.9, Maven 3.9.16, Docker Desktop Linux engine 29.9.3 (16 CPUs, 7.41 GiB reported memory).

- PostgreSQL integration: 16 tests, 0 failures, 0 errors, 0 skipped.
- PostgreSQL stress: 3 tests, 0 failures, 0 errors, 0 skipped.
- JUnit integration: 1 Failsafe harness, 0 failures/errors/skips; nested launcher verified 2 of 2 test classes.
- Spring Boot integration: 1 Failsafe harness, 0 failures/errors/skips; nested launcher verified 2 of 2 Spring classes.
- Three additional repeated JUnit module runs and three Spring module runs passed.
- The final clean run after randomizing the default administrator password passed with the same counts.

The framework harnesses execute nested classes programmatically, so those nested executions are asserted by the harness but not counted as separate Surefire/Failsafe report entries.

## Benchmark Evidence

Measured once on December 1, 2026. Results are recorded in `docs/benchmarks-postgres.md`.

Most notable 8-worker result:

- Sequential database clones: 2576 ms provision, 4320 ms total, 1743 ms cleanup
- Separate PostgreSQL containers: 14906 ms provision, 18363 ms total, 3456 ms cleanup
- Parallel database clones: 2210 ms provision, 2699 ms total, 489 ms cleanup

JVM max heap was 3920 MiB in the benchmark process. Peak resident Docker/container memory was not measured.

## Security Findings

- Baseline and worker databases revoke `PUBLIC` connect access.
- Worker roles are dedicated login roles and are not superuser or createdb roles.
- Worker roles receive explicit schema, table, and sequence privileges only after database cloning.
- The PostgreSQL administrator password defaults to a random per-builder secret; no getter exposes it.
- Cleanup is scoped to in-memory ownership records.
- `close()` does not expose an arbitrary database-delete method.
- The admin password is retained only by the engine configuration and is not included in the public worker lease API.

## Known Limitations

- Tests in the same acquired worker are not isolated from one another.
- PostgreSQL role passwords are held by HikariCP pools and are not intended for long-lived external distribution.
- A caller that obtains the admin password can escape database isolation.
- Cleanup retry depends on PostgreSQL remaining reachable and ownership state remaining live.
- No Windows process-spanning worker identity registry is implemented.
- JPA/Hibernate/Flyway are experimentally qualified with the repository's parallel worker sample; Liquibase and custom DataSource combinations remain unqualified.
- Redis is implemented as one dedicated container per worker. Kafka, Maven Surefire identity coordination, cross-JVM coordination, CLI, and benchmark dashboard remain incomplete.
- Benchmark results are single-run wall-clock measurements, not confidence intervals.

## Unresolved Defects

- Interrupted SQL operations are not fully cancellable by test branch alone; JDBC/Hikari calls rely on the configured pool and operation timeouts.
- Cross-process worker role/database collision is collision-resistant but is not a distributed reservation protocol.
- Shutdown timeout can reject cleanup completion; the resource remains tracked for retry if Docker/PostgreSQL remains available.

## Reproduction Commands

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
mvn -f examples/postgres-java/pom.xml exec:java '-Dexec.mainClass=io.curiousfixes.testbranch.example.PostgresExample' '-Dapi.version=1.44'
```

Failsafe reports:

- `testbranch-postgres/target/failsafe-reports/io.curiousfixes.testbranch.postgres.PostgreSqlTestBranchIT.txt`
- `testbranch-postgres/target/failsafe-reports/TEST-io.curiousfixes.testbranch.postgres.PostgreSqlTestBranchIT.xml`

## Product Classification

**EXPERIMENTAL.** This is not a release candidate: cross-JVM resource sharing, Kafka/Redis, Liquibase/custom-datasource qualification, vulnerability scanning, and equivalent-workload benchmarks remain outstanding.

## Next Milestone

Git remote synchronization completed. The local and remote `main` ref are both `ca5848615c50163276f7f448885b01bf9ffe34c2`; GitHub Maven CI run `46694140463` was queued at the end of synchronization.

Next implementation: qualify Liquibase and custom datasource lifecycle, then add cross-JVM coordination. Kafka and Redis remain unimplemented.
