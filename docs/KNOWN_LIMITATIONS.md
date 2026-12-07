# Known limitations

> Recovery notice: release qualification is BLOCKED. Historical results and preview commands below are not acceptance evidence for the current source. See [FINAL_VALIDATION](FINAL_VALIDATION.md) and [RELIABILITY_CLOSURE](RELIABILITY_CLOSURE.md).

Classification: **EXPERIMENTAL**, not a production release candidate.

## Ownership and trust

- Coordination is run-scoped on loopback for cooperating processes under one trusted OS account. Bearer tokens authorize a run; PID/start-time fields detect conflicting retries, not authenticated process identity.
- Run directories enforce owner permissions/ACLs. Diagnostics redact known run/lease credentials and password fields; arbitrary exception/application data still needs review before sharing. The bootstrap descriptor contains the run token and is removed on graceful cleanup.
- Docker control, administrator credentials, the run token or the same trusted account can bypass these boundaries.
- Kafka topic/group/transaction identities are cooperative namespaces. Kafka authentication/ACL isolation is unimplemented. Group/transaction metadata may remain until broker destruction; topic deletion uses immutable IDs.
- Ambiguous topic creation remains tracked until the private broker is destroyed. Topic-name existence cannot establish ownership.
- A successful PostgreSQL database creation whose acknowledgement is lost can leave the database and role inside the private container until owner destruction. Per-resource reconciliation of that ambiguous outcome is unimplemented; names alone do not establish ownership.
- Live managers retain handles for cleanup retry. Process death loses those handles; persisted identifiers support explicit recovery, not distributed ownership authentication.
- SIGKILL cleanup is not automatic. The forced-owner Maven fixture uses an external guardian with explicitly recorded owned IDs. No unattended stale-resource deletion service exists.
- Run request tombstones have a 4096-entry capacity. Provisioning deliberately serializes lifecycle transitions; throughput is not optimized.
- Coordinator release diagnostics have separate bounded first/latest history, report/storage and capture quotas. Provider diagnostics use a per-JVM first/latest journal with one alternating backup, 16 categories and a 13.5 MiB physical reservation including fixed pending files and optional log tails. One tracked optional Docker collector has a separate bounded queue; original evidence writes do not wait for its network calls. Startup snapshots are explicitly labeled, and later inspection may find a container already removed. There is no hard Docker-call cancellation guarantee. This does not bound all historical diagnostic directories across past JVMs. Pending I/O remains tracked after the completion grace; client timeout is not cancellation. Stale pending files require explicit review and are never automatically deleted by name.
- The ownership ledger weakly references original cleanup exceptions. A caller still holding an original can observe its identity through `lastFailure`; after reclamation, that accessor supplies a bounded detached type summary. Retained resource handles and caller-owned snapshots can themselves hold application state. No universal heap-size bound is claimed.

## Providers and frameworks

- Redis uses dedicated standalone containers. Cluster-enabled servers are rejected; there is no prefix/logical-database fallback.
- PostgreSQL/Kafka sharing is within one coordinated run. Independent builds allocate independent servers/brokers.
- Restarting an owned PostgreSQL container invalidates its issued endpoints, even on the same port. A pgjdbc socket factory checks the exact container/image, start timestamp and loopback port before and after TCP connect, before protocol/credential transmission. Start a new TestBranch run after restart. Managed workers require Docker inspection access and the test-scoped PostgreSQL adapter; stripping URL guard parameters or constructing a custom datasource bypasses this protection. The runtime-only executable-JAR smoke test deliberately uses an unguarded, freshly validated endpoint and qualifies startup only.
- Redis/Kafka clients, including application-created Spring clients, do not have the PostgreSQL socket incarnation guard. Their automatic reconnect behavior is not fenced by TestBranch after a restart or port reassignment. Stop all workers before any manual infrastructure restart and start a new environment; transparent Redis/Kafka restart recovery is not qualified.
- New environment annotations consume Maven discovery. Older PostgreSQL annotations retain same-JVM behavior.
- Classes have independent contexts/resources; methods within a class share state and context cache entries.
- Repository fixtures qualify auto-configured JDBC/JPA/Flyway, the existing Liquibase PostgreSQL sample, Spring Kafka and Spring Data Redis. Arbitrary custom datasources, property overrides, migration configurations and context initializers remain unqualified.
- Managed Spring components stop before environment release. Applications must stop unmanaged threads/resources.
- Java 21/Maven 3.9.16 are targeted. Maven 4, mvnd, remote/cross-host coordinators and simultaneous builds writing the same checkout are unqualified.
- Default patched images need Linux Docker, local builds and initial network access. Image pulls/builds and Docker transport lack a hard end-to-end library deadline. Redis readiness/client waits have separate bounds.
- Custom image overrides bypass default security qualification. Kafka client 3.9.2 is an archived compatibility line; tested operations against Apache broker 4.3.2 do not qualify every newer feature.

