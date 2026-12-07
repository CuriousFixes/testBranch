"""Validate and describe a downloaded full matrix; never pool failed/smoke attempts."""
import argparse
import csv
import hashlib
import json
import statistics
import subprocess
import sys
from pathlib import Path

def require(condition, message):
    if not condition:
        raise ValueError(message)


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("artifacts", type=Path)
parser.add_argument("output", type=Path)
parser.add_argument("--run", type=int, required=True)
parser.add_argument("--commit", required=True)
parser.add_argument("--workers", default="1,2,4,8")
parser.add_argument("--trials", type=int, default=3)
args = parser.parse_args()
require(args.trials >= 3, 'Qualification contract failed at summarize-scale-matrix.py:19')
validator = Path(__file__).with_name("verify-scale-results.py")
groups, reports = [], []


def describe(values):
    return {"n": len(values), "mean": statistics.mean(values),
            "sampleSd": statistics.stdev(values), "median": statistics.median(values),
            "min": min(values), "max": max(values)}


for workers in map(int, args.workers.split(",")):
    for size in ("SMALL", "MEDIUM", "LARGE"):
        case = args.artifacts / f"scale-{workers}-{size}-full"
        for measurement in ("timing", "resources"):
            source = case / f"{measurement}.csv"
            result = subprocess.run([sys.executable, str(validator), str(source),
                                     "--trials", str(args.trials), "--workers", str(workers),
                                     "--size", size, "--measurement", measurement],
                                    check=True, capture_output=True, text=True)
            reports.append({"case": case.name, **json.loads(result.stdout)})
            rows = list(csv.DictReader(source.open(newline="")))
            for mode in ("fresh-infrastructure", "warm-infrastructure"):
                for strategy in ("SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH"):
                    selected = [r for r in rows if r["mode"] == mode and r["strategy"] == strategy]
                    require(len(selected) == args.trials, 'Qualification contract failed at summarize-scale-matrix.py:44')
                    metrics = ("total_ms", "provision_ms", "workload_ms", "cleanup_ms", "jvm_cpu_ms")
                    if measurement == "resources":
                        metrics += ("max_observed_container_memory_bytes", "max_observed_container_cpu_percent",
                                    "observer_overhead_ms")
                    groups.append({"workers": workers, "size": size, "measurement": measurement,
                                   "mode": mode, "strategy": strategy,
                                   "metrics": {m: describe([float(r[m]) for r in selected]) for m in metrics}})

# Hash raw samples and environment identities as well as validated summary CSVs.
raw = {str(p.relative_to(args.artifacts)): hashlib.sha256(p.read_bytes()).hexdigest()
       for case in sorted(args.artifacts.glob("scale-*-full")) for p in sorted(case.iterdir())
       if p.is_file() and (p.suffix in (".csv", ".properties") or p.name == "docker-environment.json")}
summary = {"complete": True, "run": args.run, "commit": args.commit,
           "validatorSha256": hashlib.sha256(validator.read_bytes()).hexdigest(),
           "summaryScriptSha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
           "rows": sum(r["rows"] for r in reports), "validatedReports": reports,
           "groups": groups, "rawSha256": raw,
           "limits": ["Synthetic Spring/Flyway workloads; workers are threads, not Maven forks",
                      "Fresh modes precede warm modes; JIT/cache history is shared",
                      "Repetitions recreate owners in one JVM; sample SD is descriptive, not an independent-process confidence interval",
                      "Timing and resource passes are separate; observed container maxima exclude unsampled cleanup/JVM/daemon memory",
                      "Results apply to these exact environments and suite sizes; no general speedup claim"]}
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8", newline="\n")
print(json.dumps({"complete": True, "rows": summary["rows"], "groups": len(groups)}))
