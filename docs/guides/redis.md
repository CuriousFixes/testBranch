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