## Evidence boundaries

- Redis byte-5 and PostgreSQL SSL failures used port 33060, where a native MySQL X listener was independently observed returning a ServerHello beginning with byte 5. Controlled host-listener and Docker-VM port collisions are reproduced and corrected by managed-range allocation and independent server identity checks. Full historical sender attribution remains qualified; see [reliability closure](RELIABILITY_CLOSURE.md). Failed full-reactor attempts remain retained.
- Historical Linux release 646/960 and Toxiproxy control refusal lack original cause evidence and remain unresolved. Correlated, protected pre-teardown diagnostics improve subsequent investigation; successful reruns do not resolve these incidents.
- Windows allocation inventories native TCP/reserved/dynamic ports and lets Docker allocate within a safe range; host inventory is not an atomic reservation against unrelated native services. Qualified Linux engines use the default ephemeral range; custom daemon/network settings require separate qualification. Native Windows netstat/netsh must be available. Custom images must support local psql/redis-cli identity checks. Redis/Kafka transparent restart recovery is unsupported; PostgreSQL issued URLs explicitly invalidate after restart.
- Kafka response-loss/stop failures are injected around real broker operations. Redis Toxiproxy cuts a real connection. Complete PostgreSQL/Kafka disruption, restart, storage-exhaustion and lost-DDL-response matrices remain unqualified.
- Bounded TLA+ models, two JCStress ledger cases, scoped PIT mutations, JFR and Linux async-profiler CPU/wall/allocation/lock captures have executed; results and assumptions are in [advanced qualification](ADVANCED_QUALIFICATION.md). They do not prove the Java implementation correct. Lincheck remains unexecuted; sparse profile samples do not establish a general bottleneck or speedup.
- Scans are point-in-time findings. The resolved BOM includes test/provided dependencies; it does not qualify the host OS, installed Maven runtime, every build plugin or arbitrary user images.
- Benchmark scope, sampling/observer overhead and uncertainty are documented separately. No general performance improvement or production throughput claim is made.
- The expanded matrix completed 576 timing/resource rows at 1/2/4/8 workers, but repetitions share one JVM and duplicated infrastructure starts serially. Sixteen workers were not admitted by the planning guard. These synthetic direct-provider results do not measure actual Maven-fork or external-application performance.
- Linux and Windows each completed 960-lifecycle bounded soaks, but an earlier Linux attempt failed at release 646/960 with HTTP 503 and no original provider cause. That failure remains unresolved. Later passes and sampled native-memory stabilization do not prove leak-freedom.
- Selected existing tests in three independent applications have passed local adapters and separate sibling-isolation checks; see [advanced qualification](ADVANCED_QUALIFICATION.md). Full upstream suites, production deployments and an external Redis application remain unqualified.
- External-app resource observations are single passes with differing versions/build-cache state and extra adapted assertions. Java/Docker maxima are separate samples, not a total peak or causal comparison; integration person-hours were not measured.
- Maven Central publication, namespace verification, signing credentials and explicit release authorization remain outstanding. These do not block local artifact installation/consumption.

- A newly retained Windows 500-write diagnostic test fails during atomic index replacement with `AccessDeniedException`, including against frozen source `515cccfa`. The locking/permission cause is not established; pending files and original ownership remain preserved. This is an unresolved qualification defect.
