# Reliability closure

Classification: **EXPERIMENTAL developer preview**. Reliability work begins from
`e4bab1a9b41025038538f2b5843031db225a6406`. This is an incremental closure ledger;
an incident is not resolved merely because a later run passed.

| Defect | Established evidence and current status |
|---|---|
| Redis invalid first byte | Lettuce 6.9.0 consumed decimal 5 (`0x05`) during initial connection. Its printed buffer index follows consumption. No same-socket capture identifies the sender or distinguishes unexpected wire data from decoder state corruption. Historical incident **unresolved**. |
| PostgreSQL SSL negotiation | pgjdbc 42.7.12's exact message means a response outside `E`, `N`, `S`; the original byte was not retained. The separate 1,000-request probe returned `N` throughout. Historical incident **unresolved**. |
| Linux soak release 646/960 | Run 47369449759 recorded HTTP 503 without the provider cause. Later 960/960 completion does not establish its cause. Historical incident **unresolved**. |
| Release diagnostics | Baseline regression failed because the client exposed only HTTP 503. Release failures now carry a correlation UUID, protected original exception graph/stack and SQLSTATE summary, timestamp, owned container/image IDs, fresh lifecycle/port inspection and the lease endpoint. All original failure objects remain retained in memory if storage fails. |
| Toxiproxy control refusal | The incomplete Redis attempt retained no pre-teardown proxy state/logs. Supported zero slicer variation is not evidence of the cause. Historical incident **unresolved**. |
| PostgreSQL restart endpoints | Existing endpoints use a cached published port after restart. Endpoint invalidation correction and qualification are in progress. |

## Executed release regression

[Evidence and log hashes](evidence/advanced/release-diagnostics-closure.json):
Windows, three diagnostic unit tests and nine ownership integration tests passed,
zero failures/errors/skips. The regression failed before the correction and passed
afterward. A real owned PostgreSQL container was stopped to establish a genuine
provider SQLSTATE `08001` failure. The report captured its stopped identity and
ports before teardown; ownership remained `CLEANUP_PENDING`. Two concurrent owner
closes preserved the first SQL failure and then verified exact-container removal.
Repeated release, lost-response release and repeated owner cleanup are covered.
A nonempty manifest path separately establishes diagnostic-storage/deletion
failure, original/suppressed cause retention and successful retry.

Find a reported `correlationId` in the owner's private run directory as
`failure-<UUID>.json`. Reports persist after successful cleanup. They are restricted
to the owning account and redact known run/lease credentials and password fields;
exception payloads may still contain application data and require review before
sharing. HTTP and ordinary logs contain only correlation IDs and cause types/SQL
states. Diagnostic write failures are attached to the original exception and do
not remove ownership or turn cleanup into success.

## Candidate and remaining gates

The final candidate commit, CI/security evidence, restart qualification, guardian
assessment and maintainer recommendation will be recorded after their execution.
No Maven Central upload or publication is authorized. The historical incidents
above remain open unless independently reproduced and explained.
