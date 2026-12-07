# Final validation: recovery in progress

Classification: **BLOCKED**. No developer-preview completion or publication is authorized by this report.

Audited source: `de47012e21ab9095482a56d70ec9623607b4933b`.
Previous checkpoint: `f1453770e0f8e129e699eea93e437676293c6f63`.
The current recovery candidate will be pinned after its corrections and mandatory gates are executed. Previous AI handoffs are claims, not evidence.

## Repository recovery

The current-tree audit found **9,031 generated files / 680,697,009 bytes** in three preview roots. Their contents were moved, without deletion, to ignored `.audit/recovery-2026-12-06/generated/`. Every tracked file's SHA-256 was verified after preservation. A normal corrective commit removes tracking; historical Git objects remain reachable. No history rewrite is performed.

[Machine-readable recovery evidence](evidence/repository-recovery-2026-12-06.json) records the inventory, manifest hashes and inspection scope. Token/private-key pattern checks, archive sensitive-filename checks and Maven server-credential checks found no matches in that scope. This is not proof that all binary content is free of sensitive data. No private diagnostic filename candidates or local profile repository URL files were found. The dependency caches include third-party binaries, POM license declarations and 1,133 embedded license/notice entries; their historical redistribution is not represented as legally cleared.

Both inspected preview.2 manifests say `completed: false`, with empty artifact and transformation inventories. The third generated root has no corresponding completed candidate manifest. No final preview bundle is accepted from these trees.

The staged-object hygiene gate rejects generated dependency repositories, tracked archives/executables, disguised binary content, oversized files and excessive source-tree size. It has four executable positive/negative controls and requires both machine-readable CI outputs. Generated files remain excluded from Git; no unrelated user files were removed.

## Audit ledger

| Previous claim | Actual implementation/evidence | Confirmed discrepancy | Correction / status |
|---|---|---|---|
| Completed preview.2 handoff | Two actual manifests are incomplete and empty | No accepted completed final artifact inventory | BLOCKED; rebuild and verify one immutable candidate |
| Working diagnostic export | Original exporter was zero bytes and exited 0 without output | False-positive CI execution reproduced | Corrected at 1683d8f; executable structured export and independent controls |
| Bounded structured exceptions | Original serializer lacked identity/depth/frame bounds | Cycles and oversized graphs reproduced directly | Corrected bounded serializer; raw failures and direct regressions retained |
| Bounded failure retention | Original coordinator retained Throwable histories; provider files and ledger references also grew | Request capacity did not bound retained diagnostics | Coordinator journal, weak ledger retention and bounded provider store implemented and tested through 15b5890 |
| Final source equals f145377 | de47012 changes runtime serializer and its tests after that checkpoint | Older qualification cannot qualify changed implementation | Pin and requalify the corrected source |
| Independent Petclinic demonstration | Not yet independently reconciled | Internal full-stack fixture must not be labeled upstream Petclinic | BLOCKED pending pinned upstream reproduction |
| Reliable parallel acquisition | Repeated actual Linux forks and Windows two-fork runs now pass; one Windows four-fork run passes | Historical timeout cause remains unknown; Windows repetition still incomplete | Typed queue/provider/JDBC/response timings added; final preview qualification pending |

## Mandatory acceptance gates

| Gate | Status | Evidence / outstanding work |
|---|---|---|
| Generated caches absent from tracked source | VERIFIED at 4488fbd | Inventory and hygiene negative controls |
| Functional, independently tested exporter | VERIFIED checkpoint | Typed export and 21 adversarial controls; original zero-byte failure retained |
| Cyclic/oversized structured serialization | VERIFIED checkpoint | Direct cyclic/oversized/accessor controls and bounded snapshot |
| Bounded failure retention | VERIFIED checkpoint | Coordinator journal plus provider store and weak ledger references; per-run/per-JVM limits distinguished |
| Ownership survives diagnostic failure | UNVERIFIED on corrected candidate | Preserve valid ownership fixes; execute blocked-sink tests |
| False-positive CI gates corrected | BLOCKED | Export/no-output gate still unresolved |
| Repeated supported four-fork execution | PARTIAL | Linux repeated 1/2/4/8 forks pass; Windows final-version repetition remains required |
| Final reactor and Invoker scenarios | CHECKPOINT VERIFIED | Source 9e7870f: 172 root tests and ten separate Invoker scenarios pass; final immutable preview source pending |
| Independent versioned consumer | PARTIAL | Unique audit coordinates pass; final preview coordinates remain unqualified |
| Genuine external application demonstration | UNVERIFIED | Fresh pinned Petclinic baseline/adaptation required |
| Artifact inventory/file/hash agreement | BLOCKED | Empty manifest inventories |
| Completed final preview manifest | BLOCKED | Actual manifests incomplete |
| Exact-source security workflows | PARTIAL | Source 9e7870f scans verified; distinct runtime-image scans and final-source evidence remain required |
| Accurate evidence-backed documentation | IN PROGRESS | This ledger supersedes completion claims |
| Synchronized remote and clean working tree | IN PROGRESS | Verify after each corrective delivery |

