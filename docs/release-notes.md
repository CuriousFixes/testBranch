# TestBranch 0.1.0-SNAPSHOT Release Notes

## Experimental Capabilities

- PostgreSQL worker isolation through baseline/template databases and dedicated roles.
- JUnit per-class worker resources and Spring pre-refresh datasource integration.
- JPA/Hibernate/Flyway and Liquibase isolated migration tests.
- Dedicated Redis containers per worker with Lettuce.
- Kafka broker isolation with physical topics and consumer groups.
- Loopback authenticated PostgreSQL cross-JVM lease coordinator.
- Independent process and repeated lifecycle verification.
- Reverse-order same-JVM multi-provider compensation runtime.

## Verification

The latest complete local reactor passed across PostgreSQL, JUnit, Spring, Redis, Kafka, coordinator, core, and integration modules. Individual provider suites reported real Docker-backed tests with no report-listed skips.

Source JAR and Javadoc/JAR generation completed locally. An independent temporary Maven consumer compiled and executed against locally installed snapshot coordinates.

## Not Included

- Cross-fork shared infrastructure.
- Kafka Spring/Kafka ACL integration.
- Redis Cluster support.
- Maven Central publication.
- Completed OSV/Trivy/OWASP/container vulnerability qualification.
- Statistical benchmark suite.

This snapshot remains EXPERIMENTAL.
