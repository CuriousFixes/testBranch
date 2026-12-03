"""Check root reactor reports separately from deliberately failing Invoker consumers."""
import json
import pathlib
import sys
import xml.etree.ElementTree as ET

root = pathlib.Path(__file__).resolve().parents[1]
expected = {
    "testbranch-core", "testbranch-postgres", "testbranch-kafka", "testbranch-redis",
    "testbranch-coordinator", "testbranch-junit5", "testbranch-spring-boot", "testbranch-integration-tests",
}
totals = {kind: dict(tests=0, failures=0, errors=0, skipped=0, suites=0) for kind in ("surefire", "failsafe")}
modules = set()
core_reports = list((root / "testbranch-core/target/surefire-reports").glob("TEST-*.xml"))
fresh_after = min((file.stat().st_mtime for file in core_reports), default=float("inf")) - 2
stale = []
for file in root.rglob("TEST-*.xml"):
    relative = file.relative_to(root).as_posix()
    if relative.startswith("examples/full-stack-spring/"):
        continue  # Independent consumption is reported separately from the root reactor.
    if "/target/it/" in relative or "/target/it-repository/" in relative:
        continue
    kind = next((name for name in totals if file.parent.name == f"{name}-reports"), None)
    if not kind:
        continue
    if file.stat().st_mtime < fresh_after:
        stale.append(relative)
        continue
    suite = ET.parse(file).getroot()
    modules.add(file.relative_to(root).parts[0])
    totals[kind]["suites"] += 1
    for key in ("tests", "failures", "errors", "skipped"):
        totals[kind][key] += int(suite.get(key, "0"))
missing = sorted(expected - modules)
result = {"root_reactor": totals, "missing_modules": missing, "stale_reports": stale,
          "note": "Invoker consumer failures/crashes are separate expected qualification scenarios."}
print(json.dumps(result, indent=2))
if len(sys.argv) > 1:
    pathlib.Path(sys.argv[1]).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
if missing or stale or any(values[key] for values in totals.values() for key in ("failures", "errors", "skipped")):
    raise SystemExit(1)
