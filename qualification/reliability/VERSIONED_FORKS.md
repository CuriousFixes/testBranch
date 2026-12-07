# Versioned Spring fork qualification

This is functional reliability qualification, not a timing benchmark or a release
publisher. The [workflow](../../.github/workflows/versioned-forks.yml) pins Maven
3.9.16 by its official distribution SHA-512, uses Java 21 and prepares unique
`0.1.0-audit.<source-commit-prefix>` coordinates from an immutable Git archive.

```powershell
python -I scripts/qualify-versioned-forks.py prepare --source HEAD --destination .audit/fork-experiment
python -I scripts/qualify-versioned-forks.py run --experiment .audit/fork-experiment --forks 4 --attempt 1
```

Preparation builds binary/source/Javadoc archives for eight libraries and nine
POMs (33 files), checks coordinates and expected public API entries, and preserves
all transformations and hashes. Every run starts with those bare 33 files in a
new local repository. Its read-only dependency cache excludes every
`io/curiousfixes/` path, so it cannot recover an omitted TestBranch artifact.
No deploy, signing, release-profile activation or upload command exists.

The independent Spring fixture retains its JPA/Flyway, Spring Kafka and Spring
Data Redis business assertions. Both test plugins and their overlap witnesses
use the requested actual fork count. One/two/four forks run the original four
worker classes per phase plus the executable-JAR test: nine tests. The eight-fork
variant explicitly generates four additional inherited worker classes per phase,
with file hashes recorded, and runs 17 tests. Its workload is larger; cross-row
wall times are not speedup measurements. Eight is never silently reduced to four.

Host admission requires 1280 MiB plus 384 MiB per requested fork. Docker engine
capacity is checked separately. Refused attempts retain `BLOCKED_HEADROOM` or
`BLOCKED_ENGINE_HEADROOM` and launch no Maven consumer. A guard refusal is not a
library failure or pass. Existing attempts are never overwritten.
Profiling admission adds a conservative 64 MiB reservation per owner/fork JVM;
this admission margin is not a guarantee about JVM native-memory consumption.

A read-only Docker event observer records selected lifecycle actions, exact
container/image/session identities, published ports and created anonymous-volume
identities before cleanup. Events omit exec-command bodies and arbitrary labels.
Owner manifests establish the matching run session; the observer never deletes
infrastructure. A pass requires actual fork PID cardinality, expected nonempty
JUnit reports, independent worker resource identities, unchanged artifact hashes,
observer termination and absence of every recorded owned container/anonymous volume.
Original private run/discovery files and generated dependency repositories are
excluded from CI uploads.

A launcher deadline does not imply cancellation of its Java children. On deadline,
the attempt remains incomplete with a tracked launcher and retained witnesses for
explicit recovery; it does not kill only a shell parent and report cleanup.
Automatic orphan recovery is not claimed. Windows/private permissions and Linux
mode restrictions apply to local evidence directories.

[Ten synthetic contract controls](../../scripts/tests/test_versioned_probe_contract.py)
reject corrupt/missing inventories, coordinate/content/hash mismatches, snapshot
candidate dependencies, traversal and ineffective fork parameterization. They
exercise admission before launch and remain effective under `python -O`. These
fixtures are checker tests, not compiled-library execution evidence.

An optional `run ... --record-phases` starts JFR at VM startup, before provider
lifecycle operations. A separate four-fork CI experiment exercises this path.
It records typed durations for client calls, server queue wait, provider acquisition,
manifest writes, responses, PostgreSQL database cloning, Hikari construction,
administrative JDBC connection/identity queries, socket connection and Docker
incarnation inspection. Socket timing excludes PostgreSQL negotiation/authentication;
administrative JDBC timing includes it. Client/server durations are monotonic;
wall-clock timestamps across JVMs do not establish a shared monotonic clock.

The client sends a fresh random nonce. Both ends derive an opaque trace UUID;
business request IDs, credentials, endpoints, exception messages and payloads are
excluded from typed events. PostgreSQL explicitly carries that optional opaque
association across pgjdbc's connection thread and into worker pool configuration.
Worker connection events remain associated with their acquisition, including later
connections from that pool. The default client deadline and ownership checks are
unchanged. Recordings have VM buffer limits, not a promised hard disk or I/O deadline.

The strict Java 21 exporter rejects missing/oversized/empty recordings, unexpected
payload-bearing event types, data-loss notifications and malformed typed fields.
CI uploads validated JSON, excluding original JFR/private discovery files. Profiling
runs are explicitly excluded from timing comparisons. Spring/Lettuce initialization
and complete Kafka metadata subphases still need separate measurement. Docker
snapshots and successful reruns alone do not establish a bottleneck or resolve the
historical Windows deadline. Source-exact full reactor, security, upstream adoption
and final preview gates remain separate.
