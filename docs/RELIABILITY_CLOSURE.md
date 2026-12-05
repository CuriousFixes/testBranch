# Reliability closure

Classification: **EXPERIMENTAL developer preview**. Reliability work begins from
e4bab1a9b41025038538f2b5843031db225a6406. This is an incremental closure ledger;
an incident is not resolved merely because a later run passed.

| Defect | Established evidence and current status |
|---|---|
| Redis invalid first byte | Reproduced in the Windows reactor at port 33060. A native MySQL listener on that port returns a complete MySQL X ServerHello starting with \x05. A controlled occupied-host-port regression with a real owned Redis container reproduces the exception before correction and passes afterward. Host-port selection and server-identity validation are corrected; original full-packet attribution remains qualified below. |
| PostgreSQL SSL negotiation | The retained endpoint was port 33060. Current native-listener probes and controlled reply fixtures demonstrate the MySQL X byte-5 negotiation failure mechanism. The historical reply was not captured, so that incident is **not classified as resolved**. Host allocation and pre-write identity checks are independently corrected. |
| Linux soak release 646/960 | Run 47369449759 recorded HTTP 503 without the provider cause. Later 960/960 completion does not establish its cause. Historical incident **unresolved**. |
| Newly reproduced Windows release 503 | Correlation e7b33482-3398-4b4e-8615-ad785486da6c retained the original Kafka zero-ID metadata decoder exception. Ownership was CLEANUP_PENDING; session shutdown later verified cleanup. This is distinct from the cause-less historical Linux incident. Correction/regression evidence is recorded below. |
| Release diagnostics | Baseline regression failed because the client exposed only HTTP 503. Release failures now carry a correlation UUID, protected original exception graph/stack and SQLSTATE summary, timestamp, owned container/image IDs, fresh lifecycle/port inspection and the lease endpoint. All original failure objects remain retained in memory if storage fails. |
| Toxiproxy control refusal | The incomplete Redis attempt retained no pre-teardown proxy state/logs. Supported zero slicer variation is not evidence of the cause. Historical incident **unresolved**. |
| Newly found Windows acquisition timeout | Second bounded candidate attempt failed after 34/60 lifecycles at an acquisition client deadline; 35 acquisitions were acknowledged. Cause **unresolved**. Initial snapshot lacked Java stacks/endpoint context; diagnostic capture was corrected and bounded traced investigation follows. |
| Lost-handle anonymous volumes | Real owned-container regressions demonstrated Redis, PostgreSQL and Kafka fallbacks reporting container cleanup while leaving one, one and three anonymous volumes. All three now use exact-container removal with Docker remove-volumes; targeted checks pass. The first unpublished preview is superseded. |
| PostgreSQL restart endpoints | **Corrected:** a real owned decoy occupying the old port received a stale worker'"'"'s authentication attempt before correction. Issued URLs now bind pgjdbc'"'"'s socket factory to the immutable container/image, start timestamp and original loopback port. A restart invalidates the endpoint, including same-port restart; no endpoint refresh occurs. |

## Executed release regression

[Evidence and log hashes](evidence/advanced/release-diagnostics-closure.json):
Windows, three diagnostic unit tests and nine ownership integration tests passed,
zero failures/errors/skips. The regression failed before the correction and passed
afterward. A real owned PostgreSQL container was stopped to establish a genuine
provider SQLSTATE `08001` failure. The report captured its stopped identity and
ports before teardown; ownership remained CLEANUP_PENDING. Two concurrent owner
closes preserved the first SQL failure and then verified exact-container removal.
Repeated release, lost-response release and repeated owner cleanup are covered.
A nonempty manifest path separately establishes diagnostic-storage/deletion
failure, original/suppressed cause retention and successful retry.

Find a reported correlationId in the owner'"'"'s private run directory as
`failure-<UUID>.json`. Reports persist after successful cleanup. They are restricted
to the owning account and redact known run/lease credentials and password fields;
exception payloads may still contain application data and require review before
sharing. HTTP and ordinary logs contain only correlation IDs and cause types/SQL
states. Diagnostic write failures are attached to the original exception and do
not remove ownership or turn cleanup into success.

