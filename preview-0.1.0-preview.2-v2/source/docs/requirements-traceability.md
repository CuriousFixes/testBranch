# Requirements traceability

Classification: **EXPERIMENTAL**. The table below preserves the December 3, 2026 baseline. Later adversarial qualification is recorded in the dated increment below and [ADVANCED_QUALIFICATION.md](ADVANCED_QUALIFICATION.md); implementation alone does not establish qualification.

| Audit requirement | Implementation / verification source | Remaining boundary |
|---|---|---|
| 1. Kafka ownership | KafkaTestBranch, KafkaWorkerLease, KafkaOwnershipIT and KafkaTestBranchIT; opaque reservations, IDs, partial creation, existing-topic preservation, lost-response replacement, retry and shutdown cases | Cooperative groups/transactions; no ACL enforcement |
| 2. Redis ownership/timeouts | RedisTestBranch/RedisWorkerLease; RedisOwnershipIT, RedisTestBranchIT, RedisNetworkIT | Hard end-to-end Docker pull/build/transport deadline unavailable |
| 3. Coordinator security/concurrency | PostgreSqlCoordinator, Protocol, PrivateFiles, CoordinatorClient, EnvironmentSession; protocol/ownership/session regressions and independent JVM/Maven consumers | Trusted-account bearer model; process metadata is not authentication |
| 4. Compensation ledger | WorkerEnvironment deterministic tests, jqwik failure subsets and combined real-provider compensation | Generic AutoCloseable partial failure is explicitly ambiguous |
| 5. Actual Maven sharing | Maven core lifecycle participant; Invoker forks-2/forks-4, concurrent builds, failure/termination fixtures and identity/cleanup verifiers | SIGKILL requires explicit external recovery; Maven 4/mvnd unqualified |
| 6. Combined frameworks | New JUnit/Spring environment annotations, early customizers and lifecycle anchor; combined Spring harness, Spring/Flyway and Liquibase independent Maven consumers | Arbitrary custom datasource/initializer/thread behavior unqualified |
| 7. Advanced providers | Dedicated Redis mode, live Cluster rejection, explicit unsupported Kafka ACL/Redis Cluster Maven modes; negative consumer fixtures | ACL and Cluster adapters not implemented |
| 8. Advanced evidence | Deterministic lifecycle races, property cases, broker-backed faults, real Redis Toxiproxy, independent Maven/process termination | No TLA+/JCStress/Lincheck/PIT/formal verification claim; full fault matrix incomplete |
| 9. Security | Test-inclusive reactor/reference BOMs and OSV scans (194/130 packages, zero vulnerable), four zero-finding Trivy images and immutable build IDs; main/scheduled OSV/Trivy/CodeQL gates | Point-in-time scope; host/build-plugin security not implied; Invoker source is outside static analysis |
| 10. Performance | EquivalentWorkloadBenchmark: four strategies, 40 timing and 24 resource trials, committed raw data and nominal uncertainty | Single machine/two workers; no general speedup established |
| 11. Documentation | README, qualification, status, guides, limitations and this matrix | Historical dated reviews/benchmarks remain historical |
| 12. Artifacts | 24 binary/source/Javadoc artifacts across eight library modules, local install, independent compilation and executable-JAR startup; Central configuration with upload disabled | Central namespace/signing/release authorization outstanding |
| 13. Delivery | Candidate b698b99 committed/pushed; Maven CI 47162504668 and security CI 47162505481 passed and artifacts inspected | Later documentation-only commits preserve the qualified implementation |
| 14. Acceptance | Fresh complete reactor reports, Invoker summaries, security/benchmark artifacts and traceability | EXPERIMENTAL classification retained |

Liquibase is implemented and tested in the existing PostgreSQL sample; the new independent consumer additionally exercises it with Kafka/Redis. It is not classified as blocked by absence of a migration adapter.

PostgreSQL/Kafka sharing across actual Maven forks is distinct from manually launched Java-process evidence. Root report counts exclude expected-failure Invoker builds and do not double-count harness-internal test executions.

## December 5 adversarial increment

| Requirement | Executed evidence | Remaining boundary |
|---|---|---|
| Models/concurrency/mutations | Two bounded TLC models and six negative controls; two JCStress cases; 27/27 scoped PIT mutants; generated lifecycle histories | No Java refinement/liveness proof or Lincheck result |
| Real faults | Seven PostgreSQL and two Kafka fault cases; worker/owner killed while real database provisioning was in flight | Lost-DDL acknowledgement containment only; stable-port Kafka fixture; no automatic SIGKILL recovery or complete fault matrix |
| Repeatability | 1,250 Redis connection lifecycles; independent 1,000-socket PostgreSQL diagnostic; Linux and Windows 960-lifecycle mixed-provider soaks; separate 120-lifecycle connection samples per OS | Original Windows protocol failures unresolved; earlier Linux release failure at 646/960 remains failed/unexplained |
| Profiling/scale | JFR, four Linux async-profiler captures and complete 1/2/4/8 × three-size comparisons: 576 validated rows, archived raw samples and plots | Three same-JVM owner repetitions; direct providers/serial startup/synthetic contexts; no general speedup or population crossover |
| Independent adoption | Three pinned OSS applications, 22 retained original tests plus three sibling-isolation checks; saved/reapplied patches; six original/adapted resource passes and observer-hardening checks | Selected suites only; one-pass resource observations; external Redis app, setup person-hours and production deployments unqualified |
| Security/artifacts | Seven scanned inventories (six Maven plus plotting dependencies), four exact CI and four Windows image scans, zero CodeQL findings; fresh nine-test consumer and 24 artifacts at 2624f2f | Point-in-time scope; benchmark image instances and external apps are separately identified; no Central publication authorized |
| Reactor | Windows 2624f2f and Linux candidates: 31 Surefire + 77 Failsafe root tests, ten Invoker scenarios and separate nine-test consumer; zero failures/errors/listed skips | Expected-failure Invoker builds and generated property cases are separate; f613df6 consumer fetch HTTP 429 retained before successful failed-job rerun |
