# Product qualification

As of 8 December 2026: **EXPERIMENTAL; overall release acceptance BLOCKED**. The completed artifact candidate is usable for manual testing within its executed scope. Windows reliability gates remain unsatisfied. See [the 15 acceptance gates](FINAL_VALIDATION.md).

## Exact source and populations

Frozen artifact/source candidate: `47865514c2b0aa90afae3b57dd8ce8881ff72018`. Last library runtime correction: `081a81df0983fa1b584c693f07f53f0d21db77da`. Later benchmark, encryption, observer and reporting changes do not alter the candidate library binaries. Snapshot provider regressions, versioned consumers, upstream selections, nested benchmark cases and checker controls are separate populations.

| Population at source `4786551` | Passed | Failures / errors / skips | Scope |
|---|---:|---|---|
| Root Surefire | 78 | 0 / 0 / 0 | 16 suites |
| Root Failsafe | 102 | 0 / 0 / 0 | 34 suites |
| Maven Invoker | 10 scenarios | 0 / 0 / 0 | Separate expected-negative consumers |
| Independent reference consumer | 9 | 0 / 0 / 0 | Separate Maven build, two forks per phase and executable-JAR smoke test |

The complete reactor took **11:53 min**; the independent reference consumer's Maven log reports **1:17 min**. Strict source-derived XML validation found no missing, stale, duplicate or unexpected root suites. Invoker's deliberately failing/crashing child builds are qualified scenarios, not ordinary JUnit failures. [Machine-readable counts and log hashes](evidence/candidate-4786551-tests.json).

## Versioned actual-fork consumers

| Platform / execution | Actual forks per phase | JUnit cases per complete run | Result |
|---|---:|---:|---|
| Linux completed-bundle consumer | 2 | 9 | Passed |
| Linux same-byte independent repetitions | 4 | 9 each, two runs | Passed |
| Linux additional instrumented probe | 4 | 9 | Passed; excluded from timing comparison |
| Linux additional instrumented repetitions | 8 | 17 each, two runs | Passed; excluded from timing comparison |
| Windows same-byte consumer | 1 | 9 | Passed once |
| Windows same-byte consumer | 2 | 9 | Passed once; earlier pre-launch guard stop retained |
| Windows current four-fork admission | 4 planned | 0 | Blocked before process launch |

These consumers check actual worker identities, PostgreSQL/Kafka/Redis isolation, original application assertions, absence of duplicate/pending allocations, executable startup, exact owned container and anonymous-volume removal, daemon continuity and unchanged artifacts. [Bundle runs](evidence/preview-4-qualification.json), [native Windows runs and guard failures](evidence/preview-4-windows-consumers.json), [eight-fork typed evidence](evidence/preview-4-eight-fork-phases.json).

Each eight-fork run exported 17 recordings and 1,473 typed events, including 17 correlated client/server acquisitions and completed queue/provider/identity/response phases. Those traces do not reproduce or explain the historical Windows timeout. Linux benchmark one-worker cases exercise direct providers; they are not substituted for a same-byte one-fork coordinator run.

## Provider, lifecycle and diagnostic regressions

Real-container cases cover failed start, partial provisioning, compensation failure, retryable cleanup, repeated release, ambiguous HTTP outcomes, concurrent shutdown, server/topic identity, restart invalidation, decoys and anonymous-volume removal. Exact original exceptions remain protected and ownership survives failed cleanup. An HTTP 503 correlation points to the retained bounded evidence. Optional sink/Docker failures cannot replace the primary provider cause.

Provider backend-cause mutation failed before correction against frozen `13aec32` after 100 repeated cleanup failures. Fresh aggregates preserve original cause identity without growing that original's suppressed graph. Redis metadata failure is detached and cannot mask the provider cause. [Redis before/after](evidence/redis-provider-cause-retention.json) and [PostgreSQL/Kafka before/after](evidence/provider-backend-cause-retention.json) retain exact reports and IDs. Native Windows Snapshot selections separately passed 13 unit + 21 Kafka integration tests and 13 unit + 30 PostgreSQL integration tests; they are not added to the 180 root count or represented as final versioned consumers.

