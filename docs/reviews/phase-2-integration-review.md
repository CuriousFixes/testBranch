# Phase 2 Integration Review Addendum

## Verdict

**EXPERIMENTAL; NOT READY FOR RELEASE CANDIDATE.**

JUnit Jupiter and Spring Boot PostgreSQL integrations now exist and have real-container tests. Cross-JVM resource sharing, JPA/migration qualification, Kafka, Redis, and multi-provider compensation are still missing.

## New Findings and Fixes

### High: JUnit runtime could be instantiated more than once during parallel class startup

Root cause: synchronizing on the JUnit `ExtensionContext.Store` wrapper did not guarantee a common monitor. The two test classes started separate Testcontainers servers.

Fix: use the root store's atomic `getOrComputeIfAbsent` operation.

Regression: `PostgreSqlExtensionIT` launches two classes concurrently in one TestPlan, asserts distinct databases and one shared server address, and each class commits the same primary key with different values.

### Critical: Retry cleanup could delete a resource after a name collision

Root cause: cleanup attempted `DROP DATABASE IF EXISTS` and `DROP ROLE IF EXISTS` regardless of whether the current provisioning attempt successfully created them. On generated role collision, those names could belong to an existing worker.

Fix: cleanup is now conditional on resources confirmed created by the current attempt. Ambiguous command outcomes are not treated as proof of ownership; any leaked resource remains contained in the dedicated disposable PostgreSQL container.

Regression: deterministic injected suffix collision using actual PostgreSQL; verifies the first worker database and baseline survive the second worker's collision/retry.

### Critical: Baseline name collision could drop an existing database

Root cause: baseline initialization unconditionally attempted to drop the configured database after `CREATE DATABASE` failed. A configured name of `postgres` would target the existing administrative database.

Fix: cleanup now occurs only when `CREATE DATABASE` was confirmed successful. An ambiguous create outcome is left to disposable-container teardown instead of risking deletion of an unowned database.

Regression: configure baseline name `postgres`, assert initialization fails, and assert the administrative database remains present.

### Medium: Spring properties needed to precede DataSource creation

Design: Spring `ContextCustomizerFactory` selects the annotation and `ContextCustomizer` adds datasource properties before context refresh. The official Spring 6.2.12 Javadoc states that a `ContextCustomizer` customizes the context before it is refreshed.

Regression: `SpringBootIsolationIT` launches two `@SpringBootTest` classes concurrently, autowires Spring's `JdbcTemplate` and `DataSource`, commits the same key independently, and asserts one shared server with separate worker databases.

## Verification

Final `mvn clean verify` on Windows 11 / Java 21 / Docker Desktop Linux engine:

- `PostgreSqlTestBranchIT`: 16 tests, 0 failures, 0 errors, 0 skipped.
- `PostgreSqlStressIT`: 3 tests, 0 failures, 0 errors, 0 skipped; 2/4/8/16 workers, 3 cycles.
- `PostgreSqlExtensionIT`: 1 Failsafe harness, 0 failures/errors/skips; its nested launcher asserts 2 of 2 test classes passed.
- `SpringBootIsolationIT`: 1 Failsafe harness, 0 failures/errors/skips; its nested launcher asserts 2 of 2 Spring classes passed.

Three additional repeated module runs passed for JUnit and three for Spring. The reports count each outer harness as one test; each harness explicitly verifies two nested test-class executions.

## Scope and Limitations

- JUnit runtime scope is one root TestPlan in one JVM.
- Spring runtime scope is one JVM and matching baseline configuration; each annotated class gets a separate context/database.
- Maven forked JVMs do not share infrastructure.
- Spring JPA, Flyway, Liquibase, custom DataSource, and application-specific asynchronous shutdown are not qualified.
- Kafka, Redis, resource manifests, multi-provider rollback, and durable cross-process cleanup are not implemented.
- Docker/container failure injection and lost-response DDL fault injection remain open.
- Benchmark measurements remain non-equivalent single-run provisioning smoke data.
