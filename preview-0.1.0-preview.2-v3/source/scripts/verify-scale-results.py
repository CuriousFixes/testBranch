"""Require a complete benchmark matrix and consistent millisecond phase accounting."""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("csv", type=Path)
parser.add_argument("--trials", type=int, required=True)
parser.add_argument("--workers", type=int, required=True)
parser.add_argument("--size", choices=["SMALL", "MEDIUM", "LARGE"], required=True)
parser.add_argument("--measurement", choices=["smoke", "timing", "resources"], required=True)
args = parser.parse_args()
rows = list(csv.DictReader(args.csv.open(newline="")))
strategies = {"SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"}
expected = {(mode, strategy, str(trial)) for mode in ("fresh-infrastructure", "warm-infrastructure")
            for strategy in strategies for trial in range(1, args.trials + 1)}
seen = set()
for row in rows:
    key = (row["mode"], row["strategy"], row["trial"])
    assert key in expected and key not in seen, f"Unexpected/duplicate trial: {key}"
    seen.add(key)
    assert row["measurement"] == args.measurement and row["size"] == args.size
    assert int(row["workers"]) == args.workers
    assert row["status"] == "PASS" and not row["failure_class"] and not row.get("failure_phase") and int(row["owned_leaks"]) == 0
    phases = [float(row[name]) for name in ("provision_ms", "workload_ms", "cleanup_ms", "observer_overhead_ms")]
    assert all(math.isfinite(value) and value >= 0 for value in phases + [float(row["total_ms"]), float(row["jvm_cpu_ms"])])
    assert min(phases) >= 0 and float(row["total_ms"]) > 0
    assert abs(sum(phases) - float(row["total_ms"])) < 0.005, f"Phase accounting mismatch: {key}"
    if args.measurement != "timing":
        assert int(row["stats_samples"]) > 0 and int(row["max_observed_container_memory_bytes"]) > 0
        sample_path = args.csv.with_name(args.csv.name + "." + ("warm" if row["mode"].startswith("warm") else "fresh")
                                        + "." + row["strategy"] + "." + row["trial"] + ".docker.csv")
        observations = list(csv.DictReader(sample_path.open(newline="")))
        assert len(observations) == int(row["stats_samples"]), "Missing raw resource samples"
        assert max(int(item["memory_bytes"]) for item in observations) == int(row["max_observed_container_memory_bytes"])
        assert abs(max(float(item["cpu_percent"]) for item in observations) - float(row["max_observed_container_cpu_percent"])) < 0.0011
        assert max(int(item["owned_containers"]) for item in observations) == int(row["peak_owned_containers"])
        expected_peak = 3 if row["strategy"] == "SEQUENTIAL" else (3 * args.workers if row["strategy"] == "DUPLICATED" else args.workers + 2)
        assert int(row["peak_owned_containers"]) == expected_peak, "Expected complete owned infrastructure was not observed"
        assert all(math.isfinite(float(item["cpu_percent"])) and float(item["cpu_percent"]) >= 0
                   and int(item["memory_bytes"]) > 0 for item in observations)
        assert all(int(item["host_free_bytes"]) > 0 for item in observations)
    else:
        assert row["max_observed_container_memory_bytes"] == "NA" and int(row["stats_samples"]) == 0
assert seen == expected, f"Missing trials: {sorted(expected - seen)}"
assert args.measurement == "smoke" or args.trials >= 3, "Full qualification requires >=3 independent trials"
print(json.dumps({"complete": True, "rows": len(rows), "measurement": args.measurement,
                  "workers": args.workers, "size": args.size,
                  "csv_sha256": hashlib.sha256(args.csv.read_bytes()).hexdigest()}, indent=2))
