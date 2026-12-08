# Reliability closure: recovery in progress

Classification: **EXPERIMENTAL; release BLOCKED**. No final developer-preview
candidate or completed artifact bundle is accepted yet. [FINAL_VALIDATION](FINAL_VALIDATION.md)
contains mandatory gates and source-scoped evidence. The previous handoff at
`de47012e21ab9095482a56d70ec9623607b4933b` contained unsupported completion claims;
its original text remains in Git history as audit evidence.

Latest runtime correction: `15b5890ca6aa1050373d75df51d381ba965d4622`.
Latest consumer-verifier correction: `8cacee0f962124579c07e36fe00734372a342b2b`.
These are recovery checkpoints, not a final release qualification.

## Incident and correction ledger

| Defect | Evidence, correction and remaining uncertainty |
|---|---|
| Redis invalid first byte `5` | Historical Windows endpoint 33060 and independent native MySQL X probes establish a plausible misrouting mechanism. A real owned-container host-port collision regression fails before managed-range allocation/server-identity corrections and passes afterward. The original full packet/sender was not retained; that attribution remains qualified. |
| PostgreSQL unexpected SSL response | Historical endpoint 33060, native-listener probes and controlled replies demonstrate the byte-5 mechanism. The historical reply itself was not captured, so this incident remains unresolved. Managed port allocation, independent server identity and pre-write endpoint guards are implemented. |
| Linux release 646/960 | Run 47369449759 retained HTTP 503 without the provider cause. Later 960/960 completion does not resolve it. **Open.** |
| Windows Kafka cleanup 503 | Correlation `e7b33482-3398-4b4e-8615-ad785486da6c` preserved the Kafka zero-ID metadata decoder cause. Immutable-topic deletion confirmation was corrected at the prior checkpoint; historical regression evidence is scoped in advanced qualification. It does not explain the Linux incident. |
| Toxiproxy control refusal | Historical pre-teardown evidence is insufficient. A newly observed image-build failure in Maven CI 47638615790 is a separate build-stage error with an incomplete build transcript. Neither is cleared by later passes. **Open.** |
| Windows acquisition deadline | The retained 34/60 attempt acknowledged 35 acquisitions before a client deadline. Its causal bottleneck was not established. Four-fork/versioned-consumer reproduction and phase timing remain required. **Open.** |
| Stale PostgreSQL endpoints | Existing real owned-decoy regression establishes stale authentication before correction. Managed URLs now bind immutable container/image/start timestamp/original port before protocol traffic; same-port restart also invalidates. Endpoint refresh is not performed. Redis/Kafka reconnect fencing remains outside this implementation. |
| Lost-handle anonymous volumes | Historical real-container regressions found retained Redis/PostgreSQL/Kafka anonymous volumes. Exact-container fallback removal now requests volume removal. New diagnostic-progress tests also verify absence of their exact created containers and mounted anonymous volumes. No universal leak-freedom claim follows. |
| Empty diagnostic exporter | Exactly zero bytes at de47012; invocation exited 0 without output. Restored at `1683d8f` with typed input, conservative legacy omission, strict bounds and independent schema/count/output checks. Empty and no-op exporter controls fail. |
| Unbounded Throwable recursion | Direct tests failed before correction. Identity references, depth/node/frame/text/suppressed bounds and unavailable/truncation markers are implemented. Unexpected user accessors are omitted; standard JDK filesystem detail remains available. Original provider exceptions remain separate from diagnostic fallback. |
| Unbounded coordinator failure history | The unchanged `1683d8f` real-container regression left 20 files after 20 failed releases. The identical corrected test retains first/latest reports. A 10,000-failure control retains two records and 9,998 omitted-history entries. Ownership is independent. Provider storage and original resource-failure retention still require audit. |
| Diagnostic lifecycle blocking | Optional snapshot/encoding and journal I/O/Docker enrichment moved outside the lifecycle monitor. Blocked-sink and unavailable-enrichment real-container tests demonstrate unrelated inspection/release progress. Correctness-critical provider/manifest I/O still uses lifecycle serialization. Client timeouts are not server cancellation or hard Docker/filesystem deadlines. |
| False-positive root test totals | Twelve controls cover count/case agreement, missing/duplicate/unexpected suites, hidden outcomes and unsuccessful rerun markers. Nine controls failed against the old aggregator and pass with the correction. These synthetic checks are not added to JUnit execution totals. |

