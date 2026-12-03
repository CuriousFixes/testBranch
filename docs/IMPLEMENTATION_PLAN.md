# Implementation and qualification plan

Classification stays EXPERIMENTAL.

| Increment | State |
|---|---|
| Kafka critical ownership corrections | Implemented; targeted broker regressions passed; initial correction committed/pushed |
| Redis and core retryable ownership | Implemented; targeted deterministic/container regressions passed; initial correction committed/pushed |
| Coordinator concurrency/storage/security | Implemented; fresh whole-candidate qualification in progress |
| Framework acquisition retry and baseline validation | Implemented with HTTP/registry regressions |
| Actual Maven fork/session lifecycle | Implemented with independent Invoker consumers, simultaneous builds and failure/termination cases |
| Combined Spring Kafka/Redis/JPA/migrations | Implemented with Flyway and Liquibase consumer variants; current candidate verification in progress |
| Advanced provider modes | Explicitly unsupported/rejected; no unsafe fallback |
| Property/network qualification | Generated ledger cases and real Redis Toxiproxy implemented; full provider fault matrices remain future work |
| Security | Dependency remediation and patched images scanned; main/scheduled gates configured; exact candidate CI must complete |
| Performance | Repeated equivalent workload runner implemented; isolated final trials, raw data and uncertainty must be recorded |
| Artifacts/publication | Local artifact profile and consumer compilation; Central configuration prepared, publication unauthorized |
| Delivery | Finish fresh reactor, artifact installation, benchmark/security evidence, diff/secret review, commit/push and CI inspection |

Do not replace real Maven-sharing evidence with child-JVM PID probes. Do not claim model checking, mutation coverage or universal performance/security qualification from tests that were not executed.
