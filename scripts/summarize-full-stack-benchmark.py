"""Validate completed qualification trials and summarize timing trial samples."""
import csv
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path

def require(condition, message):
    if not condition:
        raise ValueError(message)


timing, resources = (Path(value) for value in sys.argv[1:3])
groups = defaultdict(list)
resource_groups = defaultdict(list)
strategies = {"SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"}
modes = {"fresh-infrastructure", "warm-infrastructure"}
for path, destination, measurement, trials in (
    (timing, groups, "timing", 5), (resources, resource_groups, "resources", 3)
):
    require(0 < path.stat().st_size <= 16777216, 'Empty or oversized benchmark summary input')
    with path.open(newline="", encoding="utf-8") as source:
        reader = csv.DictReader(source)
        require(reader.fieldnames is not None and len(reader.fieldnames) == len(set(reader.fieldnames)), 'Missing or duplicate summary columns')
        rows = list(reader)
    require(all(None not in row and all(value is not None for value in row.values()) for row in rows), 'Malformed summary row')
    require(len(rows) == len(strategies) * len(modes) * trials, (path, len(rows)))
    for row in rows:
        require(row['measurement'] == measurement and int(row['workers']) == 2, 'Qualification contract failed at summarize-full-stack-benchmark.py:21')
        require(row['mode'] in modes and row['strategy'] in strategies, 'Qualification contract failed at summarize-full-stack-benchmark.py:22')
        for key in ("provision_ms", "workload_ms", "cleanup_ms", "total_ms", "jvm_cpu_ms"):
            require(math.isfinite(float(row[key])) and float(row[key]) >= 0, (path, key))
        overhead = float(row['observer_overhead_ms'])
        require(math.isfinite(overhead) and overhead >= 0 and float(row['total_ms']) > 0, 'Invalid elapsed/sampling time')
        require(abs(sum(float(row[key]) for key in ('provision_ms', 'workload_ms', 'cleanup_ms')) + overhead - float(row['total_ms'])) < 0.005, 'Inconsistent phase accounting')
        if {'status', 'failure_class', 'owned_leaks'} & row.keys():
            require(row.get('status') == 'PASS' and row.get('failure_class') == '' and row.get('failure_phase', '') == '' and row.get('owned_leaks') == '0', 'Failed or leaking benchmark trial')
        if measurement == "timing":
            require(int(row['stats_samples']) == 0, 'Qualification contract failed at summarize-full-stack-benchmark.py:26')
        else:
            require(int(row['stats_samples']) > 0, 'Qualification contract failed at summarize-full-stack-benchmark.py:28')
            require(math.isfinite(float(row['max_observed_container_cpu_percent'])) and float(row['max_observed_container_cpu_percent']) >= 0
                    and int(row['max_observed_container_memory_bytes']) > 0 and int(row['peak_owned_containers']) > 0, 'Invalid observed resource measurement')
        destination[row["mode"], row["strategy"]].append(row)
    for rows in destination.values():
        require(len(rows) == trials, 'Qualification contract failed at summarize-full-stack-benchmark.py:31')
        require({int(row['trial']) for row in rows} == set(range(1, trials + 1)), 'Qualification contract failed at summarize-full-stack-benchmark.py:32')

print("| Infrastructure | Strategy | Total seconds, mean ± 95% CI | Provision s | Workload s | Cleanup s | JVM CPU s |")
print("|---|---|---:|---:|---:|---:|---:|")
for mode in sorted(modes):
    for strategy in ("SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"):
        rows = groups[mode, strategy]
        total = [float(row["total_ms"]) / 1000 for row in rows]
        # Nominal two-sided Student t interval, df=4, five trial observations.
        interval = 2.776445105 * statistics.stdev(total) / math.sqrt(len(total))
        means = [statistics.mean(float(row[key]) / 1000 for row in rows)
                 for key in ("provision_ms", "workload_ms", "cleanup_ms", "jvm_cpu_ms")]
        print(f"| {mode} | {strategy} | {statistics.mean(total):.3f} ± {interval:.3f} | "
              + " | ".join(f"{value:.3f}" for value in means) + " |")

print("\n| Infrastructure | Strategy | Max observed CPU % | Max observed memory MiB | Max owned containers | Mean explicit sampling overhead s |")
print("|---|---|---:|---:|---:|---:|")
for mode in sorted(modes):
    for strategy in ("SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"):
        rows = resource_groups[mode, strategy]
        cpu = max(float(row["max_observed_container_cpu_percent"]) for row in rows)
        memory = max(int(row["max_observed_container_memory_bytes"]) for row in rows) / 1024**2
        count = max(int(row["peak_owned_containers"]) for row in rows)
        overhead = statistics.mean(float(row["observer_overhead_ms"]) / 1000 for row in rows)
        print(f"| {mode} | {strategy} | {cpu:.2f} | {memory:.1f} | {count} | {overhead:.3f} |")
