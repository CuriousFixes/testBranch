# Redis Isolation

## Supported Default

TestBranch uses one dedicated Redis container per worker. This is the safest initial isolation mode: keys, pub/sub channels, Lua scripts, transactions, locks, and expiration state cannot be shared with another worker because the Redis server instances are separate.

Redis logical DBs and key prefixes are not exposed as complete isolation modes.

## Lease Guarantees

- Acquisition uses an opaque request ID independent of the worker display name.
- Duplicate display names receive independent containers and independent lease IDs.
- Repeated acquisition with the same valid request ID returns the existing lease only for the same worker name.
- Lettuce connection/socket timeouts are bounded by the configured operation timeout.
- TestBranch does not use `CONFIG SET timeout` as a client operation timeout.
- Cleanup closes the Lettuce connection and shuts down the dedicated container.
- Ownership remains tracked if container shutdown fails and `close()` can be retried.

## Verified Behavior

- Identical keys receive different values across worker containers.
- Locks and TTL state do not cross workers.
- Pub/Sub state is not observable across worker containers.
- Concurrent provisioning and repeated cleanup pass real Redis containers.
- Duplicate worker names and duplicate request IDs remain isolated.

## Unsupported Modes

- Redis Cluster is not qualified.
- Shared logical DB isolation is not claimed.
- Key namespace isolation is not claimed as security isolation.
- Global operations cannot affect other workers because workers use separate containers.
# Ownership corrections (December 2, 2026)

Requests reserve opaque identities before container creation, and duplicate display names never replace owned resources. Identical live request IDs are idempotent; failed and released IDs are stale. Acquisition, cleanup and shutdown transitions serialize. A shutdown request prevents a provisioning operation from publishing a new lease.

Each resource ledger separately records connection closure, client shutdown and verified container removal. One cleanup failure does not prevent the other steps from running. Failed steps remain visible through `unresolvedRequestIds()` and can be retried by lease or manager `close()`. Successful steps are not repeated. `isCleanupPending()` remains true even after the client connection closes.

`operationTimeout` configures Lettuce URI, connection, command, socket-connect and asynchronous command timeouts. It does not alter Redis `CONFIG SET timeout`. `startupTimeout` bounds the Testcontainers readiness wait (default 30 seconds); Docker image pulls and Docker daemon transport are not given a hard end-to-end deadline by this API. Provisioning is serialized for lifecycle correctness.

Local `mvn -pl testbranch-core,testbranch-redis -am verify` passed 12 Redis Failsafe tests and 15 core Surefire tests, zero failures/errors/skips. `RedisOwnershipIT` covers duplicate requests/names, retry after lease/manager stop failure, partial startup failure, shutdown races and a real blocked `BLPOP` command timeout. Container stop failures are injected faults around real containers.

