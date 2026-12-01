# Cross-JVM PostgreSQL Coordination

## Current Scope

TestBranch provides a loopback HTTP coordinator for PostgreSQL worker allocation. A single coordinator JVM owns one Testcontainers PostgreSQL server and the PostgreSQL administrator role. Independent worker JVMs receive a worker database, dedicated role, worker password, and lease token.

## Security Boundary

- The HTTP server listens only on loopback.
- Every endpoint requires bearer authorization.
- Worker JVMs do not receive the PostgreSQL administrator credential.
- Release requires both the request ID and matching lease token.
- Worker process identity includes OS PID plus `ProcessHandle` start instant.
- Request IDs are idempotent: retrying an acquisition from the same process returns the same database/generation.

## Process Failure Semantics

A worker lease remains visible after forced process termination. TestBranch does not infer that the worker is dead from PID or heartbeat expiration. Automatic reassignment is deliberately rejected. Cleanup requires explicit operator/coordinator recovery after process liveness is confirmed independently.

Coordinator shutdown does not silently discard unresolved leases. Owned active manifests remain available for operator inspection; cleanup failures can be written as unresolved resources.

## Verified Behavior

- Two independent Java processes acquire and idempotently retry leases through loopback HTTP.
- Two processes commit different values for the same primary key in separate databases.
- A process held with an active lease remains visible after `destroyForcibly()`.
- The coordinator remains in one owner JVM and never exposes the admin role to workers.
- Two real independent Java child PIDs were observed three times; this proves process separation, not shared-fork infrastructure.

## Remaining Limitations

- No heartbeat lease-expiration proof of worker death.
- No automatic stale-worker detection or recovery daemon.
- No simultaneous independent Maven-build isolation or shared PostgreSQL resource allocation across Surefire/Failsafe forks.
- No authenticated remote/cluster transport.
- No cross-coordinator high availability or distributed consensus.
- No Kafka or Redis cross-JVM coordinator support yet.