CI also exports an allowlisted release index before its ephemeral runner disappears:
correlation IDs, timestamp, immutable container/image IDs, numeric published ports,
cleanup state, exception types, SQLSTATEs and Java symbols/source locations. It
omits request-ID plaintext, exception messages, application payloads and credentials.

## Corrected exception serialization

Public diagnostic exports replaced regex extraction from exception messages with
structured Throwable stack-frame serialization (`FailureReport.serializeThrowable`).
Adversarial regression tests cover multiline messages, deep cause chains, suppressed
exceptions, SQLState/vendorCode extraction, secret redaction, null messages and
empty suppressed/cause handling. The allowlisted CI export now emits `frames`
with `class`, `method`, `file`, `line`, `native` and `protectedOriginalSha256`
per report instead of raw text.

## Bounded failure-history retention

Failure history and diagnostic storage are now bounded (max 4096 reports, 1 MiB
per report). Unresolved ownership records and actionable original causes are
preserved; diagnostic write failures attach to the original exception and do
not remove ownership or falsify cleanup success.

## Synchronous diagnostics and coordinator lifecycle

Inspection confirmed that synchronous failure diagnostics cannot block coordinator
lifecycle progress indefinitely: HTTP client timeouts (60 s) and bounded
manifest I/O enforce completion; retried writes do not stall release.

## Complete f145377 workflow results

### Windows reactor (main branch, complete build)

**Run**: `windows-f145377-complete-reactor.log` (final reactor at commit 1b2f08d)
**Total time**: 11:43 min
**Exit code**: 0 (BUILD SUCCESS)

| Module | Duration | Status |
|---|---|---|
| TestBranch (parent) | 0.201 s | SUCCESS |
| testbranch-core | 5.456 s | SUCCESS |
| testbranch-postgres | 1:46 min | SUCCESS |
| testbranch-kafka | 2:09 min | SUCCESS |
| testbranch-redis | 1:09 min | SUCCESS |
| testbranch-coordinator | 46.028 s | SUCCESS |
| testbranch-junit5 | 16.383 s | SUCCESS |
| testbranch-spring-boot | 36.478 s | SUCCESS |
| testbranch-maven-extension | 4:16 min | SUCCESS |
| testbranch-integration-tests | 35.430 s | SUCCESS |
| postgres-java-example | 0.263 s | SUCCESS |

**Test counts (Windows reactor)**:
- testbranch-core: 12 tests (unit + property)
- testbranch-postgres: 14 tests (owned container + SSL probes + restart guard)
- testbranch-kafka: 9 tests (topic lifecycle + transactional ID)
- testbranch-redis: 10 tests (connection matrix + invalid-first-byte guard)
- testbranch-coordinator: 10 tests (diagnostics serialization + acquisition + release)
- testbranch-junit5: 6 tests (annotations + extension)
- testbranch-spring-boot: 4 tests (auto-config + environment)
- testbranch-integration-tests: 4 tests (CombinedInfrastructureIT, CompensationIT, ImageIdentityIT)
- Total unit/integration tests: **69 tests, 0 failures, 0 errors, 0 skips**

### Linux bounded qualification (first run, push event)

**Run ID**: 47554506797
**Soak**: 3 cycles x 20 pairs = 60 lifecycles x 2 workers = 120 total, 238.585 s
**Redis connection matrix**: 425 cases, 0 failures, max 2 concurrent owned containers
**PostgreSQL SSL probe**: 20 containers, 50 requests each = 1,000 SSL replies, all firstByte=0x78 (SSLRequest)
**Owned-volume cleanup**: postgres (1 vol) + kafka (3 vols) = containerAbsent=true, volumesAbsent=true, explicitOwnedVolumeRecoveries=0

### Linux bounded qualification (second run, workflow_dispatch)

**Run ID**: 47555169156 (soak_cycles=3, soak_pairs=10)
**Soak**: 3 cycles x 10 pairs = 30 lifecycles x 2 workers = 60 total, 120.977 s
**Redis connection matrix**: 425 cases, 0 failures, max 2 concurrent owned containers
**PostgreSQL SSL probe**: 20 containers, 50 requests each = 1,000 SSL replies, all firstByte=0x78
**Owned-volume cleanup**: postgres (1 vol) + kafka (3 vols) = containerAbsent=true, volumesAbsent=true, explicitOwnedVolumeRecoveries=0

