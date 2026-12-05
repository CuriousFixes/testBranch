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
| PostgreSQL restart endpoints | **Corrected:** a real owned decoy occupying the old port received a stale worker's authentication attempt before correction. Issued URLs now bind pgjdbc's socket factory to the immutable container/image, start timestamp and original loopback port. A restart invalidates the endpoint, including same-port restart; no endpoint refresh occurs. |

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

## Restart correction

The deterministic test stops the owned server, starts a separate owned PostgreSQL
decoy on its old port, and restarts the original on another port. Before the fix,
the old URL reaches the decoy and fails password authentication. After the fix,
raw DriverManager workers, Hikari physical connections, new acquisition and SQL
cleanup refuse the old incarnation before reaching the decoy. Its connection log
count stays unchanged; owner cleanup removes the original and leaves the decoy
alive. The same test restarts the fixed-port decoy and verifies rejection despite
an unchanged port. Separate inspected-endpoint diagnostic queries establish that
the original isolated databases survive restart; they are not product reconnection.

The complete Windows PostgreSQL suite passed 27 integration tests, zero failures,
errors or skips. The extended fixed-port regression passed separately afterward.
[Attempt hashes and identities](evidence/advanced/restart-invalidation-closure.json)
preserve the failed baseline and successful attempts. These findings do not
establish the cause of the historical PostgreSQL SSL or Redis protocol incidents.

Managed JDBC URLs now contain nonsecret guard parameters. Workers need the
test-scoped adapter and Docker inspection access. The runtime-only executable-JAR
startup smoke test explicitly removes guard parameters after validating a fresh
connection; it does not qualify restart safety for unmanaged applications.
Custom URL reconstruction or socket factories bypass the guard and remain outside
the supported worker path. Docker administrators remain trusted. Two Docker
inspections per physical connection add overhead; older pinned benchmark results
do not measure this correction's cost.

## Protocol evidence correction

Redis now observes the first inbound byte before Lettuce's decoder without
consuming or changing the buffer. Acquisition failures persist that byte, actual
local/remote socket addresses, channel identity, timestamps, exact owned
container/image, lifecycle state and published ports, together with the original
exception, **before** cleanup. Initial and most recent channel observations are
distinguished. Dedicated client resources are explicitly shut down and retained
for retry if shutdown fails. The baseline regression fails because no pre-teardown
report exists; after correction it distinguishes wire bytes `0x05` and `0x35`.

PostgreSQL observes only SSL/GSS request types and their single-byte replies on the
actual JDBC socket; startup/authentication payloads are not captured. Unexpected
replies create protected evidence without changing pgjdbc's decoding. Provider
connection, provisioning and SQL cleanup failures preserve their original
exception/SQLSTATE and fresh Docker state before compensation or container
destruction. Negotiation and provider reports can be joined by full container ID
and timestamps. Controlled `0x05`/`X` SSL replies retain pgjdbc's original `08P01`.

Protected provider reports use the same POSIX/Windows ACL enforcement as the
coordinator under `~/.testbranch/diagnostics/`. Known credentials and password
fields are redacted; arbitrary exception application data still requires review.
Storage/inspection failures remain attached to original provider exceptions.

The stopped Toxiproxy fixture validates the supported zero-variation slicer
configuration before stopping its exact owned container. Windows Docker Desktop
then returns `SocketException: Unexpected end of file from server` from its host
forwarder. The first test incorrectly required `ConnectException` and failed;
that attempt is retained. The corrected test preserves the actual IOException,
stopped container identity, ports and logs before destruction. It does **not**
reproduce the historical TCP refusal or establish why that earlier listener failed.

[Protocol and cleanup evidence](evidence/advanced/protocol-diagnostics-closure.json)
records all attempts, including an initial fixture compilation error, the expected
baseline diagnostic failure and the incorrect platform-specific assertion. The
complete provider check passed 27 PostgreSQL and 16 Redis integration tests;
targeted protocol/ownership/private-storage checks also passed. No timeout was
relaxed and no acquisition retry was added. Full candidate gates follow below.

## Candidate and remaining gates

The final candidate commit, CI/security evidence, restart qualification, guardian
assessment and maintainer recommendation will be recorded after their execution.
No Maven Central upload or publication is authorized. The historical incidents
above remain open unless independently reproduced and explained.
