# External application adoption candidates

Status: **research and local source acquisition only**. No application build, test, TestBranch patch, timing comparison or isolation experiment has been executed by this research task. These are three independent upstream applications; none is the TestBranch reference application. Proposed adaptations below use existing APIs and do not request new library features.

The current upstream heads have moved to Spring Boot 4. The historical revisions below retain Spring Boot 3 and can be investigated with the available JDK 21. Compatibility with each application's complete dependency graph remains an execution question. Historical application dependency security is separate from the current TestBranch dependency scan.

## Pinned sources and local checkouts

| Application | Exact inspected revision | License at revision | Local directory | Backend scope |
| --- | --- | --- | --- | --- |
| [Spring Petclinic](https://github.com/spring-projects/spring-petclinic/tree/67643c4137eb75bfeb177b427f8459c471bdcbd8) | `67643c4137eb75bfeb177b427f8459c471bdcbd8`, 2025-06-13 | [Apache-2.0](https://github.com/spring-projects/spring-petclinic/blob/67643c4137eb75bfeb177b427f8459c471bdcbd8/LICENSE.txt) | `.audit/adoption/petclinic` | Boot 3.5.0, Java 17 source, JPA, PostgreSQL profile, SQL schema/data initialization |
| [JHipster sample application, v8.11.0](https://github.com/jhipster/jhipster-sample-app/tree/6f961d00ba3591f02cdf6d2b523c7aec86470171) | `6f961d00ba3591f02cdf6d2b523c7aec86470171`, 2025-05-07 | [Apache-2.0](https://github.com/jhipster/jhipster-sample-app/blob/6f961d00ba3591f02cdf6d2b523c7aec86470171/LICENSE.txt) | `.audit/adoption/jhipster` | Boot 3.4.5, Java 17 source, JPA, PostgreSQL production test profile, Liquibase |
| [Piomin Kafka microservices](https://github.com/piomin/sample-spring-kafka-microservices/tree/cd43972b69a97fefea4dcbac721e9d4731776ad3) | `cd43972b69a97fefea4dcbac721e9d4731776ad3`, 2025-10-25 | [GPL version 3 text](https://github.com/piomin/sample-spring-kafka-microservices/blob/cd43972b69a97fefea4dcbac721e9d4731776ad3/LICENSE.md) | `.audit/adoption/kafka-microservices` | Boot 3.5.7, Java 21, ordinary Spring Kafka listeners, JPA/H2 in payment service; separate order service uses Kafka Streams |

All three repositories were cloned and checked out detached at these exact revisions. Only source acquisition and inspection occurred. Upstream URLs were retained; no push, remote rewrite or upstream source modification occurred. Preserve license notices and keep application modifications as local patches; no upstream contribution is part of this phase.

## Proposed first execution commands

Run one application at a time from its local directory. Commands are source-derived proposals, not verified successful commands. Use JDK 21, Docker Desktop's Linux engine, `DOCKER_HOST=npipe:////./pipe/docker_engine_linux`, and the session's explicit Ryuk setting. Capture exit status and XML reports; zero executed tests or assumption skips do not qualify an adoption.

### Petclinic: PostgreSQL HTTP and repository tests

Original targeted baseline:

```powershell
Set-Location .audit/adoption/petclinic
.\mvnw.cmd -B -ntp '-Dtest=PostgresIntegrationTests' test
```

The existing [PostgresIntegrationTests](https://github.com/spring-projects/spring-petclinic/blob/67643c4137eb75bfeb177b427f8459c471bdcbd8/src/test/java/org/springframework/samples/petclinic/PostgresIntegrationTests.java) has two tests: repository/cache access and HTTP owner lookup. Its Docker assumption can skip the entire class. It starts only the PostgreSQL Compose service; do not manually start every service in the Compose file. The pinned Compose image is PostgreSQL 17.5 and binds host port 5432. Detect a pre-existing port owner before running; do not stop unrelated containers.

Local proposed adaptation seams:

- Add the existing `testbranch-spring-boot` test dependency and Maven core extension, using [the existing environment guide](../guides/maven-environments.md).
- In that class, replace Compose lifecycle properties with `spring.docker.compose.enabled=false`, retain the PostgreSQL profile, and add `@TestBranchSpringEnvironment(baselineScript="/testbranch-baseline.sql")`. Use an explicit empty-schema baseline (`SELECT 1;`), preserving the app's initialization behavior.
- Keep `src/main/resources/application-postgres.properties`, `db/postgres/schema.sql` and `data.sql` active. These are SQL initialization, **not Flyway or Liquibase**. The adapter must supply the datasource before refresh, and existing SQL initialization then creates/populates the lease database.
- Preserve both test bodies. Do not invoke this test class's `main`: its optional environment logger enumerates resolved properties.

Proposed adapted command is the same targeted command after the local patch. Additional repository coverage can run `ClinicServiceTests` with the PostgreSQL profile and an explicitly supplied PostgreSQL datasource; its default execution otherwise uses H2. A single selected class does not prove cross-class or cross-fork isolation. Duplicate class execution must use separate local working directories or a clearly recorded harness.

### JHipster: PostgreSQL and real Liquibase history

Original selected backend baseline:

```powershell
Set-Location .audit/adoption/jhipster
.\mvnw.cmd -B -ntp -Pprod '-Dskip.npm=true' '-Dskip.installnodenpm=true' '-Dtest=__NoUnitTestsSelected__' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dit.test=BankAccountResourceIT' verify
```

`-Pprod` selects `test,testprod` for Failsafe; the default `dev` profile uses H2. The frontend skips exclude Node/npm/Jest work, not the selected Java integration tests. These are supported [frontend-maven-plugin flags](https://github.com/eirslett/frontend-maven-plugin/blob/frontend-plugins-1.15.1/README.md#skipping-execution), including the install goal's [skip parameter](https://github.com/eirslett/frontend-maven-plugin/blob/frontend-plugins-1.15.1/frontend-maven-plugin/src/main/java/com/github/eirslett/maven/plugins/frontend/mojo/InstallNodeAndNpmMojo.java). Do not describe this as full-stack or full-suite execution. A backend-only test execution still compiles the other test sources.

The existing [BankAccountResourceIT](https://github.com/jhipster/jhipster-sample-app/blob/6f961d00ba3591f02cdf6d2b523c7aec86470171/src/test/java/io/github/jhipster/sample/web/rest/BankAccountResourceIT.java) exercises actual REST persistence, validation and CRUD. Its transactional test methods must remain intact. Source-derived configuration seams:

- `src/test/java/io/github/jhipster/sample/IntegrationTest.java` composes Spring Boot testing with `@EmbeddedSQL`.
- `config/SqlTestContainersSpringContextCustomizerFactory.java` starts a static PostgreSQL container when that marker and the production test profile are present, then overwrites datasource properties.
- `config/PostgreSqlTestContainer.java` selects `postgres:17.4` and `.withReuse(true)`; record actual owned container IDs and whether reuse really occurs. Cleanup by image/name matching is unsafe.
- `src/main/resources/config/liquibase/master.xml` and its referenced changesets provide genuine application migrations. Preserve them and let Liquibase migrate each empty lease database; the proposed TestBranch baseline is `SELECT 1;`.

Proposed adapted command is the same backend command. For the bounded first patch, remove `@EmbeddedSQL` from the shared test annotation and put the existing TestBranch Spring annotation there, or replace that marker only for the selected class. Ensure the old context customizer cannot still apply datasource values. Add the existing Maven extension/dependency and explicit Failsafe discovery property forwarding. Changing a shared annotation affects other tests even if they are not selected; report that scope in the patch.

Both PostgreSQL candidates use upstream PostgreSQL 17 images while TestBranch's default is 16. A comparison must record this difference or align both sides through an existing supported image configuration. It cannot attribute timings solely to orchestration when database major/image differs. No claim of default-version portability follows from source inspection.

### Kafka microservices: dependent payment component class

Original selected baseline, from repository root:

```powershell
Set-Location .audit/adoption/kafka-microservices
mvn -B -ntp -pl payment-service -am '-Dtest=PaymentComponentTests' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

The reactor includes `base-domain`; the fail-if-no-selection flag permits that dependency module's absent selected class. It must not excuse zero tests in `payment-service`. This existing test sends an order and asserts a Kafka rejection response. The original application uses JPA/H2 and the original test supplies Embedded Kafka. It is a useful Spring Kafka adoption with no Kafka Streams requirement; it does not initially prove PostgreSQL migration support.

Proposed smallest Kafka-only local patch:

- Replace `@EmbeddedKafka` and its unused `EmbeddedKafkaBroker` injection in `payment-service/src/test/java/pl/piomin/payment/PaymentComponentTests.java` with the existing TestBranch Kafka provider/lease lifecycle and pre-refresh Spring properties. Retain `eventReject` assertions and its original price/customer inputs.
- Parameterize the ordinary listener in `payment-service/src/main/java/pl/piomin/payment/PaymentApp.java`: literal topic `orders` and group `payment` must consume the corresponding mapped topic/group values.
- Parameterize the outbound `payment-orders` topic in `payment-service/src/main/java/pl/piomin/payment/service/OrderManageService.java`, and both test send/receive literals. Merely changing `spring.kafka.bootstrap-servers` is insufficient for namespace isolation.
- For a combined-environment experiment using the existing Maven/Spring adapter, add PostgreSQL JDBC locally, explicitly configure Hibernate schema creation for the lease datasource, and use `SELECT 1;` as baseline. This is a broader **application adaptation** from H2, not an existing upstream PostgreSQL test or a migration test; record it separately from a Kafka-only comparison.

The proposed selected test command stays the same after the local adaptation. The full three-method [PaymentComponentTests](https://github.com/piomin/sample-spring-kafka-microservices/blob/cd43972b69a97fefea4dcbac721e9d4731776ad3/payment-service/src/test/java/pl/piomin/payment/PaymentComponentTests.java) is not a deterministic first baseline: [PaymentApp](https://github.com/piomin/sample-spring-kafka-microservices/blob/cd43972b69a97fefea4dcbac721e9d4731776ad3/payment-service/src/main/java/pl/piomin/payment/PaymentApp.java) generates customer balances uniformly from 100 through 999, while `eventAccept` sends price 100 and [reserve](https://github.com/piomin/sample-spring-kafka-microservices/blob/cd43972b69a97fefea4dcbac721e9d4731776ad3/payment-service/src/main/java/pl/piomin/payment/service/OrderManageService.java) requires strictly greater balance. The equality case can make the original acceptance assertion fail. `eventReject` uses price 1000, guaranteeing rejection over that range. This is an upstream random-data caveat, not evidence of TestBranch failure or a reason to silently repair the baseline.

The alternative `OrderControllerTests#add` has a simple HTTP/Kafka assertion but starts `OrderApp` with Kafka Streams, persistent stores, internal topics, application IDs and literal topology topics. That requires substantially more application-specific namespace/state configuration; defer it rather than adding new TestBranch Streams features.

## Resource and evidence boundaries

No upstream source reviewed promises a supported RAM minimum for these selected subsets. The following are conservative **planning estimates**, not measurements or upstream requirements:

| Selected experiment | Initial concurrency | Planning budget | Host implication |
| --- | --- | --- | --- |
| Petclinic selected class | One Spring JVM + one PostgreSQL | 0.5–1.5 GiB JVM heap/process allowance; 0.25–1 GiB PostgreSQL container allowance | Feasible candidate; measure actual peaks and Compose cleanup |
| JHipster selected REST class | One test JVM + one PostgreSQL | POM test argLine caps Java heap at 1 GiB; allow additional native/metaspace/Maven memory and 0.25–1 GiB for database | Avoid frontend/Angular/Gatling/Cypress work and parallel applications |
| Payment selected method | One Spring JVM + one embedded/broker JVM; optionally PostgreSQL | Allow 0.5–1.5 GiB each for Spring and broker, plus Maven/native memory and optional database | Start one worker; actual broker JVM flags and RSS determine safe two-worker scope |

On the 16 GB host / 7.41 GiB Docker VM, do not run all three applications, full microservice stacks, frontend builds, several Kafka brokers or broad fork matrices concurrently. Sixteen large test JVMs can exceed host memory independently of Docker's limit. The full Apache Fineract suite is a deferred fourth candidate: [its PostgreSQL setup](https://github.com/apache/fineract/blob/19f9498188d79f5c845968ec04ae9597ac3a18f9/README.md) uses separate tenant-catalog and tenant databases, Gradle and a much larger service/suite. Treat its multi-database adaptation and full-suite resource footprint as unqualified, rather than claiming it fits this host or the current adapter.

For execution, preserve the pinned original state, exact local diff, commands, selected/report-listed test counts, logs, environment/dependency versions, configuration LOC changes and setup effort. Compare unchanged test assertions before/after. Measure startup/test/cleanup separately and sample host as well as container memory. Record app SQL initialization versus Liquibase versus Hibernate-created schema distinctly. Never call a one-method Kafka success a full application qualification, or three local forks three independent upstream applications. No selected candidate provides a practical existing Redis integration; Redis remains separately qualified until another real application is selected and executed.

Execution correction: `eventReject` alone is invalid because it reads response offset 1; `eventConfirm` also depends on the customer initialized by `eventAccept`. Actual qualification ran all three original methods in the class, preserving their assertions, upstream random equality edge and existing confirmation delay. See [executed adapters](../../qualification/adoption/README.md).
