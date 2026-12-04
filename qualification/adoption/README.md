# Local external-application adapters

These patches reproduce bounded local adoption experiments against three
independent upstream repositories. They are not upstream contributions,
supported integrations for all application tests, or performance proofs.
Original source licenses remain applicable: Petclinic and JHipster Apache-2.0;
the Kafka microservices project GPL-3.0. No upstream repository was written.

Pinned URLs, revisions, file changes and patch hashes are in
[`adoption-patches.json`](../../docs/evidence/advanced/adoption-patches.json).
Clone the named repository into a separate local directory, checkout that exact
revision, then run:

```powershell
python scripts/prepare-adoption.py petclinic C:/path/to/clean/petclinic
```

Substitute `jhipster` or `kafka-microservices` and its checkout as needed.
The script refuses dirty or mismatched checkouts. `--check-only` verifies
applicability without modifying files. Install TestBranch locally first:

```powershell
mvn -B -ntp install -DskipTests "-Dinvoker.skip=true"
```

Use Java 21, Maven 3.9.16, Linux Docker, and the Docker variables from AGENTS.md.
The Windows upstream Petclinic wrapper failed with a spaced user-home path;
the executed experiments used installed Maven, preserving its upstream POM.
Set `MAVEN_OPTS=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC` for
Maven. Petclinic and payment Surefire additionally used
`-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC`.
JHipster's JaCoCo/Failsafe composition retains its own actual `-Xmx1G` and
Asia/Calcutta test JVM timezone; the command-line argLine did not replace it.

Run from each application root:

```powershell
# Petclinic: two original methods plus one added isolation assertion.
mvn -B -ntp "-Dapi.version=1.44" "-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC" "-Dtest=PostgresIntegrationTests" test
# JHipster: 17 original methods plus one added isolation assertion; backend only.
mvn -B -ntp -Pprod "-Dskip.npm=true" "-Dskip.installnodenpm=true" "-Dtest=__NoUnitTestsSelected__" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dit.test=BankAccountResourceIT" "-Dapi.version=1.44" verify
# Kafka payment: three original methods plus one added isolation assertion.
mvn -B -ntp -pl payment-service -am "-Dtest=PaymentComponentTests" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dapi.version=1.44" "-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC" test
```

The absent-selection option permits `base-domain` to have no payment test; it
does not make absent payment reports acceptable. Kafka's original acceptance,
rejection and confirmation methods are dependent: rejection reads response
offset 1 and confirmation uses acceptance's static customer. Run all three.
They retain upstream random data (a roughly 1/900 acceptance equality edge),
one-second send bounds and the existing three-second confirmation delay.

Petclinic retains application SQL initialization; JHipster retains real
Liquibase migrations. Their peer checks verify application schema absence in
the empty sibling clone and denial of cross-database credentials. Original
PostgreSQL 17.5/17.4 versus default TestBranch PostgreSQL 16 is a timing
confounder. The Kafka adapter retains H2 and nontransactional sends, using a
direct Kafka lease. It changes application topic/group property seams and
test endpoints while preserving business assertions. Its peer check proves
separate topic contents, not Kafka ACL enforcement. No external Redis
application was qualified by these experiments.

Detailed execution/failure records: [advanced qualification](../../docs/ADVANCED_QUALIFICATION.md).
