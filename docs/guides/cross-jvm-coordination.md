# Cross-JVM coordination

The loopback coordinator owns resources for cooperating processes under one trusted OS account. The new Maven core extension supplies a private discovery descriptor to real Surefire/Failsafe workers. See [Maven environment setup](maven-environments.md).

Direct clients use CoordinatorClient with a loopback URL and run bearer token, acquire with a strict request ID/process metadata, and release using the returned lease token. Identical live requests are idempotent; conflicting process/worker/baseline data and stale IDs are rejected. Release retries after a lost response remain idempotent.

EnvironmentSession validates the annotation baseline fingerprint, retries transport failures with the same request ID, and exposes a PendingAcquisitionException recovery route if both responses are unavailable. retryPendingLocalCleanup() and pendingLocalOwnerIds() make failed local startup cleanup observable/reachable.

Private run directories are unique and outside target. Owner-only permissions/ACLs protect bootstrap secrets. Diagnostic manifests contain resource/container IDs and lifecycle states, without worker passwords or lease tokens. HTTP bodies, work queues and response waits are bounded; the request executor is shut down explicitly.

PID/start-time values are caller-supplied consistency metadata, not independent authentication. Kafka namespaces are cooperative. The coordinator is not a cross-host distributed lease service.

Forced workers remain owned until explicit release or owner shutdown. A forced owner cannot execute cleanup hooks; the qualification fixture's external guardian recovers only IDs recorded by that run. No automatic stale-resource sweep is provided.
