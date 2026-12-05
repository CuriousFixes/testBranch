# Experimental ownership and coordination increment

Unpublished 0.1.0-SNAPSHOT; classification remains EXPERIMENTAL.

- Replaced name-derived Kafka ownership with opaque reservations and creation-confirmed immutable topic IDs; retained ambiguous outcomes and cleanup retries.
- Retained Redis connection/client/container cleanup stages and core compensation handles after failures.
- Hardened the loopback coordinator with strict maintained JSON, bounded input/work, private run storage, idempotent lifecycle and baseline fingerprints.
- Added real Maven core-extension ownership across Surefire/Failsafe forks, independent concurrent consumers and expected failure/termination cases.
- Added combined Spring/JUnit environments with JPA/Flyway/Liquibase, Kafka transactions/listeners, Redis and destruction ordering.
- Remediated dependency/image findings; packaged patched defaults build to immutable image IDs and bind provider ports to loopback.
- Added vulnerability gates, retained qualification reports, artifact profiles and repeated equivalent-workload measurement tooling.

See PRODUCT_QUALIFICATION.md for executed evidence and KNOWN_LIMITATIONS.md for unsupported/unqualified scope. No Maven Central publication is authorized or performed.
