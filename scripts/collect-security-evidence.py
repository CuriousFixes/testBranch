"""Summarize executed local scans; never interpret an inventory as a vulnerability scan."""
import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
audit = root / ".audit"
rows = []
for name in ("postgres", "redis", "kafka", "toxiproxy"):
    path = audit / f"trivy-{name}-patched.json"
    report = json.loads(path.read_text(encoding="utf-8-sig"))
    findings = [v for result in report.get("Results", []) for v in result.get("Vulnerabilities") or []]
    rows.append({"image": name, "image_id": report["Metadata"]["ImageID"],
                 "created_at": report.get("CreatedAt"), "findings": len(findings),
                 "report_sha256": hashlib.sha256(path.read_bytes()).hexdigest()})
osv = json.loads((audit / "osv.json").read_text(encoding="utf-8-sig"))
vulnerable = [package for result in osv.get("results", []) for package in result.get("packages", []) if package.get("vulnerabilities")]
bom = json.loads((audit / "bom.json").read_text(encoding="utf-8-sig"))
package_count = sum(component.get("purl", "").startswith("pkg:maven/") for component in bom["components"])
summary = {"osv_packages": package_count, "osv_vulnerable_packages": len(vulnerable), "images": rows}
(audit / "security-summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
text = """# Security qualification

Classification remains **EXPERIMENTAL**. These are executed, point-in-time results with report timestamps below, not a claim of universal security.

## Maven dependencies

CycloneDX 2.9.1 resolved the reactor including test/provided scopes. OSV-Scanner 2.7.1 scanned the explicit aggregate BOM, rather than relying on POM scanning that excludes test dependencies.

"""
text += f"OSV inventoried **{package_count} Maven packages** and reported **{len(vulnerable)} vulnerable packages**. Raw local inputs/results: `.audit/bom.json`, `.audit/osv.json`.\n\n"
text += """Initial findings drove upgrades to Kafka client 3.9.2, JDBC 42.7.12, Jackson 2.21.9, Netty 4.1.141.Final, Lettuce 6.9.0, Testcontainers 1.21.4 and patched compression/utility dependencies. The Kafka LZ4 dependency uses the maintained `at.yawk.lz4` artifact. Resolved Spring dependency management is also overridden, avoiding older transitive selections.

## Default provider and network-sidecar images

Trivy 0.77.0 scanned the actual locally built images with all vulnerability severities, without an ignore file or unfixed/severity suppression.

| Image | Findings | Report timestamp | Scanned image identity |
|---|---:|---|---|
"""
for row in rows:
    text += f"| {row['image']} | {row['findings']} | {row['created_at']} | `{row['image_id']}` |\n"
text += "\nReport timestamps and SHA-256 hashes are recorded in `.audit/security-summary.json`; raw reports are `.audit/trivy-<provider>-patched.json`.\n\n"
text += """The original upstream images had actionable findings: PostgreSQL 101, Redis 28, Confluent Kafka 641, and Toxiproxy 150 finding occurrences. Upstream-tag changes alone did not clear them. Packaged Dockerfiles pin upstream bases and update Alpine packages. PostgreSQL replaces the Go-based `gosu` helper with native `su-exec` in both upstream initialization scripts and verifies UID/GID dropping. Kafka defaults to the Apache 4.3.2 JVM image. Toxiproxy is rebuilt from a checksum-verified source commit using Go 1.27.4 and patched compress/x/sys modules; its upstream Go tests execute during the build. Runtime images are rescanned, including both static Go binaries.

Image builds are package-repository dependent beyond the pinned base. Rebuild and rescan to refresh qualification; cache reuse alone does not fetch new package fixes. No image is published to a registry by this repository.

## Automated gates and protocol review

`.github/workflows/security.yml` runs on main pushes, pull requests, schedule and manual dispatch. It generates a test-inclusive resolved BOM, runs OSV, builds/scans all four images, and builds/analyzes Java with CodeQL security-extended queries. Findings and scanner errors fail the gates; artifacts retain evidence. CodeQL execution/CI conclusions must be taken from the exact linked run in PRODUCT_QUALIFICATION.md, not inferred from this workflow configuration.

Protocol regressions cover duplicate JSON keys, control-character round trips, malformed/trailing input, byte/body-time limits, strict request IDs/path containment, process-metadata conflicts, idempotent release after lost responses, manifest failure and private permissions. Lease `toString()` and persisted diagnostics redact credentials. Linux/Windows permission evidence is platform-specific and must be distinguished in CI records.

This inventory does not qualify the host OS, installed Maven's own runtime or every build plugin. Custom image overrides are outside these image results. Kafka namespaces remain cooperative; caller-supplied process metadata is not authenticated. Zero scanner findings are not proof of absence of vulnerabilities. No formal security verification is claimed.

Primary references: [OSV scan coverage](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/), [Trivy image scanning](https://trivy.dev/docs/latest/target/container_image/), [Kafka advisories](https://kafka.apache.org/community/cve-list/), [Maven Resolver file locks](https://maven.apache.org/resolver/maven-resolver-named-locks/index.html).
"""
(root / "docs/security-qualification.md").write_text(text, encoding="utf-8")
print(json.dumps(summary, indent=2))
if vulnerable or any(row["findings"] for row in rows):
    raise SystemExit(1)
