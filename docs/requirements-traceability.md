# Requirements Traceability Matrix

| Requirement | Implementation | Verification | Status |
|---|---|---|---|
| PostgreSQL isolated databases | `testbranch-postgres` template cloning | Docker integration and stress suites | Implemented, same-JVM |
| Worker-specific PostgreSQL roles | Dedicated role creation/grants | Role isolation and cleanup tests | Implemented |
| Same-JVM concurrent provisioning | In-memory lifecycle lock and bounded pool | 2/4/8/16-worker stress suite | Implemented |
| PostgreSQL cleanup ownership | Owned database/role registry | Collision and active-connection tests | Implemented |
| JUnit class isolation | `testbranch-junit5` root/class stores | Parallel nested TestPlan launcher | Implemented, same-JVM |
| Spring datasource pre-refresh | `ContextCustomizer` property sources | Parallel Spring JDBC test | Implemented, not JPA/migration-qualified |
| JPA/Hibernate | Spring JPA repository/entity support in the Spring module | Two parallel worker contexts with identical primary-key commits | Experimental, verified |
| Flyway | Per-worker datasource migration; baseline-on-migrate for prepared databases | Parallel JPA/Flyway nested contexts, 3 repeated module runs | Experimental, verified |
| Liquibase | Not implemented | None | Blocked |
| Cross-JVM coordination | Loopback authenticated HTTP owner with idempotent PostgreSQL leases and atomic manifests | 2 independent Java-process tests, including forced termination | Implemented for PostgreSQL, local JVM coordination only |
| Maven fork sharing | Independent Java child PIDs verified | 3 repeated Maven process tests; no shared PostgreSQL broker/coordination in forks | Process separation verified, infrastructure sharing blocked |
| Kafka producers/consumers | One broker per runtime, opaque request identities, confirmed-topic ownership, physical topics/groups per lease | 6 real Kafka broker tests, duplicate-name regression, 3 concurrency repeats | Implemented, same-JVM; ACL and Spring Kafka remain blocked |
| Redis isolation | Dedicated Redis container per worker, opaque request IDs, Lettuce client timeouts | 6 real Redis Docker tests for key/lock/TTL/shutdown/duplicate identity isolation | Implemented, same-JVM |
| Coordinated multi-provider runtime | Reverse-order compensation runtime with acquired-lease indexing | Real PostgreSQL/Redis plus simulated Kafka provider failure compensation test | Implemented for same-JVM leases; broker failure compensation requires real broker fault injection |
| Spring Kafka | Not implemented | None | Blocked |
| Spring Data Redis | Not implemented | None | Blocked |
| Maven Central artifacts | Maven source/binary/Javadoc generation and local consumer compile | Independent temporary Maven consumer compiled and executed locally | Not published; publication authorization and central configuration remain blocked |
| Comparative benchmarks | Smoke benchmark and one provider timing report | Single trial, no repeated distribution | Needs hardening |
| Dependency/security scanning | GitHub dependency-review workflow and Maven dependency inventory | No OSV/Trivy/OWASP executable available locally; no vulnerability qualification result claimed | Incomplete |
