"""Require a complete benchmark matrix and consistent millisecond phase accounting."""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path

def require(condition, message):
    if not condition:
        raise ValueError(message)


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("csv", type=Path)
parser.add_argument("--trials", type=int, required=True)
parser.add_argument("--workers", type=int, required=True)
parser.add_argument("--size", choices=["SMALL", "MEDIUM", "LARGE"], required=True)
parser.add_argument("--measurement", choices=["smoke", "timing", "resources"], required=True)
args = parser.parse_args()
require(args.trials >= 1 and args.workers in (1, 2, 4, 8), "Invalid repetition/worker qualification bounds")
require(0 < args.csv.stat().st_size <= 16777216, "Empty or oversized benchmark input")
with args.csv.open(newline="", encoding="utf-8") as source:
    reader = csv.DictReader(source)
    require(reader.fieldnames is not None and len(reader.fieldnames) == len(set(reader.fieldnames)), "Missing or duplicate benchmark columns")
    rows = list(reader)
require(rows and all(None not in row and all(value is not None for value in row.values()) for row in rows), "Empty or malformed benchmark rows")
strategies = {"SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"}
expected = {(mode, strategy, str(trial)) for mode in ("fresh-infrastructure", "warm-infrastructure")
            for strategy in strategies for trial in range(1, args.trials + 1)}
seen = set()
for row in rows:
    key = (row["mode"], row["strategy"], row["trial"])
    require(key in expected and key not in seen, f'Unexpected/duplicate trial: {key}')
    seen.add(key)
    require(row['measurement'] == args.measurement and row['size'] == args.size, 'Qualification contract failed at verify-scale-results.py:25')
    require(int(row['workers']) == args.workers, 'Qualification contract failed at verify-scale-results.py:26')
    require(row['status'] == 'PASS' and (not row['failure_class']) and (not row.get('failure_phase')) and (int(row['owned_leaks']) == 0), 'Qualification contract failed at verify-scale-results.py:27')
    phases = [float(row[name]) for name in ("provision_ms", "workload_ms", "cleanup_ms", "observer_overhead_ms")]
    require(all((math.isfinite(value) and value >= 0 for value in phases + [float(row['total_ms']), float(row['jvm_cpu_ms'])])), 'Qualification contract failed at verify-scale-results.py:29')
    require(min(phases) >= 0 and float(row['total_ms']) > 0, 'Qualification contract failed at verify-scale-results.py:30')
    require(abs(sum(phases) - float(row['total_ms'])) < 0.005, f'Phase accounting mismatch: {key}')
    if args.measurement != "timing":
        require(int(row['stats_samples']) > 0 and int(row['max_observed_container_memory_bytes']) > 0, 'Qualification contract failed at verify-scale-results.py:33')
        sample_path = args.csv.with_name(args.csv.name + "." + ("warm" if row["mode"].startswith("warm") else "fresh")
                                        + "." + row["strategy"] + "." + row["trial"] + ".docker.csv")
        require(0 < sample_path.stat().st_size <= 16777216, "Empty or oversized resource observations")
        with sample_path.open(newline="", encoding="utf-8") as source:
            observations = list(csv.DictReader(source))
        require(len(observations) == int(row['stats_samples']), 'Missing raw resource samples')
        require(max((int(item['memory_bytes']) for item in observations)) == int(row['max_observed_container_memory_bytes']), 'Qualification contract failed at verify-scale-results.py:38')
        require(abs(max((float(item['cpu_percent']) for item in observations)) - float(row['max_observed_container_cpu_percent'])) < 0.0011, 'Qualification contract failed at verify-scale-results.py:39')
        require(max((int(item['owned_containers']) for item in observations)) == int(row['peak_owned_containers']), 'Qualification contract failed at verify-scale-results.py:40')
        expected_peak = 3 if row["strategy"] == "SEQUENTIAL" else (3 * args.workers if row["strategy"] == "DUPLICATED" else args.workers + 2)
        require(int(row['peak_owned_containers']) == expected_peak, 'Expected complete owned infrastructure was not observed')
        require(all((math.isfinite(float(item['cpu_percent'])) and float(item['cpu_percent']) >= 0 and (int(item['memory_bytes']) > 0) for item in observations)), 'Qualification contract failed at verify-scale-results.py:43')
        require(all((int(item['host_free_bytes']) > 0 for item in observations)), 'Qualification contract failed at verify-scale-results.py:45')
    else:
        require(row['max_observed_container_memory_bytes'] == 'NA' and int(row['stats_samples']) == 0, 'Qualification contract failed at verify-scale-results.py:47')
require(seen == expected, f'Missing trials: {sorted(expected - seen)}')
require(args.measurement == 'smoke' or args.trials >= 3, 'Full qualification requires >=3 independent trials')
print(json.dumps({"complete": True, "rows": len(rows), "measurement": args.measurement,
                  "workers": args.workers, "size": args.size,
                  "csv_sha256": hashlib.sha256(args.csv.read_bytes()).hexdigest()}, indent=2))
