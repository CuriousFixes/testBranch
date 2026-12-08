# Unpublished developer-preview candidate

**EXPERIMENTAL; overall release acceptance BLOCKED.** The artifact-completion gate passed for preview.4; Windows retention/four-fork qualification still blocks the overall decision. Use the frozen candidate for manual maintainer testing within [the executed configurations](PRODUCT_QUALIFICATION.md). No Central publication or GitHub release is authorized.

## Exact immutable deliverable

Version **`0.1.0-preview.4`**, source **`47865514c2b0aa90afae3b57dd8ce8881ff72018`**. The completed manifest records **33 intended files**: eight binary JARs, eight source JARs, eight Javadoc JARs and nine POMs. Examples and integration-test JARs are excluded from the distributable inventory.

Bundle: `testbranch-0.1.0-preview.4-47865514c2b0.zip`; **2,662,028 bytes**.
SHA-256: `c2fb1b2c4b9136f458f07b5545ad8917e0eebff4da2b8f42803559f9ca6ac31f`.
External `candidate.json` SHA-256: `f0bf8cd1ad35904fe65a994a7d165b6c810bf9170d5b27b4423159cff49c34ba`.

Local retained directory: `.audit/recovery-2026-12-07/preview4-linux-4786551/unpublished-preview-candidate/`.
Download the exact [Actions artifact](https://github.com/CuriousFixes/testBranch/actions/runs/48028135920) named `unpublished-preview-candidate`; Actions retention is finite. The same ZIP/33 files were independently revalidated after all consumers. It contains no Maven dependency cache. Artifacts are unsigned and unpublished; no GitHub release or Central publication occurred.

The [33-entry inventory](evidence/preview-4-qualification.json) records coordinates, sizes, SHA-256 and source commit. Validation checks class/source/documentation contents, embedded coordinates, Java 21 class headers, source archive, transformation history, consumer proof and exact inventory. The external completed manifest matches the ZIP copy byte for byte and was atomically finalized only after consumer/bundle/checksum gates. Failed finalizations remain incomplete. Reproducible timestamps do not establish independent bitwise reproducibility.

## Download, verify and consume

From this repository with Java 21, Maven 3.9.16, Python and Linux Docker:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
gh run download 48028135920 -R CuriousFixes/testBranch -n unpublished-preview-candidate -D .audit/preview4-download
python -I scripts/verify-preview-artifacts.py --bundle .audit/preview4-download/testbranch-0.1.0-preview.4-47865514c2b0.zip --manifest .audit/preview4-download/candidate.json --bundle-record .audit/preview4-download/bundle.json
python -I scripts/consume-preview-bundle.py --preview .audit/preview4-download --destination .audit/preview4-consumer-1 --forks 2
```

On Linux omit the Windows pipe override. The destination must be new. Retain failed attempts and resource refusals. The helper independently validates the completed existing ZIP, reconstructs the exact source, copies only the intended 33 own artifacts, excludes all `io/curiousfixes` paths from its third-party cache, runs the actual consumer and verifies exact owned infrastructure removal and unchanged files. It also exercises a controlled healthy/stopped owned Toxiproxy sidecar; no scanner is implied by consumption alone. Add `--record-phases` for the bounded typed profile, and `--repeat 2` for two separate runs. Profiled durations are not timing-only benchmarks.

The unchanged consumer guard requires 1,744,830,464 free host bytes for one fork, 2,147,483,648 for two, 2,952,790,016 for four and 5,167,382,528 for eight when using that helper's generated-worker policy. A refusal is zero executed tests. Other workloads/build steps have separate guards; do not compare guard numbers as equivalent resource demand. First image builds need network access and additional headroom.

For direct Maven use, first verify the downloaded ZIP, then extract it into a new directory:

```powershell
Expand-Archive -LiteralPath .audit/preview4-download/testbranch-0.1.0-preview.4-47865514c2b0.zip -DestinationPath .audit/preview4-extracted
$previewRoot=(Resolve-Path .audit/preview4-extracted).Path
$previewRepo=Join-Path $previewRoot repository
Push-Location (Join-Path $previewRoot examples/full-stack-spring)
mvn -B -ntp "-Dmaven.repo.local=$previewRepo" clean verify
Pop-Location
Push-Location $previewRoot
python -I scripts/verify-reference-application.py
Pop-Location
```

Third-party dependencies resolve normally. This extracted Maven repository is isolated from the user's default repository. The example dependencies and `.mvn/extensions.xml` already use preview.4. For another application, use `io.curiousfixes:testbranch-maven-extension:0.1.0-preview.4` in `.mvn/extensions.xml` and the same version of the test-scoped provider/JUnit/Spring modules. Maven must use the isolated repository containing the verified files. [The delivered reference fixture](../examples/full-stack-spring) provides the actual wiring and lifecycle rules. Older PostgreSQL annotations remain same-JVM; environment annotations coordinate Maven workers.

## Upstream applications and performance

Fresh original/adapted Petclinic, JHipster and payment selections passed using the same preview.4 binary hashes: 2/3, 17/18, 3/4 cases. Each adaptation adds a peer-isolation assertion. [Pinned sources and patches](../qualification/adoption/README.md) preserve upstream licenses and business assertions. Full upstream suites and external multi-class parallelism are unqualified.

For equivalent-work Petclinic timing, the same image and two original methods produced medians 20.876s original/22.842s TestBranch. Current synthetic actual-fork results also show TestBranch slower than manual sharing in every measured group. [Advanced qualification](ADVANCED_QUALIFICATION.md) preserves all rows, failed attempts and scope; no universal speedup is claimed.

## Prepare a different future candidate

Preview.1/.2 are ambiguous historical attempts; preview.3 is superseded after demonstrated provider defects. Preview.4 is immutable at `47865514c2b0aa90afae3b57dd8ce8881ff72018`. The current builder **defaults to and requires preview.5 or later** for a new build. Do not overwrite/reassign preview.4 to a later source. The manual producer workflow's default matches this rule.

Only if preparing a separately requested future candidate, from a clean checkout whose delivered preparation tools match its frozen source:

```powershell
$source=(git rev-parse HEAD).Trim()
python -I scripts/prepare-developer-preview.py --source "$source" --version 0.1.0-preview.5 --destination .audit/preview5-new-attempt
```

This is local artifact preparation, not publication. Source is frozen through `git archive`; tool hashes,33 artifacts and version transformations are verified. Assembly skips tests and cannot substitute for reactor/Invoker/security/upstream qualification. The completed preview.4 above is the deliverable for this handoff; no preview.5 was built or published.

## Troubleshooting, diagnostics and ownership

Preserve a release correlation UUID, private run directory, provider cause, endpoint/CID/image/port/lifecycle snapshots and unresolved ownership. Use the [typed public diagnostic exporter](../scripts/verify-release-diagnostics.py) with a new output path before sharing; private messages may contain application data. Optional collection can fail or remain pending without replacing the provider cause. A client deadline is not server cancellation.

The Windows atomic index-replacement failure, historical four-fork timeout, Linux release 646/960 and Toxiproxy refusal remain unresolved. Do not delete pending files/ownership or lower guards to obtain a pass. PostgreSQL restart invalidates managed endpoints; stop workers and start a new environment. Redis/Kafka lack that ongoing reconnect fence. Automatic SIGKILL orphan cleanup is unsupported. Explicit recovery requires immutable identities and verified ownership; names/timestamps/heartbeats are insufficient.

The Central profile has `autoPublish=false` and upload skipped by default; signing is excluded from local preparation. Namespace authorization, signing credentials, deployment and publication remain maintainer decisions requiring explicit authorization. [Known limitations](KNOWN_LIMITATIONS.md) and [final gates](FINAL_VALIDATION.md) govern the release decision.
