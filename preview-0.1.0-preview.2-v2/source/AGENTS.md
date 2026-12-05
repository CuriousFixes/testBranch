# TestBranch agent configuration

## Principal engineer

Implement Java 21/Maven infrastructure with explicit ownership, retryable cleanup and evidence-backed isolation. MASTER_PROMPT.md remains the engineering source of truth.

## Research analyst

A secondary research agent may maintain landscape research, architecture decisions and feasibility assessments. Distinguish proposals from implementation and executed evidence.

## Milestone

**EXPERIMENTAL ownership corrections, actual Maven forks and combined Spring environments.**

PostgreSQL, Kafka and dedicated Redis providers exist. The new loopback environment coordinator and Maven core extension coordinate real Surefire/Failsafe workers. Older PostgreSQL annotations remain same-JVM integrations. Kafka ACLs and Redis Cluster are unsupported.

## Verification

Windows with Docker Desktop's Linux engine:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
python scripts/summarize-test-reports.py
```

Do not count skipped/missing tests as passes. Review root XML separately from deliberately failing Invoker consumers. Preserve handles/manifests when cleanup is unresolved. Never delete resources from name matching alone.

Default Dockerfiles build patched images locally. Security qualification scans resolved test dependencies and exact generated images. A BOM alone is not a vulnerability scan.

Keep EXPERIMENTAL classification. Do not claim automatic SIGKILL recovery, authorization-enforced Kafka isolation, Redis Cluster, complete network-fault matrices, formal verification or general speedups without implementation and executed evidence.

Maven Central requires explicit maintainer authorization. Local artifact generation, installation and independent consumer qualification remain authorized.
