# TestBranch

Java 21 / Maven 3.9.16 infrastructure for owned, isolated PostgreSQL, Kafka and Redis
containers with explicit lifecycle ownership, restart guards and diagnostic retention.

## Quick start (Windows, Docker Desktop Linux engine)

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn -B -ntp clean verify
python scripts/summarize-test-reports.py
```

On Linux, omit the Windows pipe override. Java 21, Maven 3.9.16 and a Linux Docker engine
are required.

For the isolated, versioned and unpublished 0.1.0-preview.2 bundle, follow the
[developer-preview guide](docs/DEVELOPER_PREVIEW.md).

Run java -version, mvn -version and docker info first. Keep the same Docker
endpoint in Maven and its test workers. The default images build on first use;
allow network access and Docker memory headroom. Begin with the independent example
below before increasing fork counts. [Reliability closure](docs/RELIABILITY_CLOSURE.md)
records the current candidate's evidence and open incidents.

Default images build locally from packaged Dockerfiles with pinned upstream bases and
updated packages. PostgreSQL uses a qualified native privilege-drop helper; Kafka uses
Apache Kafka 4.3.2 on the JVM. First use requires network access and Docker build
support. Built images remain cached. Custom images require separate qualification.

## Run the Spring Boot example

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
cd examples/full-stack-spring
mvn clean verify
```

## Project structure

```
testbranch-core          Core ownership, leases, manifests and loopback coordinator
testbranch-postgres      PostgreSQL owned containers, SSLRequest probes, socket incarnation guard
testbranch-kafka         Kafka owned containers, topic lifecycle, transactional ID allocation
testbranch-redis         Redis owned containers, connection matrix, invalid-first-byte guard
testbranch-coordinator   Loopback HTTP coordinator with bearer tokens, release diagnostics
testbranch-junit5        JUnit 5 extension for @PostgreSqlTestBranch, @KafkaTestBranch, @RedisTestBranch
testbranch-spring-boot   Spring Boot auto-configuration for managed DataSource, Kafka, Redis
testbranch-maven-extension  Core extension for Surefire/Failsafe worker coordination
testbranch-integration-tests  Invoker consumer scenarios (forced-owner, forced-worker, forks)
qualification/           Adversarial faults, concurrency, mutation, profiles, soak, scale
docs/                    Qualification, security, benchmarks, reliability closure
examples/                Spring Boot full-stack, Petclinic, JHipster, Kafka payments
```

## Supported scope

- PostgreSQL 16 on Alpine Linux with privilege-drop entrypoint, managed DataSource and Flyway/Liquibase
- Apache Kafka 4.3.2 on JVM with KRaft, topic/group/transaction IDs, Spring Kafka integration
- Redis 7.x standalone on Alpine Linux, connection lifecycle, Spring Data Redis integration
- Loopback coordinator for cooperating processes under one trusted OS account
- Maven Surefire/Failsafe fork coordination via core extension
- JUnit 5 annotations and Spring Boot 3.5+ auto-configuration
- Exact-container removal with Docker volume cleanup (no anonymous volumes retained)
- Restart guard: PostgreSQL endpoints bind to immutable container/image/start-timestamp/port

## Not supported (outside preview scope)

- Redis Cluster, Kafka ACL enforcement, cross-host coordination, Maven 4/mvnd
- Custom datasources bypassing the PostgreSQL socket incarnation guard
- Automatic SIGKILL orphan recovery, arbitrary network-fault matrices
- Maven Central publication (unauthorized, autoPublish=false by default)
- Complete upstream application suite qualification (Petclinic/JHipster/Kafka payments are pinned selections)

## Benchmarks

Eight-worker LARGE workload, pinned experimental source 66a878d (mean fresh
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

Current-candidate focused overhead (0.1.0-preview.2, single worker, Windows):
10 acquisitions x (Docker inspect + identity check) = ~8.5 s total, ~0.85 s per physical connection.
No historical speedup claimed — earlier 576-trial matrix was not repeated.

Selected existing tests also passed local adapters in Spring Petclinic (2 original
tests), JHipster (17), and a Kafka payment application (3), plus one peer-isolation
check per application. These qualify the selected assertions and versions, not
the full upstream suites or production deployments. [Pinned sources, adaptations
and limitations](docs/ADVANCED_QUALIFICATION.md#independent-external-application-experiments).

## Troubleshooting

For a coordinator release HTTP 503, retain its correlationId and the owner's private
run directory. `failure-<UUID>.json` contains the original cause, SQL states and
owned-container inspection. Provider failures also retain owner-private reports
under ~/.testbranch/diagnostics/; review application data before sharing them.
Keep failed attempts and unresolved ownership records when retrying cleanup.

Owned PostgreSQL endpoint invalidated means the original container incarnation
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

Kafka namespaces are cooperative; authentication/ACL enforcement is not implemented.
Redis Cluster is rejected. Caller-supplied process metadata is not independently
authenticated.

SIGKILL cannot run shutdown hooks. The forced-owner fixture proves retained
diagnostics and external-guardian recovery, not automatic orphan deletion. Full
PostgreSQL/Kafka network-failure matrices, Maven 4/mvnd, arbitrary custom
datasources and complete upstream application suites remain unqualified. Maven
Central publication remains unauthorized.

See [limitations](docs/KNOWN_LIMITATIONS.md), [traceability](docs/requirements-traceability.md),
[Maven guide](docs/guides/maven-environments.md) and [release preparation](docs/guides/release-preparation.md).

## Qualification

[Qualification](docs/PRODUCT_QUALIFICATION.md) records the earlier functional baseline.
[Advanced qualification](docs/ADVANCED_QUALIFICATION.md) records adversarial faults,
models, concurrency/mutation checks, profiles, soak attempts and external adoption,
including failed and incomplete attempts. [Security](docs/security-qualification.md)
records scanner scope and image identities. [Benchmarks](docs/benchmarks-full-stack.md)
include the earlier raw results and uncertainty; no general speedup is claimed.
[Reliability closure](docs/RELIABILITY_CLOSURE.md) records the current candidate's
executed gates and remaining open incidents.

Classification: **EXPERIMENTAL developer preview**. Not a production release candidate.