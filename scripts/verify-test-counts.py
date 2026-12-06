"""Reject missing, malformed, skipped or unsuccessful executable test summaries."""
import argparse
import json
from pathlib import Path
import sys


def validate(value, expected):
    if type(value) is not dict or set(value) != {"tests", "failures", "errors", "skipped", "passed"}:
        raise ValueError("Invalid test summary")
    for key in ("tests", "failures", "errors", "skipped"):
        if type(value[key]) is not int or value[key] < 0:
            raise ValueError("Invalid test count")
    if type(expected) is not int or expected < 1 or value["tests"] != expected:
        raise ValueError("Incorrect test count")
    if value["passed"] is not True or any(value[key] != 0 for key in ("failures", "errors", "skipped")):
        raise ValueError("Unsuccessful test execution")


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate test summary field")
        result[key] = value
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("summary", type=Path)
    parser.add_argument("--expected-tests", required=True, type=int)
    args = parser.parse_args()
    try:
        if args.summary.stat().st_size > 4096:
            raise ValueError("Oversized summary")
        validate(json.loads(args.summary.read_text(), object_pairs_hook=unique), args.expected_tests)
        print(f"Verified {args.expected_tests} executed tests with zero failures, errors or skips.")
        return 0
    except (OSError, ValueError, TypeError):
        print("Executable test count verification failed.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
