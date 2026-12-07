# Advanced adversarial qualification

> Recovery notice: release qualification is BLOCKED. Historical results and preview commands below are not acceptance evidence for the current source. See [FINAL_VALIDATION](FINAL_VALIDATION.md) and [RELIABILITY_CLOSURE](RELIABILITY_CLOSURE.md).

Classification: **EXPERIMENTAL**. Bounded qualification completed December 5, 2026; failed and incomplete attempts remain part of this report.

This is the historical qualification record for the sources pinned below.
Subsequent reliability corrections, candidate gates and open incidents are tracked
in [reliability closure](RELIABILITY_CLOSURE.md). In particular, the later restart
guard's connection overhead is absent from this report's benchmark measurements.

Frozen functional baseline: `959ebaf91f546b344e007087914fbae7e3055742`.
Qualified Java source candidate: `2624f2f69770f7cdf829dc452817540a895cd9da`.
Reporting/tooling candidate: `f613df67e2bf5f1e5c81da214a76b6eb77f4e81c`.
All Java sources and library build inputs remain unchanged in the later reporting delivery.
Benchmark execution source is separately pinned at `66a878d` below.
Later evidence/reporting commits are distinguished from implementation changes.
The request is adversarial qualification and release hardening, not feature expansion.
Existing evidence remains in [product qualification](PRODUCT_QUALIFICATION.md).

## Execution ledger

| Area | Actual state |
|---|---|
| Independent baseline reproduction | Frozen 959ebaf Windows reactor passed: 24 Surefire + 66 Failsafe tests, 10 Invoker scenarios, all 11 projects; 7m39s |
| Redis failure investigation | 1,250 successful connection lifecycles across four attempts; one attempt incomplete after a Toxiproxy control refusal; original protocol error remains unreproduced/unresolved |
| Abstract model checking | TLC completed 56,674 coordinator and 121 ledger states; six intended negative-control counterexamples detected |
| Java concurrency | JCStress: two tests, 28 configurations, 38,339,820 acceptable observations, zero forbidden outcomes/errors on Windows |
| Mutation/property testing | Initial PIT: 20 killed/4 survived/3 uncovered; strengthened tests: 27/27 default mutants killed; 200 generated histories plus 100 failure-subset cases; 21 core report-listed tests passed |
| Advanced fault injection | Seven PostgreSQL faults, two Kafka disruption cases and two in-flight real process-kill cases passed; broader matrices remain bounded/incomplete |
| Profiles and scale benchmarks | JFR and four Linux async-profiler captures executed; complete 1/2/4/8-worker × three-size matrix: 576 validated PASS rows, zero recorded owned leaks |
| Bounded soak | Linux: 960/960 across 12 owners in 1462.198s; Windows: 960/960 across 12 owners in 1577.320s; earlier guard stops and failed 646/960 Linux attempt retained |
| External adoption | Three pinned independent applications passed 22 original tests after adaptation; three additional peer-isolation checks passed; full upstream suites remain unqualified |
| Final security/fresh checkout | Windows/Linux 108-test root reactors, ten Invoker scenarios, separate nine-test clean consumer and 24 artifact kinds passed; seven dependency inventories/four exact default images/CodeQL scans recorded below |

## Scope and safeguards

Windows 11, 16 GB host RAM and Docker Desktop Linux engine with approximately
7.41 GiB available to Docker. Large configurations require measured headroom;
16-worker full duplication is not automatically safe on this machine.
Only test-owned handles/IDs may be destroyed. No upstream repository writes or
Maven Central publication are authorized. Retain unresolved diagnostics.

Models establish properties of their bounded abstractions, not of Java, Docker,
HTTP, filesystem permissions or external providers. Physical provisioning that
was already in flight may finish after shutdown begins and then compensate;
the coordinator model checks absence of successful late publication.

## Tool provenance

TLC: TLA+ tools stable release 1.7.4 from the upstream release asset,
SHA-256 `936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88`.
The upstream asset API supplies no digest; this hash records the HTTPS-downloaded
binary identity rather than an independently authenticated upstream checksum.
JCStress 0.16, PIT 1.30.2 and PIT JUnit 5 plugin 1.2.3 were resolved from Maven
Central metadata. Selection/download is not execution evidence.

## Executed Redis investigation

The 500 ms command timeout is unchanged. No acquisition retry or arbitrary
sleep was added. Each actual manager iteration creates a dedicated server,
checks its `run_id` through the client and inside the owned container, then
releases it. Concurrent startup is bounded to two managers. Separate direct
RESP2/RESP3 clients and Toxiproxy fragmentation exercise protocol initialization.

| Attempt | Successful connections | Completion | Outcome |
|---|---:|---|---|
| Initial matrix | 400 | Complete, 1m55.085s | 100 manager + 100 RESP2 + 100 RESP3 + 100 fragmented RESP3 |
| Fixed-port matrix | 325 of 425 | **Incomplete** | 100 manager + 25 same-port starts + 200 direct clients; control API refused toxic creation |
| Focused proxy run | 100 | Complete, 42.515s | Fragmented RESP3; zero connection failures |
| Profiled matrix | 425 | Complete, 2m20.190s | Full matrix including 25 same-port starts; zero connection failures |

Across the two fixed-port attempts, 48 successive reuses of a previously
test-owned port were observed and client/container Redis identities matched.
The original `Invalid first byte: 5` was not reproduced. These successes do
not establish a root cause or clear its unresolved classification.

The control refusal is a distinct unresolved infrastructure failure. Its
original pre-teardown server logs were lost; this is an evidence gap, not
evidence of a healthy proxy. The harness now records proxy logs, Docker state,
image/port metadata, and incomplete status before teardown. A focused run
and the later complete run passed without retrying failed POSTs.

