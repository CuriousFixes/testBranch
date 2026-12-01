# PostgreSQL Provisioning Benchmark

## Hardware

- OS: Windows 11 amd64
- Logical processors: 16
- Docker Desktop: Linux/WSL2 engine
- Docker-reported memory: 7.41 GiB
- Java benchmark Maven JVM max heap: 3920 MiB

## Scenario

One run of `PostgreSqlProvisioningBenchmark` on December 1, 2026.

- `sequential-clones`: one worker database cloned and cleaned at a time.
- `separate-containers`: one PostgreSQL container started per worker, then stopped.
- `parallel-clones`: worker databases provisioned and cleaned concurrently.

| Scenario | Workers | Provision ms | Total ms | Cleanup ms | JVM max heap MiB |
|---|---:|---:|---:|---:|---:|
| sequential-clones | 1 | 2970 | 3278 | 307 | 3920 |
| separate-containers | 1 | 1842 | 2231 | 389 | 3920 |
| parallel-clones | 1 | 2088 | 2210 | 122 | 3920 |
| sequential-clones | 2 | 1897 | 2397 | 499 | 3920 |
| separate-containers | 2 | 3639 | 4488 | 848 | 3920 |
| parallel-clones | 2 | 2109 | 2273 | 163 | 3920 |
| sequential-clones | 4 | 1913 | 2843 | 929 | 3920 |
| separate-containers | 4 | 7364 | 9222 | 1857 | 3920 |
| parallel-clones | 4 | 2742 | 3009 | 266 | 3920 |
| sequential-clones | 8 | 2576 | 4320 | 1743 | 3920 |
| separate-containers | 8 | 14906 | 18363 | 3456 | 3920 |
| parallel-clones | 8 | 2210 | 2699 | 489 | 3920 |

## Reproduction

```powershell
$env:DOCKER_HOST='npipe:////./pipe/docker_engine_linux'
$env:TESTCONTAINERS_RYUK_DISABLED='true'
mvn -q -pl examples/postgres-java -am compile
mvn -q -f examples/postgres-java/pom.xml exec:java '-Dexec.mainClass=io.curiousfixes.testbranch.example.PostgreSqlProvisioningBenchmark' '-Dapi.version=1.44'
```

## Independent Audit Limits

- These are single-run wall-clock provisioning smoke measurements, not statistical benchmarks.
- Separate PostgreSQL containers were not initialized with the same schema and seed workload in this run.
- Cold and warm starts were not separated.
- No repeated trials or confidence intervals were collected.
- Docker/container memory and CPU usage were not sampled in this run.
- The JVM max heap is reported but is not peak resident memory.
- Container startup and image-cache state affect all reported values.
