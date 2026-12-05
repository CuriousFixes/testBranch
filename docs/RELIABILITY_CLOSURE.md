# Reliability closure

Classification: **EXPERIMENTAL developer preview**. Reliability work begins from
`e4bab1a9b41025038538f2b5843031db225a6406`. This is an incremental closure ledger;
an incident is not resolved merely because a later run passed.

| Defect | Established evidence and current status |
|---|---|
| Redis invalid first byte | Reproduced in the Windows reactor at port 33060. A native MySQL listener on that port returns a complete MySQL X ServerHello starting with `0x05`. A controlled occupied-host-port regression with a real owned Redis container reproduces the exception before correction and passes afterward. Host-port selection and server-identity validation are corrected; original full-packet attribution remains qualified below. |
| PostgreSQL SSL negotiation | The retained failed endpoint was also port 33060. Current unauthenticated SSLRequest probes to that native listener receive the same MySQL X greeting and its leading `0x05` enters pgjdbc's unexpected-response branch. The original reply byte was not captured. Host-port allocation and pre-write server-identity checks are corrected; historical sender attribution remains qualified. |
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
inspections per physical connection, provider identity commands and Windows port
inventory add overhead; older pinned benchmark results do not measure these
corrections' cost.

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

Security workflow 47512580278 reported
`java/cleartext-storage-in-properties` in the initial combined properties report.
The correction separates an allowlisted infrastructure index (`failure.properties`)
from the redacted original exception/server-log payload (`exception.log`), with a
payload SHA-256 in the index. Both files remain owner-private. Regression checks
reject credential metadata fields, keep application text out of the index, verify
credential redaction and test owner-only permissions/ACLs on both files. The same
workflow's inventory job failed before scanning because Maven Central returned
HTTP 429 for four BOMs. Neither failure is counted as a completed security gate.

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

## Host-port collision and endpoint identity

The first complete Windows reactor attempt in this increment failed in the
Liquibase consumer's `FourIT`: Redis acquisition at `localhost:33060` received
`0x05` in the initial Netty inbound buffer before decoding. The owned container
was running, but the original published-port formatter printed a Java binding-array
identity instead of its elements. That diagnostic defect is corrected; current
reports include actual host addresses and numeric bindings. The failed reactor
and consumer reports remain retained and are not passes.

Both older retained protocol failures also used `localhost:33060`. Windows
reported `mysqld.exe`, PID 7840, listening on port 33060. Unauthenticated PostgreSQL
SSLRequest and Redis HELLO3 probes independently returned
`05 00 00 00 0b 08 05 1a 00`. This is a complete MySQL X global ServerHello notice:
length 5, NOTICE type 11, SERVER_HELLO type 5, empty payload. MySQL emits this notice
on connection acceptance. [Official framing](https://github.com/mysql/mysql-server/blob/trunk/plugin/x/protocol/protobuf/mysqlx.proto),
[notice definitions](https://github.com/mysql/mysql-server/blob/trunk/plugin/x/protocol/protobuf/mysqlx_notice.proto)
and [server implementation](https://github.com/mysql/mysql-server/blob/trunk/plugin/x/src/ngs/client.cc).

Two allocation defects were demonstrated separately. Docker's VM allocator can
choose a port occupied by a native Windows service. A real owned Redis container
and an independent host listener returning the MySQL X greeting reproduce the
exact byte-5 exception before correction. The first correction supplied an exact
host-OS-selected free port. That correction was insufficient: the next full Windows
reactor failed when Docker could not bind `127.0.0.1:59136`, despite host-side
availability. The incumbent in that historical VM bind failure was not identified.
The failed reactor and consumer XML/logs are preserved; subsequent root modules
were not executed and do not count as passes.

The final policy supplies a **range**, leaving Docker to allocate an available
port atomically in its own namespace. On Windows, native TCP endpoints, reserved
ranges and the dynamic-port range are excluded using bounded native inventory
commands. The qualified range lies within 10240?32767. A deterministic regression
holds a port in a separate owned Docker container: a single-port negative control
fails with Docker's real `port is already allocated` error, while range allocation
publishes two independently verified Redis servers with distinct ports/state.
A separate direct Docker API probe allocated 20000 and 20001 from the same range.
No startup retry or timeout relaxation masks the collision. A native host service
can still race inventory; startup or server identity verification must then fail.
Custom daemon ephemeral ranges and remote engines are outside this qualification.

Creation acknowledgements are also retained before Testcontainers readiness and
failed-start compensation can clear its public container handle. Failed-start
regressions force a collision with a separate owned peer, require the acknowledged
full ID in protected diagnostics/errors, verify its absence and leave the peer
usable. An unacknowledged Redis create outcome remains unresolved in the live
manager rather than becoming successful cleanup. PostgreSQL/Kafka startup errors
retain acknowledged IDs and original/suppressed causes for explicit recovery.

Redis also now compares the host connection's `run_id` with an independent command
executed inside the exact owned container before publishing a lease. A second
real-container regression demonstrated that a healthy reply from another owned
Redis server previously passed acquisition; it now fails with an identity mismatch.
PostgreSQL obtains `system_identifier` inside the owned container and checks it
on administrative connections before executing writes. Its mismatch regression
verifies SQLSTATE `08006` and that the baseline database was never created. Kafka
already verifies its configured cluster identity; it now uses the same managed
allocation range. Qualified Toxiproxy sidecars use that range
and capture startup failures before Testcontainers automatically removes them.

The original historical Redis packet and PostgreSQL reply were not fully captured;
their sender attribution remains strongly consistent with this independently
reproduced mechanism, rather than a claim of recovered historical packet evidence.
The exact Windows/Docker socket-binding implementation is not established. The
historical Toxiproxy refusal has no retained mapped control port and cannot be
attributed to MySQL. A newer Toxiproxy startup refusal at port 33033 is retained
separately: its logs show the HTTP server started, but do not establish why the
host path refused connections. A later host bind probe succeeded, so it does not
establish a persistent host exclusion. Those control-path causes remain open.

## Abnormal termination and explicit recovery

Automatic orphan recovery remains **unsupported**. A lightweight watcher of
current manifests cannot close the PostgreSQL/Kafka startup window before
`owner.json` publication or the Redis creation/readiness window before lease
publication. The product owner record also lacks a durable process-start/daemon
registration handshake. A guardian can die with Maven, particularly within a
Windows job. Closing those gaps requires creation-time journaling and registration
semantics beyond this reliability correction; an expired heartbeat is not proof.

The controlled forced-owner fixture now registers canonical full container IDs,
daemon ID, image ID, creation timestamp and creator-session identity **before**
deliberate owner termination. The surviving parent verifies the recorded owner
and worker process-start identities, stops only recorded workers and waits for
their termination, reinspects every registered ID before removal, and accepts only
Docker API `NotFoundException` as absence. Transport failures retain the evidence;
the bootstrap descriptor is removed only after every registered ID is verified
absent. This qualifies explicit registered-resource recovery, not unattended
recovery or any unrecorded startup window.

The first strengthened hook failed to compile because the Invoker interpreter
lacked the project's Docker API classpath. Its records were preserved; all four
containers were explicitly recovered after daemon/image/creation/session checks
and successful exact-ID absence queries. Enabling the hook test classpath fixed
the failure and the targeted forced-owner Invoker scenario passed. The complete
reactor separately verifies the added worker-termination wait.

## Candidate and remaining gates

The final candidate commit, CI/security evidence, restart qualification, guardian
assessment and maintainer recommendation will be recorded after their execution.
No Maven Central upload or publication is authorized. The historical incidents
above remain open unless independently reproduced and explained.