Checkpoint counts and security results below come from actual reports. No accepted final preview or current comparative performance result is claimed. Historical Linux 646/960 release failure, Toxiproxy control refusal and Windows acquisition timeout remain open unless independently explained. Maven Central and GitHub release publication remain unauthorized.

## Bounded diagnostic snapshot correction

Four direct coordinator regressions failed against the original serializer (cycles/shared nodes, depth/width/text growth, unexpected accessors and excessive frames). The provider writer regression also failed against its original `printStackTrace` path. A clean targeted build now passes 21 tests (17 coordinator diagnostics, four core diagnostic writer tests), with zero failures, errors or skips. [Machine-readable evidence](evidence/bounded-throwable-snapshot.json) records raw XML hashes and explicit limits. Unexpected overridden accessors are omitted with markers; the original exception object is neither mutated nor replaced by diagnostic fallback. Public summaries consume only selected types/SQLSTATE from the bounded snapshot.

This correction does **not** establish bounded total report storage or unblock lifecycle I/O. Both remain mandatory unresolved gates. Snapshot output/traversal bounds do not imply hard deadlines or bounds on temporary arrays copied by final JDK accessors.

At repository recovery commit `4488fbd8575582cf7e2779ec552d2f1154f65b25`, Repository hygiene (47635990937), Maven CI (47635990959) and Advanced qualification (47635990936) succeeded. Security qualification (47635991171) failed while Maven Central returned HTTP 429 resolving the CycloneDX plugin. That execution supplies no successful security qualification for this or later runtime changes.

## Structured exporter and independent CI contract

The exporter now selects validated structured exception metadata and never parses legacy stack text. Legacy exception strings are omitted. It rejects malformed/oversized reports and produces an explicit zero-report document. A separate verifier checks executable source, process success, output schema, exact report identities/counts and public-field allowlists. CI export steps invoke that verifier; a dedicated contract workflow runs the Java fixture and adversarial Python controls, verifies actual counts and requires artifacts. [Evidence](evidence/structured-diagnostic-export.json) distinguishes these controls from the remaining general workflow audit.

CI at `89f54337c704293e86755e21d4e52a345eef3207` exposed a real compatibility regression: the protected Redis file no longer contained conventional `RedisProtocolException: Invalid first byte` text. The existing assertion remains intact. The correction appends bounded type/message lines from the snapshot. Its unit contract passes; the first Windows container rerun failed before provisioning because Docker Desktop was stopped. That attempt is preserved and is not counted as a pass. A real-container rerun remains required. Security workflow 47637542392 succeeded for 89f5433, which does not qualify later changes.

The Windows Redis handshake rerun succeeded with the original assertion unchanged: one test, zero failures/errors/skips, exercising bytes 5 and 53. Its two exact fixture container IDs are recorded in curated evidence; neither remains after verification. Pre-existing stopped containers were not deleted by name or image. The oversized-frame Java fixture initially failed independent export, then passed after oversized frames were omitted with a count. The final local contract run passes 22 selected Java tests and 21 Python controls, with zero failures/errors/skips. Thirty existing private reports also exported through the independent verifier; legacy text was omitted.

## Coordinator diagnostic retention and progress (7 December recovery)

The coordinator's unlimited `ArrayList<Throwable>` is replaced by first/latest correlation/type metadata plus a bounded diagnostic journal. Request ownership and resource handles remain in the ownership ledger. The journal admits 128 retained snapshot slots per owner run, 128 KiB per serialized report and 18 MiB of reserved diagnostic storage (including conservative temporary-write reservations). It has one tracked writer/enricher and coalesces superseded latest records; it never queues original Throwables. Exact registered obsolete diagnostic paths can be removed; lease/owner manifests cannot be removed by this quota mechanism.

Snapshot/encoding admission is one concurrent capture, outside the coordinator lifecycle monitor. Optional file writes and Docker enrichment run outside that monitor. A release waits at most two seconds for diagnostic completion and otherwise reports `PENDING`; the server task remains tracked. A blocked writer is not represented as cancelled. `CoordinatorClient.diagnostics()` opts into changing diagnostic counters; the existing ownership-only `inspect()` contract remains stable. Original bounded base evidence is written before optional Docker enrichment.

