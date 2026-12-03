# ADR 006: Coordinator trust boundary and security evidence

Status: Proposed hardening contract; each requirement needs implementation and tests.

Date: December 2, 2026.

Historical proposal. The workflow example below predates the patched provider and Toxiproxy images. Use the [implemented security workflow](../../../.github/workflows/security.yml) and [executed results](../../security-qualification.md) for current configuration and evidence.

## Trust model

The loopback coordinator serves cooperating tests run by one trusted local account. A bearer token authorizes access to that run. Caller-supplied PID and start time support collision/liveness checks; they do not independently authenticate a process. A malicious peer with the same account/token, Docker control or provider administrator credentials is outside this isolation boundary. Loopback is a network exposure limit, not authentication.

Kafka topic/group namespaces provide cooperative separation until authenticated principals and verified restrictive ACLs exist. Dedicated Redis worker containers isolate server state but do not sandbox a test that controls the host Docker daemon. Do not advertise authorization-enforced Kafka isolation or Redis Cluster isolation without corresponding provider modes and negative access tests.

## Proposed protocol and storage contract

Use a maintained JSON implementation with typed messages, bounded input length, strict numeric/string validation and duplicate/unknown-field policy. Reject malformed JSON and invalid UTF-8 without allocating resources. Enforce HTTP body limits while reading, including chunked requests, and validate method/content type. Use a bounded executor queue with explicit overload handling and shut it down at coordinator stop. No request may publish a successful lease after shutdown begins.

Validate request IDs against a short ASCII allowlist before path resolution. Use a unique private directory per coordinator run, normalize every resolved path and verify containment. Do not follow caller-controlled symlinks. Persist only operational diagnostics and resource identifiers; avoid worker passwords or bearer/lease tokens in manifests, error responses and logs. If a credential-bearing bootstrap descriptor is unavoidable, create it privately before exposure and delete it at run end.

On POSIX filesystems, create directories/files with owner-only permissions atomically where supported. On Windows, explicitly apply and verify an owner-restricted ACL before writing secrets; inherited public access is not a safe default. Fail closed if the filesystem cannot provide the required confidentiality. Java exposes POSIX creation attributes and ACL views, but actual platform behavior must be tested. [POSIX permissions](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/attribute/PosixFilePermissions.html), [ACL view](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/attribute/AclFileAttributeView.html).

Manifest publication belongs to acquisition's state machine. A write failure must either clean the provisioned resource successfully or retain a cleanup-pending ledger entry. Never discard the only resource handle because publication failed. Acquisition/release retries must preserve the same generation and opaque identity. A released request retains an idempotent tombstone.

## Qualification workflow proposal

Run security jobs on pushes to main, pull requests and a periodic schedule. Generate a CycloneDX aggregate SBOM from resolved Maven dependencies, then scan it with OSV-Scanner or equivalent. Scan all provider runtime images by immutable digest using Trivy. Run Java CodeQL analysis with a build appropriate to the reactor. Keep tool versions, scan timestamps, target commit/image digests, JSON/SARIF findings and job links.

