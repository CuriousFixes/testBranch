# ADR-002: PostgreSQL Ownership and Worker Roles

- Status: Accepted
- Date: 2026-12-01

## Decision

Worker isolation is implemented by PostgreSQL database cloning plus dedicated login roles.

Each worker lease owns:

- A uniquely named database cloned from the baseline template.
- A uniquely named login role.
- A dedicated HikariCP pool.

Cleanup may act only on database names and role names recorded for the active run.

## Rationale

A worker database name in a JDBC URL is insufficient isolation because application code can change the database name or use a shared administrative role. Dedicated worker roles prevent a worker role from using a baseline or unrelated database, while PostgreSQL privileges provide a server-enforced boundary.

## Security Findings

- The worker role is not superuser or createdb by default.
- The baseline database revokes `PUBLIC` connect access.
- The worker database revokes `PUBLIC` connect access and grants connect only to its dedicated role.
- Worker roles receive explicit table and sequence privileges in cloned `public` schemas.
- The admin role is used only for setup, provisioning, and cleanup.

## Limitations

- PostgreSQL database isolation does not isolate tests assigned to the same worker.
- Roles do not protect against application code that obtains and deliberately uses the admin password.
- Distributed coordination is not implemented.
- Cleanup cannot guarantee success if PostgreSQL or Docker becomes unavailable; close remains retryable while the JVM/container state remains live.
