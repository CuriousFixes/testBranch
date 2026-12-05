# Bounded reliability probes

These standalone opt-in programs are outside the normal reactor and do not
increase its report-listed test counts. Install the candidate reactor locally,
then build `qualification/reliability/pom.xml` with `package dependency:build-classpath
-Dmdep.outputFile=target/probe-classpath.txt`.

On Windows, set the Docker variables from AGENTS.md and construct the classpath:

```powershell
$reliabilityClasspath=(Join-Path (Get-Location) 'qualification/reliability/target/classes')+';'+(Get-Content qualification/reliability/target/probe-classpath.txt -Raw).Trim()
java '-Dapi.version=1.44' '-Dorg.slf4j.simpleLogger.defaultLogLevel=warn' -XX:ActiveProcessorCount=2 -XX:NativeMemoryTracking=summary -Xmx384m -cp $reliabilityClasspath qualification.BoundedSoak .audit/soak/windows.json 6 10
java '-Dapi.version=1.44' '-Dorg.slf4j.simpleLogger.defaultLogLevel=warn' -XX:ActiveProcessorCount=2 -Xmx256m -cp $reliabilityClasspath qualification.PostgresConnectionProbe .audit/postgres-connections/windows.json 20
```

Linux uses `:` rather than `;` between classpath entries; the advanced workflow
records its exact command. Host headroom must permit one JVM, one PostgreSQL,
one Kafka and two Redis containers. Do not run concurrently with large suites.

`BoundedSoak` defaults to six owners, ten worker pairs per owner (120 allocations).
Two application workloads run concurrently after serialized owner acquisition.
Each checks PostgreSQL seed isolation, commit/rollback, four transactional Kafka
messages read with `read_committed`, Redis empty state/value/count, idempotent
identity, stale-request rejection, empty active/pending registry after release,
manifest deletion, and exact owned-container absence after each owner closes.
Kafka consumer partitions are assigned directly; this does not soak group
rebalancing. Deliberately retained Kafka group/transaction metadata ends with
the private broker. No process-kill recovery is asserted here.

Samples include heap, threads/starts, GC counts, NMT committed/reserved details,
Linux file descriptors (Windows process handle count instead), exact owned
container Docker stats and exposed active/pending entries. Request tombstones
are expected until owner destruction and have an existing 4096-entry cap; their
private map is not directly sampled. NMT is JVM-tracked native memory, not total
process RSS. Samples are observations, not exact peak memory or a leak proof.
No explicit GC, stabilization sleep, operation retry or exception tolerance is
added. Diagnostic command overhead is included in duration. Failed/incomplete
JSON remains incomplete and the process fails; preserve unresolved manifests.

Active/released samples also query `pg_stat_activity` inside the exact owned
PostgreSQL container via the Docker API. Counters record all other client
backends and their active/idle/idle-in-transaction states; the sampler's own
backend is excluded. No SQL text, usernames, passwords or connection strings
are recorded. Diagnostic failure fails the attempt. These are point samples
after application work and release, not continuously measured connection peaks
or Kafka/Redis socket counts. Application JDBC uses `DriverManager` independently
of the server's lease pools; pool size two is not a global server-connection cap.
Lease manifests and the secret bootstrap are
deleted on their documented cleanup paths; nonsecret `owner.json` diagnostics
can remain after graceful owner destruction.

Completed worker lifecycles include release and stale-request rejection; acquired
allocations are counted separately. On failure, the current phase/request,
whitelisted manifest fields and owned Docker state are captured before cleanup
retries or owner destruction. Bootstrap descriptors and credentials are excluded.
Cleanup retry failures are suppressed onto the original error rather than
replacing it. Coordinator stderr records bounded exception types and validated
SQL states, never exception messages or SQL text; the advanced workflow retains
that stderr with the attempt. A later successful cleanup never changes a failed
attempt into a pass.

`PostgresConnectionProbe` uses 20 independent sequential owned containers and
50 unauthenticated SSLRequest sockets per container (1,000 connections), then
normal baseline initialization without changing JDBC SSL options. It records
each first response byte/client port and exact image/container/host binding.
Only N/S is accepted by this probe. On failure it captures the exact server's
logs, state, OOM status and PostgreSQL system identifier before cleanup. No
authentication payload or admin password is recorded. Independent failed
iterations remain counted as failures; later attempts do not retry that lease.
This is diagnostic instrumentation, not a correction for either unresolved
Windows protocol-establishment failure.

`ProvisioningProbe <new-output-directory> 3 1,2,4,8` evaluates direct provider
calls with one versus two acquisition requests in flight. It records individual
PostgreSQL/Kafka/Redis and total acquisition/cleanup latencies plus batch time,
verifies distinct resource identities, seed data, Redis contents and empty
provider registries, then verifies exact owned-container absence. Each trial
starts a new shared infrastructure set, warms one lease, and randomizes mode
order. This is a small prepared baseline, one JVM, and provider provisioning
only: it excludes Spring startup, Kafka publishing/consumption and coordinator
throughput. Existing Kafka/Redis manager serialization is retained. A request
concurrency bound is not a claim of physically parallel Redis startup. No
production concurrency policy or architecture changes are made by this probe.
