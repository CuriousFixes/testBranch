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
| Kafka producers/consumers | One broker per runtime, physical topics/groups per lease | 5 real Kafka broker tests plus 3 concurrency repeats | Implemented, same-JVM |
| Redis isolation | Dedicated Redis container per worker | 5 real Redis Docker tests for key/lock/TTL/shutdown isolation | Implemented, same-JVM |
| Coordinated multi-provider runtime | Reverse-order compensation runtime with acquired-lease indexing | Real PostgreSQL/Redis plus simulated Kafka provider failure compensation test | Implemented for same-JVM leases; broker failure compensation requires real broker fault injection |
| Spring Kafka | Not implemented | None | Blocked |
| Spring Data Redis | Not implemented | None | Blocked |
| Maven Central artifacts | No publication configuration yet | None | Blocked by authorization |
| Comparative benchmarks | Smoke benchmark only | Single trial | Needs hardening |
| Dependency/security scanning | GitHub dependency review workflow only | No local vulnerability report | Incomplete |
