# Independent Spring Boot reference application

Install the TestBranch reactor locally, then run `mvn clean verify` from this directory so its `.mvn` core extension loads. The independent build runs four Surefire and five Failsafe tests in two forks per phase. The ninth test launches the executable JAR in a separate Java process against its owned environment and verifies that PostgreSQL is present while TestBranch remains absent from runtime dependencies. Run `python ../../scripts/verify-reference-application.py` afterward to check complete reports, fork identities and session cleanup.

The runnable application, entity/repository and AccountService live under src/main. Tests exercise JPA transactions, Flyway, transactional Spring Kafka producers/listeners, Spring Data Redis and Redis-backed Spring caching. The eight workload classes use the same keys and record IDs in their independent environments; the separate JAR test checks application startup.

AccountService uses separate database and Kafka transactions; this example makes no distributed atomicity or reliable dual-write guarantee. A production delivery workflow would need its own outbox/retry design.

Normal application startup requires external Spring datasource/Kafka/Redis settings and an orders topic. The packaged PostgreSQL runtime driver supports the normal datasource configuration. Disable the test-only Maven owner outside qualification with `-Dtestbranch.enabled=false`. TestBranch is a test dependency, and the application does not require TestBranch at runtime. The JAR smoke test explicitly baselines its known non-empty test database at version zero; normal application configuration retains Flyway's default safeguards.

The corresponding Invoker consumers additionally verify fork identities and session-end cleanup from outside the Maven process. Root reactor totals exclude this independent build.
