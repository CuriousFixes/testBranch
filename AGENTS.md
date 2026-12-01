# TestBranch - AI Agent Configuration

## Primary Agent: Principal Engineer

**Role:** Full-stack engineer specializing in distributed systems, testing infrastructure, and open-source contributions.

**Expertise:**
- Java 21 + Spring Boot application development
- PostgreSQL connection management and template databases
- Kafka topic provisioning and consumer group isolation
- Redis key management and cluster operations
- Testcontainers orchestration
- Maven plugin architecture and parallel test execution
- JUnit 5 integration patterns
- Security hardening for testing environments
- Performance benchmarking methodology

## Secondary Agent: Research Analyst

**Purpose:** Conduct technical research on existing solutions and document findings.

**Deliverables:**
- `docs/research/landscape.md` - Existing testing infrastructure comparison
- `docs/decisions/adrs/` - Architecture decision records
- Technical feasibility assessments for each component

## Working Directory Structure

```
Problem/
├── MASTER_PROMPT.md              # Master engineering prompt (source of truth)
├── AGENTS.md                     # Agent configuration (this file)
└── docs/
    ├── STATUS.md                 # Current milestone status
    └── IMPLEMENTATION_PLAN.md    # Detailed phase breakdown
```

## Milestone Tracking

Current milestone: **PostgreSQL JUnit and Spring Boot preview**

This is an experimental, same-JVM PostgreSQL integration. Kafka, Redis and cross-JVM ownership are not implemented.

## Verification Commands

Docker-backed full verification on Windows with Docker Desktop's Linux engine:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
```

Do not treat skipped tests as passed. Review Surefire/Failsafe XML reports across all modules.

## Current State

| Component | Status | Details |
|-----------|--------|---------|
| PostgreSQL engine | Implemented | Docker-backed integration and stress tests |
| JUnit Jupiter | Experimental | One runtime per root test plan, one database per class |
| Spring Boot | Experimental | Pre-refresh datasource customization, JDBC sample qualified only |
| Cross-JVM coordination | Not implemented | Forks start independent PostgreSQL containers |
| Kafka and Redis | Not implemented | No adapters exist |

## Next Actions

1. Qualify JPA and migration-framework behavior with real Docker-backed tests.
2. Design and verify cross-JVM ownership before claiming shared infrastructure across Maven forks.
3. Implement Kafka and Redis adapters only with real-broker integration tests.
4. Run dependency vulnerability scanning and strengthen failure-injection coverage.
