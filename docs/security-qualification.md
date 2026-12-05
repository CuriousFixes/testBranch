# Security qualification

Classification remains **EXPERIMENTAL**. These are executed, point-in-time results with report timestamps below, not a claim of universal security.

Final advanced delivery: [security run 47431400893](https://github.com/CuriousFixes/testBranch/actions/runs/47431400893)
at `f613df6` passed seven explicit inputs: six test-inclusive Maven inventories
and eleven pinned optional plotting packages, four freshly built exact image
scans and Java CodeQL. Local scans repeated all seven with
`--all-packages --all-vulns`, verified package counts (194/130/5/36/47/71 Maven
and 11 plotting), and found zero vulnerable packages. Four exact Windows images
were rescanned with zero findings. [Final evidence](evidence/advanced/security-final.json)
preserves distinct local/CI image identities, timestamps and report hashes.
These results do not attest every differently built benchmark image, external
application dependencies/images, Python/pip runtime, host or all build tools.
The dependency gate explicitly requests all vulnerability records as well as
all package records. Older dated evidence below remains historical.

December 5 advanced qualification: [security run 47411085233](https://github.com/CuriousFixes/testBranch/actions/runs/47411085233)
at `66a878d` passed all gates, including zero CodeQL findings after replacing
two relative Docker CLI invocations in the process-fault fixture with Docker
API calls. OSV additionally scanned the standalone concurrency/Redis/reliability/
scale inventories (5/36/47/71 packages). Independent local scans checked all
six BOM package counts against OSV output and found zero vulnerable packages.
Four exact Windows images were rescanned December 4–5, also with zero findings.
[Advanced scan evidence](evidence/advanced/security-66.json) records separate
Windows/CI image identities, timestamps and report hashes. The dated December 3
results below remain historical. The four standalone qualification modules are
now also compiled for CodeQL; external adoption-app dependencies remain outside
this scan scope.

## Maven dependencies

CycloneDX 2.9.1 resolved the reactor including test/provided scopes. OSV-Scanner 2.7.1 scanned the explicit aggregate BOM, rather than relying on POM scanning that excludes test dependencies.

OSV scanned **194 reactor Maven packages** and reported **0 vulnerable packages**. The separate independent application BOM contains **130 packages**, with **0 vulnerable packages**. Package sets overlap; these are not additive unique-package counts. `--all-packages` output is checked against each BOM's Maven component count. Raw inputs/results: `.audit/bom.json`, `.audit/osv.json`, `.audit/reference/bom.json`, `.audit/reference-osv.json`.

Initial findings drove upgrades to Kafka client 3.9.2, JDBC 42.7.12, Jackson 2.21.9, Netty 4.1.141.Final, Lettuce 6.9.0, Testcontainers 1.21.4 and patched compression/utility dependencies. The Kafka LZ4 dependency uses the maintained `at.yawk.lz4` artifact. Resolved Spring dependency management is also overridden, avoiding older transitive selections.

## Default provider and network-sidecar images

Trivy 0.77.0 scanned the actual locally built images with all vulnerability severities, without an ignore file or unfixed/severity suppression.

| Image | Findings | Report timestamp | Scanned image identity |
|---|---:|---|---|
| postgres | 0 | 2026-12-03T15:55:22.5655082+05:30 | `sha256:31414dfaa03179478ae0469421574e8698289b8c525bf89727bc0bd968329819` |
| redis | 0 | 2026-12-03T15:55:24.0146576+05:30 | `sha256:653f8447b08747d418f129fa732b841fd15500060c793ea823b37efc23eb4f20` |
| kafka | 0 | 2026-12-03T15:55:33.7338877+05:30 | `sha256:4792685aa7a4a7549ef7361b7bccb98574117b61565423f77395c01ee4e9f2c8` |
| toxiproxy | 0 | 2026-12-03T15:55:34.5015755+05:30 | `sha256:75f09dda546d6a74a9125cd548265a351042f20538eb8bb4db362cccc56adb0c` |

Report timestamps and SHA-256 hashes are recorded in `.audit/security-summary.json`; raw reports are `.audit/trivy-<provider>-patched.json`.

A [committed scan summary](evidence/security-2026-12-03.json) preserves image IDs, timestamps and report hashes. CI run links are recorded in [product qualification](PRODUCT_QUALIFICATION.md).

The original upstream images had actionable findings: PostgreSQL 101, Redis 28, Confluent Kafka 641, and Toxiproxy 150 finding occurrences. Upstream-tag changes alone did not clear them. Packaged Dockerfiles pin upstream bases and update Alpine packages. PostgreSQL replaces the Go-based `gosu` helper with native `su-exec` in both upstream initialization scripts and verifies UID/GID dropping. Kafka defaults to the Apache 4.3.2 JVM image. Toxiproxy is rebuilt from a checksum-verified source commit using Go 1.27.4 and patched compress/x/sys modules; its upstream Go tests execute during the build. Runtime images are rescanned, including both static Go binaries.

Image builds are package-repository dependent beyond the pinned base. Rebuild and rescan to refresh qualification; cache reuse alone does not fetch new package fixes. No image is published to a registry by this repository.

## Automated gates and protocol review

`.github/workflows/security.yml` runs on main pushes, pull requests, schedule and manual dispatch. It generates a test-inclusive resolved BOM, runs OSV, builds/scans all four images, and builds/analyzes Java with CodeQL security-extended queries. Findings and scanner errors fail the gates; artifacts retain evidence. CodeQL execution/CI conclusions must be taken from the exact linked run in PRODUCT_QUALIFICATION.md, not inferred from this workflow configuration.

Protocol regressions cover duplicate JSON keys, control-character round trips, malformed/trailing input, byte/body-time limits, strict request IDs/path containment, process-metadata conflicts, idempotent release after lost responses, manifest failure and private permissions. Lease `toString()` and persisted diagnostics redact credentials. Linux/Windows permission evidence is platform-specific and must be distinguished in CI records.

The workflow's CodeQL manual build compiles reactor main/test sources and the standalone Spring example's main/test sources. Independent `src/it` consumers remain outside its static-analysis coverage; their functional qualification is separate. The exact linked run establishes which version of this workflow actually executed.

This inventory does not qualify the host OS, installed Maven's own runtime or every build plugin. Custom image overrides are outside these image results. Kafka namespaces remain cooperative; caller-supplied process metadata is not authenticated. Zero scanner findings are not proof of absence of vulnerabilities. No formal security verification is claimed.

Primary references: [OSV scan coverage](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/), [Trivy image scanning](https://trivy.dev/docs/latest/target/container_image/), [Kafka advisories](https://kafka.apache.org/community/cve-list/), [Maven Resolver file locks](https://maven.apache.org/resolver/maven-resolver-named-locks/index.html).
