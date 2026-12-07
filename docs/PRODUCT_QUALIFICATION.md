# Product qualification

> Recovery notice: release qualification is BLOCKED. Historical results and preview commands below are not acceptance evidence for the current source. See [FINAL_VALIDATION](FINAL_VALIDATION.md) and [RELIABILITY_CLOSURE](RELIABILITY_CLOSURE.md).

Classification: **EXPERIMENTAL**. Updated December 3, 2026.

This historical baseline is supplemented by [advanced qualification](ADVANCED_QUALIFICATION.md)
and the current [reliability closure](RELIABILITY_CLOSURE.md); its candidate hashes
and test totals do not describe later reliability changes.

## Evidence status

Delivery candidate **`b698b99f9055805c9bde2f748c38b3300e0bf464`** passed both expanded Linux CI workflows:

| Gate | Exact run | Executed result |
|---|---|---|
| Maven reactor and independent application | [47162504668](https://github.com/CuriousFixes/testBranch/actions/runs/47162504668) | 24 Surefire + 66 Failsafe root tests, 10 Invoker scenarios, and 9 independent application tests; zero report-listed failures/errors/skips |
| Dependency, image and static analysis | [47162505481](https://github.com/CuriousFixes/testBranch/actions/runs/47162505481) | OSV scanned 194 reactor/130 application packages; four exact image scans and expanded CodeQL; zero findings |

The Linux root reactor took **8 minutes 22 seconds**. Independent application verification took **1 minute 13 seconds**, after a successful artifact installation. [Reactor CI summary](evidence/reactor-ci-b698b99.json) and [Linux security identities/results](evidence/security-ci-b698b99.json) preserve provenance. CodeQL in this delivery compiled the standalone application's main/test sources in addition to reactor sources. Later documentation-only commits preserve this qualified implementation.

The Windows full reactor completed on December 3 at 22:30:45 IST in **8 minutes 14 seconds**: all 11 reactor projects succeeded. Direct module XML contains **24 Surefire tests and 66 Failsafe tests**, with **zero failures, errors or skips**, across 6 Surefire and 18 Failsafe suites. All **10 independent Invoker scenarios** passed separately. [Root report summary](evidence/root-tests-2026-12-03.json).

Library/benchmark source: `b32e9a1e7fa284b7ba457bc302342ee898ec4a15`; subsequent `2a5c69a181c10a555c212dd5de55718a3e8bfa04` fixes report-directory scoping without changing runtime Java. Complete Linux Maven CI for `b32e9a1`: [47156493579](https://github.com/CuriousFixes/testBranch/actions/runs/47156493579), succeeded. Security CI for `2a5c69a`: [47157809482](https://github.com/CuriousFixes/testBranch/actions/runs/47157809482), succeeded: test-inclusive OSV, four image scans and CodeQL. CodeQL's security-extended SARIF contains zero findings. Subsequent delivery changes add reference-application runtime packaging qualification and provenance without changing the qualified library runtime.

The report-guard candidate also passed complete Linux Maven CI: [47157808804](https://github.com/CuriousFixes/testBranch/actions/runs/47157808804). Its totals remain 24 Surefire and 66 Failsafe tests plus 10 Invoker scenarios.

The standalone `examples/full-stack-spring` application passed **9 tests** (4 Surefire, 5 Failsafe) in two actual test forks per phase at 22:52:44 IST (1 minute 4 seconds). The additional test launched the executable JAR with runtime dependencies alone, verified the PostgreSQL driver and absence of TestBranch runtime JARs, and started the application against an owned environment. [Independent report/fork/cleanup summary](evidence/reference-application-2026-12-03.json). These tests are excluded from reactor totals.

An earlier Windows attempt failed once during the Redis timeout regression's initial connection. Isolated, Redis-suite and full-reactor reruns passed; the cause remains unresolved and is recorded in [limitations](KNOWN_LIMITATIONS.md). Incomplete, stale or skipped reports are not passes.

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
mvn -Partifacts install -DskipTests "-Dinvoker.skip=true"
```

Root reports: module `target/surefire-reports` and `target/failsafe-reports`. Independent builds: extension `target/invoker-reports`, consumer build logs, identity evidence, per-run cleanup summaries and guardian reports. CI uploads qualification artifacts. The report checker reads direct module outputs only and requires expected module/report-kind pairs; downloaded CI reports and deliberately failing consumers cannot inflate totals.

Local artifact installation completed at 22:31:28 IST in 20.790 seconds. Binary, source and Javadoc JARs exist for all eight library modules: **24 artifacts**, with [paths, sizes and SHA-256 hashes](evidence/artifacts-2026-12-03.json). They are installed under the local Maven repository's `io/curiousfixes` directory. The integration-test-only module is excluded from the source/Javadoc artifact count. Installation preparation skips execution and is not test evidence. No Central upload or signing credentials were used.

See [security evidence](security-qualification.md), [benchmark methodology/results](benchmarks-full-stack.md), [traceability](requirements-traceability.md), [limitations](KNOWN_LIMITATIONS.md) and [publication preparation](guides/release-preparation.md).

Benchmark execution completed: **40 timing-only and 24 separate resource trials**, two workers and four strategies in fresh/warm infrastructure modes, with identical immutable scanned image IDs. Five timing samples per strategy/mode yield nominal t intervals; three resource samples record observed maxima and explicit sampling pauses. TestBranch mean totals were 12.063 seconds fresh and 3.566 seconds warm, versus manual sharing at 11.658 and 3.050 seconds. No general speedup is supported. Raw data, machine details and uncertainty are committed under `docs/benchmark-data/2026-12-03` and summarized in the linked report.

## Remaining acceptance limits

The later [December 5 adversarial qualification](ADVANCED_QUALIFICATION.md)
records Windows/Linux 108-test reactors, 960-lifecycle soaks on both systems,
the complete 576-row scale matrix, scoped model/concurrency/mutation checks,
three independent applications and seven scanned dependency inventories.
Those dated results supplement this historical baseline and preserve failed
and incomplete attempts. Classification remains EXPERIMENTAL.

Kafka authentication/ACL isolation and Redis Cluster are unsupported and rejected where selectable. Full PostgreSQL/Kafka network-failure matrices, automatic SIGKILL recovery and arbitrary Spring customizations remain unqualified. At this frozen baseline, model/mutation qualification and independent external adoption had not executed. Subsequent bounded model, mutation, fault and three-application evidence is recorded separately in [advanced qualification](ADVANCED_QUALIFICATION.md); it is not a proof of the Java implementation. Benchmark conclusions must remain limited to executed trials. Maven Central publication requires explicit authorization.