The unchanged-source `1683d8f` worktree regression executed 20 real failed releases and failed because 20 report files remained. The corrected execution passed the identical test with two files, first/latest causes, idempotent retry and verified exact container/anonymous-volume absence. The 10,000-failure synthetic control retained two records and 9,998 omitted-history entries. Partial write failures, out-of-order captures, oversize/run quotas and a blocked enrichment/shutdown deadline are separately exercised. Real owned-container tests demonstrate unrelated inspection/release progress under a blocked sink or unavailable enrichment.

This is a **coordinator diagnostic** correction, not a claim that every library memory/storage path is now bounded. Provider-level `DiagnosticEvidence` storage, `WorkerEnvironment.ResourceSnapshot.lastFailure`'s original-exception compatibility contract, correctness-critical manifest/provider I/O under lifecycle locks, and the parallel-acquisition deadline remain under audit. No four-fork qualification or preview completion is claimed. The first combined attempt caught two compatibility defects (private JDK filesystem message omission and dynamic counters changing ownership-only inspection); both were corrected without weakening the existing ownership assertions. Failed attempts remain retained locally.

The final combined Windows execution after these runtime changes passed **27 selected unit tests and 12 selected Failsafe tests**, with zero failures, errors or skips. These are selected-test counts, not full-reactor counts. [Machine-readable retention evidence](evidence/coordinator-diagnostic-retention.json) records XML hashes, the before-correction failure, limits and exact cleanup identities. All 21 exporter controls also passed. This does not supersede the still-required final reactor, source-exact CI/security, versioned consumers or external-application qualification.

## Root report integrity gate

The previous aggregator accepted nine classes of corrupt/incomplete XML controls, including absent counts, zero executed cases, negative counts, count/case mismatches, hidden failures/skips, duplicate suites/cases, unsuccessful rerun markers and unexpected suites. The corrected checker requires declared counts to match actual testcase outcomes and a nonempty executed suite; missing/stale/source-mismatched reports still fail. Twelve Python positive/negative controls pass. These synthetic fixtures are checker evidence and are **not** added to root JUnit totals. [Machine-readable evidence](evidence/root-report-contract.json) identifies the before/after controls; the dedicated contract workflow requires their executed count and output artifact.

## Handoff documentation reconciliation

The README and closure ledger now withdraw the unsupported preview.2 artifact table, 69-test total, 0.85-second overhead claim and internal-fixture-as-Petclinic label. They correct decimal `78` to `0x4e`, module responsibilities and annotation names, add the missing local artifact-installation prerequisite, and retain historical benchmark/adoption scope. Historical qualification documents carry a recovery notice; measurements are not silently reassigned to the current source. [The claim-by-claim ledger](evidence/handoff-claims-audit.json) records source hashes and the actual three-versus-ten diagnostic test-method populations. Current full-reactor totals still require fresh XML; source-method counts alone are not execution counts.

## Full reactor checkpoint ae81748

Frozen Windows and Linux runs of `ae817484c1031df77b105de0b8e910def3291d4d` both passed **59 Surefire and 96 Failsafe tests (155 total)** across 39 suites, with zero failures, errors or skips. The strict report validator independently accepted both actual XML sets. Windows completed all 11 projects in 12:19 and all ten separate Invoker scenarios, including expected failure/termination cases; those scenarios are not added to JUnit totals. Linux Maven run 47851880956 also passed its independent application job, whose detailed consumer report review remains separate.

Downloaded security artifacts from run 47851881685 were inspected: all four recorded image IDs match their scan inputs and Dockerfile-fingerprint labels, each has nonempty recognized scan results and zero vulnerability findings. CodeQL and OSV SARIF contain zero results; CodeQL reports successful execution. Six nonempty BOM inventories were retained. BOM component counts are not represented as OSV per-package coverage counts, and the security-job images do not automatically qualify distinct runtime image builds. [Exact hashes, counts, image IDs and limitations](evidence/reactor-security-ae81748.json) scope this checkpoint. Later changed candidates still require their own final qualification.

## Versioned acquisition baseline

An isolated source archive of `ae81748` produced 33 checked artifacts at unique unpublished coordinates `0.1.0-audit.ae817484c103`. A fresh bare consumer repository and minimally fork-parameterized example passed all nine tests with one actual fork per phase. The observer verified eight worker resource identities, one shared server/broker, absence of all 11 exact owned containers and 13 anonymous volumes, and unchanged artifact hashes. This is functional evidence, not performance evidence or an accepted final preview.

