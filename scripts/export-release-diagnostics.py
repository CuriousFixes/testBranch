"""Export typed infrastructure evidence only. Arbitrary diagnostic text stays private."""
import argparse
import datetime as dt
import ipaddress
import json
import re
import sys
import uuid
from pathlib import Path

MAX_REPORT = 1_048_576
MAX_INPUT = 16_777_216
MAX_REPORTS = 256
STATES = {"RESERVED", "ACTIVE", "CLEANUP_PENDING", "RELEASED", "FAILED"}
CONTAINER_STATES = {"created", "running", "paused", "restarting", "removing", "exited", "dead"}
SYMBOL = r"[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*"


def require(condition):
    if not condition:
        raise ValueError("Diagnostic evidence failed structural validation")


def obj(value):
    require(type(value) is dict)
    return value


def sequence(value, maximum):
    require(type(value) is list and len(value) <= maximum)
    return value


def integer(value, low, high):
    require(type(value) is int and low <= value <= high)
    return value


def match(value, pattern, maximum=256):
    require(type(value) is str and len(value) <= maximum and re.fullmatch(pattern, value) is not None)
    return value


def identity(value, image=False):
    return match(value, r"sha256:[a-f0-9]{64}" if image else r"[a-f0-9]{64}")


def timestamp(value):
    match(value, r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+(?:Z|[+-][0-9]{2}:[0-9]{2})", 40)
    parsed = dt.datetime.fromisoformat(value.replace("Z", "+00:00"))
    require(parsed.utcoffset() is not None)
    return value


def throwable(value, budget, depth=0):
    """Only structured fields are inspected; message/unavailable text is never interpreted."""
    node = obj(value)
    require(depth <= 16)
    budget["nodes"] += 1
    require(budget["nodes"] <= 512)
    result = {}
    if "id" in node:
        number = integer(node["id"], 1, 32)
        require(number not in budget["ids"])
        budget["ids"].add(number)
        result["id"] = number
    if "reference" in node:
        number = integer(node["reference"], 1, 32)
        require(number in budget["ids"] and type(node.get("cycle")) is bool)
        require(not any(k in node for k in ("type", "cause", "stackFrames", "suppressed")))
        return {"reference": number, "cycle": node["cycle"]}
    if "type" in node:
        budget["typed"] = budget.get("typed", 0) + 1
        require(budget["typed"] <= 32)
        result["type"] = match(node["type"], SYMBOL)
    if "sqlState" in node:
        result["sqlState"] = match(node["sqlState"], r"[A-Z0-9]{5}")
    if "vendorCode" in node:
        result["vendorCode"] = integer(node["vendorCode"], -2147483648, 2147483647)
    frames = []
    for frame in sequence(node.get("stackFrames", []), 128):
        frame = obj(frame)
        selected = {"class": match(frame.get("class"), SYMBOL),
                    "method": match(frame.get("method"), r"(?:[A-Za-z_$][A-Za-z0-9_$]*|<init>|<clinit>)")}
        file = frame.get("file")
        selected["file"] = None if file is None else match(file, r"[A-Za-z0-9_$.-]+\.(?:java|kt|scala|groovy)", 256)
        selected["line"] = integer(frame.get("line"), -2, 2147483647)
        require(type(frame.get("native")) is bool and frame["native"] == (selected["line"] == -2))
        selected["native"] = frame["native"]
        frames.append(selected)
        budget["frames"] += 1
        require(budget["frames"] <= 128)
    if "stackFrames" in node:
        result["stackFrames"] = frames
    if "cause" in node:
        result["cause"] = throwable(node["cause"], budget, depth + 1)
    if "suppressed" in node:
        result["suppressed"] = [throwable(child, budget, depth + 1) for child in sequence(node["suppressed"], 8)]
    for key in ("truncatedFrames", "truncatedSuppressed"):
        if key in node:
            result[key] = integer(node[key], 1, 2147483647)
    for key in ("truncatedText", "unavailableRedaction"):
        if key in node:
            require(type(node[key]) is bool)
            result[key] = node[key]
    if "truncated" in node:
        require(node["truncated"] in {"traversal", "text"})
        result["truncated"] = node["truncated"]
    # Accessor failure descriptions are not trusted public strings.
    if "unavailable" in node:
        result["accessorsUnavailable"] = True
    require(bool(result) or not node)
    return result


def container(value, owned):
    value = obj(value)
    result = {"ownedId": identity(value.get("ownedId"))}
    require(result["ownedId"] in owned)
    if "inspectedId" in value:
        result["inspectedId"] = identity(value["inspectedId"])
        require(result["inspectedId"] == result["ownedId"])
    if "imageId" in value:
        result["imageId"] = identity(value["imageId"], image=True)
    if "status" in value:
        require(value["status"] in CONTAINER_STATES)
        result["status"] = value["status"]
    for key in ("startedAt", "finishedAt"):
        if key in value:
            result[key] = timestamp(value[key])
    if "exitCode" in value:
        result["exitCode"] = integer(value["exitCode"], -2147483648, 2147483647)
    ports = obj(value.get("publishedPorts", {}))
    require(len(ports) <= 32)
    result["publishedPorts"] = {}
    for port, bindings in ports.items():
        match(port, r"[0-9]{1,5}/(?:tcp|udp)")
        integer(int(port.split("/")[0]), 1, 65535)
        selected = []
        for binding in sequence(bindings, 8):
            binding = obj(binding)
            host = match(binding.get("hostIp"), r"[0-9a-fA-F:.]+", 45)
            host = str(ipaddress.ip_address(host))
            number = match(binding.get("hostPort"), r"[0-9]{1,5}")
            selected.append({"hostIp": host, "hostPort": integer(int(number), 1, 65535)})
        result["publishedPorts"][port] = selected
    result["inspectionFailed"] = "inspectionFailure" in value
    if "inspectionFailure" in value and type(value["inspectionFailure"]) is dict:
        result["inspectionException"] = throwable(value["inspectionFailure"], {"nodes": 0, "frames": 0, "ids": set()})
    return result


def sanitize(value):
    report = obj(value)
    correlation = match(report.get("correlationId"), r"[a-f0-9-]{36}")
    require(str(uuid.UUID(correlation)) == correlation and report.get("operation") == "release")
    ownership = obj(report.get("ownership"))
    require(ownership.get("state") in STATES)
    selected = {"state": ownership["state"]}
    owned = set()
    for key in ("postgresContainerId", "kafkaContainerId", "redisContainerId"):
        if key in ownership and ownership[key] is not None:
            selected[key] = identity(ownership[key]); owned.add(selected[key])
    for key in ("kafkaCleanupPending", "redisCleanupPending"):
        if key in ownership:
            require(type(ownership[key]) is bool)
            selected[key] = ownership[key]
    result = {"correlationId": correlation, "timestamp": timestamp(report.get("timestamp")),
              "operation": "release", "ownership": selected,
              "containers": [container(item, owned) for item in sequence(report.get("containers"), 3)]}
    exception = report.get("exception")
    if type(exception) is str:
        result["legacyExceptionOmitted"] = True
    else:
        result["exception"] = throwable(exception, {"nodes": 0, "frames": 0, "ids": set()})
    return result


def pairs(items):
    result = {}
    for key, value in items:
        require(key not in result)
        result[key] = value
    return result


def read_reports(directory):
    for ancestor in (directory, *directory.parents):
        require(not ancestor.is_symlink())
    files = []
    if directory.exists():
        require(directory.is_dir())
        for run in directory.iterdir():
            if not run.name.startswith("run-"):
                continue
            require(not run.is_symlink() and run.is_dir())
            for file in run.iterdir():
                if file.name.startswith("failure-") and file.suffix == ".json":
                    files.append(file)
                    require(len(files) <= MAX_REPORTS)
    reports, consumed, correlations = [], 0, set()
    for file in sorted(files):
        require(not file.is_symlink() and file.is_file())
        with file.open("rb") as stream:
            original = stream.read(MAX_REPORT + 1)
        consumed += len(original)
        require(len(original) <= MAX_REPORT and consumed <= MAX_INPUT)
        decoded = json.loads(original, object_pairs_hook=pairs, parse_constant=lambda _: require(False))
        item = sanitize(decoded)
        require(file.name == "failure-" + item["correlationId"] + ".json")
        require(item["correlationId"] not in correlations)
        correlations.add(item["correlationId"])
        reports.append(item)
    return reports


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=Path.home() / ".testbranch/coordinator")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expected-reports", type=int)
    args = parser.parse_args()
    try:
        reports = read_reports(args.directory.absolute())
        require(args.expected_reports is None or args.expected_reports == len(reports))
        result = {"schemaVersion": 2, "reports": reports, "exported": len(reports),
                  "exceptionMessagesExported": False, "requestIdsExported": False}
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open("x", encoding="utf-8", newline="\n") as output:
            json.dump(result, output, indent=2, allow_nan=False)
            output.write("\n")
        print(f"Exported {len(reports)} typed release reports; private text omitted.")
        return 0
    except (ValueError, TypeError, KeyError, OSError, RecursionError, OverflowError):
        # Do not echo file paths, malformed payloads or parser exception messages to CI logs.
        print("Diagnostic export failed: invalid evidence, exceeded limits or unavailable output.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
