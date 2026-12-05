# Equivalent full-stack workload benchmarks

Classification: **EXPERIMENTAL**. Executed December 3, 2026 against benchmark source `b32e9a1e7fa284b7ba457bc302342ee898ec4a15`.

## Workload and strategies

Each trial runs two workers. Each worker uses the same schema/migration marker and verifies seed state, commits 100 database inserts, performs 100 Redis writes and a read verification, and produces/consumes 10 transactional Kafka messages with an independent group. The schema/version/seed are equivalent across strategies; TestBranch prepares/clones its template while manual strategies execute the schema for each database. This measures direct integration clients, not Spring context startup or production throughput.

| Strategy | Infrastructure and execution |
|---|---|
| SEQUENTIAL | One PostgreSQL/Kafka/Redis stack; isolated worker databases/topics, sequential workloads and Redis reset |
| DUPLICATED | PostgreSQL, Kafka and dedicated Redis per worker; parallel workloads |
| MANUAL_SHARED | Manually created databases/non-superuser roles and topics on shared PostgreSQL/Kafka, dedicated Redis per worker; parallel workloads |
| TESTBRANCH | Library-managed clone/role, topic/group/transaction identities and dedicated Redis; parallel workloads |

All strategies use the same immutable provider image IDs. Fresh-infrastructure trials create new containers with cached images and a warmed JVM. Warm-infrastructure trials reuse prepared servers/brokers; parallel workers still receive new dedicated Redis containers. Startup/template preparation and workload warm-up excluded from warm measurements are explicit. Cold image pulls/builds and cold JVM startup are not measured.

## Machine and method

Windows 11, AMD Ryzen 7 8845HS (8 cores/16 logical processors), approximately 16 GB host RAM; Docker Desktop Linux engine 29.9.3 on WSL2, approximately 7.41 GiB Docker memory and 16 reported CPUs. Java 21.0.9.0, `-Xmx512m`. [Host metadata](benchmark-data/2026-12-03/host.json).

Five timing trials per strategy/mode run with Docker statistics disabled: 40 rows. Three separate resource trials per strategy/mode sample Docker CPU/memory: 24 rows. Strategy order is shuffled using seed `4300 + trial`. All timing trials precede resource trials. No other integration tests/builds run locally during sampling; an unrelated idle flagd UI container remains present.

Warm owners for all four strategies remain prepared during that mode; inactive owners remain idle. Resource samples target only the active harness's owned containers, not total host memory/CPU. This is a single developer machine without CPU isolation or thermal/background-load controls.

Timing intervals are nominal two-sided Student t intervals for the mean, five observations and four degrees of freedom. They do not establish independence, account for shared-host/time correlation, or establish a population-wide speedup. Resource values are maxima observed across the three resource trials; memory is not an absolute peak. CPU is summed Docker percent across sampled owned containers and may exceed 100. JVM CPU is separate from container/child-process CPU.

Explicit sampling pauses are recorded separately. Concurrent background sampling has additional cost that is not isolated by that column. Resource-trial timings must not be substituted for timing-only results.

Docker sampling begins after the harness creates its initial servers/brokers, then observes worker provisioning, workload and cleanup. Initial server/broker startup CPU and memory are outside those samples. Total wall time and JVM CPU for fresh trials do include harness construction. Read resource maxima within this narrower sampling window.

## Results

Raw data: [40 timing rows](benchmark-data/2026-12-03/timing.csv), [24 resource rows](benchmark-data/2026-12-03/resources.csv), [timing images](benchmark-data/2026-12-03/timing.images.properties), [resource images](benchmark-data/2026-12-03/resources.images.properties). Both programs used identical image IDs, matching the local security scan targets.

| Infrastructure | Strategy | Total seconds, mean ± 95% CI | Provision s | Workload s | Cleanup s | JVM CPU s |
|---|---|---:|---:|---:|---:|---:|
| fresh-infrastructure | SEQUENTIAL | 11.169 ± 0.715 | 6.836 | 2.814 | 1.519 | 0.684 |
| fresh-infrastructure | DUPLICATED | 19.177 ± 1.570 | 14.028 | 2.111 | 3.038 | 1.084 |
| fresh-infrastructure | MANUAL_SHARED | 11.658 ± 0.438 | 7.628 | 1.951 | 2.080 | 1.012 |
| fresh-infrastructure | TESTBRANCH | 12.063 ± 0.671 | 7.914 | 1.993 | 2.156 | 1.300 |
| warm-infrastructure | SEQUENTIAL | 2.208 ± 0.105 | 0.319 | 1.735 | 0.154 | 0.362 |
| warm-infrastructure | DUPLICATED | 3.001 ± 0.117 | 1.119 | 0.856 | 1.026 | 0.359 |
| warm-infrastructure | MANUAL_SHARED | 3.050 ± 0.314 | 1.135 | 0.823 | 1.092 | 0.359 |
| warm-infrastructure | TESTBRANCH | 3.566 ± 0.678 | 1.599 | 0.847 | 1.120 | 0.591 |

| Infrastructure | Strategy | Max observed CPU % | Max observed memory MiB | Max owned containers | Mean explicit sampling overhead s |
|---|---|---:|---:|---:|---:|
| fresh-infrastructure | SEQUENTIAL | 154.21 | 397.9 | 3 | 4.321 |
| fresh-infrastructure | DUPLICATED | 289.05 | 761.6 | 6 | 5.219 |
| fresh-infrastructure | MANUAL_SHARED | 98.14 | 416.3 | 4 | 5.955 |
| fresh-infrastructure | TESTBRANCH | 216.34 | 439.0 | 4 | 5.400 |
| warm-infrastructure | SEQUENTIAL | 35.41 | 391.3 | 3 | 3.634 |
| warm-infrastructure | DUPLICATED | 18.67 | 767.6 | 6 | 6.716 |
| warm-infrastructure | MANUAL_SHARED | 4.26 | 405.2 | 4 | 6.835 |
| warm-infrastructure | TESTBRANCH | 21.27 | 406.3 | 4 | 6.298 |

For this small workload, sequential execution has the lowest mean total time in both modes. TestBranch does not outperform the manual shared setup in these samples. Fresh TestBranch mean total time is lower than full duplication, with four owned containers rather than six; warm TestBranch has the highest mean among these strategies. These results support an explicit ownership/resource tradeoff, not a general speedup claim.


## Reproduction and scope

Install the reactor locally, compile integration test sources and build their test-scope classpath. Invoke `io.curiousfixes.testbranch.integration.EquivalentWorkloadBenchmark` with output CSV, trial count, worker count and resource-sampling flag. The executed argument sets are `timing.csv 5 2 false` and `resources.csv 3 2 true`; Windows classpaths use a semicolon separator. Pass `-Dapi.version=1.44` for this Docker/Testcontainers configuration.

The [runner source](../testbranch-integration-tests/src/test/java/io/curiousfixes/testbranch/integration/EquivalentWorkloadBenchmark.java) records provisioning, workload, cleanup and total wall time, JVM CPU, owned resource counts and separate resource observations. Each CSV has a companion exact-image file. Generate these tables using `python scripts/summarize-full-stack-benchmark.py timing.csv resources.csv`.

Conclusions apply only to this workload, two workers, machine and sample sizes. No JFR/async-profiler execution or general performance improvement is claimed.