Structured diagnostics have bounded graph traversal, coordinator first/latest retention, weak ledger cause references and a bounded provider journal with separate optional Docker collection. [Snapshot](evidence/bounded-throwable-snapshot.json), [coordinator journal](evidence/coordinator-diagnostic-retention.json), [provider collector](evidence/provider-optional-diagnostics.json) and [export](evidence/structured-diagnostic-export.json) establish scoped bounds. Arbitrary filesystem/Docker operations have no hard cancellation guarantee. Native Windows atomic index replacement remains an open qualification defect.

## Genuine upstream selections

| Application | Pinned upstream | Original tests | Adapted tests |
|---|---|---:|---:|
| petclinic | `67643c4137eb75bfeb177b427f8459c471bdcbd8` | 2 | 3 |
| jhipster | `6f961d00ba3591f02cdf6d2b523c7aec86470171` | 17 | 18 |
| kafka-microservices | `cd43972b69a97fefea4dcbac721e9d4731776ad3` | 3 | 4 |


All report-listed failures/errors/skips were zero. Each adapted selection retains its original business assertions and adds one peer-isolation assertion. The same preview.4 installed binary hashes were checked. The Petclinic selection uses application SQL initialization; JHipster retains Liquibase; payment retains its original H2 database and changes Kafka endpoint/topic seams. Full upstream suites, an external Redis application and production use are unqualified. [Six fresh application proofs](evidence/preview-4-qualification.json) and [adoption instructions](../qualification/adoption/README.md).

The three initial original/adapted runs are functional/resource observations with version/setup confounders. The later [paired Petclinic comparison](evidence/petclinic-paired-comparison.json) uses identical PostgreSQL image IDs, the same two methods, clean builds and warmed dependencies. It does not claim external multi-class parallel testing.

## Security and artifacts

Candidate security execution validated six resolved test-inclusive Maven inventories containing **194, 130, 5, 37, 47, 71** packages respectively (reactor, reference, concurrency, Redis, reliability, scale), with exact OSV PURL coverage and zero findings. Counts overlap and must not be summed into a unique dependency count. CodeQL and four exact security-workflow image scans reported zero findings. [Candidate scanner identities/hashes](evidence/candidate-4786551-security.json).

Twelve additional scans cover the exact image IDs used by the Windows consumer, Linux four-fork consumer/sidecar and Linux eight-fork consumer/sidecar. Every Trivy report matches its own immutable image ID and the frozen packaged Dockerfile fingerprint. Different hosts generated different image IDs. [Actual runtime scans](evidence/preview-4-runtime-security.json). The additional Petclinic comparison image was identity-checked but has no retained Trivy scan of that particular ID. Scans are point-in-time, scoped evidence.

Version **`0.1.0-preview.4`**, source **`47865514c2b0aa90afae3b57dd8ce8881ff72018`**. The completed manifest records **33 intended files**: eight binary JARs, eight source JARs, eight Javadoc JARs and nine POMs. Examples and integration-test JARs are excluded from the distributable inventory.

Bundle: `testbranch-0.1.0-preview.4-47865514c2b0.zip`; **2,662,028 bytes**.
SHA-256: `c2fb1b2c4b9136f458f07b5545ad8917e0eebff4da2b8f42803559f9ca6ac31f`.
External `candidate.json` SHA-256: `f0bf8cd1ad35904fe65a994a7d165b6c810bf9170d5b27b4423159cff49c34ba`.

Local retained directory: `.audit/recovery-2026-12-07/preview4-linux-4786551/unpublished-preview-candidate/`.
Download the exact [Actions artifact](https://github.com/CuriousFixes/testBranch/actions/runs/48028135920) named `unpublished-preview-candidate`; Actions retention is finite. The same ZIP/33 files were independently revalidated after all consumers. It contains no Maven dependency cache. Artifacts are unsigned and unpublished; no GitHub release or Central publication occurred.

## Reproduction

From an exact source checkout with Java 21/Maven 3.9.16 and the same Linux Docker endpoint in owner/workers:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn -B -ntp clean verify
python -I scripts/summarize-test-reports.py
mvn -B -ntp -Partifacts install -DskipTests "-Dinvoker.skip=true"
cd examples/full-stack-spring
mvn -B -ntp clean verify
python -I ../../scripts/verify-reference-application.py
```

Omit the Windows pipe on Linux. The artifact-only install is not a test pass. For immutable preview consumption use [DEVELOPER_PREVIEW](DEVELOPER_PREVIEW.md). Do not reduce guards or discard failed attempts. Historical failures and broader unsupported cases remain in [KNOWN_LIMITATIONS](KNOWN_LIMITATIONS.md).
