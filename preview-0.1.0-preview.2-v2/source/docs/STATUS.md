# Milestone status

**EXPERIMENTAL: ownership corrections, real Maven coordination and combined Spring environments.**

December 3, 2026. Windows and Linux verification passed all 11 reactor projects: 24 Surefire and 66 Failsafe tests, zero failures/errors/skips, plus 10 independent Invoker scenarios. The standalone reference application passed 9 additional tests, including executable-JAR startup, on both platforms. Delivery candidate b698b99 passed expanded Maven CI 47162504668 and security CI 47162505481. Exact source/run references are maintained in [PRODUCT_QUALIFICATION.md](PRODUCT_QUALIFICATION.md).

Implemented: PostgreSQL clones/roles; Kafka immutable-topic ownership and cleanup retries; dedicated Redis ownership/timeouts; retained core compensation ledgers; private loopback coordinator with strict JSON and baseline validation; Maven core extension and actual fork consumers; combined JPA/Flyway/Liquibase, Spring Kafka and Redis fixtures; patched immutable default images and vulnerability workflows.

Local installation generated 24 binary/source/Javadoc artifacts across eight library modules. All 64 benchmark trials completed with committed raw data and uncertainty; measurements do not establish a general speedup. OSV scanned 194 reactor packages and 130 independent-application packages with zero vulnerable packages; all four exact local images have zero Trivy findings. The delivery adds independent-application CI and extends SBOM/CodeQL compilation to that application.

Remaining boundaries: unsupported Kafka ACL/Redis Cluster modes, explicit rather than automatic SIGKILL recovery, incomplete PostgreSQL/Kafka network-fault matrices, unexecuted formal/mutation tools, limited benchmark generalization and unauthorized Maven Central publication.

Use the verification commands in AGENTS.md. scripts/summarize-test-reports.py rejects missing expected module/report-kind pairs, stale reports and report-listed skips/failures/errors, and keeps expected Invoker failures separate. Individual suite totals must also be reviewed against the complete reactor run.
