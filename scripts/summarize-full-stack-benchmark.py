"""Validate completed qualification trials and summarize independent timing samples."""
import csv
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path

timing, resources = (Path(value) for value in sys.argv[1:3])
groups = defaultdict(list)
resource_groups = defaultdict(list)
strategies = {"SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"}
modes = {"fresh-infrastructure", "warm-infrastructure"}
for path, destination, measurement, trials in (
    (timing, groups, "timing", 5), (resources, resource_groups, "resources", 3)
):
    with path.open(newline="", encoding="utf-8") as source:
        rows = list(csv.DictReader(source))
    assert len(rows) == len(strategies) * len(modes) * trials, (path, len(rows))
    for row in rows:
        assert row["measurement"] == measurement and int(row["workers"]) == 2
        assert row["mode"] in modes and row["strategy"] in strategies
        for key in ("provision_ms", "workload_ms", "cleanup_ms", "total_ms", "jvm_cpu_ms"):
            assert math.isfinite(float(row[key])) and float(row[key]) >= 0, (path, key)
        if measurement == "timing":
            assert int(row["stats_samples"]) == 0
        else:
            assert int(row["stats_samples"]) > 0
        destination[row["mode"], row["strategy"]].append(row)
    for rows in destination.values():
        assert len(rows) == trials
        assert {int(row["trial"]) for row in rows} == set(range(1, trials + 1))

print("| Infrastructure | Strategy | Total seconds, mean ± 95% CI | Provision s | Workload s | Cleanup s | JVM CPU s |")
print("|---|---|---:|---:|---:|---:|---:|")
for mode in sorted(modes):
    for strategy in ("SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"):
        rows = groups[mode, strategy]
        total = [float(row["total_ms"]) / 1000 for row in rows]
        # Two-sided Student t, df=4, five independent trial observations.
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
