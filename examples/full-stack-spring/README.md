# Independent Spring Boot reference application

Install the TestBranch reactor locally, then run `mvn clean verify` from this directory so its `.mvn` core extension loads. The independent build runs four Surefire and four Failsafe classes in two forks per phase.

The runnable application, entity/repository and AccountService live under src/main. Tests exercise JPA transactions, Flyway, transactional Spring Kafka producers/listeners, Spring Data Redis and Redis-backed Spring caching. All classes use the same keys and record IDs in their independent environments.

AccountService uses separate database and Kafka transactions; this example makes no distributed atomicity or reliable dual-write guarantee. A production delivery workflow would need its own outbox/retry design.

Normal application startup requires external Spring datasource/Kafka/Redis settings and an orders topic. Disable the test-only Maven owner outside qualification. TestBranch is a test dependency, and the application does not require TestBranch at runtime.

The corresponding Invoker consumers additionally verify fork identities and session-end cleanup from outside the Maven process. Root reactor totals exclude this independent build.