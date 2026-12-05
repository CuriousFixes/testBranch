# Contributing

TestBranch is experimental. Contributions should include a focused explanation, tests for behavior changes, and documentation that matches verified behavior.

## Development

Requirements: Java 21, Maven 3.9+, and Docker with a running Linux container engine.

On Windows Docker Desktop:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn clean verify
```

Ryuk is disabled only for the documented local Windows test environment; all TestBranch-owned containers are explicitly closed by the tests. Do not copy this setting to other environments without understanding Testcontainers cleanup behavior.

## Pull Requests

- Keep changes focused and preserve existing APIs unless the change requires otherwise.
- Include real infrastructure verification for provider behavior; mocks are not sufficient for isolation claims.
- Use deterministic barriers for concurrency regressions, not arbitrary sleeps.
- Report tests run, skips, failures, and environmental constraints.
- Do not commit `target/`, generated reports, credentials, or local benchmark output unless requested.
- Do not claim cross-JVM, JPA, migrations, Kafka, Redis, or performance behavior without executable evidence.
