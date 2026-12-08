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
python -I scripts/prepare-adoption.py petclinic C:/path/to/clean/petclinic --library-version 0.1.0-preview.4
```

Substitute `jhipster` or `kafka-microservices` and its checkout as needed.
The script refuses dirty or mismatched checkouts. `--check-only` verifies
applicability without modifying files. The recorded patch is hash-checked first;
only its TestBranch version fields are transformed for the chosen preview.
Original business assertions remain unchanged. The default snapshot option is
retained for historical reproduction and does not qualify final artifacts.

For a current preview experiment, start with a separately completed, verified
candidate bundle. Copy only its 33 intended own artifact files into a fresh local
Maven repository and use that repository for every upstream Maven invocation.
Resolve third-party dependencies through a cache excluding `io/curiousfixes` or
normal remote resolution. Keep original/adapted checkouts and their repositories
separate. The completed preview.4 at source `47865514c2b0aa90afae3b57dd8ce8881ff72018`
passed all six original/adapted selections: Petclinic 2/3, JHipster 17/18 and
payment 3/4 tests, with exact owned cleanup. Each adaptation adds one peer check.
[Fresh results](../../docs/evidence/preview-4-qualification.json) pin the exact
installed bytes. The internal Spring fixture is not upstream Petclinic.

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

## Separate Windows resource observations

Use a fresh clean checkout at the pinned revision for `original`, and a prepared
patched checkout for `adapted`. Give every attempt a new output directory:

```powershell
python scripts/observe-adoption-windows.py petclinic original C:/path/to/original .audit/resources-petclinic-original
python scripts/observe-adoption-windows.py petclinic adapted C:/path/to/patched .audit/resources-petclinic-adapted --library-artifact-evidence docs/evidence/advanced/windows-artifacts-262.json
```

Substitute `jhipster` or `kafka-microservices`. The observer runs the same whole
selected classes, checks fresh XML counts without skips, and samples only Java
descendants of its Maven command. Working-set sums can double-count shared
pages; private-memory sums are separate. CPU is last-observed process CPU.
Docker streams cover exact new IDs matched to expected immutable images and
creation/provenance. The original payment broker is embedded inside its JVM;
zero Docker providers are expected for that setup. Petclinic's original Compose
configuration uses its PostgreSQL 17.5 service with a unique project and ephemeral
loopback port. Reuse is disabled for this isolated measurement.

Adapted source must exactly match the versioned patch applied to the pinned
upstream tree; a private temporary Git index checks it without changing the
working files or real index. `--library-artifact-evidence` verifies the installed
eight binary JAR hashes against the supplied build/source inventory. Without
that option the library source commit is recorded as unknown. The historical
Windows inventory matches that particular installed build, not an arbitrary
rebuild; provide your own inventory (`sourceCommit` and `artifacts` entries with
`artifact` filename and `sha256`) for a new build. `--maven-repository` selects
and binds the Maven repository being checked. `--image-evidence` supplies a scan
summary with the `windowsImages` name/imageId list when locally built image
identities differ from the recorded qualification images.

The observer removes only recorded new full IDs after the Maven command ends,
rechecking original image/creation/labels. Its Compose network additionally needs
the recorded ID, project label and no endpoints. Failed/incomplete attempts retain
their records. Docker's stopped-container `--` display is an end-of-life event
only after the exact container is observed stopped/absent; it is never a numeric
sample. Missing metrics while running fail observation.
Aliases/short IDs and canonical-ID mismatches are rejected before ownership is
registered. Safety/qualification checks remain enabled under Python optimization.
Sampler threads and Docker stats children must exit before a pass is recorded.
Timeouts preserve a running launcher and its records for explicit recovery;
conditional cleanup does not guarantee cleanup after every failure.

These are single resource passes with observer overhead, separate from earlier
unprofiled timings. Fresh original worktrees compile sources while adapted
worktrees can reuse outputs, and adapted classes include one extra isolation
assertion. Separate Java/Docker maxima are not an aligned total peak or a causal
comparison. See [all attempts and limitations](../../docs/evidence/advanced/external-adoption-resources.json).


The Windows observer now accepts `--library-version`, `--library-artifact-evidence`,
`--maven-repository`, `--maven-settings` and `--image-evidence`. Adapted runs require
a completed preview manifest and a runtime image reference. It verifies all 33
artifact files before and after consumption, exact original-plus-peer XML counts,
Docker daemon continuity and observed anonymous-volume removal. It stores private
candidate/ownership observations before validation and preserves pending process
handles. A container log line does not authorize forced deletion: unresolved
non-Compose provider cleanup remains an explicit recovery task. A baseline's
per-invocation Compose nonce is checked together with full container/image/creation
identity before its owned container can be removed. Runtime image identity
references are not vulnerability scan reports.

The first new Petclinic baseline was blocked before launch by the unchanged
2 GiB host guard. [Preflight evidence](../../docs/evidence/adoption-preview-preflight.json)
records the valid version transformation, dirty-checkout/version/corrupt-inventory
negative controls and that admission refusal. No new application pass is claimed.
