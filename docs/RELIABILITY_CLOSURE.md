# Reliability closure

Classification: **EXPERIMENTAL developer preview**. Reliability work begins from
`e4bab1a9b41025038538f2b5843031db225a6406`. This is an incremental closure ledger;
an incident is not resolved merely because a later run passed.

| Defect | Established evidence and current status |
|---|---|
| Redis invalid first byte | Reproduced in the Windows reactor at port 33060. A native MySQL listener on that port returns a complete MySQL X ServerHello starting with `0x05`. A controlled occupied-host-port regression with a real owned Redis container reproduces the exception before correction and passes afterward. Host-port selection and server-identity validation are corrected; original full-packet attribution remains qualified below. |
| PostgreSQL SSL negotiation | The retained endpoint was port 33060. Current native-listener probes and controlled reply fixtures demonstrate the MySQL X byte-5 negotiation failure mechanism. The historical reply was not captured, so that incident is **not classified as resolved**. Host allocation and pre-write identity checks are independently corrected. |
| Linux soak release 646/960 | Run 47369449759 recorded HTTP 503 without the provider cause. Later 960/960 completion does not establish its cause. Historical incident **unresolved**. |
| Newly reproduced Windows release 503 | Correlation `e7b33482-3398-4b4e-8615-ad785486da6c` retained the original Kafka zero-ID metadata decoder exception. Ownership was `CLEANUP_PENDING`; session shutdown later verified cleanup. This is distinct from the cause-less historical Linux incident. Correction/regression evidence is recorded below. |
| Release diagnostics | Baseline regression failed because the client exposed only HTTP 503. Release failures now carry a correlation UUID, protected original exception graph/stack and SQLSTATE summary, timestamp, owned container/image IDs, fresh lifecycle/port inspection and the lease endpoint. All original failure objects remain retained in memory if storage fails. |
| Toxiproxy control refusal | The incomplete Redis attempt retained no pre-teardown proxy state/logs. Supported zero slicer variation is not evidence of the cause. Historical incident **unresolved**. |
| Newly found Windows acquisition timeout | Second bounded candidate attempt failed after 34/60 lifecycles at an acquisition client deadline; 35 acquisitions were acknowledged. Cause **unresolved**. Initial snapshot lacked Java stacks/endpoint context; diagnostic capture was corrected and bounded traced investigation follows. |
| Lost-handle anonymous volumes | Real owned-container regressions demonstrated Redis, PostgreSQL and Kafka fallbacks reporting container cleanup while leaving one, one and three anonymous volumes. All three now use exact-container removal with Docker remove-volumes; targeted checks pass. The first unpublished preview is superseded. |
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

CI also exports an allowlisted release index before its ephemeral runner disappears:
correlation IDs, timestamp, immutable container/image IDs, numeric published ports,
cleanup state, exception types, SQLSTATEs and Java symbols/source locations. It
omits request-ID plaintext, exception messages, application payloads and credentials.
The private original report is identified by SHA-256; its full message payload
remains in owner-private storage and is not retained in public CI artifacts.
A real zero-ID decoder report and a secret-shaped fixture verify the export;
[export evidence](evidence/advanced/ci-diagnostic-export.json). This closes the
source-location retention gap without claiming permanent storage of private
payloads on ephemeral CI runners. The first CI delivery generated three reports
but omitted the hidden `.audit` output during artifact upload. Moving only that
allowlisted output to visible `target/release-diagnostics.json` corrects retention;
hidden files remain excluded. Artifact contents are verified separately.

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

## Additional failures found during final qualification

The full Windows reactor at `1cd8b57` failed after 9m56s in four Invoker hooks.
They incorrectly required Redis **endpoint strings** to be unique across sequential
classes/phases. In the retained failsafe-failure consumer, FourTest and ThreeTest
used the same port and JVM PID but different server run IDs. Ports are reusable
addresses; they are not resource ownership identities. Hooks and the independent
consumer verifier now require distinct full Redis container IDs and server run
IDs. Workers obtain the active request's full ID from the coordinator before
teardown. Database/topic/group uniqueness, actual forks, data assertions,
independent overlapping Maven builds and cleanup checks remain required.

