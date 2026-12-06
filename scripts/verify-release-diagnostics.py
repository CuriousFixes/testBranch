"""Invoke and independently verify the public export contract (stdlib only)."""
import argparse
import ast
import datetime
import ipaddress
import json
from pathlib import Path
import re
import subprocess
import sys
import uuid

ROOT = Path(__file__).resolve().parents[1]


def check(condition):
    if not condition:
        raise ValueError("Public diagnostic contract failed")


def mapping(value, required, optional=()):
    check(type(value) is dict and set(required) <= value.keys() and value.keys() <= set(required) | set(optional))


def number(value, low, high):
    check(type(value) is int and low <= value <= high)


def string(value, regex, maximum=256):
    check(type(value) is str and len(value) <= maximum and re.fullmatch(regex, value) is not None)


def stamp(value):
    string(value, r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+(?:Z|[+-][0-9]{2}:[0-9]{2})", 40)
    check(datetime.datetime.fromisoformat(value.replace("Z", "+00:00")).utcoffset() is not None)


def exception(value, budget, depth=0):
    mapping(value, (), ("type", "id", "reference", "cycle", "sqlState", "vendorCode", "stackFrames", "cause", "suppressed",
                        "truncatedFrames", "truncatedSuppressed", "truncatedText", "truncated", "unavailableRedaction", "accessorsUnavailable"))
    budget[0] += 1
    check(depth <= 16 and budget[0] <= 512)
    if "id" in value:
        number(value["id"], 1, 32); check(value["id"] not in budget[2]); budget[2].add(value["id"])
    if "reference" in value:
        check(set(value) == {"reference", "cycle"} and type(value["cycle"]) is bool)
        number(value["reference"], 1, 32); check(value["reference"] in budget[2])
    if "type" in value:
        if len(budget) == 3: budget.append(0)
        budget[3] += 1; check(budget[3] <= 32)
        string(value["type"], r"[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*")
    if "sqlState" in value: string(value["sqlState"], r"[A-Z0-9]{5}")
    if "vendorCode" in value: number(value["vendorCode"], -2147483648, 2147483647)
    if "stackFrames" in value:
        check(type(value["stackFrames"]) is list)
        for frame in value["stackFrames"]:
            budget[1] += 1; check(budget[1] <= 128)
            mapping(frame, ("class", "method", "file", "line", "native"))
            string(frame["class"], r"[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*")
            string(frame["method"], r"(?:[A-Za-z_$][A-Za-z0-9_$]*|<init>|<clinit>)")
            if frame["file"] is not None: string(frame["file"], r"[A-Za-z0-9_$.-]+\.(?:java|kt|scala|groovy)")
            number(frame["line"], -2, 2147483647)
            check(type(frame["native"]) is bool and frame["native"] == (frame["line"] == -2))
    if "cause" in value: exception(value["cause"], budget, depth + 1)
    if "suppressed" in value:
        check(type(value["suppressed"]) is list and len(value["suppressed"]) <= 8)
        for child in value["suppressed"]: exception(child, budget, depth + 1)
    for key in ("truncatedFrames", "truncatedSuppressed"):
        if key in value: number(value[key], 1, 2147483647)
    for key in ("truncatedText", "unavailableRedaction", "accessorsUnavailable"):
        if key in value: check(type(value[key]) is bool)
    if "truncated" in value: check(value["truncated"] in ("traversal", "text"))


def validate(path, expected_ids, forbidden=()):
    check(path.is_file() and not path.is_symlink() and path.stat().st_size <= 17_825_792)
    text = path.read_text(encoding="utf-8")
    check(all(secret not in text for secret in forbidden))
    value = json.loads(text, object_pairs_hook=unique, parse_constant=lambda _: check(False))
    mapping(value, ("schemaVersion", "reports", "exported", "exceptionMessagesExported", "requestIdsExported"))
    check(type(value["schemaVersion"]) is int and value["schemaVersion"] == 2)
    check(value["exceptionMessagesExported"] is False and value["requestIdsExported"] is False)
    check(type(value["reports"]) is list and len(value["reports"]) <= 256)
    number(value["exported"], 0, 256)
    check(value["exported"] == len(value["reports"]) == len(expected_ids))
    actual = set()
    for report in value["reports"]:
        mapping(report, ("correlationId", "timestamp", "operation", "ownership", "containers"), ("exception", "legacyExceptionOmitted"))
        identity = report["correlationId"]
        check(type(identity) is str and str(uuid.UUID(identity)) == identity and identity not in actual)
        actual.add(identity); stamp(report["timestamp"]); check(report["operation"] == "release")
        ownership = report["ownership"]
        mapping(ownership, ("state",), ("postgresContainerId", "kafkaContainerId", "redisContainerId", "kafkaCleanupPending", "redisCleanupPending"))
        check(ownership["state"] in ("RESERVED", "ACTIVE", "CLEANUP_PENDING", "RELEASED", "FAILED"))
        owned = set()
        for key, item in ownership.items():
            if key.endswith("ContainerId"): string(item, r"[a-f0-9]{64}"); owned.add(item)
            if key.endswith("CleanupPending"): check(type(item) is bool)
        check(type(report["containers"]) is list and len(report["containers"]) <= 3)
        for item in report["containers"]:
            mapping(item, ("ownedId", "publishedPorts", "inspectionFailed"), ("inspectedId", "imageId", "status", "startedAt", "finishedAt", "exitCode", "inspectionException"))
            check(item["ownedId"] in owned and type(item["inspectionFailed"]) is bool)
            if "inspectedId" in item: check(item["inspectedId"] == item["ownedId"])
            if "imageId" in item: string(item["imageId"], r"sha256:[a-f0-9]{64}")
            if "status" in item: check(item["status"] in ("created", "running", "paused", "restarting", "removing", "exited", "dead"))
            for key in ("startedAt", "finishedAt"):
                if key in item: stamp(item[key])
            if "exitCode" in item: number(item["exitCode"], -2147483648, 2147483647)
            ports = item["publishedPorts"]; check(type(ports) is dict and len(ports) <= 32)
            for port, bindings in ports.items():
                string(port, r"[0-9]{1,5}/(?:tcp|udp)"); number(int(port.split("/")[0]), 1, 65535)
                check(type(bindings) is list and len(bindings) <= 8)
                for binding in bindings:
                    mapping(binding, ("hostIp", "hostPort"))
                    string(binding["hostIp"], r"[0-9a-fA-F:.]+", 45); ipaddress.ip_address(binding["hostIp"])
                    number(binding["hostPort"], 1, 65535)
            if "inspectionException" in item: exception(item["inspectionException"], [0, 0, set()])
        check(("exception" in report) != ("legacyExceptionOmitted" in report))
        if "exception" in report: exception(report["exception"], [0, 0, set()])
        else: check(report["legacyExceptionOmitted"] is True)
    check(actual == set(expected_ids))
    return value["exported"]


def unique(pairs):
    result = {}
    for key, value in pairs:
        check(key not in result); result[key] = value
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=Path.home() / ".testbranch/coordinator")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--exporter", type=Path, default=ROOT / "scripts/export-release-diagnostics.py")
    parser.add_argument("--verify-only", action="store_true")
    parser.add_argument("--expected-reports", type=int)
    parser.add_argument("--forbid-text", action="append", default=[])
    args = parser.parse_args()
    try:
        source = args.exporter.read_bytes()
        check(128 <= len(source) <= 65536)
        tree = ast.parse(source)
        check(any(isinstance(node, ast.FunctionDef) and node.name == "main" for node in tree.body))
        files = list(args.directory.glob("run-*/failure-*.json"))
        check(len(files) <= 256)
        expected = {path.name[len("failure-"):-len(".json")] for path in files}
        check(len(expected) == len(files))
        check(args.expected_reports is None or args.expected_reports == len(files))
        if not args.verify_only:
            check(not args.output.exists())
            completed = subprocess.run([sys.executable, "-I", str(args.exporter), "--directory", str(args.directory),
                                        "--output", str(args.output), "--expected-reports", str(len(files))],
                                       capture_output=True, timeout=30)
            check(completed.returncode == 0)
        count = validate(args.output, expected, args.forbid_text)
        print(f"Independently verified {count} typed diagnostic reports and exact input identities.")
        return 0
    except (ValueError, TypeError, KeyError, OSError, RecursionError, SyntaxError, subprocess.SubprocessError):
        print("Diagnostic verification failed: source, invocation, output or public contract invalid.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
