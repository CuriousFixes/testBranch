"""Verify independent application reports and actual Maven fork/session evidence."""
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1] / "examples/full-stack-spring"
workers = ("One", "Two", "Three", "Four")
totals = dict(tests=0, failures=0, errors=0, skipped=0)
all_workers = []


def properties(path):
    # Only opaque identities, numeric fields and cleanup status are read here.
    # Escaped connection strings are compared verbatim, never interpreted as paths.
    return dict(line.split("=", 1) for line in path.read_text().splitlines()
                if "=" in line and not line.startswith(("#", "!")))


summaries = list((root / "target/testbranch-results").glob("*.properties"))
assert len(summaries) == 1, "Missing or stale session result"
summary = properties(summaries[0])
assert summary["cleanup"] == "verified", "Session cleanup was not verified"
for phase, suffix in (("surefire", "Test"), ("failsafe", "IT")):
    expected = {"fixture." + worker + suffix for worker in workers}
    if phase == "failsafe":
        expected.add("fixture.ExecutableJarIT")
    reports = list((root / "target" / (phase + "-reports")).glob("TEST-*.xml"))
    suites = [ElementTree.parse(report).getroot() for report in reports]
    assert {suite.get("name") for suite in suites} == expected, (phase, "Missing/unexpected suites")
    assert len(suites) == len(expected)
    for suite in suites:
        for key in totals:
            totals[key] += int(suite.get(key, "0"))
    rows = [properties(path) for path in (root / "target/evidence" / phase).glob("*.properties")]
    assert len(rows) == 4, (phase, "Missing worker evidence")
    assert len({row["pid"] for row in rows}) == 2, (phase, "Expected two actual forks")
    assert all(row["pid"] != summary["ownerPid"] for row in rows), "Worker ran inside Maven owner"
    all_workers.extend(rows)
assert totals == dict(tests=9, failures=0, errors=0, skipped=0), totals
for key in ("database", "topic", "group", "redisContainerId", "redisRunId"):
    assert len({row[key] for row in all_workers}) == 8, (key, "Worker resource reused")
assert all(re.fullmatch(r"[a-f0-9]{64}", row["redisContainerId"]) for row in all_workers), "Invalid owned container ID"
for key in ("server", "broker"):
    assert len({row[key] for row in all_workers}) == 1, (key, "Infrastructure was not shared")
with ZipFile(root / "target/full-stack-spring-example-1.jar") as jar:
    libraries = jar.namelist()
    assert any(name.startswith("BOOT-INF/lib/postgresql-") for name in libraries), "Missing runtime driver"
    assert not any(name.startswith("BOOT-INF/lib/testbranch-") for name in libraries), "TestBranch is not test-only"
result = json.dumps({"independent_application": totals, "actual_forks_per_phase": 2,
                     "distinct_evidenced_workers": 8, "executable_jar_smoke_test": "passed",
                     "session_cleanup": "verified"}, indent=2)
print(result)
if len(sys.argv) > 1:
    Path(sys.argv[1]).write_text(result + "\n", encoding="utf-8")