Primary references: [CycloneDX plugin](https://github.com/CycloneDX/cyclonedx-maven-plugin), [OSV workflow](https://google.github.io/osv-scanner/github-action/), [Trivy images](https://trivy.dev/docs/latest/target/container_image/), [CodeQL Action](https://github.com/github/codeql-action).

Inventory generation is not vulnerability qualification. A job with advisory-download errors, skipped scanners or unchecked findings is not a pass. Review actionable findings, update vulnerable dependencies/images and re-run. Any suppression must identify the advisory, justification and expiry; do not blanket-ignore severities to obtain a green job.

## Required evidence

Test malformed/oversized/chunked requests, path traversal, duplicate JSON fields, concurrent acquisition collisions with different process metadata, stale generations, publication failures and lost release responses. Verify permissions on both Windows and Linux, inspect redacted reports for secrets, and use real independent JVMs for termination tests. Security tool execution results and lifecycle fault evidence remain separate from this design document.

## Supported workflow configuration researched on December 2, 2026

The following is a proposed workflow, not an executed security result. Pin versions after review and keep them updated. OSV's Maven POM resolver explicitly excludes test dependencies; scan the resolved aggregate BOM with test scope included instead. Pass the BOM explicitly because recursive scanning otherwise observes `.gitignore`, which excludes Maven `target` directories. [OSV supported manifests and resolver limitations](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/), [explicit SBOM scan](https://google.github.io/osv-scanner/usage/scan-source).

The official full OSV reusable workflow supports `download-artifact`, `scan-args` and `fail-on-vuln`; this avoids embedding the lower-level scanner action, whose maintainers recommend the reusable workflow. Trivy's current action provides `image-ref`, `scanners`, `exit-code`, `format` and `output`; resolve tags to digests and retain the exact reference. CodeQL supports manual Java builds. A successful CodeQL analysis can contain alerts, so the example additionally checks the SARIF for findings. [OSV reusable workflow source](https://github.com/google/osv-scanner-action/blob/v2.7.1/.github/workflows/osv-scanner-reusable.yml), [Trivy action inputs](https://github.com/aquasecurity/trivy-action/blob/v0.36.0/action.yaml), [CodeQL build modes](https://docs.github.com/en/code-security/how-tos/find-and-fix-code-vulnerabilities/manage-your-configuration/codeql-for-compiled-languages).

```yaml
name: Security qualification
on:
  push:
    branches: [main]
  pull_request:
    branches: [main]
  schedule:
    - cron: '30 2 * * 1'
  workflow_dispatch:

permissions:
  contents: read

jobs:
  sbom:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    steps:
      - uses: actions/checkout@v5
      - uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
      - name: Resolve local reactor artifacts for inventory
        run: mvn -B -ntp -DskipTests install
      - name: Inventory all resolved scopes including test
        run: >-
          mvn -B -ntp
          org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom
          -DincludeTestScope=true -DoutputFormat=json
          -DoutputReactorProjects=false -Dcyclonedx.skipAttach=true
      - uses: actions/upload-artifact@v4
        with:
          name: resolved-sbom
          path: target/bom.json
          if-no-files-found: error

  osv:
    needs: sbom
    permissions:
      actions: read
      contents: read
      security-events: write
    uses: google/osv-scanner-action/.github/workflows/osv-scanner-reusable.yml@32d3cd482bdadfb38b186c0ad1b031902d55d932 # v2.7.1
    with:
      download-artifact: resolved-sbom
      scan-args: --lockfile=bom.json
      fail-on-vuln: true

  images:
    runs-on: ubuntu-latest
    timeout-minutes: 25
    strategy:
      fail-fast: false
      matrix:
        include:
          - name: postgres
            image: postgres:16-alpine
          - name: redis
            image: redis:7.4-alpine
          - name: kafka
            image: confluentinc/cp-kafka:7.7.1
    steps:
      - uses: actions/checkout@v5
      - name: Resolve scanned image digest
        id: target
        env:
          IMAGE: ${{ matrix.image }}
        run: |
          docker pull "$IMAGE"
          digest=$(docker image inspect --format '{{index .RepoDigests 0}}' "$IMAGE")
          test -n "$digest"
          printf '%s\n' "$digest" > image-reference.txt
          printf 'image=%s\n' "$digest" >> "$GITHUB_OUTPUT"
      - uses: aquasecurity/trivy-action@ed142fd0673e97e23eac54620cfb913e5ce36c25 # v0.36.0
        with:
          image-ref: ${{ steps.target.outputs.image }}
          scanners: vuln
          format: json
          output: trivy.json
          exit-code: '1'
          ignore-unfixed: 'false'
      - uses: actions/upload-artifact@v4
        if: always()
        with:
          name: image-scan-${{ matrix.name }}
          path: |
            image-reference.txt
            trivy.json
          if-no-files-found: error

  codeql:
    runs-on: ubuntu-latest
    timeout-minutes: 30
    permissions:
      contents: read
      security-events: write
    steps:
      - uses: actions/checkout@v5
      - uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
      - uses: github/codeql-action/init@915412ff23e8b7659517e607487dbeae018f2934 # v4.39.5
        with:
          languages: java-kotlin
          build-mode: manual
          queries: security-extended
      - run: mvn -B -ntp -DskipTests clean package
      - uses: github/codeql-action/analyze@915412ff23e8b7659517e607487dbeae018f2934 # v4.39.5
        with:
          output: codeql-results
          category: java-security
      - name: Require review of every reported static-analysis finding
        run: jq --slurp --exit-status '[.[].runs[].results[]] | length == 0' codeql-results/*.sarif
      - uses: actions/upload-artifact@v4
        if: always()
        with:
          name: codeql-results
          path: codeql-results/*.sarif
          if-no-files-found: error
```

The inventory and CodeQL builds deliberately skip test execution; they are security preparation steps and must not replace Docker-backed verification. This historical image matrix lists the upstream images considered at the time, rather than the subsequently implemented patched defaults and sidecar. The example does not ignore unfixed image vulnerabilities or suppress CodeQL alerts; findings require review and remediation before a clean security qualification claim. Dependency SBOM coverage does not automatically include Maven build plugins or host tools.
