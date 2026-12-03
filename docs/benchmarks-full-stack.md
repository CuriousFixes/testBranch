# Equivalent full-stack workload benchmarks

The opt-in EquivalentWorkloadBenchmark compares sequential integration work, full PostgreSQL/Kafka duplication, manually managed shared infrastructure and TestBranch. Every worker executes the same schema/version/seed setup, 100 committed database inserts, 100 Redis writes/read verification, and 10 transactional Kafka messages consumed with an independent group. Manual worker roles are non-superusers; all strategies use the exact same immutable provider image IDs.

Fresh-infrastructure trials create new containers with cached images and a warmed JVM. Warm-infrastructure trials reuse prepared servers/brokers; dedicated Redis instances are still allocated per parallel worker. Startup and warm-up work outside the measured trials are explicitly excluded. This does not measure cold image pulls/builds or cold JVM startup.

Timing trials disable Docker statistics sampling. Separate resource trials record observed container CPU percentage/memory, JVM CPU time, resource counts and observer overhead. Observed memory is not an absolute peak. Execution order is randomized with a reproducible seed. Raw rows must be retained; no general performance improvement is asserted.

The runner is implemented and compilation checked. Final isolated timing/resource trials and their uncertainty summaries are pending; earlier exploratory data using older configurations are not final qualification evidence.

After local installation and building the test classpath, run the test-scope main class `io.curiousfixes.testbranch.integration.EquivalentWorkloadBenchmark` with arguments: output CSV, trial count (at least 3), workers (2–4), and whether to sample resources. Use five timing trials and three resource trials for the qualification dataset. The output includes a companion file with exact image IDs.

Limit conclusions to the tested workload, worker count, machine and sample sizes. No JFR/async-profiler execution or production throughput claim is implied.