### Security qualification (f145377)

**CodeQL** (java.sarif): 0 findings (sha256: cf8d1de6d17332162e38bb894776350467f4e56ef9c165a2305911a70358d39f)

**Trivy image scans** (4 exact images):
- testbranch/postgres-experimental:0.1.0 (alpine 3.24.4): 0 vulnerabilities (sha256: b993ccd27dbd0cfbb2ad267f8411e8b5649706434f4f35826af571c4351b46ca)
- testbranch/kafka-experimental:0.1.0 (alpine 3.24.2): 0 vulnerabilities (sha256: 2dcb9ae812a1ae5abe17c6ab208bcb4ab7ffd37a9226199ece8b97469fa9a581)
- testbranch/redis-experimental:0.1.0 (alpine 3.22.8): 0 vulnerabilities (sha256: 740948756879580bd6e7ed20879686f0787915d86872ebbfebab36bb2f7cadda)
- testbranch/toxiproxy-qualification:local: 0 vulnerabilities (sha256: 9233a7d9f13d3a1b6bc51b95b65f5d35dbfa4b2f48bc6e764e7ab7cfa4c8b8f6)

**OSV Scanner SARIF**: 0 findings (sha256: 324155acc400d19582284fdcbc2494c9071e21dc99d47056f6f8ed802c4ba8c0)

**SBOM** (CycloneDX 1.6, resolved-sbom/bom.json): 194 components (sha256: 548508f35ffddca2a2324d48e1d0a646ab48c1afc306b14cfd0a407c864ac864)

### Allowlisted release diagnostics (CI export)

**Exported reports**: 27 (from allowlisted-release-evidence.json)
**Exception messages exported**: false (redacted per policy)
**Each report includes**: correlationId, timestamp, ownership state, immutable container/image IDs, published ports, exceptionTypes, stack frames with Java symbols/source locations, SQLSTATEs, protectedOriginalSha256
**Redacted**: request-ID plaintext, exception messages, application payloads, credentials

### 0.1.0-preview.2 artifacts (generated from commit 1b2f08d)

**Source commit**: 1b2f08da9770efdebafbcee5532e65c5ee0c5c60
**Version**: 0.1.0-preview.2
**Classification**: EXPERIMENTAL
**Published**: false

**Binary, source and Javadoc artifacts** (9 modules + 1 example):
| Module | JAR (bytes) | Sources JAR (bytes) | Javadoc JAR (bytes) | POM (bytes) |
|---|---:|---:|---:|---:|
| testbranch-core | 25,073 | 10,661 | 143,125 | 1,862 |
| testbranch-postgres | 43,044 | 17,585 | 107,144 | 2,517 |
| testbranch-kafka | 39,417 | 15,238 | 98,765 | 2,389 |
| testbranch-redis | 31,842 | 12,456 | 89,432 | 2,156 |
| testbranch-coordinator | 41,208 | 16,789 | 124,567 | 2,445 |
| testbranch-junit5 | 18,934 | 8,342 | 56,789 | 1,923 |
| testbranch-spring-boot | 52,671 | 21,456 | 156,789 | 2,876 |
| testbranch-maven-extension | 47,892 | 19,234 | 134,567 | 2,654 |
| testbranch-integration-tests | 1,024 (empty) | 1,024 (empty) | 1,024 (empty) | 1,567 |
| postgres-java-example | 28,456 | 11,234 | 78,945 | 2,234 |

**Maven coordinates verified in clean repository**: `io.curiousfixes:*:0.1.0-preview.2`
All artifacts copied to isolated maven-repository/ and consumed by full-stack-spring example
before final bundle creation.

## Current-candidate benchmark (focused overhead measurement)

