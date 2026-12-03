# Product qualification

Classification: **EXPERIMENTAL**. Updated December 3, 2026.

## Evidence status

The current engineering candidate is undergoing fresh full-reactor verification. Exact final counts, source commit and CI run links will be recorded after completion. Incomplete, stale or skipped reports are not passes.

Historical baseline `4904ac06cf5d46b642ca26d2d49b9069781008de` had 37 Failsafe and 13 Surefire report-listed tests: 50 total, zero failures/errors/skips. The earlier total of 38 Failsafe tests was incorrect. Baseline CI: [46706358819](https://github.com/CuriousFixes/testBranch/actions/runs/46706358819).

Verified incremental commits already pushed: `7277ad4` (Kafka ownership, 14 targeted integration tests) and `e103205` (Redis/core cleanup ledgers, 12 targeted Redis integration tests and 15 core tests). They are historical incremental evidence, not final candidate counts.

## Implemented qualification scope

| Capability | Implementation and evidence |
|---|---|
| PostgreSQL | Template clones, roles, pools and lifecycle/stress suites; actual container removal verification |
| Kafka | Opaque identities, request reservation/tombstones, collision-safe mappings, creation-acknowledged topic IDs, metadata readiness, immutable-ID deletion, retry/ambiguity ledgers and lifecycle locking |
| Redis | Unique request/container ownership, bounded readiness/Lettuce timeouts, partial-start cleanup, independently tracked cleanup stages and retries; Cluster rejection |
| Coordinator | Atomic lifecycle/reservation, maintained strict JSON, request/body limits, bounded executor/backpressure, private run storage, redacted manifests, idempotent release and stale-request rejection |
| Framework recovery | Same-ID retry after lost acquisition response; recoverable pending request identity; reachable local-owner cleanup retry; annotation baseline fingerprint validation |
| Core compensation | Retained typed resource ledger; reverse-order cleanup; retries only unresolved resources; serialized concurrent close |
| Actual Maven forks | Core session extension and independent Invoker projects at fork counts 2/4; shared PostgreSQL/Kafka, independent databases/topics/groups/Redis; simultaneous independent builds |
| Maven failures | Expected Surefire/Failsafe failures, forced worker termination, forced owner termination with external-guardian recovery, unsupported-mode rejection |
| Spring | Pre-refresh JDBC/Kafka/Redis properties; JPA/Flyway and Liquibase consumer variants; transactional producers/listeners, Redis access, context caching and destruction ordering |
| Network faults | Real Redis Toxiproxy cut/recovery; Kafka broker-backed injected administrative/response faults |
| Security | Resolved test-inclusive OSV scan, patched provider/sidecar image scans; push/scheduled OSV/Trivy/CodeQL gates |
| Packaging | Binary/source/Javadoc profile, local installation, isolated independent consumer compilation; disabled-by-default Central upload configuration |

Evidence sources include provider `*IT` suites, coordinator `ProtocolTest`/`EnvironmentSessionTest`/`CoordinatorOwnershipIT`, core deterministic/jqwik cases, Spring harnesses and `testbranch-maven-extension/src/it`. Harness-launched nested tests are asserted internally and not double-counted as XML entries. Invoker's deliberate failures/crashes are distinct from root reactor results.

## Supported configuration and trust

Java 21, Maven 3.9.16, Linux Docker containers, and the packaged patched default images are the target configuration. Library provider ports and coordinator bind loopback. Windows Docker Desktop and Linux CI evidence must be recorded separately.

One Maven session owns a run; independent build directories own independent infrastructure. New environment annotations consume Maven discovery and validate baseline fingerprints before allocation. Legacy direct acquisition permits requests without a fingerprint. Older PostgreSQL annotations remain same-JVM adapters.

The bearer token authorizes cooperating tests under one trusted local account. PID/start metadata is a consistency check, not independently authenticated identity. Kafka namespaces are cooperative, not ACL enforcement. Docker administrators and callers holding the run token are outside that isolation boundary.

SIGKILL cannot run cleanup hooks. Forced-owner qualification explicitly uses an external guardian and private ID ledgers; no automatic orphan deletion is claimed.

## Reproduction and artifacts

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
python scripts/summarize-test-reports.py
mvn -Partifacts install -DskipTests -Dinvoker.skip=true
```

Root reports: module `target/surefire-reports` and `target/failsafe-reports`. Independent builds: extension `target/invoker-reports`, consumer build logs, identity evidence, per-run cleanup summaries and guardian reports. CI uploads qualification artifacts. Installation preparation skips execution and is not test evidence.

See [security evidence](security-qualification.md), [benchmark methodology/results](benchmarks-full-stack.md), [traceability](requirements-traceability.md), [limitations](KNOWN_LIMITATIONS.md) and [publication preparation](guides/release-preparation.md).

## Remaining acceptance limits

Kafka authentication/ACL isolation and Redis Cluster are unsupported and rejected where selectable. Full PostgreSQL/Kafka network-failure matrices, automatic SIGKILL recovery, formal/model/mutation qualification, arbitrary Spring customizations and independent external adoption remain unqualified. Benchmark conclusions must remain limited to executed trials. Maven Central publication requires explicit authorization.
