# TestBranch

TestBranch is an **experimental Java 21 test library** for giving parallel integration-test classes independent PostgreSQL databases while reusing one PostgreSQL container within a JVM.

## Phase 1: PostgreSQL worker isolation

The `testbranch-postgres` module provides a dedicated Testcontainers-managed PostgreSQL server, baseline database initialization, worker database cloning, dedicated worker roles, and independent HikariCP pools.

Implemented guarantees:

- Worker-level isolation only; tests in the same worker are not individually isolated.
- Each worker database is cloned from an initialized baseline using `CREATE DATABASE ... WITH TEMPLATE ...`.
- Each worker receives a dedicated PostgreSQL login role with access restricted to its owned database and explicit table/sequence privileges.
- Cleanup terminates connections only to owned databases and drops only tracked owned databases and roles.
- Provisioning and cleanup are concurrency-aware, repeatable cleanup retries are supported, and new acquisitions reject after shutdown starts.

Current scope limits:

- Test methods in one class share that class's database.
- JUnit and Spring runtime sharing is within one JVM/TestPlan only. Separate Maven forks start separate containers.
- Kafka or Redis isolation
- Spring Data JPA compatibility qualification
- Maven fork coordination or plugin integration
- Distributed coordination or stale-resource recovery
- CLI or dashboards

## Public API

```java
try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder().start()) {
    branch.initializeBaseline("CREATE TABLE account (id integer PRIMARY KEY, value text NOT NULL);");

    try (PostgreSqlWorkerLease worker = branch.acquire("order-service-1")) {
        try (var connection = worker.dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE account SET value = 'committed' WHERE id = 1");
            }
            connection.commit();
        }
    }
}
```

## Build

Requirements:

- Java 21
- Maven 3.9+
- Docker Desktop with the Linux engine running

Windows Docker named-pipe verification:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_HOST_OVERRIDE='localhost'
mvn clean verify
```

The Docker API compatibility setting is enforced by Failsafe as `-Dapi.version=1.44`.

## JUnit Jupiter

Add the JUnit adapter as a test dependency, then put schema/seed SQL on the test classpath:

The `0.1.0-SNAPSHOT` artifacts are not published to Maven Central. These coordinates work in the reactor or after a local Maven install; external installation is not available yet.

```xml
<dependency>
    <groupId>io.curiousfixes</groupId>
    <artifactId>testbranch-junit5</artifactId>
    <version>0.1.0-SNAPSHOT</version>
    <scope>test</scope>
</dependency>
```

```java
@TestBranchPostgreSql(baselineScript = "/baseline.sql")
class RepositoryIT {
    @Test
    void writesToAnIsolatedDatabase(PostgreSqlWorkerLease database) throws Exception {
        try (var connection = database.dataSource().getConnection()) {
            // This class receives its own worker database.
        }
    }
}
```

`DataSource` may be injected instead of `PostgreSqlWorkerLease`. One runtime/server is created per JUnit test plan, with one database and pool per annotated class.

## Spring Boot

Use the Spring adapter instead when the test loads a Spring context:

```xml
<dependency>
    <groupId>io.curiousfixes</groupId>
    <artifactId>testbranch-spring-boot</artifactId>
    <version>0.1.0-SNAPSHOT</version>
    <scope>test</scope>
</dependency>
```

```java
@SpringBootTest
@TestBranchSpringPostgreSql(baselineScript = "/baseline.sql")
class RepositoryIT {
    @Autowired JdbcTemplate jdbcTemplate;
}
```

The Spring `ContextCustomizer` installs worker datasource properties before context refresh. Each annotated class/context receives its own database. The example is verified with Spring Boot JDBC auto-configuration; JPA, migration frameworks, and custom datasource configurations are not yet qualified.

See [JUnit and Spring guide](docs/guides/junit-spring-postgresql.md), [known limitations](docs/KNOWN_LIMITATIONS.md), and [ADR-003](docs/decisions/adr-003-junit-spring-lifecycle.md).

## Verification

The Docker-backed suite is named `PostgreSqlTestBranchIT` and is executed by Maven Failsafe. Maven reports are written under:

- `testbranch-postgres/target/surefire-reports/`
- `testbranch-postgres/target/failsafe-reports/`
- `testbranch-junit5/target/failsafe-reports/`
- `testbranch-spring-boot/target/failsafe-reports/`

## Example

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
mvn -pl examples/postgres-java -am compile
mvn -pl examples/postgres-java exec:java '-Dexec.mainClass=io.curiousfixes.testbranch.example.PostgresExample'
```

## Benchmark

The benchmark compares sequential clones, separate PostgreSQL containers per worker, and parallel database cloning at 1, 2, 4, and 8 workers:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
mvn -pl examples/postgres-java -am compile
mvn -pl examples/postgres-java exec:java '-Dexec.mainClass=io.curiousfixes.testbranch.example.PostgreSqlProvisioningBenchmark'
```

Memory totals are JVM max-heap values; Docker container memory is not claimed unless separately measured.
