# Unpublished developer preview

> Recovery notice: release qualification is BLOCKED. Historical results and preview commands below are not acceptance evidence for the current source. See [FINAL_VALIDATION](FINAL_VALIDATION.md) and [RELIABILITY_CLOSURE](RELIABILITY_CLOSURE.md).

Classification: **EXPERIMENTAL**. Intended for manual maintainer testing.
The earlier unpublished preview.1 is superseded by the anonymous-volume cleanup
correction. Historical control/release incidents and an acquisition timeout remain
open; this bundle does not declare complete reliability closure.
Read [reliability closure](RELIABILITY_CLOSURE.md) for the exact candidate, executed
gates and remaining incidents before choosing it for a test project.

The development checkout keeps `0.1.0-SNAPSHOT` coordinates. A preview archive uses
`0.1.0-preview.2`, generated in isolated source and Maven repositories from an
immutable commit. Its manifest records the source, every POM/extension version
transformation, preparation-tool hash, artifact hashes and consumer results.
The checkout and existing local artifacts are not rewritten.

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
python scripts/prepare-developer-preview.py --source f1453770e0f8e129e699eea93e437676293c6f63 --version 0.1.0-preview.2 --destination .audit/preview-2 --dependency-cache "$env:USERPROFILE/.m2/repository"
```

On Linux, omit the Windows pipe and use `$HOME/.m2/repository` for the optional
read-only dependency cache. Java 21, Maven 3.9.16, Python 3.12 and a Linux Docker
engine are the qualified tooling. Destination directories must be new; failed
attempts and logs are retained. The optional file repository supplies third-party
dependencies, with snapshots disabled. It does not supply the preview artifacts.

The workflow builds eight binary/source/Javadoc JAR sets and nine POMs, then copies
only those 33 files into a separate Maven repository before running the independent
Spring application's nine tests. Verification requires two actual forks per phase,
eight distinct worker environments, executable-JAR startup and verified session
cleanup. Root tests skipped during artifact assembly are not counted as passes;
the complete candidate reactor is a separate gate.

The ZIP contains the exact candidate repository layout, tested example sources
with preview coordinates, license, preparation script and hash manifest. Verify
the adjacent ZIP SHA-256 before extracting it. From the extracted
`examples/full-stack-spring` directory:

```powershell
mvn "-Dmaven.repo.local=<absolute-path-to-extracted-preview>/repository" clean verify
python ../../scripts/verify-reference-application.py
```

Third-party dependencies still require Maven resolution. To adopt the preview in
another project, use `0.1.0-preview.2` for the TestBranch dependencies and Maven core
extension, and keep the same Docker endpoint in the owner and workers. Default
images build locally on first use. Managed PostgreSQL worker URLs require the
test-scoped adapter and Docker inspection access; custom URL reconstruction
bypasses the restart guard. Custom provider images must support the independent
local `psql`/`redis-cli` identity checks and remain separately unqualified.

Stop all workers before manually restarting Docker infrastructure. Managed
PostgreSQL URLs reject a changed incarnation; Redis/Kafka application clients do
not have an equivalent ongoing reconnect guard. Start a new environment after
restart. Automatic guardian recovery and the historical cause-less release/control
failures remain open limitations in the closure report.

Artifacts are unsigned and unpublished. The Central profile retains
`autoPublish=false` and upload disabled by default. The preparation workflow never
activates that profile, signs, deploys or uploads. Namespace verification, signing
and publication require separate maintainer authorization.
