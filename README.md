# TestBranch

**EXPERIMENTAL — Java 21 integration-test infrastructure with explicit resource ownership.**

Parallel backend tests need independent database state, Kafka topics/groups and Redis state. Database rollback cannot undo Kafka messages or Redis writes. TestBranch allocates class/context-scoped resources and retains ownership when provisioning or cleanup fails.

Providers: PostgreSQL database clones with dedicated roles; Kafka topic-ID ownership and independent group/transaction identities; dedicated standalone Redis containers. A loopback coordinator and Maven core extension share PostgreSQL/Kafka across actual Surefire/Failsafe forks. Independent Maven builds own independent infrastructure.

## Install locally

These snapshot coordinates are **not published to Maven Central**. Install the repository first:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn -Partifacts install -DskipTests "-Dinvoker.skip=true"
```

This prepares local binary, source and Javadoc artifacts; it is not test evidence. Java 21, Maven 3.9.16 and a Linux Docker engine are required. On Linux, omit the Windows pipe override.

For the isolated, versioned and unpublished `0.1.0-preview.2` bundle, follow the
[developer-preview guide](docs/DEVELOPER_PREVIEW.md).

Run `java -version`, `mvn -version` and `docker info` first. Keep the same Docker
endpoint in Maven and its test workers. The default images build on first use;
allow network access and Docker memory headroom. Begin with the independent example
below before increasing fork counts. [Reliability closure](docs/RELIABILITY_CLOSURE.md)
records the current candidate's evidence and open incidents.

Default images build locally from packaged Dockerfiles with pinned upstream bases and updated packages. PostgreSQL uses a qualified native privilege-drop helper; Kafka uses Apache Kafka 4.3.2 on the JVM. First use requires network access and Docker build support. Built images remain cached. Custom images require separate qualification.

## Run the Spring Boot example

After local installation:

```powershell
Set-Location examples/full-stack-spring
mvn clean verify
```

The [independent consumer](examples/full-stack-spring) exercises Spring Data JPA/Flyway, transactional Spring Kafka producers/listeners and Spring Data Redis in two Surefire forks and two Failsafe forks. Its core extension starts one Maven-session owner and releases infrastructure at session end, including test failures.

```java
@SpringBootTest
@TestBranchSpringEnvironment(
    baselineScript = "/testbranch-baseline.sql",
    kafkaTopics = {"orders", "orders.retry", "orders.dlq"},
    redis = true)
class OrderIntegrationTest {
    // Use the testbranch.kafka.topics.orders property for the physical topic.
    // KafkaTemplate operations use executeInTransaction(...).
}
```

The adapter is a local test dependency: `io.curiousfixes:testbranch-spring-boot:0.1.0-SNAPSHOT`. See the example POM for compatible Spring dependencies and dependency management. Plain JUnit uses `@TestBranchEnvironment` and injects `RemoteWorkerLease`. Without Maven discovery, compatible overlapping contexts/classes share a local owner. Older PostgreSQL-only annotations retain same-JVM behavior.

## Architecture

```mermaid
flowchart LR
    Maven[Maven session owner] --> Coordinator[Loopback coordinator]
    ForkA[Surefire / Failsafe fork A] --> Coordinator
    ForkB[Surefire / Failsafe fork B] --> Coordinator
    Coordinator --> PG[Shared PostgreSQL server]
    Coordinator --> Kafka[Shared Kafka broker]
    Coordinator --> Redis[Redis container per worker]
    PG --> Databases[Independent databases and roles]
    Kafka --> Topics[Independent topic IDs and client identities]
```

Reservation precedes provisioning. Names do not prove ownership. Topic cleanup uses immutable broker IDs. Failures retain actual handles and retry state. Private run manifests contain redacted diagnostics; the bootstrap descriptor alone contains the run bearer token.

## Verification and measurements

```powershell
mvn clean verify
python scripts/summarize-test-reports.py
```

Checks cover providers, independent JVMs, actual Maven consumers at fork counts 2/4, deliberate test/process failures, combined Spring contexts, generated lifecycle cases and real Redis Toxiproxy disruption. Expected failing consumer builds are separate from root reactor reports.

[Qualification](docs/PRODUCT_QUALIFICATION.md) records the earlier functional baseline. [Advanced qualification](docs/ADVANCED_QUALIFICATION.md) records adversarial faults, models, concurrency/mutation checks, profiles, soak attempts and external adoption, including failed and incomplete attempts. [Security](docs/security-qualification.md) records scanner scope and image identities. [Benchmarks](docs/benchmarks-full-stack.md) include the earlier raw results and uncertainty; no general speedup is claimed.

Eight-worker LARGE workload, pinned experimental source `66a878d` (mean fresh
elapsed time; observed provider memory from separate resource passes):

| Strategy | Fresh seconds | Observed provider memory, MiB |
|---|---:|---:|
| Full duplication | 58.114 | 3062.0 |
| TestBranch | 13.990 | 539.6 |

These are bounded synthetic Linux results: three timing trials, serial
infrastructure startup, concurrent workers in one JVM, and separately sampled
provider memory excluding the application JVM/Docker daemon. They do not measure
actual Maven-fork or external-application performance. Later reliability corrections add Docker inspections per physical PostgreSQL
connection, provider identity checks and Windows port inventory; these historical
values do not measure their overhead or the later cleanup metadata checks. [Complete matrix, uncertainty and raw evidence](docs/evidence/advanced/scale-66/RESULTS.md).

Selected existing tests also passed local adapters in Spring Petclinic (2 original
tests), JHipster (17), and a Kafka payment application (3), plus one peer-isolation
check per application. These qualify the selected assertions and versions, not
the full upstream suites or production deployments. [Pinned sources, adaptations
and limitations](docs/ADVANCED_QUALIFICATION.md#independent-external-application-experiments).

## Troubleshooting

For a coordinator release `HTTP 503`, retain its `correlationId` and the owner's private
run directory. `failure-<UUID>.json` contains the original cause, SQL states and
owned-container inspection. Provider failures also retain owner-private reports
under `~/.testbranch/diagnostics/`; review application data before sharing them.
Keep failed attempts and unresolved ownership records when retrying cleanup.

`Owned PostgreSQL endpoint invalidated` means the original container incarnation
or port can no longer be verified. Stop the run and create a new environment.
Do not remove guard parameters to reconnect an old worker. Managed workers require
Docker inspection access as well as the test-scoped PostgreSQL adapter. Stop
workers before manually restarting any provider; Redis/Kafka application clients
do not have the PostgreSQL connection guard.

After an abrupt owner termination, use recorded full container IDs and verified
run ownership for explicit recovery. No automatic SIGKILL recovery is promised;
names, prefixes and stale heartbeats do not establish ownership. Redis Cluster,
Kafka ACL enforcement, Maven 4 and cross-host coordination remain outside this
developer preview's scope.

## Limits

Kafka namespaces are cooperative; authentication/ACL enforcement is not implemented. Redis Cluster is rejected. Caller-supplied process metadata is not independently authenticated.

SIGKILL cannot run shutdown hooks. The forced-owner fixture proves retained diagnostics and external-guardian recovery, not automatic orphan deletion. Full PostgreSQL/Kafka network-failure matrices, Maven 4/mvnd, arbitrary custom datasources and complete upstream application suites remain unqualified. Maven Central publication remains unauthorized.

See [limitations](docs/KNOWN_LIMITATIONS.md), [traceability](docs/requirements-traceability.md), [Maven guide](docs/guides/maven-environments.md) and [release preparation](docs/guides/release-preparation.md).
