# Resource compensation and retries

`WorkerEnvironment` records each actual resource handle in acquisition order. Cleanup runs in reverse order and records `ACTIVE`, `CLEANUP_PENDING`, `AMBIGUOUS` or `RELEASED`, cleanup attempt counts and the latest failure. A failing `AutoCloseable.close()` is ambiguous because it may have partially succeeded. The handle remains available for retry; successful cleanup is not repeated.

Concurrent `close()` calls serialize. A later caller retries unresolved resources after an earlier failure. Reentrant cleanup from the same resource callback is rejected. `isClosed()` becomes true only after all resources report successful release.

An acquisition failure exposes the retained environment through `WorkerEnvironmentException.environment()`, including when compensation fails. Call `failure.environment().close()` to retry and inspect `resources()` for progress. Generic resources must make their own close operation retry-safe after partial failure. Provider acquisition methods must retain ownership of resources they create before throwing; the environment cannot recover a handle never returned by a provider.

Use `lease(index, LeaseType.class)` for checked typed lookup. The older unchecked overload remains deprecated for source compatibility.

Deterministic regressions cover reverse order, failed cleanup retry without repeated successful cleanup, failed acquisition compensation with a retrievable ledger, and concurrent close. The existing combined-provider test additionally exercises real PostgreSQL and Redis compensation. This is test evidence, not formal verification.
