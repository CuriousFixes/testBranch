"""Run bounded TLC models and require intended counterexamples in negative controls."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

def require(condition, message):
    if not condition:
        raise ValueError(message)


parser = argparse.ArgumentParser()
parser.add_argument("--jar", type=Path, required=True)
parser.add_argument("--output", type=Path, default=Path(".audit/tlc"))
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
models = root / "qualification/models"
output = args.output.resolve()
output.mkdir(parents=True, exist_ok=True)
jar = args.jar.resolve()
expected_hash = "936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"
require(hashlib.sha256(jar.read_bytes()).hexdigest() == expected_hash, 'Unexpected TLC binary')
cases = [
    ("coordinator", "CoordinatorOwnership", None, None),
    ("ledger", "ResourceLedger", None, None),
    ("bad-release", "CoordinatorOwnership", "AllowBadRelease", "NoUnauthorizedRelease"),
    ("late-publication", "CoordinatorOwnership", "AllowLatePublish", "NoPublicationAfterShutdown"),
    ("stale-identity", "CoordinatorOwnership", "AllowStaleReserve", "SingleIdentity"),
    ("lost-coordinator-handle", "CoordinatorOwnership", "DropFailedHandle", "PreserveUnresolved"),
    ("lost-ledger-handle", "ResourceLedger", "DropFailedHandle", "RetainFailedHandles"),
    ("repeated-successful-cleanup", "ResourceLedger", "RepeatReleasedCleanup", "SuccessfulCloseOnce"),
]
results = []
for label, module, toggle, violated in cases:
    config = (models / (module + ".cfg")).read_text()
    if toggle:
        require(toggle + ' = FALSE' in config, 'Qualification contract failed at check-ownership-models.py:34')
        config = config.replace(toggle + " = FALSE", toggle + " = TRUE")
    directory = output / label
    directory.mkdir(exist_ok=True)
    config_path = directory / (module + ".cfg")
    config_path.write_text(config, encoding="utf-8")
    command = ["java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "-cp", str(jar), "tlc2.TLC",
               "-workers", "2", "-seed", "959", "-fp", "0", "-coverage", "1",
               "-config", str(config_path), "-metadir", str(directory / "states"), module]
    log = directory / "tlc.log"
    with log.open("wb") as stream:
        process = subprocess.run(command, cwd=models, stdout=stream, stderr=subprocess.STDOUT, timeout=180)
    text = log.read_text(encoding="utf-8", errors="replace")
    if violated:
        passed = process.returncode != 0 and f"Invariant {violated} is violated" in text
    else:
        passed = process.returncode == 0 and "Model checking completed. No error has been found." in text
    counts = re.search(r"([\d,]+) states generated, ([\d,]+) distinct states found", text)
    result = dict(case=label, model=module, passed=passed, exit_code=process.returncode,
                  expected_counterexample=violated, log_sha256=hashlib.sha256(log.read_bytes()).hexdigest(),
                  states_generated=int(counts[1].replace(",", "")) if counts else None,
                  distinct_states=int(counts[2].replace(",", "")) if counts else None)
    results.append(result)
    print(json.dumps(result), flush=True)
    (output / "summary.json").write_text(json.dumps(dict(tlc_sha256=expected_hash, cases=results), indent=2) + "\n", encoding="utf-8")
    if not passed:
        print(text[-10000:])
        raise SystemExit(1)
