# TestBranch - Milestone Status

## Current Milestone

**Phase 1 - PostgreSQL Isolation Engine**

Status: Independent adversarial review complete; Phase 1 verdict is NEEDS HARDENING.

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
- Integration test count: 14
- Stress test count: 3
- Failures: 0
- Errors: 0
- Skipped: 0
- Repeated suite run: 3 successful invocations
- Clean `mvn clean verify` report duration: 14.98 seconds
- Earlier repeated report durations: 24.40 seconds and 15.80 seconds in repeated runs
- Docker API compatibility: `-Dapi.version=1.44`

The suite executed one real container and real PostgreSQL databases. It is not a mock-only implementation check.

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
- Cleanup is scoped to in-memory ownership records.
- `close()` does not expose an arbitrary database-delete method.
- The admin password is retained only by the engine configuration and is not included in the public worker lease API.

## Known Limitations

- Tests in the same acquired worker are not isolated from one another.
- PostgreSQL role passwords are held by HikariCP pools and are not intended for long-lived external distribution.
- A caller that obtains the admin password can escape database isolation.
- Cleanup retry depends on PostgreSQL remaining reachable and ownership state remaining live.
- No Windows process-spanning worker identity registry is implemented.
- No Kafka, Redis, Spring Boot, Maven Surefire identity plugin, CLI, or benchmark dashboard is implemented.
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

## Next Milestone

Phase 2 should implement external worker identity coordination and Maven/Surefire integration only after a real multi-process identity test is added. Kafka and Redis remain separate milestones.
