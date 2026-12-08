# TestBranch

**EXPERIMENTAL. Overall release acceptance is BLOCKED by the Windows reliability gates.** A completed, unpublished `0.1.0-preview.4` bundle is available for manual maintainer testing. [Final validation](docs/FINAL_VALIDATION.md) separates artifact completion from release acceptance.

TestBranch gives cooperating integration-test workers isolated mutable state while sharing owned infrastructure. PostgreSQL workers receive cloned databases and restricted roles on one server. Kafka workers receive distinct topic, consumer-group and transactional identities on one broker. Redis workers receive separate standalone containers. Explicit ownership and retryable cleanup keep unresolved resources available for recovery.

Kafka namespacing requires clients to use the supplied mappings; it has no ACL enforcement. The coordinator runs on loopback under one trusted OS account. These boundaries are for cooperating test processes.

## Try the exact unpublished bundle

Use Java 21, Maven 3.9.16, Python and a Linux Docker engine. First-use image builds need network access and adequate free memory. On Windows, use Docker Desktop's Linux engine:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
gh run download 48028135920 -R CuriousFixes/testBranch -n unpublished-preview-candidate -D .audit/preview4-download
python -I scripts/verify-preview-artifacts.py --bundle .audit/preview4-download/testbranch-0.1.0-preview.4-47865514c2b0.zip --manifest .audit/preview4-download/candidate.json --bundle-record .audit/preview4-download/bundle.json
python -I scripts/consume-preview-bundle.py --preview .audit/preview4-download --destination .audit/preview4-consumer-1 --forks 2
```

Run these commands from this repository. On Linux omit the Windows pipe override. Use a new destination for each attempt and preserve failed attempts. The consumer resolves only the bundle's own 33 files plus third-party dependencies in isolated repositories, exercises Spring/JUnit/Maven coordination and executable application startup, and verifies exact container/volume cleanup. The [preview guide](docs/DEVELOPER_PREVIEW.md) also covers direct Maven installation and application adoption.

## Maven and Spring integration

`testbranch-maven-extension` owns a Maven session and coordinates actual Surefire/Failsafe workers. `@TestBranchEnvironment` and `@TestBranchSpringEnvironment` consume that discovery; the Spring adapter supplies JDBC, Kafka and Redis settings before context creation. The older PostgreSQL-only annotations remain same-JVM integrations. [The full-stack reference fixture](examples/full-stack-spring) exercises JPA/Flyway, Spring Kafka, Spring Data Redis and caching; it is a separate internal Maven application.

The eight libraries are core, PostgreSQL, Redis, Kafka, coordinator, JUnit 5, Spring Boot and Maven extension. The ten-module reactor also includes combined integration tests and a PostgreSQL Java example. The parent is an additional reactor project. Default images use PostgreSQL 16, Redis 7.4 and Kafka 4.3.2 with local package updates. Custom images and application overrides require separate qualification.

Same-byte preview.4 Linux consumers passed two forks, two independent four-fork executions and two eight-fork profiled executions. Native Windows passed one and two forks once each; current four-fork qualification is blocked by memory admission and an unresolved historical timeout. No unrestricted parallel-support claim is made. [Executed configurations](docs/PRODUCT_QUALIFICATION.md) include counts and cleanup evidence.

## Independent application evidence

Fresh pinned upstream Petclinic, JHipster and Kafka payment selections passed with the exact preview.4 binaries. Original/adapted counts were **2/3, 17/18 and 3/4**; each adaptation adds a peer-isolation check. These are selected classes, not whole upstream suites. [Sources, patches and reproduction](qualification/adoption/README.md) identify the exact revisions and retained assertions.

## Current experimental performance

The current-artifact actual-Maven-fork comparison retained 108 timing rows across small/medium/large workloads at one/two/four workers. TestBranch was slower than manual sharing in every measured group. For four workers/LARGE, median provision-through-cleanup times were **28.130s sequential, 36.722s full duplication, 24.840s manual sharing and 26.692s TestBranch**. PostgreSQL/Kafka duplication starts concurrently; each worker runs a full workload, so total work grows with worker count.

![Current bounded actual-fork comparison](docs/figures/current-fork-comparison.svg)

Three randomized repetitions per strategy describe these runs only. The harness preallocates direct-provider leases and excludes coordinator HTTP acquisition and Maven-extension discovery. Eight-worker timing attempts stopped before warmup at the memory guard. In a separate same-image Petclinic comparison of the same two original methods, medians were **20.876s original versus 22.842s TestBranch**. Separate profiling runs are excluded from timing summaries. [Methods, raw tables and limitations](docs/ADVANCED_QUALIFICATION.md) retain unfavorable results.

The historical eight-worker LARGE experiment at `66a878d` reported fresh means **58.114s full duplication versus 13.990s TestBranch**, and observed provider memory **3062.0 versus 539.6 MiB**. It used one JVM, serial duplicated startup and earlier code. These bounded experimental results do not establish current or universal speedups. The unsupported 0.85-second connection-overhead claim is withdrawn.

## Failure handling and troubleshooting

For a release HTTP 503, retain the correlation ID, private run directory, original provider cause and ownership manifest. Typed diagnostics preserve first/latest failures and omitted counts with bounded storage. Optional Docker collection can remain pending; client timeout is not cancellation. Share only the validated public export:

```powershell
python -I scripts/verify-release-diagnostics.py --output target/release-diagnostics-new-attempt.json
```

Choose a new output path. Private evidence may contain application data. Never delete unresolved ownership records to clear diagnostic quotas. Retry explicit cleanup using the retained handles. Names, prefixes, timestamps and expired heartbeats do not authorize infrastructure deletion.

An owned PostgreSQL restart invalidates its issued managed endpoints, even on the same port. Stop workers and create a new environment; preserve URL guard parameters. Redis/Kafka clients lack that ongoing reconnect fence. A Windows atomic diagnostic-index replacement failure remains unresolved, as do historical Linux 646/960 release and Toxiproxy control failures. [Reliability closure](docs/RELIABILITY_CLOSURE.md) records causes only where established.

Kafka ACL enforcement, Redis Cluster, Maven 4/mvnd, cross-host coordination, automatic SIGKILL recovery and complete network-fault matrices remain outside immediate scope. [Known limitations](docs/KNOWN_LIMITATIONS.md) describes trust and coverage. Maven Central and GitHub release publication remain unauthorized.