## Executed evidence

[Repository recovery](evidence/repository-recovery-2026-12-06.json) records removal
of 9,031 generated tracked files (680,697,009 bytes), with all preserved contents
verified by SHA-256. Historical Git objects remain. The two inspected preview.2
manifests were incomplete with empty artifact inventories; no completed release
is established by those directories.

[Bounded snapshot evidence](evidence/bounded-throwable-snapshot.json),
[export contract evidence](evidence/structured-diagnostic-export.json),
[retention/progress evidence](evidence/coordinator-diagnostic-retention.json) and
[report-validator controls](evidence/root-report-contract.json) record separate
corrections, failed attempts and XML/log hashes. The final targeted Windows
journal execution passed 27 unit tests and 12 Failsafe tests, with zero
failures/errors/skips. All 21 exporter controls passed. These selected counts do
not constitute a complete reactor or final candidate qualification.

At `ae81748`, security workflow 47851881685 and diagnostic contract workflow
47851880740 succeeded. Complete Windows/Linux reactor, Invoker and security
artifact review remains in progress. A workflow badge alone is not accepted as
a vulnerability-count or test-count report.

## Evidence corrections

The previous 69-test Windows table is withdrawn; it did not derive from verified
root XML. Source comparison shows that f145377 had three diagnostic unit methods
and de47012 had ten, so their test populations differed. Fresh exact-source XML
will determine current counts. Generated property trials, stress observations,
Invoker negatives and Python checker controls remain separate populations.

Decimal PostgreSQL negotiation byte `78` is ASCII `N` (`0x4e`), not `0x78`.
The prior 0.85-second-per-connection estimate lacks retained phase measurements
and is withdrawn. `examples/full-stack-spring` is an internal fixture, not upstream
Petclinic. The previous artifact size table is withdrawn because the accepted
manifest/inventory/hash agreement was never established.

Historical eight-worker LARGE results at `66a878d` remain scoped: 58.114 versus
13.990 fresh seconds and 3062.0 versus 539.6 MiB observed provider memory. Workers
shared one JVM and duplication started serially. These do not qualify current
Maven-fork performance. Fresh pinned upstream Petclinic/JHipster/payment runs
and current comparative measurements remain required.

## Diagnostic behavior and release recommendation

Release failures expose a correlation ID. Private base reports precede optional
Docker enrichment. A two-second completion grace returns `PENDING` while the task
remains tracked. There is one writer/enricher, 128 retained report slots, 128 KiB
per serialized report and 18 MiB of reserved run storage. Superseded middle
records can be omitted; first/latest correlations/types and omitted counts remain.
Only registered diagnostic paths are eligible for diagnostic retention cleanup.
Ownership manifests and provider handles are never evicted by that quota.

JVM accessor traversal/output bounds do not imply hard deadlines for JVM monitor
acquisition or temporary array allocation. Provider storage and strong ledger
exception retention now have executed corrections at 15b5890/d55aeb8. Returned
caller-owned snapshots can still hold original exceptions. Provider optional
Docker inspection, correctness-critical provider/manifest I/O and final parallel
qualification remain under audit; asynchronous file writes do not establish
hard lifecycle deadlines.

Repeated versioned Linux acquisition now has [executed evidence at a471004](evidence/versioned-linux-a471004.json):
two complete experiments each at 1/2/4/8 actual forks, 88 tests in total with no
failure/error/skip. This does not qualify resource-refused Windows runs or identify
the historical Windows timeout cause. [Opt-in phase instrumentation at fa28f98](evidence/acquisition-phase-fa28f98.json)
adds queue/provider/JDBC/identity/response durations without changing deadlines.
Its first owned-container test exposed and then verified correction of a JDBC
thread correlation gap. Spring/Lettuce/Kafka metadata detail and final-source
qualification remain outstanding; historical incidents retain their open status.