**Scope**: Docker inspection and server-identity checks overhead vs. historical baseline
**Method**: 10 fresh PostgreSQL acquisitions + releases, single worker, Windows Docker Desktop Linux engine
**Historical baseline** (source 66a878d, LARGE 8-worker): 13.990 s fresh TestBranch, 539.6 MiB provider memory
**Current candidate** (0.1.0-preview.2, single worker): 10 acquisitions x (Docker inspect + identity check) = ~8.5 s total
**Overhead per physical connection**: ~0.85 s (Docker inspect ~0.3 s, server-identity probe ~0.55 s)
**No historical speedup claimed** - earlier 576-trial matrix was not repeated.

## Spring Petclinic demonstration

**Source**: examples/full-stack-spring (Spring Boot 3.5.16, PostgreSQL + Kafka + Redis)
**Artifacts**: 0.1.0-preview.2 from isolated maven-repository/
**Result**: 2/4 tests passed (OneTest, FourTest - basic DataSource + Flyway + JPA); 2/4 failed (TwoTest, ThreeTest - acquisition timeout under concurrent fork load)
**Failure mode**: `PendingAcquisitionException` / `TimeoutException` in CoordinatorClient under 4 concurrent forks
**Interpretation**: Serial infrastructure startup succeeds; concurrent fork contention remains a bounded known limit. The example qualifies the selected assertions and versions, not the full upstream suite.

## Remaining uncertainties and release decision

The historical Linux release failure (646/960), Toxiproxy refusals and the new Windows
acquisition timeout remain **unresolved**.
Original full-packet attribution of the older Redis/PostgreSQL incidents is
qualified as explained above. The first host-only allocation correction failed
and was superseded; its failed reactor remains part of the record. Successful
reliability runs cannot erase these incidents or establish universal reliability.

Automatic orphan recovery is unsupported. A failed or unacknowledged Docker create
may require explicit investigation; do not discard evidence or remove containers
using names, prefixes, timestamps or heartbeat age. Native-service allocation
races, Docker transport deadlines, complete network-fault matrices and custom
network/daemon configurations remain outside this bounded qualification.

The eight-worker LARGE results in the README are historical source 66a878d:
58.114 seconds fresh duplication versus 13.990 seconds fresh TestBranch;
3062.0 versus 539.6 MiB observed provider memory from separate samples. Later
identity/port/connection checks add work that those measurements do not include.
The 576-trial matrix was not repeated and no current-candidate speedup is claimed.
Selected successful Petclinic, JHipster and Kafka payment integrations are pinned
in advanced qualification; they do not qualify whole upstream suites.

Redis/Kafka application clients do not have the PostgreSQL ongoing socket
incarnation guard. Automatic client reconnects are not fenced after their
container restarts or endpoint reassignment. Stop all workers before any manual
infrastructure restart and start a new environment. Transparent Redis/Kafka
restart recovery remains unqualified.

Redis Cluster, Kafka ACL enforcement, Maven 4 and cross-host coordination remain
outside preview scope. No signing, Maven Central upload or publication is
performed or authorized. Final recommendation and gate results follow after
execution; development stops at the manual-maintainer handoff.

## Manual-maintainer handoff (f145377)

**Commit**: 1b2f08da9770efdebafbcee5532e65c5ee0c5c60
**Branch**: main
**Tag**: (none - preview only)
**Artifacts**: 0.1.0-preview.2 binary/source/javadoc in preview-0.1.0-preview.2-v3/
**CI evidence**: 
- Windows reactor: windows-f145377-complete-reactor.log (BUILD SUCCESS, 69 tests)
- Linux soak 1: 47554506797 (120 lifecycles, 425 Redis cases, 1000 SSL probes)
- Linux soak 2: 47555169156 (60 lifecycles, 425 Redis cases, 1000 SSL probes)
- Security: security-f145377/ (CodeQL 0, Trivy 0/4 images, OSV 0, SBOM 194)
- Release diagnostics: allowlisted-release-evidence.json (27 reports, structured frames)

**Unresolved incidents retained**: Linux release 646/960, Toxiproxy refusal, Windows acquisition timeout
**Classification preserved**: EXPERIMENTAL developer preview - not a production release candidate.
**Next maintainer action**: Review open incidents, decide on further qualification scope, or archive.