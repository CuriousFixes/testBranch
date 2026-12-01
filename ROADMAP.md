# Roadmap

## Implemented

- PostgreSQL baseline, template clones, roles, pools, lifecycle hardening
- JUnit Jupiter class-scoped PostgreSQL leases
- Spring Boot pre-refresh PostgreSQL datasource integration
- JPA/Hibernate/Flyway and Liquibase isolated migration samples
- Redis dedicated containers per worker
- Kafka topics, consumer groups, and transactional producers
- Loopback cross-JVM PostgreSQL coordinator
- Independent Java process verification
- Reverse-order same-JVM multi-provider compensation
- Docker-backed verification and open-source packaging

## Next

- Shared infrastructure across Surefire/Failsafe forks
- Maven plugin or standard lifecycle integration for coordinator startup
- Kafka Spring support and explicit ACL design
- Redis Cluster rejection and supported shared Redis modes
- Real Kafka retry/DLQ application workflows
- PostgreSQL lost-response/Toxiproxy and restart fault injection
- JFR/async-profiler/JMH benchmark qualification
- Dependency/container vulnerability scanner execution
- Independent open-source consumer projects
- Maven Central publication configuration and authorization
