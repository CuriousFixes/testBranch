# Security Policy

TestBranch is experimental and has not been security-certified. Do not use it to manage production infrastructure or production credentials.

## Reporting a Vulnerability

Report suspected vulnerabilities privately through GitHub's repository security advisory feature. Do not include passwords, tokens, private database dumps, or other secrets in public issues.

## Current Security Boundaries

- TestBranch starts a dedicated test PostgreSQL container per runtime.
- It provisions a unique database and login role per worker lease.
- Worker roles are not superusers and do not receive `CREATEDB`.
- Cleanup targets only manager-owned database/role identities; database creation collisions do not authorize cleanup.
- A caller with the PostgreSQL administrator password can bypass worker permissions. TestBranch does not defend against malicious code with administrator credentials.
- The default administrator password is generated randomly per builder/runtime; callers who explicitly override it are responsible for its secrecy.
- JUnit and Spring runtime coordination is process-local. There is no authenticated cross-JVM coordinator or durable lease store.

## Dependency Scanning

Automated dependency review is enabled for pull requests. A complete vulnerability database scan has not yet been run; this limitation is tracked in `docs/KNOWN_LIMITATIONS.md`.
