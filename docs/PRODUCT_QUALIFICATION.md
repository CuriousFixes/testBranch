# Product Qualification

## Candidate

- Candidate implementation commit: `648f5639bc0f944b2cb0f2bf206dbb41630f7f25`
- Remote: `origin/main`
- Remote URL: `https://github.com/CuriousFixes/testBranch`
- GitHub Actions Maven CI run: `46694140463`
- Classification: EXPERIMENTAL

## Verified Implemented Scope

- PostgreSQL template database cloning.
- Dedicated worker database and role ownership.
- Independent HikariCP pools.
- Same-JVM concurrent PostgreSQL worker provisioning.
- JUnit root-TestPlan runtime and per-class database scope.
- Spring pre-refresh datasource properties with real parallel JDBC contexts.
- Docker-backed integration and concurrency stress suites.

## Unverified or Unsupported

- Cross-JVM infrastructure sharing.
- Maven fork coordination.
- Kafka isolation.
- Redis isolation.
- Coordinated PostgreSQL/Kafka/Redis acquisition.
- JPA/Hibernate and Flyway worker migration behavior are experimentally verified.
- Liquibase migration qualification and migrate-once/clone optimization remain incomplete.
- Spring Kafka or Spring Data Redis.
- Maven Central publication.
- Statistical comparative benchmarks.
- Completed dependency or container vulnerability qualification.

## Verification Commands

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
```

Final local report totals were 16 PostgreSQL integration tests, 3 PostgreSQL stress tests, 1 JUnit harness, and 1 Spring Boot harness, all without failures, errors, or skips.

## Release Artifact Evidence

- Maven `package` and source/Javadoc generation completed.
- Primary PostgreSQL JAR and Spring Boot JAR were inspected; Spring JAR contains `META-INF/spring.factories`.
- A temporary independent Maven consumer compiled and executed against locally installed PostgreSQL/JUnit/Spring snapshot coordinates.
- OSV-Scanner, Trivy, OWASP Dependency-Check, and dependency-check executables are not installed in the local environment. GitHub dependency-review and Maven dependency trees are available, but a complete vulnerability result was not executed.

## Final Reactor Evidence

The final 10-module `mvn clean verify` run on December 1, 2026 reported 38 Failsafe tests across provider/framework/coordinator/integration suites: 16 PostgreSQL, 3 PostgreSQL stress, 5 Redis, 5 Kafka, 2 PostgreSQL coordinator, 2 combined infrastructure, 1 JUnit, 1 JPA/Flyway, 1 Liquibase, 1 Spring JDBC, and 1 integration harness. It also ran the core and Maven process unit tests. Every report-listed test passed; no report-listed test was skipped.

The reactor completed successfully in 2 minutes 30 seconds. Docker test containers were stopped, and no provider test container remained active after verification.

GitHub Actions latest runs for the Redis, Kafka, coordinator, and runtime commits are successful. The older JPA/Flyway commit run failed before the corrected Flyway/Liquibase separation commit; later corrective and runtime commits passed.

## Release Readiness

The project is not STABLE or RELEASE CANDIDATE. It is EXPERIMENTAL. Remaining blockers are Maven-fork shared infrastructure, Kafka/Redis Spring integrations, Spring Kafka/Redis, real cross-fork Kafka/Redis coordination, Toxiproxy lost-response/failure injection, rigorous repeated benchmarks, vulnerability scanning, and Maven Central publication authorization.

## Remaining Acceptance

Kafka, Redis, JPA/migrations, cross-JVM coordination, Maven fork verification, real-world consumer qualification, security scanning, and rigorous repeated benchmarks remain before release-candidate classification.
