# ADR 004: One infrastructure owner per Maven session

Status: Proposed; not implementation or qualification evidence.

Date: December 2, 2026.

Historical proposal and source snapshot. The Maven core extension and independent fork consumers now implement this ownership model; current execution evidence is maintained in [qualification](../../PRODUCT_QUALIFICATION.md) and the [Maven guide](../../guides/maven-environments.md).

## Context

Static fields and JUnit root stores do not span test JVMs. The current coordinator can serve independent PostgreSQL clients, but its presence does not establish a Maven product integration. The coordinator module's Surefire configuration and PID probes do not prove server sharing by actual test forks.

## Proposed decision

Implement a Maven session owner, preferably a core extension using `AbstractMavenLifecycleParticipant`. Start only for an explicitly enabled project/session configuration. Generate an opaque run UUID and a private run directory, then publish a minimal endpoint descriptor for forked clients. Keep the coordinator outside the test forks. Associate its owner with the Maven PID and start instant, treating these as liveness evidence rather than authenticated caller identity.

Use a shared PostgreSQL server and Kafka broker within that session; provision a distinct PostgreSQL database, Kafka resource set and Redis container for each worker environment. A second Maven session must receive a different run directory, secret and infrastructure owner even when launched concurrently from the same checkout. Fork slot numbers must not determine resource ownership.

Acquire/release requests must carry run generation and opaque request ID. Store explicit provisioning, active, cleanup-pending and released states. Preserve successful release tombstones until session end so a lost response can be retried. Reject request IDs from a released or stale generation; never silently allocate a replacement lease for an old request.

At session end, close application clients before worker resources, stop providers and emit a redacted unresolved-resource report. Also install a JVM shutdown hook. These mechanisms do not run after a hard kill; qualify an external supervisor/resource-reaper policy separately. A force-killed owner must never be represented as graceful cleanup.

## Why phase-bound start/stop goals alone are insufficient

Failsafe permits `post-integration-test` teardown after assertion failures because results are checked in `verify`. Surefire failures and compilation/plugin failures can stop the build before that phase. Explicit goals remain useful for Failsafe-only users, but the broader contract needs a session cleanup path and crash reporting. Maven's lifecycle participant callbacks provide the session integration point. [Failsafe lifecycle](https://maven.apache.org/surefire/maven-failsafe-plugin/), [Maven session callbacks](https://maven.apache.org/ref/3.9.11/maven-core/apidocs/org/apache/maven/AbstractMavenLifecycleParticipant.html).

## Required verification

Create independent Maven consumer fixtures staged using Maven Invoker. Run Surefire and Failsafe with `forkCount=2` and `forkCount=4`, using enough overlapping test classes to demonstrate actual simultaneous forks. Evidence must include distinct process IDs/start instants, one PostgreSQL server/broker identity within a run, disjoint database/topic/group/transactional identities, and distinct Redis container IDs.

Run two independent builds simultaneously and assert different infrastructure owners. Include failed tests, graceful termination, forced worker termination and forced owner termination. Post-build verification must inspect reports for skips/failures and query Docker/database/broker state; an exit code alone is insufficient. Invoker supports isolated repositories, consumer project cloning and post-build scripts. [Invoker documentation](https://maven.apache.org/plugins/maven-invoker-plugin/usage.html).

## Consequences

This adds a Maven-distributed artifact and bootstrap configuration to independently consume and document. Maven session callbacks cannot guarantee cleanup after an operating-system hard kill. Cross-fork support remains unsupported until the consumer fixture matrix executes successfully and unresolved outcomes are accurately reported.