**Recommendation: continue recovery; do not publish or treat this checkpoint as
an accepted developer preview.** Historical Linux/Toxiproxy/acquisition incidents
remain open. Redis Cluster, Kafka ACL enforcement, Maven 4, cross-host coordination
and automatic orphan deletion remain outside scope. Manual recovery requires
immutable identities and verified ownership. Maven Central and GitHub release
publication remain unauthorized.

## Optional provider diagnostics correction checkpoint

The [controlled Linux before experiment](https://github.com/CuriousFixes/testBranch/actions/runs/47898368650)
injected the unchanged owned-Redis regression into source `515cccfa20e0de9ce59004775ca1bc51f300bc40`.
Blocking optional Docker log collection caused the expected five-second acquisition-progress
`TimeoutException`. The runner independently verified absence of the exact container and anonymous
volume after the fixture released its gate. This expected-negative execution is not a passing library test
and does not establish the cause of historical protocol or acquisition incidents.

The current correction publishes protected exception/protocol evidence before optional Docker I/O.
A separate single collector has a coalescing queue capped at 32; original writes use their own writer.
Startup Docker snapshots are explicitly labeled. Optional results have timestamps, bounded failure types
and observable pending/omitted/failed states. Slot handles prevent a stale result from replacing newer
reports. Optional log tails are separate, private, bounded and hashed. Up to 66 retained tasks and a
13.5 MiB per-JVM disk reservation include the collector, alternating slots and fixed pending files.
There is no claim of a hard deadline for arbitrary Docker calls or filesystem operations.

Thirteen selected core tests pass, including blocked collection, failed enrichment publication and stale
results. PostgreSQL/Redis sources and the unchanged Redis regression compile. The after-correction
container execution remains pending Linux CI; Windows was refused before launch by the resource guard.
[Machine-readable checkpoint](evidence/provider-optional-diagnostics.json) records hashes and limits.

A separate Windows 500-write test failed with `AccessDeniedException` during atomic index replacement.
The same unchanged test also fails against frozen source `515cccfa`; its cause remains unresolved.
Both new-source failures and the baseline failure are retained without retries or discarded pending files.
Maven CI [47893905987](https://github.com/CuriousFixes/testBranch/actions/runs/47893905987)
also failed the forced-owner Invoker check on unavailable process-start metadata; it is not a full-reactor
pass. Final release acceptance remains **BLOCKED**.


The forced-owner harness now checks that the owner is no longer alive before examining optional
post-exit start metadata. A live owner still fails qualification. Worker termination still requires an
available, matching start identity; exited workers need no termination. Seven executed Groovy controls
cover missing and mismatched identities and verify that only a matching live worker receives a stop.
The original guard rejects the controlled exited/missing-metadata case. This establishes the harness
mechanism, while the historical handle's live/zombie state remains unknown. Future failures retain
selected process state, the exact ownership snapshot and the killed-owner marker before assertions.
[Process-guard evidence](evidence/guardian-process-guard.json) keeps actual Invoker execution separate
from these controlled decisions. A full corrected scenario remains pending CI.


## Provider-owned cause mutation found after the source-13 checkpoint

A new real-Redis regression against `13aec32c485ebeadaa8f5d4d12a8a9120c99dc0c`
failed after 100 cleanup attempts: the same backend exception had acquired 100 suppressed diagnostic
exceptions. Ownership remained tracked, and final retry removed the exact container and volume.
A separate real-Redis case showed an optional metadata getter's `AssertionError` replacing the original
provider cleanup failure. Both expected-negative executions and initial fixture compilation errors are
retained; none is counted as a passing library test.

The Redis correction places diagnostics and secondary cleanup failures on a fresh aggregate, preserving
the original primary cause identity without mutating its graph. Optional metadata/capture errors become
bounded diagnostic hints; the original provider failure and cleanup ownership remain visible. The
identical before/after fixtures now pass, including protected original evidence after a metadata error.
Selected Windows verification passes 13 unit and 12 integration cases, with zero failures/errors/skips,
in 38.830 seconds. [Executed evidence](evidence/redis-provider-cause-retention.json) records the hashes.
PostgreSQL/Kafka mutation paths remain under audit; no universal caller-owned graph bound is claimed.

The completed local preview.3 bundle and source-13 reactor/fork/security passes remain historical
checkpoints. That bundle is not the final release candidate after these newly reproduced defects.
The next runtime candidate needs a new preview version and complete qualification. Release acceptance
remains **BLOCKED**.


## PostgreSQL and Kafka backend exception retention

The same byte-identical regressions against source `13aec32c485ebeadaa8f5d4d12a8a9120c99dc0c`
independently reproduced growth to 100 suppressed exceptions after 100 failed cleanup attempts on real
owned PostgreSQL and Kafka containers. PostgreSQL kept its pending database/role and closed its pool;
Kafka retained its pending lease and immutable topic identities. Final disarmed cleanup verified the
exact containers and anonymous volumes absent. The initial PostgreSQL fixture expectation error is
retained separately and is not causal evidence.

The correction attaches provider diagnostics and secondary compensation failures to fresh aggregates.
PostgreSQL's private administrative JDBC wrappers retain the original backend exception as cause and
copy bounded SQLSTATE/vendor metadata. Existing lost-DDL-response and secondary Kafka admin-close
checks require both the original cause and secondary cleanup failure to remain visible. Retry policy,
endpoint identity guards and ownership transitions are unchanged.

[Machine-readable before evidence](evidence/provider-backend-cause-retention.json) separates these
expected-negative executions from successful tests. Both modules compile, and 13 selected diagnostic
unit tests pass. The current Windows Kafka attempt was blocked before launch by the existing 2 GiB
host headroom guard (1,301,078,016 bytes available); real-container after verification remains pending.
No release acceptance is inferred from compilation or a resource-blocked attempt.


The PostgreSQL/Kafka correction at `081a81df0983fa1b584c693f07f53f0d21db77da` now has
executed Linux after evidence. The full reactor produced 78 Surefire and 102 Failsafe tests across
50 suites, with zero failures/errors/skips. The unchanged retention regressions and existing lost-DDL,
server-identity and secondary-admin-close cases passed. These results supersede the earlier pending
after status; the Windows memory-blocked attempt remains retained.

The exact-source preview.4 workflow at `47865514c2b0aa90afae3b57dd8ce8881ff72018` produced a
completed 33-file bundle and passed isolated two-fork consumption plus two four-fork repetitions.
Pinned Petclinic (2 original / 3 adapted), JHipster (17 / 18) and Kafka payment (3 / 4) selections
passed their actual XML and exact-container/anonymous-volume cleanup checks.
[Artifact and application evidence](evidence/preview-4-qualification.json) preserves identities and hashes.
These are functional demonstrations, not comparative performance measurements. Remaining final
acceptance, Windows storage failures and historical unexplained incidents are not resolved by these passes.


## Later qualification tooling failures

The first actual-fork comparison's new transport retained owner-private plaintext endpoint properties.
CodeQL reported `java/cleartext-storage-in-properties` at qualification commit `17b0a08`. Those private
files were excluded from uploads, but that does not eliminate retained-storage exposure. The correction
encrypts worker packets using AES-256-GCM with per-invocation ephemeral environment-only keys, fresh
nonces and authenticated worker identities. A JDK-only control and full standalone source compilation
against the eight frozen preview binaries passed; Maven contract/integration and CodeQL after checks
remain pending. Existing measurements retain their original qualification commit and are not pooled
with the targeted encrypted-transport verification. No security rule or verifier was relaxed.

The first exact-runtime scan workflow failed before scanning because a new helper rejected the valid
`git` version reported by the pinned Toxiproxy source build. Its four-fork nine-case consumer and exact
provider cleanup passed; its sidecar was also verified absent. That workflow is not successful security
evidence. The corrected helper requires the exact pinned-build value and has six passing optimized-
Python controls. The original Linux response body was not retained; the same immutable source build's
Windows response was `git`. The corrected live scan remains pending.
[Evidence](evidence/qualification-transport-corrections.json) preserves these failures and their scope.
