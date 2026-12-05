# JUnit and Spring PostgreSQL Integration

## Requirements

- Java 21
- Docker with a running Linux container engine
- One JVM process per TestBranch runtime

## JUnit Jupiter

Add `testbranch-junit5` as a test dependency. Put baseline DDL and seed SQL on the test classpath, then annotate each worker class:

```java
@TestBranchPostgreSql(baselineScript = "/baseline.sql")
class RepositoryIT {
    @Test
    void writesToAnIsolatedDatabase(PostgreSqlWorkerLease database) throws Exception {
        try (var connection = database.dataSource().getConnection()) {
            // Execute operations against this class's database.
        }
    }
}
```

A method parameter may be `PostgreSqlWorkerLease` or `javax.sql.DataSource`. All classes in one JUnit test plan using this annotation must use the same image, baseline database name, and baseline script. The runtime starts one PostgreSQL server per plan and provisions one cloned database, role, and pool per test class. JUnit's class parallel execution remains an explicit JUnit configuration choice.

## Spring Boot

Add `testbranch-spring-boot` as a test dependency:

```java
@SpringBootTest
@TestBranchSpringPostgreSql(baselineScript = "/baseline.sql")
class RepositoryIT {
    @Autowired JdbcTemplate jdbcTemplate;
}
```

The adapter contributes datasource URL, username, and password before context refresh. Spring creates its usual datasource and dependent beans from those properties. Worker scope is the test class/context, not the method. Contexts from different classes use separate worker databases and are not shared by the Spring context cache.

Flyway and Liquibase use the worker datasource if their normal Spring Boot configuration is active. The extension does not alter migration configuration or claim that arbitrary application initializers run in a particular migration order beyond Spring Boot's normal lifecycle.

## Lifecycle and Boundaries

- TestBranch owns one container per runtime/JVM.
- Each annotated test class gets one database and role.
- Methods within the same class share mutable database state and must reset it themselves.
- JUnit/Spring callbacks release class resources; the runtime closes when its plan/last context ends.
- These older PostgreSQL-only annotations create separate runtimes across forks. Use the new environment annotations and Maven core extension for coordinated sharing across actual forks.
- TestBranch does not make arbitrary application code safe if it uses administrator credentials or hardcoded external datasource settings.
- This adapter is experimental and verified only with the repository's Docker-backed samples.