The next Windows two-fork attempt was blocked before Maven launch (1,865,052,160 available bytes versus 2,147,483,648 required). The four-fork attempt was likewise blocked (1,086,271,488 versus 2,952,790,016). No guard was relaxed or fork count silently lowered. The historical acquisition timeout remains unresolved, and repeated versioned two/four-fork qualification remains a release blocker. An earlier setup-validation failure nevertheless launched a command through an operator sequencing error; its nine passing tests are preserved but excluded from accepted qualification. [Raw-result hashes, 33 artifact hashes, transformations and limits](evidence/versioned-acquisition-baseline-ae81748.json) identify each scope.

## Portable versioned fork qualification tooling

A dedicated Linux matrix is prepared for two independent runs at each of 1/2/4/8 actual forks, using checksum-pinned Maven 3.9.16 and new repositories with 33 unpublished audit files. The eight-fork variant explicitly adds inherited worker classes and runs 17 assertions; the default workload retains nine. No matrix pass is claimed before execution. Ten synthetic contract tests pass with `python -O`, and the verifier independently accepted the existing 33 actual audit artifacts, their coordinates and expected API bytecode/source/Javadoc entries. [Tool contract evidence](evidence/versioned-probe-contract.json) and [procedure/scope](../qualification/reliability/VERSIONED_FORKS.md) distinguish checker evidence from actual Java execution, raw Docker observations from causal phase timing, and launcher deadlines from server/child cancellation.

## Executed Linux versioned forks and acquisition tracing

