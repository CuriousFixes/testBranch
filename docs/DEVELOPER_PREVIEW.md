# Unpublished developer preview

**Release qualification is BLOCKED.** No current preview bundle has passed all acceptance gates.
[Final validation](FINAL_VALIDATION.md) separates executed checkpoints from pending work.
The library remains EXPERIMENTAL; Maven Central and GitHub release publication are unauthorized.

Preview.1 and preview.2 are ambiguous historical attempts and must not be reused. The preparation
script now defaults to `0.1.0-preview.3`, built from one immutable Git commit in an ignored directory.
A failed attempt remains incomplete. Do not distribute its partial artifacts as an accepted preview.

## Prepare a local candidate

Use Java 21, Maven 3.9.16, Python 3.12 and a Linux Docker engine. In PowerShell, from a clean checkout:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
$candidate=(git rev-parse HEAD).Trim()
python -I scripts/prepare-developer-preview.py --source "$candidate" --version 0.1.0-preview.3 --destination .audit/preview-3-attempt-1 --dependency-cache "$env:USERPROFILE/.m2/repository"
```

On Linux, omit the Windows pipe override and pass an immutable full commit with `--source`.
Use `$HOME/.m2/repository` for the optional read-only third-party cache. The destination must be new.
Keep failed attempts and select a new attempt directory. Once a version has produced artifacts for a
source, use a new version if the deliverable source changes; do not silently replace earlier bytes.

The build requires at least 1,408 MiB free host memory before Maven starts. The actual two-fork
consumer has a separate admission guard. A refusal is a blocked attempt, not a passing test; do not
lower the guard. Use the same Docker endpoint in the owner and all workers.

The script freezes source using `git archive`, verifies five preparation-tool hashes against that
source and records each POM/extension version transformation. It creates eight binary, eight source
and eight Javadoc JARs plus nine POMs: 33 intended files. Each entry records coordinates, size,
SHA-256, source identity and required archive contents. Java 21 class headers, embedded Maven
coordinates, actual API sources/documentation and POM versions are checked.

Artifact assembly skips tests and is not reactor qualification. The independent consumer runs against
a fresh repository initially containing only those 33 own files. Its third-party cache excludes every
`io/curiousfixes` path, preventing fallback to another TestBranch build. Required evidence includes
nine original tests, two actual forks per phase, eight worker environments, plain JUnit, Spring,
Maven extension resolution, executable application startup, exact container/anonymous-volume
cleanup and unchanged artifact hashes. The full reactor, Invoker, security and external application
checks remain separate acceptance gates.

## Check the completed bundle

The authoritative external `candidate.json` is atomically marked completed only after the consumer,
ZIP contents, checksum and bundle record pass verification. It must match the ZIP copy byte for byte.
A successful artifact build alone cannot mark the preview completed. Failed ZIP/checksum writes
preserve the incomplete manifest and failed attempt files.

The bundle filename contains the version and source prefix. Before extracting, verify the concrete
paths produced by the script:

```powershell
python -I scripts/verify-preview-artifacts.py --bundle <bundle.zip> --manifest <candidate.json> --bundle-record <bundle.json>
```

Keep the adjacent `.zip.sha256` file. Verification checks the exact 33 files, all recorded hashes,
source ZIP commit, delivered tool identity and mandatory consumer proof. The ZIP contains no Maven
dependency cache. It includes the intended Maven repository, source archive, qualified example,
consumer evidence, license and reproduction tools. Reproducible-build timestamps are configured;
bit-for-bit reproducibility has not been independently demonstrated.

From the extracted `examples/full-stack-spring` directory:

```powershell
mvn "-Dmaven.repo.local=<absolute-path-to-extracted-preview>/repository" clean verify
```

Then from the extracted bundle root:

```powershell
python -I scripts/verify-reference-application.py consumer-rerun.json
```

Third-party dependencies require normal Maven resolution. Use the same preview version in project
dependencies and `.mvn/extensions.xml`. The internal Spring fixture is not upstream Spring Petclinic;
independent pinned adaptations are documented in [the adoption guide](../qualification/adoption/README.md).
Final-artifact adoption runs and current-candidate comparative performance remain unqualified.

## Restart and failure handling

Default provider images build locally on first use. Managed PostgreSQL URLs carry an incarnation
fence and require Docker inspection access; do not reconstruct URLs without their guard parameters.
After provider restart, stop workers and create a new environment. Redis/Kafka application clients
have no equivalent ongoing reconnect fence. Custom images require separate qualification and the
provider's independent local identity commands.

Retain release correlation IDs, original private diagnostics and unresolved ownership manifests.
Provider evidence saves the original failure before optional Docker collection; a later inspection may
find the container already removed. Collector state is observable, and arbitrary Docker/filesystem calls
have no hard cancellation guarantee. A Windows atomic diagnostic-index replacement failure remains
open, as do historical unexplained release/control/acquisition incidents. See
[reliability closure](RELIABILITY_CLOSURE.md) and [known limitations](KNOWN_LIMITATIONS.md).

Automatic SIGKILL orphan recovery, Kafka ACL enforcement, Redis Cluster, Maven 4 and cross-host
coordination remain outside this preview's scope. Cleanup requires immutable identities and verified
run ownership. Names, prefixes, timestamps and expired heartbeats never authorize deletion.

Artifacts are unsigned and unpublished. The Central profile keeps `autoPublish=false` and upload
skipped by default. Preparation explicitly excludes that profile and skips signing. Namespace
verification, signing, deployment and publication require separate maintainer authorization.


The manually dispatched [unpublished preview workflow](../.github/workflows/preview-candidate.yml)
builds a new explicit preview coordinate from its exact checkout, verifies the completed ZIP and repeats
actual four-fork consumption of the same 33 files. It then checks pinned original/adapted Petclinic,
JHipster and Kafka payment selections on that same Docker host, using images observed in the bundle's
consumer. This preserves exact image identity across the demonstrations. The workflow uploads selected
evidence and the local bundle as an Actions artifact; it does not publish a release or Maven artifact.
New executions remain pending until their actual reports pass.

The legacy `observe-adoption-windows.py` filename now supports Linux process observations too. Linux
private resident pages and Windows committed private bytes are distinct counters. An executed Linux
owned-child control verified process selection and counters; these observations are not timing-only
benchmark trials. The orchestration preflight rejects incomplete candidates and mismatched source
checkouts before it creates an upstream checkout.

The historical Windows preview.3 source export also has a [file-by-file audit](evidence/preview-3-source-export.json):
all 893 paths match source `13aec32`; 481 are byte-identical and 412 differ only in line endings.
No other differences were found. Dockerfile fingerprints must be checked against the actual packaged
bytes on each platform. No cross-platform bitwise reproducibility is claimed. Preview.3 is superseded
for release purposes by the newly discovered provider-cause defects.


The additional manual [exact runtime-image workflow](../.github/workflows/preview-runtime-security.yml)
reconsumes an existing completed bundle's unchanged 33 files, records a separate four-fork typed phase
probe, and scans the precise PostgreSQL/Kafka/Redis image IDs observed before teardown. It also creates
a fresh immutable-ID/nonce-owned Toxiproxy sidecar, verifies its healthy control response and stopped
listener failure, then verifies exact removal and scans that precise image. Scan reports and image/source
fingerprints must pass independent validation. A later build of the same Dockerfile is not substituted
for a runtime image. This workflow remains pending execution.

The sidecar-only mechanism and cleanup have already passed on Windows, and its exact used image has
a verified zero-finding scan. [That evidence](evidence/preview-4-windows-sidecar.json) is separate from
ordinary JUnit counts and does not resolve the historical control refusal. The preview bundle remains
unchanged.
