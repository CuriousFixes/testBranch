# TestBranch

**EXPERIMENTAL. Release qualification is currently BLOCKED.** Recovery status,
verified corrections and remaining gates are in [FINAL_VALIDATION](docs/FINAL_VALIDATION.md).
No preview bundle has passed all mandatory release gates. Artifacts remain unpublished.

TestBranch gives cooperating integration-test workers owned PostgreSQL, Kafka and
standalone Redis resources, with explicit lifecycle tracking and retryable cleanup.
Java 21, Maven 3.9.16 and a Linux Docker engine are the qualified toolchain.

Workers can share a physical service while keeping separate mutable state. PostgreSQL workers
receive cloned databases and restricted roles on one owned server. Kafka workers receive distinct
topics, consumer groups and transactional identities on one owned broker; cooperating clients must
use the supplied mappings because Kafka ACL enforcement is unsupported. Redis workers receive
separate standalone containers, so key cleanup cannot erase another worker's state.

## Build and run the independent example

From the repository root on Windows with Docker Desktop's Linux engine:

```powershell
java -version
mvn -version
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
docker info
mvn -B -ntp clean verify
python -I scripts/summarize-test-reports.py
mvn -B -ntp -Partifacts install -DskipTests "-Dinvoker.skip=true"
cd examples/full-stack-spring
mvn -B -ntp clean verify
python -I ../../scripts/verify-reference-application.py
```

On Linux, omit the Windows pipe override. Use the same Docker endpoint in Maven
and its workers. Default images build locally from packaged Dockerfiles on first
use and require network access and memory headroom. Artifact assembly with tests
skipped does not count as a reactor verification pass.

The independent Spring fixture exercises JPA, Flyway, Spring Kafka and Spring
Data Redis using the local artifacts. Its current default is two real Maven forks
per test phase. Higher fork counts remain under reliability investigation.
It is an internal fixture; upstream application adapters are separate.

## Modules and integrations

| Module | Responsibility |
|---|---|
| `testbranch-core` | Resource leases, reverse compensation and ownership ledger |
| `testbranch-postgres` | PostgreSQL provisioning, role/database isolation and endpoint incarnation guard |
| `testbranch-kafka` | Private broker, immutable topic ownership and cooperative group/transaction namespaces |
| `testbranch-redis` | Dedicated standalone Redis containers and server-identity checks |
| `testbranch-coordinator` | Authenticated loopback coordination and bounded release diagnostics |
| `testbranch-junit5` | `@TestBranchPostgreSql` and `@TestBranchEnvironment` |
| `testbranch-spring-boot` | `@TestBranchSpringPostgreSql` and `@TestBranchSpringEnvironment` context integration |
| `testbranch-maven-extension` | Maven owner lifecycle, actual Surefire/Failsafe workers and Invoker consumers |
| `testbranch-integration-tests` | Combined-provider, compensation and image-identity qualification |

The PostgreSQL-only annotations retain their same-JVM integration. Environment
annotations consume Maven discovery for coordinated workers. Default Dockerfiles
use PostgreSQL 16, Redis 7.4 and Apache Kafka 4.3.2 bases, with locally applied
package updates. Custom images and custom datasource overrides need separate qualification.

## Evidence and performance

The historical eight-worker LARGE synthetic Linux experiment at source `66a878d`
reported the following fresh means and separately sampled provider memory:

| Strategy | Fresh seconds | Observed provider memory, MiB |
|---|---:|---:|
| Full duplication | 58.114 | 3062.0 |
| TestBranch | 13.990 | 539.6 |

These are bounded experimental results from three timing trials. Infrastructure
started serially; workers ran in one JVM. Memory excludes application JVMs and the
Docker daemon. The experiment does not measure actual Maven forks, external
applications or current reliability checks. [Methods and raw evidence](docs/evidence/advanced/scale-66/RESULTS.md)
retain those limits. Current performance comparisons remain unqualified; the
previous unsupported 0.85-second-per-connection claim is withdrawn.

Historical adapters ran selected original Petclinic tests (2), JHipster tests (17)
and Kafka payment tests (3), with an added sibling-isolation check for each.
[The pinned sources and patches](qualification/adoption/README.md) describe their
scope and original licenses. Fresh final-artifact reproductions remain required;
these results do not qualify whole upstream suites or production deployments.

## Troubleshooting and cleanup

A release HTTP 503 includes a correlation ID. Retain it and the owner's private
run directory. `failure-<UUID>.json` contains bounded private exception evidence;
optional container inspection can remain pending or fail. A release waits at most
two seconds for diagnostic completion, then leaves the server task tracked.
`CoordinatorClient.diagnostics()` reports capture/storage counters. Diagnostic
limits preserve first/latest information and omitted counts independently of
resource ownership. Provider evidence has separate bounded first/latest storage and optional Docker
collection. A Windows atomic index-replacement failure remains unresolved; preserve its pending
files and private failure details rather than deleting them to restart a test.

Private evidence may contain application data. Use the typed, allowlisted export
for sharing, and retain originals for investigation:

```powershell
python -I scripts/verify-release-diagnostics.py --output target/release-diagnostics.json
```

Choose a new output path for each attempt. The verifier rejects missing output,
invalid schema/counts and unexpected public fields. Legacy exception text is omitted.

An invalidated PostgreSQL endpoint requires a new environment. Issued managed URLs
verify container/image, start timestamp and original loopback port before protocol
traffic. Stop all workers before restarting providers. Redis/Kafka reconnects do
not have this ongoing fence. Do not strip guard parameters to reuse a stale URL.

Retain unresolved ownership records and retry explicit cleanup. After abnormal
termination, recovery requires recorded immutable IDs and verified run ownership.
Names, prefixes, timestamps and heartbeat age do not authorize deletion.
Anonymous-volume cleanup has real-container regression evidence; it is not a
universal leak-freedom guarantee.

Kafka ACL enforcement, Redis Cluster, Maven 4/mvnd, cross-host coordination,
automatic SIGKILL orphan recovery and complete network-fault matrices remain
outside scope. The [reliability ledger](docs/RELIABILITY_CLOSURE.md) keeps unresolved
incidents open. The [preview guide](docs/DEVELOPER_PREVIEW.md) describes local
preparation only. Maven Central and GitHub release publication are unauthorized.
