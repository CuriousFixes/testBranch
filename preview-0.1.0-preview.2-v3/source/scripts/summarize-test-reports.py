"""Check root reactor reports separately from deliberately failing Invoker consumers."""
import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

root = pathlib.Path(__file__).resolve().parents[1]
expected = {
    "testbranch-core": {"surefire"}, "testbranch-postgres": {"surefire", "failsafe"},
    "testbranch-kafka": {"failsafe"}, "testbranch-redis": {"failsafe"},
    "testbranch-coordinator": {"surefire", "failsafe"}, "testbranch-junit5": {"failsafe"},
    "testbranch-spring-boot": {"failsafe"}, "testbranch-integration-tests": {"failsafe"},
}
totals = {kind: dict(tests=0, failures=0, errors=0, skipped=0, suites=0) for kind in ("surefire", "failsafe")}
modules = set()
seen = set()
seen_suites = set()
core_reports = list((root / "testbranch-core/target/surefire-reports").glob("TEST-*.xml"))
fresh_after = min((file.stat().st_mtime for file in core_reports), default=float("inf")) - 2
stale = []
# Read direct reactor outputs only; downloaded CI artifacts and Invoker consumers
# may contain report copies under this checkout and must never enter these totals.
reports = [file for module, kinds in expected.items() for kind in kinds
           for file in (root / module / "target" / f"{kind}-reports").glob("TEST-*.xml")]
for file in reports:
    relative = file.relative_to(root).as_posix()
    kind = next((name for name in totals if file.parent.name == f"{name}-reports"), None)
    if not kind:
        continue
    if file.stat().st_mtime < fresh_after:
        stale.append(relative)
        continue
    suite = ET.parse(file).getroot()
    modules.add(file.relative_to(root).parts[0])
    seen.add((file.relative_to(root).parts[0], kind))
    seen_suites.add((file.relative_to(root).parts[0], kind, suite.get("name")))
    totals[kind]["suites"] += 1
    for key in ("tests", "failures", "errors", "skipped"):
        totals[kind][key] += int(suite.get(key, "0"))
missing = sorted(set(expected) - modules)
missing_kinds = sorted(f"{module}/{kind}" for module, kinds in expected.items()
                       for kind in kinds if (module, kind) not in seen)
required_suites = set()
for module, kinds in expected.items():
    for source in (root / module / "src/test/java").rglob("*.java"):
        kind = "surefire" if source.name.endswith("Test.java") else "failsafe" if source.name.endswith("IT.java") else None
        if kind not in kinds:
            continue
        text = source.read_text(encoding="utf-8")
        if re.search(r"\babstract\s+class\s+" + re.escape(source.stem) + r"\b", text):
            continue
        package = re.search(r"^\s*package\s+([^;]+);", text, re.MULTILINE)
        required_suites.add((module, kind, (package.group(1) + "." if package else "") + source.stem))
missing_suites = sorted("/".join(suite) for suite in required_suites - seen_suites)
result = {"root_reactor": totals, "missing_modules": missing, "stale_reports": stale,
          "missing_report_kinds": missing_kinds,
          "missing_suites": missing_suites,
          "note": "Invoker consumer failures/crashes are separate expected qualification scenarios."}
print(json.dumps(result, indent=2))
if len(sys.argv) > 1:
    pathlib.Path(sys.argv[1]).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
if missing or missing_kinds or missing_suites or stale or any(values[key] for values in totals.values() for key in ("failures", "errors", "skipped")):
    raise SystemExit(1)
