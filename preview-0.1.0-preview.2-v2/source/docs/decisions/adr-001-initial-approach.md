# ADR-001: Worker-Level Isolation Before Per-Test Isolation

- Status: Proposed
- Date: 2026-12-01

## Context

Integration tests share mutable PostgreSQL, Kafka, Redis, Spring contexts, and asynchronous work. Per-method isolation is substantially more complex and cannot be guaranteed merely by naming databases, topics, or Redis keys. The repository is in the research phase and has no implementation to preserve.

## Decision

TestBranch will initially provide worker-level isolation. A worker is a Maven Surefire or Failsafe fork or an explicitly configured JUnit worker process. Resources are leased to that worker for the worker's lifetime. Per-method isolation is not claimed.

PostgreSQL isolation will be implemented first. Database-level isolation is the default because it provides stronger separation than schema-only isolation, especially for pooled connections and database-specific objects. Each worker database will receive a dedicated PostgreSQL login role, because a database name in a JDBC URL alone does not prevent application code or a misconfigured pool from choosing a shared role and connecting to another database. The worker role is granted access only to its owned database and is not granted access to the baseline or administrative database.

The core module will contain worker identity, lease ownership, and lifecycle coordination only. It will not depend on Spring Boot. PostgreSQL, Kafka, Redis, JUnit 5, Spring Boot, Testcontainers, and Maven integration remain separate adapters.

Infrastructure ownership is explicit: cleanup may mutate only names and resources recorded as owned by the active test run. Cleanup must be idempotent and retryable.

## Consequences

- Tests assigned to the same worker must reset shared state according to a documented policy.
- Application contexts must receive resource configuration before dependent beans are created.
- Infrastructure reuse reduces provisioning cost but does not isolate tests within one worker.
- PostgreSQL cloning is bounded by server limits and active connection restrictions.
- Worker-role passwords are generated per resource and are held only by the associated Hikari pool. The admin role is used only for baseline setup and ownership-scoped provisioning/cleanup.
- Kafka and Redis receive isolated implementations only after correctness mechanisms are verified; key-prefix or logical-database strategies do not imply complete isolation.

## Rejected Alternatives

- Per-method isolation in the first implementation: rejected because application context and asynchronous lifecycle behavior cannot make this guarantee reliably.
- Redis key prefixes as a complete isolation mechanism: rejected because Lua, Pub/Sub, transactions, locks, and cluster behavior can escape or complicate namespace assumptions.
- Automatic destruction of every similarly named database: rejected because resource ownership cannot be inferred safely from a name pattern.
- Spring-dependent core abstractions: rejected because the core library must remain reusable outside Spring Boot.
