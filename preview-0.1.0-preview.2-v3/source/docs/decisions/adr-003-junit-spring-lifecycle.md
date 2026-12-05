# ADR-003: JUnit and Spring PostgreSQL Scope

- Status: Accepted for experimental adapter
- Date: 2026-12-01

## Context

JUnit callbacks can provide class-scoped resources, while Spring's TestContext must receive datasource properties before the ApplicationContext refreshes. Separate JVMs cannot share static runtime state.

## Decision

The JUnit Jupiter adapter supports one TestBranch PostgreSQL runtime per JUnit root `ExtensionContext` and one database lease per annotated test class. The root store's atomic `getOrComputeIfAbsent` operation publishes the runtime when classes start concurrently. Its lifecycle closes the manager when the root test plan closes; `AfterAllCallback` releases each class lease.

The Spring adapter uses `ContextCustomizerFactory` and `ContextCustomizer`. The customizer installs `spring.datasource.url`, username, and password before context refresh. A per-JVM registry shares the PostgreSQL server for matching baseline configuration and allocates one database/role/pool per annotated class. A disposable-bean callback releases the class lease after the Spring context's ordinary singleton beans are destroyed.

Both adapters treat a test class as a worker scope. Methods within one class share that class's database. Different Maven forked JVMs do not share the server or runtime; each process starts its own Testcontainers server.

## Linearization and Ownership

- JUnit runtime creation linearizes at root `Store.getOrComputeIfAbsent`.
- JUnit lease creation linearizes at the class store's `getOrComputeIfAbsent`.
- Spring runtime map access is guarded by one static JVM lock. Runtime creation completes before insertion; later matching configurations increment the context reference count.
- The lease remains owned by the extension/runtime until class teardown.
- Spring datasource settings are added as highest-precedence environment properties before refresh.
- Close callbacks release only the lease captured for that class; the runtime closes when its last Spring context releases it.

## Consequences

- Context keys differ by test class so incompatible worker datasources are not reused from Spring's context cache.
- Context startup cost is paid per annotated test class, while the PostgreSQL server is shared inside one JVM.
- Different configurations in one JUnit root are rejected by the JUnit adapter; the Spring adapter uses separate managers per configuration.
- There is no cross-JVM registry, owner manifest, fencing, or crash recovery yet.
- The integration does not rewrite Flyway/Liquibase settings. They connect through the injected datasource and run in the created worker database when configured by the application.
