# Implementation and qualification plan

Classification stays EXPERIMENTAL.

| Increment | State |
|---|---|
| Kafka critical ownership corrections | Implemented; targeted broker regressions passed; initial correction committed/pushed |
| Redis and core retryable ownership | Implemented; targeted deterministic/container regressions passed; initial correction committed/pushed |
| Coordinator concurrency/storage/security | Implemented; complete Windows/Linux library candidate reactors passed |
| Framework acquisition retry and baseline validation | Implemented with HTTP/registry regressions |
| Actual Maven fork/session lifecycle | Implemented with independent Invoker consumers, simultaneous builds and failure/termination cases |
| Combined Spring Kafka/Redis/JPA/migrations | Implemented; Flyway/Liquibase Invoker consumers and 9-test standalone application/JAR qualification passed locally |
| Advanced provider modes | Explicitly unsupported/rejected; no unsafe fallback |
| Property/network qualification | Generated ledger cases and real Redis Toxiproxy implemented; full provider fault matrices remain future work |
| Security | Reactor/reference BOMs scanned (194/130 packages), four exact images scanned; existing candidate OSV/Trivy/CodeQL gates passed; expanded application CI requires delivery-run confirmation |
| Performance | 40 timing and 24 resource trials completed; raw data, uncertainty and scope recorded; no general speedup established |
| Artifacts/publication | Local artifact profile and consumer compilation; Central configuration prepared, publication unauthorized |
| Delivery | Complete reactor, artifact installation, benchmark/security evidence executed; finish delivery commit/push and expanded CI inspection |

Do not replace real Maven-sharing evidence with child-JVM PID probes. Do not claim model checking, mutation coverage or universal performance/security qualification from tests that were not executed.