The later PostgreSQL establishment failure's exact message comes from JDBC
42.7.12's unexpected SSL negotiation byte branch, rather than its socket I/O
exception branch ([pinned driver source](https://github.com/pgjdbc/pgjdbc/blob/REL42.7.12/pgjdbc/src/main/java/org/postgresql/core/v3/ConnectionFactoryImpl.java#L624-L658)).
The failing byte was not captured. A new diagnostic probe completed 20
independent PostgreSQL container lifecycles and 1,000 unauthenticated SSLRequest
sockets in 56.587s on Windows: zero failure events, followed by successful
baseline initialization in every container. This does not identify a cause
or establish a common cause with Redis. Raw per-socket byte/port records are
`.audit/postgres-connections/windows.json`.

Primary source inspection found zero slicer size variation explicitly supported
and tested, and no control-port substitution between proxy creation and toxic
creation. The pinned server can log a failed HTTP listener while its main
process remains alive; container-running status alone is insufficient.
[Slicer implementation](https://github.com/Shopify/toxiproxy/blob/3ccd6a79cbc6c6a72b884d295ad314b75cdf3962/toxics/slicer.go),
[server lifecycle](https://github.com/Shopify/toxiproxy/blob/3ccd6a79cbc6c6a72b884d295ad314b75cdf3962/cmd/server/server.go).

[Attempt counts, stage counts and raw-report hashes](evidence/advanced/redis-investigation.json)
preserve the incomplete attempt. Raw reports remain under `.audit/advanced-redis`.
Three subsequent complete Windows Redis-provider runs passed: 14 tests per run,
zero failures/errors/skips. The first complete Windows candidate reactor passed
29 Surefire + 66 Failsafe tests and 10 Invoker scenarios in 8m34s. These counts
precede the four additional PostgreSQL fault tests below.

The inspected Linux [advanced run](https://github.com/CuriousFixes/testBranch/actions/runs/47352549919)
at `cfde9f83a656a79b7fc26da63a8cf1426bf921ce` passed the full 425-connection
matrix with zero failures, eight expected TLC outcomes, 27 killed PIT mutants
and both JCStress cases (14 configurations each). The same commit's
[Maven CI](https://github.com/CuriousFixes/testBranch/actions/runs/47352549884)
and [security workflow](https://github.com/CuriousFixes/testBranch/actions/runs/47352551456)
also completed successfully. This is point-in-time evidence for that commit.

## PostgreSQL fault correction

A deterministic shutdown/provisioning race exposed a production defect:
failed compensation discarded its worker handle and overwrote the original
SQLException with a message asserting successful release. The regression
failed before correction (missing cause). The corrected implementation retains
the lease for owner cleanup and preserves the original exception. Its test
observes two DROP attempts: the injected failure followed by shutdown's retry.
The analogous interruption branch retains its handle too. A later direct
regression interrupts immediately before lease publication, verifies failed
compensation retains the real database/role, and observes owner cleanup retry
from an uninterrupted thread. All seven PostgreSQL fault cases passed together.

Four executed tests cover shutdown compensation failure/retry, a real JDBC
connection closed before CREATE DATABASE, successful CREATE DATABASE with a
lost response, and worker cleanup failure/recovery while a peer remains usable.
The complete PostgreSQL provider then passed **23 tests, zero failures/errors/
skips**, in a successful 1m04s reactor. Package-private statement seams leave
the supported public API unchanged.

Lost DDL acknowledgement remains an explicit limitation: the unacknowledged
database and its role remain inside the private owned container until owner
destruction. The test verifies their existence, visible suppressed cleanup
failure, peer usability and final container removal. This qualifies containment,
not individual reconciliation or safe ownership inference from names.
See [fault evidence](evidence/advanced/postgres-faults.json).

Two further cases passed in a six-test fault run: a role limited to two owned
connections rejects a third with SQLSTATE `53300` while its peer remains usable;
and restart preserves each worker's committed data and isolation. Restart also
exposed a limitation: Docker reassigned the ephemeral published port from
33036 to 33037 on Windows. Existing manager/lease endpoints remain stale.
The diagnostic test connects to the actual restarted endpoint to establish
data preservation, then verifies failed per-lease cleanup is reported and
the exact owned container is destroyed by owner cleanup. It does **not**
establish transparent restart recovery. The initial reconnect-assuming test
failed and its XML/log is retained under `.audit/postgres-restart-initial`.

The first expanded complete provider run reported 25 tests with one error in
the existing PostgreSQL stress class: `An error occurred while setting up the
SSL connection` during baseline initialization. All six new fault cases passed
in that attempt. Its full XML is retained under
`.audit/postgres-full-provider-failure`; no acquisition retry or SSL workaround
was added. A subsequent standalone complete provider run passed **25 tests,
zero failures/errors/skips**, in 1m16s. The intermittent establishment failure
remains unresolved; a passing rerun does not erase it or establish a connection
to the earlier Redis protocol error.

Kafka's new partial-creation experiment pauses the exact owned broker before
the second topic request. A real administrative timeout occurs; compensation
cannot clear the ambiguous request while the broker is paused. After unpause,
the pre-existing peer retains its immutable topic ID and can publish. The
failed request remains stale/tracked until private broker destruction, after
which the registry is empty and the exact broker ID is absent. The new test
passed in 13.220s (successful Maven reactor: 18.334s). An initial test-helper
configuration failed before fault injection because its API timeout was below
Kafka's default request timeout; both helper bounds are now explicit. This
does not qualify broker termination/restart or the complete Kafka fault matrix.
See [Kafka fault evidence](evidence/advanced/kafka-faults.json).

Later stable-endpoint qualification forcibly killed the owned Kafka broker,
restarted the same container, verified the immutable topic ID, consumed records
written before and after the kill, and acquired an independent peer afterward.
The fixture binds a preselected loopback port through a package-private hook;
this does not qualify default ephemeral-port reassignment. Both Kafka fault
cases passed and the complete provider passed **16 tests, zero failures/errors/
skips**, in 1m42s. The default runtime hook is a no-op; public APIs are unchanged.

Two additional tests used actual independent Java processes and an observed,
blocked PostgreSQL CREATE DATABASE. Killing a worker mid-acquisition leaves its
request inspectable; a trusted parent recovers the exact request with the same
recorded process metadata, verifies the live peer and releases it. This is
explicit recovery, not automatic worker-death cleanup. Killing the coordinator
mid-provisioning leaves its private container running when child Ryuk is
explicitly disabled. An external parent guardian verifies recorded full
container/image identities and removes only that container. Both tests passed;
no automatic SIGKILL recovery claim follows. An initial helper compile error
(private JSON mapper access) was corrected before execution.
[Executed fault/process evidence](evidence/advanced/process-and-restart-faults.json)
retains counts, sanitized results and log hashes. Private bootstrap files are
excluded from uploaded fault evidence.

## Independent external application experiments

Three independent pinned applications now have executed local adaptations.
[Patches, revisions and changed-line counts](evidence/advanced/adoption-patches.json)
and the [reproduction procedure](../qualification/adoption/README.md) are
versioned. Patch application was checked and then performed in three fresh
detached worktrees. No upstream writes or pull requests were made.
The fresh patched worktrees then passed all 25 report-listed tests (22 original,
three added), zero failures/errors/skips. [Execution records and log hashes](evidence/advanced/external-adoption.json)
retain setup failures as well as successful attempts.

| Application | Existing selected tests, original / adapted | Separate added peer check | Observed build time, original / adapted |
|---|---|---|---|
| Spring Petclinic | 2 / 2 passed, zero skips | Passed: sibling schema empty; cross-database credentials denied | Original 20.020s Maven; later baseline wall 22.459/21.571s; adapted wall 42.198/24.281/24.204s |
| JHipster sample | 17 / 17 passed, zero skips | Passed: Liquibase schema absent in sibling; cross-database credentials denied | 1m33s / 40.298s Maven |
| Kafka microservices payment | 3 / 3 passed, zero skips | Passed: sibling topic has zero records after application-topic send | 32.539s / 20.837s Maven |

These are bounded adoption measurements, not randomized performance comparisons.
Initial dependency/image/compilation costs differ, PostgreSQL versions differ
(upstream 17.5/17.4 versus TestBranch 16), and only Petclinic had three comparable
attempts per setup. No timing difference is attributed solely to TestBranch.
The initial experiments did not sample application/container resources; later
point observations are recorded below. Integration person-hours were not
measured. The file-level patch census records actual code/configuration effort;
it is not a claim of measured human setup time.

The original payment tests use Spring's embedded Kafka broker inside the test
JVM; the adapter replaces it with the owned Docker broker. Its timing comparison
therefore also changes broker placement/configuration. Petclinic's original
Compose setup and JHipster's original Testcontainers setup each use one
PostgreSQL container; their adapters each use one owned PostgreSQL container
with sibling database clones. Payment changes from zero Docker broker containers
to one; its sibling-topic check shares that broker. These infrastructure counts
describe the executed topology, not sampled aggregate memory/CPU consumption.

Petclinic retains PostgreSQL SQL initialization and its HTTP/repository tests.
JHipster retains JPA, its real Liquibase history, transactional REST assertions,
Spring test configurations and `test,testprod` profiles. The original SQL
customizer is bypassed only for a class carrying the TestBranch annotation.
Payment retains H2 and the original nontransactional Kafka behavior. Its direct
lease adapter maps topic/group property seams; it is not a PostgreSQL or
Redis adoption demonstration and does not enforce Kafka ACLs.

Failures retained: Petclinic's upstream wrapper could not execute from the
spaced Windows home; installed Maven was used. Its first Maven run failed
because PostgreSQL rejected JVM timezone `Asia/Calcutta`; both subsequent
Petclinic configurations used UTC. One incomplete adapter attempt omitted
the baseline resource and failed before tests. The first added-isolation
run failed upstream formatting validation; applying its formatter resolved it.
JHipster's JaCoCo overrides the attempted command-line heap/timezone argLine:
its actual test JVM retained upstream 1 GiB heap and Asia/Calcutta timezone.
Payment's complete three-method class must run together because of offset/static
state dependencies; its upstream random acceptance edge and confirmation delay
remain. An earlier research recommendation to run rejection alone was corrected.

The three extra checks establish the stated sibling isolation properties;
they do not qualify all upstream tests, concurrent multi-instance deployments,
custom framework configurations or an external Redis application.

### Separate external-application resource passes

Six Windows resource passes at the pinned upstream revisions passed 22 original
and 25 adapted assertions (including three peer checks), with zero failures,
errors or skips. The installed library artifacts came from `2624f2f`. Every
tracked container was verified absent. The observer samples only Java
descendants of its launched Maven command and streams the exact new owned
provider IDs; it never selects resources for deletion by name alone.

| Application | Java working-set sum MiB, original / adapted | Java private-memory sum MiB, original / adapted | Docker observed maximum MiB, original / adapted |
|---|---:|---:|---:|
| Petclinic | 686.42 / 731.50 | 734.71 / 781.89 | 74.81 / 80.63 |
| JHipster | 995.10 / 1045.38 | 1060.21 / 1118.51 | 65.35 / 61.04 |
| Kafka payment | 570.95 / 483.83 | 648.61 / 562.69 | 0 / 346.70 |

Zero Docker memory in original payment is expected: its broker is embedded in
the test JVM. Separate observed Java/Docker maxima are not an aligned total
peak; working-set sums can double-count shared pages. These are one-pass
observations with collector overhead, differing PostgreSQL versions, fresh
original compilation versus cached adapted outputs, and an extra adapted peer
assertion. They do not establish resource savings or attribute a difference
solely to TestBranch. Observed JVM CPU and Docker CPU are retained in
[all resource attempts](evidence/advanced/external-adoption-resources.json).
The JHipster test JVM again used Java 21.0.9 and timezone Asia/Calcutta.

The first two Petclinic resource-collector attempts remain **incomplete** even
though their three application assertions passed. Windows Docker emitted ANSI
control codes, lowercase absence errors and a stopped-container `--` display.
The collector now parses the transport format explicitly and treats that display
as an end-of-life event only after the exact container is observed stopped or
absent. Missing metrics while running still fail observation. Partial Java/
Docker measurements and raw hashes remain recorded; they are not silently pooled
with complete passes. All seven exact IDs across complete and incomplete app
attempts were independently verified absent afterward. No app/library assertion,
timeout or behavior was relaxed. [Observer reproduction](../qualification/adoption/README.md)
documents metric meanings and cleanup provenance.

A subsequent observer review found missing enforcement for manifest aliases/
canonical IDs, unconfirmed sampler termination and a hardcoded library source
attribution. All recorded cohort IDs were full IDs; no incorrect deletion was
observed. The helper now requires canonical 64-hex container IDs, rejects aliases
before Docker access, confirms sampler threads/children have exited, and keeps
all safety/qualification checks enabled under Python optimization. Adapted
working trees must match the pinned patch exactly via a private Git index.
When an artifact inventory is supplied, all eight installed library binary hashes
must match it before launch; otherwise source attribution is unknown.

Representative original/adapted Petclinic reruns passed two/three assertions,
confirmed sampler exit and exact-container absence, and verified the eight
installed binary artifacts against the `2624f2f` build inventory. Malformed/
short/alias IDs invoked no Docker command in optimized guard checks; a canonical
ID mismatch was rejected. A deliberately incorrect artifact inventory was
rejected before Maven launch. [Hardening evidence](evidence/advanced/observer-hardening.json)
is separate from the earlier comparison cohort, whose complete and incomplete
attempts remain retained. Timeout handling preserves live launcher records for
explicit recovery; it does not guarantee cleanup after every failure.

## Bounded reliability harness

The [standalone harness](../qualification/reliability/README.md) compiled and
passed a Windows smoke execution: one owner, two allocations, transactional
PostgreSQL/Kafka work, Redis operations, duplicate/stale request checks, empty
active/pending registry after release and absence of all four exact owned
containers after shutdown. Duration 22.530s; this is a smoke check, not a soak.
Heap/thread/Windows handle counts, NMT output and exact owned Docker stats
were recorded. Active observed container memory was approximately 424 MiB
in that sample; these observations are not peak measurements or leak proof.

The subsequent six-owner/120-allocation Windows attempt was **incomplete**:
the 1280 MiB host-headroom guard stopped it before any allocation. Its JSON
records zero of 120 allocations and a failing exit. No user's processes were
stopped and the guard was not relaxed to force a run. Linux CI has a separate
bounded-soak job; configuration alone is not execution evidence. Windows raw
reports are `.audit/soak/windows-smoke.json` and
`.audit/soak/windows-full/summary.json`.
[Initial reliability evidence](evidence/advanced/reliability-initial.json)
preserves measured samples, counts and raw-report hashes. Standalone harness
dependencies and Java sources have been added to OSV/CodeQL workflow scope;
their actual scanner outcomes were subsequently inspected at `66a878d` below.

The inspected [Linux run at affd1ac](https://github.com/CuriousFixes/testBranch/actions/runs/47362033816)
then completed **120/120 allocations across six owners in 247.345s**. This
includes 480 committed Kafka messages, per-worker PostgreSQL commit/rollback
and Redis checks, 120 duplicate requests and 120 stale-request rejections.
All 132 exact owned container IDs were verified absent at the final boundary.
After each closed owner, thread count was 13 and open file descriptors 60;
the initial pre-warmup values were 6 and 51. Active/pending entries were empty
after each pair. The startup delta and short duration preclude a leak-freedom
claim. Heap/NMT measurements remain sampled and NMT is not total process RSS.
See [Linux/raw Windows follow-up evidence](evidence/advanced/soak-linux.json).

Tracked native committed memory grew from 231,648 KiB after owner one to
263,213 KiB after owner six. Category inspection attributes the largest deltas
to Code (+14,586 KiB), Arena Chunk (+8,935 KiB), Metaspace (+4,388 KiB) and Java
heap commitment (+2,048 KiB); Thread grew 8 KiB. JIT/class loading are plausible
contributors, but the unexplained arena growth and short horizon prevent
clearing native-memory growth as bounded. A longer controlled run is still
needed; stable thread/descriptor counts alone are insufficient.

At `affd1ac`, the [expanded security run](https://github.com/CuriousFixes/testBranch/actions/runs/47362034619)
completed OSV (including the three standalone qualification dependency sets),
four exact image scans and CodeQL (including standalone sources). CodeQL's
first attempt failed during dependency resolution with Maven Central HTTP 429,
before analysis; its failed-job rerun succeeded. Neither attempt is hidden.
The [Maven run](https://github.com/CuriousFixes/testBranch/actions/runs/47362033608)
also completed successfully. New scale sources/dependencies require their own
subsequent security execution.

A second Windows full-target attempt, started after measured host headroom
recovered, completed one cycle/20 allocations and verified all 22 owned
containers absent before the guard stopped the next owner. It remains
**incomplete at 20/120**, not a full Windows soak pass. No guard was relaxed.

The new scale harness compiles and its Windows memory guard was exercised
(3 GiB required for one duplicated worker; approximately 2.14 GiB available).
Its initial 1/2/4/8-worker, three-size Flyway/Spring comparisons awaited actual
Linux execution; failed and corrected attempts are recorded below. Generated migration histories and the Spring application
are synthetic; external-application timings above remain a separate scope.

The first Linux one-worker SMALL smoke completed all eight fresh/warm strategy
rows with zero owned-container leaks. Its 138-second JFR recorded 2,831 allocation
samples, 99 execution samples and 28 monitor-enter events; all recorded monitor
entries had the metrics sampler as their top frame. CPU sample counts are too
small for a robust method ranking. The three sensitive snapshot event types
were verified absent. [Profile evidence](evidence/advanced/scale-profile-initial.json)
records sampled allocation weights and hashes, not exact allocation totals.

Review found the smoke's `workload_ms` column included its first blocking metrics
sample while that delay was also reported as observer overhead. Raw totals are
retained, but the phase label was wrong. A new independent CSV completeness/
accounting validator fails that old CSV. The column is corrected to start after
the explicit sample; fresh/warm phase sums must match total within rounding.
The queued full matrix was cancelled before execution to apply that correction.
An earlier dispatch with damaged JSON quoting failed before creating jobs.
Neither is counted as a measured trial. Later corrected smoke/full attempts are recorded below.

A read-only secondary methodology review additionally found unprotected warmup
cleanup and acceptance of partial/nonzero Docker sampling output. Warmup now
closes its owner and records an explicitly unmeasured failure row on error;
active snapshots require exit zero and all expected full container IDs. Sampling
stops before resource destruction to avoid a teardown race. Raw aggregate sample
rows are preserved. Host headroom is checked per owner and Docker engine capacity
is also checked. These are conservative planning guards, not capacity proofs.
All repetitions remain in one JVM; workers are threads with separate contexts,
not real Maven forks. Three repetitions support exploratory comparisons only.
The scale harness calls provider managers directly: coordinator HTTP/manifests,
Maven discovery, environment adapters and actual fork overhead are excluded.

The corrected `d99fc0d` SMALL one-worker smoke passed all eight rows and the
independent phase/raw-sample validators. Its later 12-case matrix retained all
attempts: the three single-worker sizes passed; all nine multiworker cases
failed during concurrent Spring Boot/Logback initialization. The synthetic
harness reinitialized a global logging system from independent contexts in one
JVM. No multiworker performance conclusion is supported by those failed cases.
The failure rows and original logs remain available in run
[47371343908](https://github.com/CuriousFixes/testBranch/actions/runs/47371343908).

The correction selects Boot's documented `LoggingSystem=none` JVM setting before
logger initialization and supplies one standard Logback configuration for all
strategies. Context startup remains concurrent; no sleep/retry is added. Failed
rows now use `NA` for incomplete phase timings rather than misleading negative
durations. The corrected [SMALL smoke](https://github.com/CuriousFixes/testBranch/actions/runs/47411150906)
then passed eight rows each at 2, 4 and 8 workers, with independent phase and
raw-sample validators and zero recorded owned-container leaks. The runner's
Docker engine had 15.61 GiB and four CPUs; the controlling JVM used two CPUs.
This differs from the Windows laptop. JFR and explicit observation overhead
(12.5â€“77.7% of total time) make these functional/resource smoke results unsuitable
for timing conclusions. The full corrected matrix is a separate attempt.

The longer [960-allocation attempt](https://github.com/CuriousFixes/testBranch/actions/runs/47369449759)
failed at **646/960 after 837.940s** with coordinator HTTP 503. This is an
unexpected cleanup failure in `CoordinatorClient.release`, not a completed soak. Existing diagnostics did
not expose its provider exception; the cause remains unresolved. The successful
120-allocation evidence does not supersede this failed attempt.

The separate [instrumented Linux attempt](https://github.com/CuriousFixes/testBranch/actions/runs/47411158052)
at `66a878d` subsequently completed **960/960 worker lifecycles across 12
owners in 1462.198s**, with 984 exact owned containers verified absent. Every
closed-owner sample had 13 threads and 60 file descriptors. NMT commitment
was 245,477 KiB after owner one and 281,500 KiB after owner twelve; its largest
delta was Code +23,617 KiB, followed by heap commitment +5,120 and Metaspace
+4,783 KiB. Arena Chunk decreased 320 KiB. Owners seven through twelve ranged
from 280,074 to 284,693 KiB, ending 202 KiB above owner seven. This is observed
late-run stabilization over a bounded 24.37-minute attempt, not proof of native
memory boundedness. Closed-owner heap usage ranged 29,519,408â€“43,496,392 bytes.
[Long-run evidence](evidence/advanced/long-soak-linux-66.json) retains every
native-report hash. The previous release HTTP 503 did not recur and its cause
remains unresolved; this later pass does not erase it.

At `d99fc0d`, OSV and all four image gates passed, but CodeQL reported two
relative Docker CLI invocations in the new process-fault fixture. They have
been replaced with Docker API exec callbacks, removing host PATH resolution
and the fixture's Docker CLI prerequisite. Both corrected process tests passed
locally. The subsequent [security run](https://github.com/CuriousFixes/testBranch/actions/runs/47411085233)
at `66a878d` passed; its downloaded CodeQL SARIF contains zero findings.

The [clean Linux consumer run](https://github.com/CuriousFixes/testBranch/actions/runs/47369457370)
used an initially absent Maven repository, generated/inspected 24 library
binary/source/Javadoc artifacts, and passed all nine standalone consumer tests,
two real forks per phase and verified session cleanup. A fresh Windows checkout
also generated/installed all 24 artifacts using the existing dependency cache;
its clean git status and adoption-patch hashes were checked. Artifact generation
with tests disabled is not counted as a reactor test pass.

[Native profiler run](https://github.com/CuriousFixes/testBranch/actions/runs/47369464734):
async-profiler 4.6 completed four 30-second CPU, wall, allocation and lock
attempts with exit zero against only the job's JVM. Its profiled workload
completed 120 allocations in 263.001s. Profiles are separate from unprofiled
soak timings/memory evidence. Tool provenance is the pinned upstream asset
SHA-256 `1e79ed54d8952889a2e74f993d22ee925e3322460d4f37a2ed95bfb88585da36`;
the Linux archive hash was independently checked locally. Captured profiles
are not themselves a general performance or leak-freedom result.

The original HTML uses sample-count units: CPU 422, wall 25,860, allocation
227 and lock 309. Allocation counts are not allocated bytes, and lock counts
are not wait durations. CPU sampling is sparse and includes JIT compilation;
wall stacks are largely unresolved libc frames. The four sequential captures
observe different workload stages. They do not justify a production concurrency
change. A separate opt-in direct-provider probe compares one and two acquisition
calls without changing the coordinator's serialized lifecycle policy.

### Bounded provisioning decision

The [Linux direct-provider experiment](https://github.com/CuriousFixes/testBranch/actions/runs/47414066804)
at `63de625` passed all 24 cases: three fresh-owner repetitions for each of
1/2/4/8 workers and request concurrency one/two. It validated 90 measured
worker lifecycles plus 24 warmups, distinct identities and seed/cache state,
empty provider registries and 162 exact owned-container absence checks.
[Raw worker timings and summary](evidence/advanced/provisioning-linux-63.json)
retain provider timing and batch dispersion.

| Workers | Mean batch, concurrency 1 (ms) | Mean batch, concurrency 2 (ms) | Mean individual acquisition, 1 / 2 (ms) |
|---:|---:|---:|---:|
| 1 | 402.318 | 430.224 | 401.937 / 429.424 |
| 2 | 686.884 | 582.526 | 343.219 / 499.078 |
| 4 | 1235.408 | 998.155 | 308.719 / 454.003 |
| 8 | 2485.925 | 1929.862 | 310.655 / 450.260 |

This small prepared-baseline experiment shows shorter multiworker batches
alongside longer individual acquisitions. It excludes Spring startup, Kafka
publishing/consumption and coordinator transitions; provider manager locks are
unchanged. Three repetitions in one JVM do not establish a general gain or
justify replacing the coordinator's serialized ownership policy. The production
architecture remains unchanged. The Windows counterpart remains incomplete:
seven cases passed before the next case's headroom guard stopped allocation.
Missing paired cases support no Windows performance comparison.

### Windows soak and clean-consumer follow-up

After measured host headroom recovered, a new Windows attempt at `63de625`
completed **120/120 worker lifecycles across six owners in 270.978s** and
verified all 132 exact owned container IDs absent. Closed-cycle thread counts
were 15â€“16 and process handles 524â€“546; initial pre-warmup values were 7 and
333. NMT committed memory rose from 224,791 to 250,842 KiB from owner one to
six: Code +15,450, Metaspace +4,364, heap commitment +3,072 and Arena Chunk
+1,339 KiB. This short run does not clear native-memory growth or establish
handle leak-freedom. Earlier Windows guard stops remain incomplete attempts.
[Windows evidence](evidence/advanced/soak-windows-63.json) retains all NMT hashes.
An additional bounded longer Windows attempt is separate from this result.

That longer Windows attempt completed **960/960 lifecycles across 12 owners
in 1577.320s**, with all 984 exact owned containers verified absent. All closed
owners had 14 threads; process handles were 519â€“539 and settled at 524 for
owners six through twelve. NMT commitment went from 247,396 to 280,552 KiB;
Code increased 23,172 KiB, heap commitment 5,120 and Metaspace 4,316, while
Arena Chunk decreased 1,991 KiB. Owners seven through twelve ranged from
276,123 to 283,892 KiB. Closed-owner heap usage ranged 28,963,296â€“49,194,488
bytes. This bounded 26.29-minute observation does not prove leak-freedom or
general native-memory boundedness. It started from the `63de625` harness and
does not contain the later connection counters. A separate read-only aggregate
query ran during it; this is reliability evidence, not a controlled performance
measurement. [Long Windows evidence](evidence/advanced/long-soak-windows-63.json)
preserves the NMT/report hashes. Earlier failed and guard-stopped attempts remain.

The earlier soak recorded registries/threads but did not directly count server
connections. A later qualification-only instrument queries `pg_stat_activity`
inside the exact owned container, excluding its own backend and recording only
aggregate states. Its initial live-server check returned one idle connection,
zero active and zero idle-in-transaction connections; this is not a post-release
or leak-bound result. Separate enhanced runs must qualify those sample points.
No provider lifecycle policy or public API changes. References to manifest
deletion in the soak mean lease manifests and secret bootstrap cleanup;
nonsecret owner diagnostics can remain after the owned containers are absent.

The enhanced [Linux run](https://github.com/CuriousFixes/testBranch/actions/runs/47418522524)
at `2624f2f` then passed **120/120 lifecycles across six owners in 228.187s**,
with all 132 owned containers verified absent. All 12 held-lease samples had
two idle client backends; all six post-release samples had zero client backends.
No idle transactions were observed. The "active" sample label means leases
are held after application futures finish, not sampling during peak work.
Workload `DriverManager` connections bypass the lease pools, whose size is not
a global server cap. [Connection samples](evidence/advanced/connection-soak-linux-262.json)
retain the exact observations. The candidate's security workflow also passed,
including zero downloaded CodeQL findings for the new Docker API callback.

The Windows enhanced run separately passed **120/120 lifecycles in 269.834s**
across six owners and verified all 132 owned containers absent. Its 12 held-lease
samples likewise had two idle client backends, and all six post-release samples
had zero; no idle transactions were observed.
[Windows connection evidence](evidence/advanced/connection-soak-windows-262.json)
records the point samples. These separate enhanced runs do not add connection
counters retrospectively to either earlier 960-lifecycle attempt.

The candidate's fresh [Linux consumer](https://github.com/CuriousFixes/testBranch/actions/runs/47419712621)
again passed nine tests, two forks per phase/eight evidenced workers, executable
JAR startup and cleanup, using an initially absent Maven repository. All 24
artifacts were inspected and hashed. A separate Windows artifact-profile build
completed in 31.494s and inspected the same 24 artifact kinds; its tests were
disabled and are not counted as test passes. Candidate artifact records are
[Linux](evidence/advanced/262-clean-artifacts.json),
[consumer](evidence/advanced/262-clean-consumer-summary.json) and
[Windows](evidence/advanced/windows-artifacts-262.json).

Optional static plot tooling pins its 11 resolved Python plotting dependencies.
An OSV scan covered all 11 and reported zero vulnerable packages;
[plotting scan evidence](evidence/advanced/plotting-security.json) records input/
report hashes. Python/pip themselves are outside that dependency inventory.
The security workflow now includes that explicit requirements file alongside
the six Maven BOMs; configuration alone is not a CI execution result.

The fresh [Linux consumer at 63de625](https://github.com/CuriousFixes/testBranch/actions/runs/47414459023)
again used an initially absent Maven repository, passed all nine tests, evidenced
two forks per phase/eight distinct workers, started the executable JAR and
verified session cleanup. All 24 binary/source/Javadoc artifacts were inspected
and hashed; [artifact evidence](evidence/advanced/63-clean-artifacts.json) and
[consumer evidence](evidence/advanced/63-clean-consumer-summary.json) preserve
those outcomes. Artifact-only builds are excluded from test totals.

## Inspected candidate gates and scan scope

At `66a878d622b3401c4c93c18f0a3b335443ccc3a2`, the
[Maven run](https://github.com/CuriousFixes/testBranch/actions/runs/47411084472)
passed 31 Surefire and 77 Failsafe root tests: **108 total, zero failures,
errors or report-listed skips**. The independent consumer separately passed
four Surefire and five Failsafe tests. Expected-failure Invoker consumers and
generated property trials are excluded from these totals.
[Report hashes and counts](evidence/advanced/reactor-66.json) preserve scope.

The inspected security workflow passed OSV, four freshly built exact images
and CodeQL. Independent local OSV scans of its resolved test-inclusive BOMs
covered reactor 194, reference 130, concurrency 5, Redis probe 36, reliability
47 and scale 71 packages, each with zero vulnerable packages. Inventories
overlap and must not be added as unique dependencies. All four exact Windows
images were also rescanned on December 4â€“5 with zero findings.
[Scan identities, timestamps and hashes](evidence/advanced/security-66.json)
separate Windows images from distinct CI builds. External adoption applications,
host/Maven/plugin/native-tool security and custom images are outside this scope.
These are point-in-time scanner results, not absence-of-vulnerability proofs.

The implementation candidate `63de625` subsequently passed its own
[Maven run](https://github.com/CuriousFixes/testBranch/actions/runs/47414066148)
with the same 108 root tests and nine independent consumer tests, plus all ten
Invoker qualification scenarios. Its [security run](https://github.com/CuriousFixes/testBranch/actions/runs/47414067737)
also passed, now compiling the new direct-provider probe for CodeQL. The six
exact candidate BOMs were independently rescanned locally with full package
count agreement and zero vulnerable packages. Candidate-specific
[reactor evidence](evidence/advanced/reactor-63.json) and
[security evidence](evidence/advanced/security-63.json) preserve hashes;
earlier candidate results remain separately identified.

## Executed abstract and implementation checks

[TLC results](evidence/advanced/models.json) include the exact binary identity,
state counts and intended invariant violations. Models/configurations and
[assumptions](../qualification/models/README.md) are versioned separately.
They establish bounded abstract safety only, with no Java refinement or
liveness proof. Model mutations are separate from PIT mutations.

[JCStress results](evidence/advanced/jcstress.json) record 31,542,991 close/close
and 6,796,829 close/retry observations, all acceptable. Configurations exercise
interpreter/C1/C2 combinations with two CPU slots, one fork, five 100 ms
iterations, affinity disabled and bounded JVM heaps. This is probabilistic
implementation stress evidence, not a linearizability proof.

[PIT before/after results](evidence/advanced/mutation.json) retain the initial
survivors. Missing assertions covered original/suppressed acquisition and
cleanup errors, unresolved-resource diagnostics, shared exception instances,
typed/legacy lease identity and registry size. New tests killed the seven
previously surviving/uncovered mutations. No production behavior changed.
The result covers 27 default mutations in `WorkerEnvironment*` with PIT's
default compiler/record filters; it does not qualify every mutation operator,
Docker provider, coordinator or external application.

The added jqwik property compares up to 100-operation histories against an
independent retained-ledger state model (failure toggles, cleanup, retries and
observations), including final recovery. Core Surefire executed 21 report-listed
tests with zero failures/errors/skips. Generated trials are not additional
JUnit report-listed tests.

## Initial performance profile

[JFR summary](evidence/advanced/redis-jfr.json): 140 seconds, 5,245 thread starts,
5,227 thread ends, and 4,109 allocation samples. Lettuce I/O/executor thread
names account for 4,668 starts. This supports investigating per-lease client
resource churn; it does not establish a leak or the original protocol fault's
cause. Allocation weights are sampled estimates. No Java monitor-enter events
were recorded in this scenario, which does not establish absence of contention.

Environment-variable, initial-system-property and system-process events were
explicitly disabled and verified absent before retaining the JFR. The raw
recording is `.audit/advanced-redis/probe-profile.jfr`; no whole-stack or Spring
performance conclusion is supported yet.

## Completed comparative benchmark matrix

The [full corrected run](https://github.com/CuriousFixes/testBranch/actions/runs/47413407900)
at `66a878d622b3401c4c93c18f0a3b335443ccc3a2` passed all twelve worker/size
cases: **576 validated rows**, split into 288 timing and 288 separate resource
trials. Every row reports zero owned-container leaks. Each mode/strategy/count/
size has three owner repetitions in one JVM. Independent validation checks
completeness, finite nonnegative timing/CPU values, phase sums, raw sample counts,
observed maxima and complete expected provider-container peaks. The archived
[384 raw data/environment files](evidence/advanced/scale-66/raw-manifest.json),
[full tables](evidence/advanced/scale-66/RESULTS.md) and
[192-group distributions](evidence/advanced/scale-66/summary.json) retain every
completed trial, including unfavorable results. Earlier failed matrices and
invalid phase accounting remain separately documented above.

![Timing means and sample standard deviations](evidence/advanced/scale-66/plots/timing.png)

Fresh TestBranch means were slightly slower than duplication at one worker for
all three sizes, then faster at every tested 2/4/8-worker case. **Two workers is
the first observed crossover in this harness**, not an exact/general threshold.
All servers and leases, including duplicated PostgreSQL/Kafka pairs, start
serially. These results do not compare against optimized parallel container
startup in independent Maven forks. Manual sharing also executes migrations per
worker rather than implementing template cloning.

Eight-worker LARGE timing means and provider-memory observations illustrate the
measured differences:

| Strategy | Fresh mean seconds | Warm mean seconds | Maximum observed provider memory MiB |
|---|---:|---:|---:|
| Sequential | 19.108 | 11.828 | 475.5 |
| Duplication | 58.114 | 10.859 | 3062.0 |
| Manual sharing | 15.898 | 9.865 | 505.7 |
| TestBranch | 13.990 | 7.394 | 539.6 |

TestBranch does not consistently beat manual sharing. Four-worker MEDIUM fresh
runs averaged **13.562s versus manual 10.639s**, with sample SDs 2.374s and
0.456s. Conversely, eight-worker LARGE warm favored TestBranch by 2.471s in
these observed means. Source includes additional lease Hikari/Redis clients,
readiness/deletion checks and ownership bookkeeping, while cloning changes the
migration work. Individual operation costs were not causally isolated. The
adapter census is concrete usability evidence: Petclinic 54 added/2 removed
lines across four files; JHipster 38/0 across five; payment 66/14 across five,
including added isolation assertions. Setup person-hours and a general safety/
productivity score were not measured. Ownership/cleanup behavior is qualified
separately by the fault, property and mutation tests; timing is not its proof.

![Observed provider memory](evidence/advanced/scale-66/plots/memory.png)

All cases ran on four-CPU Linux Docker engines with about 15.61 GiB; controlling
JVMs used two CPUs and a 768 MiB heap cap. This is not the laptop's Docker VM.
Memory excludes controlling-JVM/daemon/Ryuk consumption and unsampled cleanup
peaks. CPU/phase/cleanup distributions and observer overhead remain in the raw
summary. These are sampled observations, not total host savings or capacity
proofs. Repetitions share one JVM, fresh precedes warm, and sizes change migration
count/records/messages together. Error bars are sample SD, not independent-
process confidence intervals. Contexts are complete minimal synthetic JDBC/
Flyway applications; coordinator/Maven-fork and external-app performance are
separate scopes. No universal speedup or statistical population crossover is
established. Sixteen workers were not admitted by the unchanged 18 GiB planning
bound. No production concurrency or architecture change was made.

## Final gates and remaining release boundaries

The final Windows reactor at `2624f2f` passed **31 Surefire + 77 Failsafe tests**,
zero failures/errors/listed skips, all ten Invoker scenarios and all eleven
reactor projects in **9m13s**. [Windows report identities](evidence/advanced/reactor-windows-262.json)
exclude expected failing/crashed consumer builds and generated property trials.
Linux reactors and the independent nine-test consumer are separately recorded.

At `f613df6`, security and advanced gates passed. Its root reactor passed; the
consumer job's first attempt failed **before tests** on Maven Central HTTP 429
while fetching the source-plugin POM, and its artifact upload correctly found
no consumer reports. Only that failed job was rerun, then all nine consumer
tests passed and the workflow completed successfully. The initial fetch failure
is [retained](evidence/advanced/ci-fetch-f613.json). The delivery gives the
artifact-profile consumer a distinct cache key so successful profile runs can
retain their plugins; this is not a guarantee of Maven Central availability.

Final local OSV scans explicitly used `--all-packages --all-vulns` for the six
Maven inventories (194/130/5/36/47/71 packages) and eleven pinned plotting
packages, all with zero vulnerable packages. All four exact Windows default/
sidecar images were rescanned, also zero findings. The inspected CI security
run separately has four fresh exact image scans and zero Java CodeQL findings.
[Final scan identities/timestamps/hashes](evidence/advanced/security-final.json)
distinguish those image builds. Inventories overlap. Other benchmark image
instances, external-app dependencies/images, host/Maven/plugins, Python/pip
runtime and native tool binaries are outside those scans. Zero findings do not
prove absence of vulnerabilities.

Classification remains **EXPERIMENTAL**, not a production release candidate:

- The original Redis first-byte error, PostgreSQL SSL establishment failure,
  separate Toxiproxy control refusal and earlier Linux release HTTP 503 remain
  unresolved; later passing attempts do not erase them.
- Fault matrices remain bounded. Lost PostgreSQL DDL acknowledgement qualifies
  private-container containment, not per-resource reconciliation. Default
  ephemeral endpoint refresh and automatic SIGKILL recovery are not implemented.
- Kafka ACL enforcement and Redis Cluster are unsupported. Coordination assumes
  cooperating processes under one trusted OS account.
- Abstract models, scoped mutation tests and probabilistic concurrency stress
  do not prove Java correctness. Native memory has bounded observations, not a
  leak-freedom proof; Kafka group rebalance soak and Kafka/Redis socket-count
  qualification remain outside scope.
- Comparative workloads are synthetic, with three same-JVM repetitions. Full
  upstream application suites, an external Redis app, measured integration
  person-hours and general performance improvements remain unqualified.
- Maven Central namespace/signing/publication authorization is outstanding.
  Local installation, 24 artifact kinds and independent consumption are verified;
  nothing was published to Maven Central.

## Reproduction of this increment

Use Java 21 and the Windows Docker variables in AGENTS.md. Commands are from
the repository root unless a working directory is explicitly given.

```powershell
mvn --batch-mode --no-transfer-progress clean verify
python scripts/summarize-test-reports.py
$qualificationTools=Join-Path $env:TEMP 'testbranch-advanced-tools'
New-Item -ItemType Directory -Path $qualificationTools -Force | Out-Null
Invoke-WebRequest -UseBasicParsing 'https://github.com/tlaplus/tlaplus/releases/download/v1.7.4/tla2tools.jar' -OutFile (Join-Path $qualificationTools 'tla2tools-1.7.4.jar')
python scripts/check-ownership-models.py --jar "$env:TEMP/testbranch-advanced-tools/tla2tools-1.7.4.jar"
mvn -B -ntp -pl testbranch-core -Pmutation test org.pitest:pitest-maven:mutationCoverage
mvn -B -ntp install -DskipTests "-Dinvoker.skip=true"
mvn -B -ntp -f qualification/concurrency/pom.xml package
java -Xmx256m -jar qualification/concurrency/target/ledger-jcstress.jar -m quick -c 2 -f 1 -fsm 1 -iters 5 -time 100 -hs 128 -af NONE -r .audit/jcstress -t 'qualification.*'
mvn -B -ntp -f qualification/redis/pom.xml package dependency:build-classpath "-Dmdep.outputFile=target/probe-classpath.txt"
$probeClasspath=(Join-Path (Get-Location) 'qualification/redis/target/classes')+';'+(Get-Content qualification/redis/target/probe-classpath.txt -Raw).Trim()
java '-Dapi.version=1.44' '-Dtestbranch.qualification.toxiproxyImage=sha256:75f09dda546d6a74a9125cd548265a351042f20538eb8bb4db362cccc56adb0c' -Xmx512m -cp $probeClasspath io.curiousfixes.testbranch.redis.RedisLifecycleProbe .audit/advanced-redis/reproduction.json 100
```

The last command uses the exact local sidecar image from the baseline security
qualification. Other machines build the versioned Toxiproxy Dockerfile and pass
their resulting immutable image ID; image identity/security scope must be recorded
separately. `.github/workflows/advanced.yml` contains the Linux procedure and
uploads full reports. Its configuration is not proof of Linux execution until
the exact CI run is inspected.

For a fresh machine, build the sidecar before the last command and substitute
its returned ID instead of assuming the local baseline image exists:

```powershell
docker build --tag testbranch/toxiproxy-qualification:local testbranch-redis/src/test/resources/testbranch/images/toxiproxy
$proxyImage=(docker image inspect --format '{{.Id}}' testbranch/toxiproxy-qualification:local).Trim()
java '-Dapi.version=1.44' "-Dtestbranch.qualification.toxiproxyImage=$proxyImage" -Xmx512m -cp $probeClasspath io.curiousfixes.testbranch.redis.RedisLifecycleProbe .audit/advanced-redis/fresh-machine.json 100
```

The real provider/process fault selections can be rerun separately (these
selected runs are not complete-reactor evidence):

```powershell
mvn -B -ntp -pl testbranch-postgres -am verify '-Dit.test=PostgreSqlFaultIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
mvn -B -ntp -pl testbranch-kafka -am verify '-Dit.test=KafkaFaultIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
mvn -B -ntp -pl testbranch-coordinator -am verify '-Dit.test=ProvisioningProcessFaultIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
mvn -B -ntp -f qualification/reliability/pom.xml package dependency:build-classpath '-Dmdep.outputFile=target/probe-classpath.txt'
$reliabilityClasspath=(Join-Path (Get-Location) 'qualification/reliability/target/classes')+';'+(Get-Content qualification/reliability/target/probe-classpath.txt -Raw).Trim()
java '-Dapi.version=1.44' '-Dorg.slf4j.simpleLogger.defaultLogLevel=warn' '-XX:ActiveProcessorCount=2' '-XX:NativeMemoryTracking=summary' -Xmx384m -cp $reliabilityClasspath qualification.BoundedSoak .audit/soak/new-attempt/summary.json 12 40
java '-Dapi.version=1.44' '-XX:ActiveProcessorCount=2' -Xmx384m -cp $reliabilityClasspath qualification.ProvisioningProbe .audit/provisioning-new-attempt 3 1,2,4,8
```

Use fresh output directories and retain failures. Host guards remain enabled.
The standalone main programs are additional executed workloads, not JUnit
report-listed tests. Their [README](../qualification/reliability/README.md)
describes counts, safe limits and diagnostic scope. External application patch
preparation and exact pinned revisions are in the
[adoption procedure](../qualification/adoption/README.md).

Linux reproductions use the versioned workflows, with exact source/run identities
recorded beside results:

```powershell
gh workflow run advanced.yml --ref main -f soak_cycles=12 -f soak_pairs=40
gh workflow run provisioning.yml --ref main
gh workflow run profiles.yml --ref main
gh workflow run clean-consumer.yml --ref main
@'
{"ref":"main","inputs":{"workers":"[1,2,4,8]","sizes":"[\"SMALL\",\"MEDIUM\",\"LARGE\"]","repetitions":"3","mode":"full"}}
'@ | gh api repos/CuriousFixes/testBranch/actions/workflows/scale.yml/dispatches --method POST --input -
```

The 16-worker duplicated case requires at least 18 GiB by the unchanged planning
guard; the observed public runner Docker capacity was 15.61 GiB. No 16-worker
pass or crossover is claimed. Full matrix analysis uses
`scripts/summarize-scale-matrix.py`; the [scale procedure](../qualification/scale/README.md)
specifies exact validation and measurement boundaries. Repeating a workflow on
moving `main` creates new evidence, not a reproduction of an old immutable run.

References: [TLA+ upstream](https://github.com/tlaplus/tlaplus),
[JCStress upstream](https://github.com/openjdk/jcstress),
[PIT Maven configuration](https://pitest.org/quickstart/maven/).
