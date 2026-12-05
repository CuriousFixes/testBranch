# Redis isolation

RedisTestBranch reserves a unique request identity before provisioning one dedicated standalone Redis container per lease. Duplicate display names cannot overwrite ownership. Live identical request IDs are idempotent; failed/released IDs are stale.

The ledger independently records connection closure, client shutdown and verified container removal. Cleanup attempts every stage even when another fails, retains unresolved stages and retries only pending work. isCleanupPending() remains true after a connection closes if container/client cleanup is unresolved. Inspect unresolvedRequestIds() and unresolvedContainers() for diagnostics.

operationTimeout configures Lettuce URI, socket connection, connection/command and asynchronous timeout behavior. It does not change Redis CONFIG SET timeout. startupTimeout bounds readiness separately; Docker image pulls/builds/transport do not have a hard end-to-end library deadline.

Defaults use the packaged patched Redis image, pinned to the build response's immutable ID, with loopback host bindings. Redis Cluster is explicitly rejected when server mode inspection detects it. Maven Cluster/shared-namespace modes are also rejected; there is no silent key-prefix/logical-database fallback.

Real-container regressions cover identical keys, locks, expiration, pub/sub, duplicate/concurrent acquisition, partial startup, failed lease/manager shutdown, cleanup retry and blocked-command timeout. RedisNetworkIT uses a patched Toxiproxy sidecar for an actual connection cut, timeout and recovery while an independent worker remains operational.

Spring Data Redis properties are supplied before refresh by the coordinated environment adapter. Applications must use those properties and stop managed components before environment release. Docker administrators or other trusted host processes remain outside the server-state isolation boundary.
