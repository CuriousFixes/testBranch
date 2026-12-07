"""Validate executed root JUnit XML independently of deliberately failing Invoker consumers."""
import argparse
import json
import pathlib
import re
import xml.etree.ElementTree as ET

EXPECTED = {
    "testbranch-core": {"surefire"}, "testbranch-postgres": {"surefire", "failsafe"},
    "testbranch-kafka": {"failsafe"}, "testbranch-redis": {"failsafe"},
    "testbranch-coordinator": {"surefire", "failsafe"}, "testbranch-junit5": {"failsafe"},
    "testbranch-spring-boot": {"failsafe"}, "testbranch-integration-tests": {"failsafe"},
}


def validated_suite(path):
    if path.stat().st_size > 1_048_576:
        raise ValueError("Oversized test report")
    data = path.read_bytes()
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        raise ValueError("Unsafe XML declaration")
    suite = ET.fromstring(data)
    if suite.tag != "testsuite" or not suite.get("name"):
        raise ValueError("Invalid test suite")
    counts = {}
    for key in ("tests", "failures", "errors", "skipped"):
        value = suite.get(key)
        if not isinstance(value, str) or re.fullmatch(r"0|[1-9][0-9]{0,8}", value) is None:
            raise ValueError("Missing or invalid report count")
        counts[key] = int(value)
    cases = suite.findall("testcase")
    if not cases or counts["tests"] != len(cases):
        raise ValueError("Test count differs from executed testcase records")
    actual = {"failures": 0, "errors": 0, "skipped": 0}
    seen = set()
    for case in cases:
        identity = (case.get("classname"), case.get("name"))
        if not all(identity) or identity in seen:
            raise ValueError("Missing or duplicate testcase identity")
        seen.add(identity)
        for key, tag in (("failures", "failure"), ("errors", "error"), ("skipped", "skipped")):
            actual[key] += int(case.find(tag) is not None)
        if any(case.find(tag) is not None for tag in ("flakyFailure", "flakyError", "rerunFailure", "rerunError")):
            raise ValueError("Unsuccessful earlier attempt cannot be counted as an ordinary pass")
    if any(counts[key] != value for key, value in actual.items()):
        raise ValueError("Declared outcomes differ from testcase outcomes")
    return suite, counts


def summarize(root):
    expected = EXPECTED
    invalid = []
    duplicates = []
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
        try:
            suite, counts = validated_suite(file)
        except (ValueError, ET.ParseError, OSError):
            invalid.append(relative)
            continue
        modules.add(file.relative_to(root).parts[0])
        seen.add((file.relative_to(root).parts[0], kind))
        suite_key = (file.relative_to(root).parts[0], kind, suite.get("name"))
        if suite_key in seen_suites:
            duplicates.append(relative)
        seen_suites.add(suite_key)
        totals[kind]["suites"] += 1
        for key in ("tests", "failures", "errors", "skipped"):
            totals[kind][key] += counts[key]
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
    unexpected_suites = sorted("/".join(suite) for suite in seen_suites - required_suites)
    result = {"root_reactor": totals, "invalid_reports": invalid, "duplicate_suites": duplicates,
              "unexpected_suites": unexpected_suites, "missing_modules": missing, "stale_reports": stale,
              "missing_report_kinds": missing_kinds,
              "missing_suites": missing_suites,
              "note": "Invoker consumer failures/crashes are separate expected qualification scenarios."}
    valid = not (missing or missing_kinds or missing_suites or stale or invalid or duplicates or unexpected_suites
                 or any(values[key] for values in totals.values() for key in ("failures", "errors", "skipped")))
    return result, valid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", nargs="?", type=pathlib.Path)
    parser.add_argument("--root", type=pathlib.Path, default=pathlib.Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    result, valid = summarize(args.root)
    text = json.dumps(result, indent=2) + "\n"
    print(text, end="")
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(text, encoding="utf-8")
    return 0 if valid else 1


if __name__ == "__main__":
    raise SystemExit(main())
