"""Render descriptive plots from a previously validated full-matrix summary."""
import argparse
import hashlib
import json
import platform
from pathlib import Path

import matplotlib
def require(condition, message):
    if not condition:
        raise ValueError(message)


matplotlib.use("Agg")
import matplotlib.pyplot as plt

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("summary", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
data = json.loads(args.summary.read_text(encoding="utf-8"))
require(data.get('complete') is True and type(data.get('groups')) is list and data['groups'], 'Missing completed benchmark groups')
args.output.mkdir(parents=True, exist_ok=True)
workers = sorted({g["workers"] for g in data["groups"]})
repetitions = {g["metrics"]["total_ms"]["n"] for g in data["groups"]}
require(len(repetitions) == 1, 'Qualification contract failed at plot-scale-results.py:21')
repetitions = repetitions.pop()
require(repetitions >= 3, 'Qualification contract failed at plot-scale-results.py:23')
strategies = ("SEQUENTIAL", "DUPLICATED", "MANUAL_SHARED", "TESTBRANCH")
labels = ("Sequential", "Duplicated", "Manual sharing", "TestBranch")
colors = ("#64748b", "#d55e00", "#0072b2", "#009e73")
markers = ("s", "^", "o", "D")
sizes = ("SMALL", "MEDIUM", "LARGE")
modes = ("fresh-infrastructure", "warm-infrastructure")
lookup = {}
for group in data["groups"]:
    key = tuple(group[k] for k in ("workers", "size", "measurement", "mode", "strategy"))
    require(key not in lookup, 'Qualification contract failed at plot-scale-results.py:33')
    lookup[key] = group["metrics"]


def style(axis):
    axis.set_xscale("log", base=2)
    axis.set_xticks(workers, labels=[str(n) for n in workers])
    axis.set_ylim(bottom=0)
    axis.grid(axis="y", color="#dbe2ea", linewidth=0.7)
    axis.spines[["top", "right"]].set_visible(False)
    axis.tick_params(labelsize=9)
    axis.set_xlabel("Workers (threads in one JVM)", fontsize=9)


artifacts = []


def save(figure, name):
    for extension in ("png", "svg"):
        path = args.output / f"{name}.{extension}"
        figure.savefig(path, dpi=160, facecolor="white")
        if extension == "svg":
            path.write_text(path.read_text(encoding="utf-8"), encoding="utf-8", newline="\n")
        artifacts.append({"file": path.name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest()})
    plt.close(figure)


figure, axes = plt.subplots(3, 2, figsize=(12, 10))
for row, size in enumerate(sizes):
    for column, mode in enumerate(modes):
        axis = axes[row, column]
        for strategy, label, color, marker in zip(strategies, labels, colors, markers):
            values = [lookup[n, size, "timing", mode, strategy]["total_ms"] for n in workers]
            require(all((v['n'] >= 3 for v in values)), 'Qualification contract failed at plot-scale-results.py:66')
            axis.errorbar(workers, [v["mean"] / 1000 for v in values],
                          yerr=[v["sampleSd"] / 1000 for v in values],
                          color=color, marker=marker, label=label, capsize=3, linewidth=1.5, markersize=5)
        axis.set_title(f"{size.title()} — {'fresh' if column == 0 else 'warm'} infrastructure", fontsize=11)
        axis.set_ylabel("Elapsed time (seconds)", fontsize=9)
        style(axis)
figure.suptitle("Synthetic Spring/Flyway workloads: observed timing trials", fontsize=15, y=0.985)
figure.text(0.5, 0.947, f"Mean ± sample SD; {repetitions} owner repetitions per point in one JVM. Direct providers; serial infrastructure startup.", ha="center", fontsize=9)
figure.legend(*axes[0, 0].get_legend_handles_labels(), loc="lower center", bbox_to_anchor=(0.5, 0.055), ncol=4, frameon=False)
figure.text(0.5, 0.025, "Warm excludes owner setup/warmup/final teardown. Workers are not Maven forks. No independent-process confidence interval or general speedup inference.", ha="center", fontsize=8)
figure.subplots_adjust(top=0.9, bottom=0.15, left=0.08, right=0.98, hspace=0.43, wspace=0.23)
save(figure, "timing")

figure, axes = plt.subplots(3, 1, figsize=(10, 10))
for axis, size in zip(axes, sizes):
    for strategy, label, color, marker in zip(strategies, labels, colors, markers):
        values = [max(lookup[n, size, "resources", mode, strategy]["max_observed_container_memory_bytes"]["max"]
                      for mode in modes) / 1024 ** 2 for n in workers]
        axis.plot(workers, values, color=color, marker=marker, label=label, linewidth=1.5, markersize=5)
    axis.set_title(size.title(), fontsize=11)
    axis.set_ylabel("Observed container memory (MiB)", fontsize=9)
    style(axis)
figure.suptitle("Maximum observed provider-container memory", fontsize=15, y=0.985)
figure.text(0.5, 0.95, f"Maximum across {repetitions} fresh and {repetitions} warm resource trials per point; a separate pass from timing.", ha="center", fontsize=9)
figure.legend(*axes[0].get_legend_handles_labels(), loc="lower center", bbox_to_anchor=(0.5, 0.055), ncol=4, frameon=False)
figure.text(0.5, 0.025, "Point samples exclude JVM/daemon/Ryuk memory and unsampled cleanup peaks. These values are not true peak memory or host capacity proofs.", ha="center", fontsize=8)
figure.subplots_adjust(top=0.9, bottom=0.15, left=0.11, right=0.98, hspace=0.47)
save(figure, "memory")

(args.output / "plot-provenance.json").write_text(json.dumps({
    "matplotlibVersion": matplotlib.__version__, "pythonVersion": platform.python_version(),
    "run": data["run"], "commit": data["commit"],
    "plotScriptSha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
    "summarySha256": hashlib.sha256(args.summary.read_bytes()).hexdigest(), "artifacts": artifacts,
    "limits": data["limits"]}, indent=2) + "\n", encoding="utf-8", newline="\n")
print(json.dumps({"plots": len(artifacts), "matplotlib": matplotlib.__version__}))
