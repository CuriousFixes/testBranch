# Known Limitations

## Isolation and Lifecycle

- PostgreSQL worker databases are isolated at test-class scope in the JUnit and Spring adapters. Tests inside one class share state.
- Runtime sharing is in-process for JUnit/Spring. PostgreSQL also has an experimental loopback HTTP coordinator for independent Java processes, but separate Maven forks and durable multi-build coordination remain unimplemented.
- Spring integration supplies datasource properties before context refresh and has been verified with JDBC and JPA/Hibernate/Flyway samples. Liquibase, custom datasource beans, migration optimization, and arbitrary context initializers remain incomplete.
- Failure injection for a lost network response after successful DDL, PostgreSQL restart, storage exhaustion, and container-stop failure is not implemented.
- A dedicated PostgreSQL role limits ordinary worker access but is not a security boundary against a caller with administrator credentials.

## Providers and Product Scope

- Kafka uses one broker per runtime and verified physical topic/group mappings; Spring Kafka, ACLs, retry/DLQ application automation, and cross-JVM broker sharing are not implemented. Redis uses dedicated containers per worker and no shared Redis cluster/logical-database mode is currently supported.
- No coordinated multi-resource transaction/compensation runtime exists.
- No CLI, Maven lifecycle plugin, cross-JVM identity integration, stale-resource cleanup command, or distributed leases exist.
- No public Maven repository artifact has been published.

## Evidence and Performance

- Existing PostgreSQL timings are single-run provisioning smoke data, not a statistically valid workload benchmark.
- CPU, resident memory, disk, Kafka, Redis, and end-to-end application throughput were not measured.
- External adoption against independent open-source applications has not been evaluated.
- Dependency vulnerability scanning has not been run as part of this increment.

## Supported Verification Environment

The repository has been verified locally with Java 21, Maven 3.9.16, and Docker Desktop 29.9.3 on Windows 11 using its Linux engine. Other operating systems and Docker providers are not yet qualified.
