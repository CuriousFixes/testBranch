# Known limitations

**EXPERIMENTAL; overall release acceptance BLOCKED.** Source candidate `47865514c2b0aa90afae3b57dd8ce8881ff72018` has a completed unpublished bundle, but the Windows reliability gates remain unsatisfied. [Final validation](FINAL_VALIDATION.md) records all gates.

## Open reliability incidents

- **Windows diagnostic index replacement:** the 500-write public-API retention test fails with `AccessDeniedException`, including against frozen `515cccfa`. Full-control ACLs and non-read-only files were observed; the locking/sharing cause is unknown. Pending files and ownership remain preserved. No blanket retry or non-atomic overwrite was added.
- **Windows four-fork acquisition:** the historical two-of-four timeout has no established cause. The current preview.4 four-fork attempt did not launch: 1,682,841,600 free bytes were below the unchanged 2,952,790,016-byte guard. One/two-fork passes and historical preview.3 passes do not clear this gate. The final complete Windows reactor remains unqualified.
- **Historical Linux release 646/960:** HTTP 503 was retained without its original provider cause. Later successful soaks do not resolve it.
- **Historical Toxiproxy control refusal:** original pre-teardown cause is unavailable. Controlled healthy/stopped-sidecar checks reproduce refusal mechanics only.
- **Historical Redis byte `5` / PostgreSQL SSL response:** endpoint 33060 and independently observed native MySQL X replies demonstrate a misrouting mechanism. The original reply/sender was not captured; definitive historical attribution remains open. These incidents are not assumed to have one cause.
- **Redis/Kafka restart reconnects:** application clients lack the ongoing PostgreSQL incarnation fence. Stop all workers before provider restart and create a new environment.
- **Abnormal process death:** automatic SIGKILL orphan recovery is unsupported. The external Maven qualification guardian is a controlled fixture using immutable IDs and verified ownership, not a product recovery daemon.

The initial paired Petclinic attempt failed before timing because its selector displaced the Compose override. Its exact cleanup was not verified and remains recorded that way. The corrected ten-run comparison passed; it does not retrospectively clear that evidence gap. A benchmark CodeQL plaintext-storage finding was corrected with encrypted worker packets and a clean later scan. All failures/guard stops remain retained; successful reruns are not historical root-cause proof.

## Ownership and trust

Coordination is scoped to one loopback run under one trusted OS account. Bearer tokens authorize a run; PID/start-time fields detect conflicting retries, not authenticated process identity. Docker control, administrator credentials, a run token or the trusted account can bypass these boundaries. Private run-directory permissions do not make arbitrary application exception data safe to share.

Kafka topic/group/transaction names are cooperative namespaces without authorization enforcement. Immutable topic IDs govern deletion. Ambiguous topic creation remains tracked until private broker destruction. A lost PostgreSQL CREATE acknowledgement can leave a database/role inside the private server until owner destruction; names alone do not prove ownership. Live managers keep retry handles, but process death loses in-memory handles. Persisted IDs support explicit recovery rather than distributed ownership authentication.

Run request tombstones have a 4,096-entry capacity. Correctness-critical provisioning/provider/manifest transitions serialize. Optional diagnostic capture, file writing and Docker collection have bounded admission/queues and run outside the lifecycle monitor; they do not imply server cancellation or hard deadlines for arbitrary I/O. First/latest evidence and omitted counts are bounded independently of ownership. Provider disk reservation is 13.5 MiB per JVM and coordinator reservation 18 MiB per run; older JVM histories remain separate. Pending files are not removed by name to make quotas pass. Caller-owned snapshots/resources may retain application state; no universal heap bound is claimed.

## Providers and frameworks

Redis uses dedicated standalone containers; cluster-enabled servers are rejected. PostgreSQL/Kafka sharing occurs inside one coordinated run; independent builds create independent servers/brokers. Kafka client 3.9.2 operations against default broker 4.3.2 do not qualify every broker feature.

PostgreSQL managed URLs require Docker inspection access and the adapter on the test classpath. Reconstructing a URL without its guard or supplying a custom datasource can bypass restart protection. The runtime-only executable-JAR smoke test uses a freshly validated unguarded endpoint and qualifies startup only. Default images require Linux Docker, initial network access and local builds; custom image overrides bypass default image qualification.

Environment annotations consume Maven discovery. Older PostgreSQL annotations remain same-JVM integrations. Classes have independent resources/contexts; methods in a class share state/context cache entries. Repository examples qualify their specific auto-configured JDBC/JPA/Flyway/Liquibase, Spring Kafka, Spring Data Redis and caching configurations. Arbitrary property overrides, context initializers, custom datasources and unmanaged threads/resources require separate qualification. The reference application's database and Kafka transactions do not establish distributed atomicity or reliable dual writes.

Qualified toolchains use Java 21/Maven 3.9.16, with some historical benchmark invocations using the recorded runner Maven 3.9.15. Maven 4, mvnd, cross-host coordination and simultaneous writes to the same checkout are unqualified. Host TCP inventory is not an atomic reservation against unrelated native services. Custom daemon/port/network settings require separate qualification.

## Evidence and measurement

The exact candidate Linux reactor passed 180 root tests and ten separate Invoker scenarios; independent consumers/upstream/benchmark executions are separate populations. There is no final complete Windows reactor pass. Missing/skipped tests and pre-launch resource refusals are never counted as passes. Current Windows one/two-fork successes do not qualify four forks.

Three genuine upstream selected classes passed, each with one added isolation check. Full suites, production deployments and an external Redis application remain unqualified. The same-image Petclinic timing experiment covers two original methods in one class only; no external multi-class parallel experiment is claimed.

The current 108-row actual-fork comparison preallocates direct leases and excludes coordinator HTTP acquisition, extension discovery and the Spring environment adapter. Each worker runs a complete workload; total work changes with worker count. TestBranch is slower than manual sharing in all nine measured groups. Three repetitions, different runner VMs and sampled resources do not establish universal speedups, total memory peaks or a causal bottleneck. Eight-worker benchmark configurations were guard-blocked before warmup. The successful eight-fork consumer uses a different workload.

Historical 576-row results use one JVM and serial duplicated startup, preceding current endpoint checks. Historical eight-worker LARGE 58.114/13.990 seconds and 3062.0/539.6 MiB remain experimental source `66a878d` results only. JFR/async-profiler captures, bounded TLC models, two JCStress cases and scoped PIT mutations are evidence for their stated sources/assumptions, not formal correctness or universal bottleneck proof. Lincheck and complete provider disruption/storage/lost-DDL matrices remain unexecuted.

Security results are point-in-time scanner findings. The six BOM inventories overlap and include test dependencies; they do not cover every build plugin, installed Maven/host OS or arbitrary custom image. Twelve runtime image scans check their exact IDs; a separate same-image Petclinic comparison image was identity-checked without a retained scan of that extra ID. Build timestamps are configured, but independent bit-for-bit reproducibility is unproven. Actions artifact retention is finite; preserve the completed ZIP locally.

Maven Central namespace/signing/deployment/publication and GitHub releases require separate explicit authorization. Prepared configuration and local installation/consumption do not authorize publication. Redis Cluster, Kafka ACL enforcement, Maven 4, cross-host coordination and unattended orphan recovery remain outside immediate scope.