A targeted four-scenario attempt then reproduced a genuine release 503 in forks-4,
correlation `e7b33482-3398-4b4e-8615-ad785486da6c`. Protected evidence preserved
`ExecutionException -> IllegalStateException` from Kafka's ID-only metadata
response decoder, with Kafka cleanup pending and both owned server containers
still running. Redis had already cleaned successfully. The later session result
verified exact-container cleanup. This cause would have been lost before the
correlated diagnostic correction.

The [Kafka decoder source](https://github.com/apache/kafka/blob/3.9.2/clients/src/main/java/org/apache/kafka/common/requests/MetadataResponse.java)
throws this exception on a zero topic ID. The
[Admin metadata paths](https://github.com/apache/kafka/blob/3.9.2/clients/src/main/java/org/apache/kafka/clients/admin/KafkaAdminClient.java)
show the difference between ID-only description and complete topic listing.
The original wire response was not captured, so the server-side reason for the
zero-ID entry remains uncertain. This does **not** establish the cause of release
646/960 on Linux.

Deletion remains exclusively by acknowledged immutable ID. Confirmation now lists
all topics, including internal topics, compares IDs and requires that the deleted
ID be absent. Null/zero IDs or query failures cannot prove absence and preserve
ownership. A same-name replacement with a different ID is left intact. The
existing operation deadline bounds asynchronous deletion observation; no exception
is treated as successful absence merely because its message resembles this error.
Only an explicit `UnknownTopicIdException` from the ID-based deletion response is
accepted as already absent.

A separate cleanup review found that Admin shutdown failure could overwrite an
earlier topic deletion failure. The earlier exception now remains primary and
the later shutdown failure is attached as suppressed. Deterministic tests surround
real owned broker operations with the actual Kafka zero-ID decoder fixture,
same-name replacement, invalid listing and combined deletion/shutdown failure.
The first decoder fixture also affected acquisition and was narrowed to cleanup;
that unsuccessful attempt is retained with the other failures. Against the prior
implementation, the corrected three-test regression failed in all three cases;
after the correction, all three passed with zero failures, errors or skips.
[Attempt and correlation evidence](evidence/advanced/kafka-release-closure.json).

## Windows acquisition timeout investigation

The second bounded Windows attempt stopped after 34/60 completed lifecycles
(35 acquired), during acquisition request `79e285f2-286d-407a-aef1-bbf79aaf9974`.
The unchanged 30-second client future deadline expired. The pre-teardown snapshot
contained only the preceding active lease, with PostgreSQL, Kafka and Redis running
and no recorded OOM kill. That does not establish whether the timed-out request
reached provisioning, nor identify a provider, HTTP or host cause. This is a failed
attempt; a successful rerun cannot resolve it.

The qualification harness now captures same-JVM Java thread states/source stacks,
coordinator URL, observation time and fresh exact published ports/lifecycle state
before teardown. An actual owned PostgreSQL diagnostic fixture failed before the
addition and passed afterward, including exact-container removal. Traced bounded
runs retain HTTP request/channel events, excluding headers and bodies; no retry,
sleep or deadline adjustment was added. [Timeout/capture evidence](evidence/advanced/acquisition-timeout-investigation.json).
The original timeout remains **unresolved** until independently explained.

## Anonymous-volume fallback correction

The final cleanup review independently reproduced a lost-handle defect in all
three providers. Testcontainers' public ID was cleared to model failed removal;
the manager retained its acknowledged immutable ID. Retried cleanup removed that
container, declared success, and left its anonymous mounts behind: Redis one,
PostgreSQL one and Kafka three. Real default images exercised the actual Docker
volume declarations. Redis's independent peer remained usable.

The fallback command now requests Docker `removeVolumes=true` on the exact owned
container ID, matching normal Testcontainers removal and existing startup
compensation. It does not select volumes by names or delete named/shared mounts.
The negative controls recovered only recorded creator-container mounts after
rechecking daemon/volume incarnation metadata and creator absence; removal was
not forced. Positive probes found the container and every captured volume absent,
with zero explicit test recoveries. [Regression/recovery evidence](evidence/advanced/anonymous-volume-closure.json).

This finding supersedes the first unpublished preview. The corrected runtime
requires new complete reactors, consumer, bounded and security qualification;
`0.1.0-preview.2` will identify the new source. Earlier successful runs and archive
hashes remain retained, rather than being relabeled as final passes.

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

## Previous Linux checkpoint

Checkpoint **`1cd8b578bd019d59ddd2f0fb11be84d2753bbe92`** passed Linux Maven,
advanced, security and clean-consumer workflows, but the subsequent Windows run
exposed the additional failures above. It is not the final preview candidate.
The final source, complete gates and versioned artifact hashes are recorded after
the latest corrections are qualified. The checkout remains a snapshot.

[Allocation/creation regression evidence](evidence/advanced/docker-allocation-closure.json)
records 23 targeted integration tests plus two unit tests, all passing with no
failures, errors or skips. This includes default-policy restart rejection,
native-host and Docker-VM collisions and creation-ID retention for all providers.
The full Windows/Linux reactors, independent consumers and repeated bounded runs
are recorded below only after completion.

[Checkpoint security evidence](evidence/advanced/security-reliability-candidate.json):
[workflow 47547344077](https://github.com/CuriousFixes/testBranch/actions/runs/47547344077)
succeeded. OSV 2.7.1 scanned six resolved Maven inventories including test/provided
scopes and the plotting dependency lockfile; zero findings. CodeQL's
security-extended suite compiled reactor, independent-application and standalone
qualification Java sources; zero SARIF findings. Trivy 0.77.0 scanned four newly
built exact images, including unfixed vulnerabilities and all severities; zero
reported vulnerabilities. Each recorded image ID matches its scan metadata.
These are point-in-time results, not qualification of custom images or host tools.
Earlier failed CodeQL/inventory attempts remain in the evidence ledger.

## Superseded 32fdd82 checkpoint and gates

Checkpoint source: **`32fdd82c541004769abf8c8300ab0c68aa718a94`**. Its complete
reactors passed, but the later anonymous-volume regression exposed a cleanup
defect. Its unpublished `0.1.0-preview.1` archive is superseded. These results are
retained historical evidence and are not final-candidate gates.

| Gate | Exact evidence | Status |
|---|---|---|
| Complete Windows reactor and ten Invoker scenarios | `windows-32fdd82-complete-reactor.log` | Passed in 11m14s: all 11 reactor projects, 38 Surefire + 92 Failsafe tests, zero failures/errors/skips/missing suites; all ten Invoker scenarios passed |
| Linux reactor and reference application | [47549550558](https://github.com/CuriousFixes/testBranch/actions/runs/47549550558) | Passed: complete reactor and nine-test independent application |
| Initially empty Maven repository and artifact consumer | [47549577989](https://github.com/CuriousFixes/testBranch/actions/runs/47549577989) | Passed: 24 binary/source/Javadoc artifacts, nine consumer tests, two forks per phase, eight distinct owned worker environments and executable-JAR startup; cleanup verified |
| Linux bounded reliability, first attempt | [47549550492](https://github.com/CuriousFixes/testBranch/actions/runs/47549550492) | Passed: 120/120 lifecycles in 237.602s, 425/425 Redis connection cases, 1,000 PostgreSQL SSL responses on 20 containers; no protocol failures |
| Linux bounded reliability, second attempt | [47549971622](https://github.com/CuriousFixes/testBranch/actions/runs/47549971622) | Passed: 60/60 lifecycles in 121.716s; another 425/425 Redis cases and 1,000 SSL responses; model/concurrency qualification also passed |
| Candidate dependency/image/static security | [47549550754](https://github.com/CuriousFixes/testBranch/actions/runs/47549550754), [hashed reports](evidence/advanced/security-reliability-32fdd82.json) | Passed: seven dependency inventories scanned, four exact image scans and CodeQL; zero reported findings |
| Bounded Windows at this checkpoint | Hashed attempted runs retained separately | Three completed 60/60 runs (one with request/channel logging), plus a failed 34/60 acquisition-timeout attempt; cause unresolved |
| Superseded preview.1 artifacts | `32fdd82`, 33 JAR/POM files, archive SHA-256 `b257695505e668d4ffa0ec48f1fd45e9f37dbbc707d756867119cd24537cfec5` | Nine consumer tests passed, but later anonymous-volume failure superseded this unpublished archive |

## Corrected preview.2 candidate

Frozen runtime source: **`f1453770e0f8e129e699eea93e437676293c6f63`**.
This adds volume-aware cleanup for the three lost-handle provider fallbacks and
real-owned-volume regression coverage. The first Windows admission was stopped
at 835,540 KiB free host memory, below the retained 1,310,720 KiB guard; no tests
executed. After headroom returned to 1,493,532 KiB the complete reactor started.
No unrelated process was stopped and no guard was relaxed.

| Gate | Exact evidence | Current status |
|---|---|---|
| Complete Windows reactor and ten Invoker scenarios | `windows-f145377-complete-reactor.log` | Running; not yet a pass |
| Linux reactor and independent application | [47554506790](https://github.com/CuriousFixes/testBranch/actions/runs/47554506790) | Running; independent application passed |
| Clean Maven repository and consumer | [47554549834](https://github.com/CuriousFixes/testBranch/actions/runs/47554549834) | Passed: 24 artifact kinds and nine consumer tests with real forks and cleanup |
| First bounded Linux qualification | [47554506797](https://github.com/CuriousFixes/testBranch/actions/runs/47554506797) | Passed: 120/120 lifecycles in 238.585s, 425 Redis connection cases, 1,000 SSL replies and both owned-volume probes with zero explicit recoveries |
| Second bounded Linux qualification | [47555169156](https://github.com/CuriousFixes/testBranch/actions/runs/47555169156) | Running |
| Security workflows | [47554507116](https://github.com/CuriousFixes/testBranch/actions/runs/47554507116), [hashed results](evidence/advanced/security-reliability-f145377.json) | Passed: seven dependency inventories scanned, four exact images and CodeQL; zero findings |
| Repeated bounded Windows qualification | New source-specific attempts required | Not yet executed |
| Versioned preview.2 archive | Immutable source `f145377`, version `0.1.0-preview.2` | Not yet executed |

Allowlisted CI release indexes are now confirmed present in the downloaded Linux
advanced artifacts at `target/release-diagnostics.json`, with exception messages
excluded. The actual owned-volume probe JSON is retained in that same workflow's
bounded-reliability artifact. A reactor artifact with deliberate release failures
is checked separately for its correlated cause frames.

## Remaining uncertainties and release decision

The historical Linux release failure, Toxiproxy refusals and the new Windows
acquisition timeout remain **unresolved**.
Original full-packet attribution of the older Redis/PostgreSQL incidents is
qualified as explained above. The first host-only allocation correction failed
and was superseded; its failed reactor remains part of the record. Successful
reliability runs cannot erase these incidents or establish universal reliability.

Automatic orphan recovery is unsupported. A failed or unacknowledged Docker create
may require explicit investigation; do not discard evidence or remove containers
using names, prefixes, timestamps or heartbeat age. Native-service allocation
races, Docker transport deadlines, complete network-fault matrices and custom
network/daemon configurations remain outside this bounded qualification.

The eight-worker LARGE results in the README are historical source `66a878d`:
58.114 seconds fresh duplication versus 13.990 seconds fresh TestBranch;
3062.0 versus 539.6 MiB observed provider memory from separate samples. Later
identity/port/connection checks add work that those measurements do not include.
The 576-trial matrix was not repeated and no current-candidate speedup is claimed.
Selected successful Petclinic, JHipster and Kafka payment integrations are pinned
in advanced qualification; they do not qualify whole upstream suites.

Redis/Kafka application clients do not have the PostgreSQL ongoing socket
incarnation guard. Automatic client reconnects are not fenced after their
container restarts or endpoint reassignment. Stop all workers before any manual
infrastructure restart and start a new environment. Transparent Redis/Kafka
restart recovery remains unqualified.

Redis Cluster, Kafka ACL enforcement, Maven 4 and cross-host coordination remain
outside preview scope. No signing, Maven Central upload or publication is
performed or authorized. Final recommendation and gate results follow after
execution; development stops at the manual-maintainer handoff.