Run [47866914135](https://github.com/CuriousFixes/testBranch/actions/runs/47866914135)
at `a471004418fbbde22b2398a153031953346173b3` completed two experiments at each
of 1/2/4/8 actual forks. Downloaded XML and worker records were independently
validated: **88 executed tests**, zero failures/errors/skips, and the expected
distinct PID counts in each Surefire/Failsafe phase. Each 1/2/4-fork run used nine
tests and recorded 11 owned containers/13 anonymous volumes; each eight-fork run
used seventeen tests and recorded 19 containers/21 volumes. The executing runner
verified exact absence and unchanged 33-file inventories. Removed CI infrastructure
cannot be reinspected offline. [Per-attempt hashes and counts](evidence/versioned-linux-a471004.json)
preserve this functional scope. These are repeated Linux passes, not current
performance measurements or a resolution of the historical Windows deadline.

Runtime checkpoint `fa28f98632a893a639eb2ef06bbcb34618be7253` adds opt-in typed
JFR phase durations and opaque client/server trace correlation. A real owned
PostgreSQL regression initially failed because socket events lacked the acquisition
association. Explicit optional JDBC-property propagation corrected that gap; the
same coverage assertion passed. The failed log/XML are preserved. Original client
deadlines, scheduling and incarnation checks are unchanged. Fourteen selected
Windows unit tests and the new real-container test passed; two existing server
identity regressions also passed. Ten probe and five phase-export controls passed.
[Selected XML hashes and remaining limits](evidence/acquisition-phase-fa28f98.json)
do not constitute a final reactor or accepted preview. Exact-source CI and the
separate profiled four-fork experiment were pending when this record was written.

## Retention, scanner and consumer integrity checkpoint

At `d55aeb8`, two regressions first demonstrated growth of provider-owned suppressed
graphs across 2,000 cleanup attempts and a strong ledger reference to original
Throwable graphs. The corrected ledger weakly references originals and retains
bounded first/latest type metadata. Original primary/secondary causes remain on
the fresh thrown aggregate. A caller holding the original still observes its
identity; a reclaimed original yields a detached summary. Resource handles remain
available for cleanup retry. Caller-owned snapshots and resource implementations
can retain application state; no universal heap bound is claimed.

At `15b5890`, a separate public-API child process reproduced 1,000 provider files
after 500 writes. The corrected run retained six files, including first/latest
evidence, matching payload hashes and omission counts. The provider journal has
one capture and one tracked writer, 16 categories, at most 33 retained snapshots,
32 queued writes and 128 KiB per report. Its 12 MiB per-JVM physical reservation
includes fixed pending files and alternating backup slots. A blocked writer remains
tracked after the two-second completion grace. Ten thousand queued captures
coalesce; partial writes preserve the published pair. Existing pending files and
ownership sentinels are preserved. Prior JVM histories remain separate and are
not automatically deleted. Snapshot collection itself has no hard JVM-monitor
deadline, and optional provider Docker inspection still needs lifecycle audit.

Fresh Linux XML at `9e7870f` validates **75 Surefire and 97 Failsafe tests (172)**,
zero failures/errors/skips, 45 suites, and no missing/stale/duplicate/unexpected
reports. Maven's actual reactor log reports **09:42** and ten passed Invoker
scenarios, with zero scenario failures/errors/skips. Expected negative consumer
executions are separate from JUnit totals. The independent application job also
passed its nine-test/two-fork workload; its Maven consumer log reports **01:36**.
These remain checkpoint results, not final preview acceptance.

The downloaded source-9e security reports pass strict validation of four exact
image IDs/source fingerprints, six nonempty BOMs and successful CodeQL execution.
Those images have zero reported vulnerabilities; CodeQL and OSV SARIF have zero
results. OSV SARIF is not a package-identity coverage inventory, and distinct
Windows/runtime image instances are not covered by these image IDs. The security
collector's former empty-scan success was reproduced and corrected; fourteen
checker controls pass under optimized Python.

The consumer verifier's hidden-testcase-failure false positive was separately
reproduced under optimized Python. Its replacement passes eleven controls and
independently accepts the retained real Windows two- and four-fork consumer
records/JARs. The first diagnostic CI run after expanding the Java tests failed
its stale four-test expectation; the corrected gate requires six writer tests,
four store tests, one storage regression and 23 coordinator diagnostics tests.
The failed run remains recorded as failed.

[Machine-readable checkpoint evidence](evidence/recovery-checkpoint-9e7870f.json)
records raw-report hashes, resource-guard refusals, limits and exact security
identities. Final preview packaging, genuine upstream application reruns, current
comparative benchmarks and remaining verification-script audit are still open.


## Always-enabled qualification gates

The old scale checker, run with `python -O`, accepted a retained CSV modified to contain a failed
trial and one owned leak. The identical corrupt CSV is now rejected. Nine executed controls cover
failed/leaking trials, missing/duplicate observations, nonfinite/negative/inconsistent phases, zero-trial
inputs, absent/inconsistent resource files, legacy summaries and an incorrect model-checker binary.
Benchmark summaries, plot prerequisites and model binary/config guards now use explicit exceptions.
Workflow checks for profiler completion, sensitive JFR events and repository hygiene also remain active
under optimized Python. The manual clean-consumer workflow now reuses exact-source versioned
33-file assembly and the isolated actual-fork verifier, followed by independent consumer validation;
its updated execution is still pending.

The 576 retained observations from `66a878d622b3401c4c93c18f0a3b335443ccc3a2` were revalidated,
without executing benchmark trials. All raw hashes remain identical and produce 192 descriptive
groups. They remain historical direct-provider/thread evidence and do not qualify current Maven-fork
performance. [Machine-readable gate evidence](evidence/always-enabled-qualification-gates.json)
records the negative controls, hashes and scope.

Current source `fb6f11e390bd793185709947111fc1bbbca29141` has no new CI qualification from
[Maven 47900120997](https://github.com/CuriousFixes/testBranch/actions/runs/47900120997) or
[security 47900121604](https://github.com/CuriousFixes/testBranch/actions/runs/47900121604): both ended
in `startup_failure` before any jobs ran. Their run-page annotations report an internal GitHub error,
request `E413:8DC3F:7D36:C8E3:6B1706AE`. These are preserved infrastructure failures, not passing checks
or demonstrated Java/workflow defects. Release acceptance remains **BLOCKED**.


A real preview.3 preparation attempt at `dd550a557b87474fbcaba9a131929a34f52c8afd` stopped
before Maven because two working Python tools used CRLF while their immutable Git/archive blobs
used LF. The content matched after line-ending normalization; meaningful tool differences were not
ignored. Git attributes now require LF for root Python scripts, and the executed five tool files match
their source blobs byte for byte. The failed attempt remains incomplete, with no artifact or consumer
pass. [Byte-identity evidence](evidence/preview-tool-line-endings.json) records each before/after hash.
The [preview guide](DEVELOPER_PREVIEW.md) now documents preview.3, atomic completion, exact-source
assembly, admission guards and independent bundle verification; it no longer invokes rejected preview.2.


Security CI now has an additional pinned OSV JSON job for all six resolved Maven inventories.
Each inventory must exactly match scanned Maven package URLs, with no findings; complete JSON,
scanner version/hash and individual coverage outputs are retained. Existing SARIF and plotting
scans remain. A checksum-verified Windows v2.7.1 binary produced real output accepted for all 194
packages in a retained source-9e reactor BOM, with no findings. This scanner-format probe is not a
new-source security qualification. Fourteen security contract tests pass; the new CI execution is
pending. [Scanner identity and scope](evidence/osv-package-coverage-job.json) preserve those limits.
