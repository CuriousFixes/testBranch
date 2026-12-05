"""Retain allowlisted coordinator evidence in CI without exporting exception messages or secrets."""
import argparse
import datetime
import hashlib
import ipaddress
import json
import re
import uuid
from pathlib import Path


def identifier(value, image=False):
    pattern = r"sha256:[a-f0-9]{64}" if image else r"[a-f0-9]{64}"
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def timestamp(value):
    if not isinstance(value, str) or not re.fullmatch(r"[0-9T:.+Z-]{20,40}", value):
        raise ValueError("Invalid diagnostic timestamp")
    datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))
    return value


def sanitize(report):
    correlation = report["correlationId"]
    if str(uuid.UUID(correlation)) != correlation or report["operation"] != "release":
        raise ValueError("Invalid release identity")
    result = {"correlationId": correlation, "timestamp": timestamp(report["timestamp"]), "operation": "release"}
    ownership = report["ownership"]
    selected = {}
    for key in ("postgresContainerId", "kafkaContainerId", "redisContainerId"):
        if identifier(ownership.get(key)):
            selected[key] = ownership[key]
    if ownership.get("state") not in {"RESERVED", "ACTIVE", "CLEANUP_PENDING", "RELEASED", "FAILED"}:
        raise ValueError("Invalid ownership lifecycle")
    selected["state"] = ownership["state"]
    for key in ("kafkaCleanupPending", "redisCleanupPending"):
        if isinstance(ownership.get(key), bool):
            selected[key] = ownership[key]
    if isinstance(ownership.get("requestId"), str):
        selected["requestIdSha256"] = hashlib.sha256(ownership["requestId"].encode()).hexdigest()
    result["ownership"] = selected
    containers = []
    for container in report["containers"]:
        record = {key: container[key] for key in ("ownedId", "inspectedId") if identifier(container.get(key))}
        if identifier(container.get("imageId"), image=True):
            record["imageId"] = container["imageId"]
        if container.get("status") in {"created", "running", "paused", "restarting", "removing", "exited", "dead"}:
            record["status"] = container["status"]
        for key in ("startedAt", "finishedAt"):
            if container.get(key):
                record[key] = timestamp(container[key])
        record["inspectionFailed"] = "inspectionFailure" in container
        ports = {}
        for port, bindings in container.get("publishedPorts", {}).items():
            if not re.fullmatch(r"[0-9]{1,5}/(?:tcp|udp)", port) or not 1 <= int(port.split("/")[0]) <= 65535:
                raise ValueError("Invalid exposed port")
            entries = []
            for binding in bindings:
                address = str(ipaddress.ip_address(binding["hostIp"]))
                number = binding["hostPort"]
                if not re.fullmatch(r"[0-9]{1,5}", number) or not 1 <= int(number) <= 65535:
                    raise ValueError("Invalid published port")
                entries.append({"hostIp": address, "hostPort": int(number)})
            ports[port] = entries
        record["publishedPorts"] = ports
        containers.append(record)
    result["containers"] = containers
    # Java symbols/source locations establish the failing operation; messages may contain application data.
    stack = report["exception"]
    types, frames = [], []
    for line in stack.splitlines():
        match = re.fullmatch(r"\s*(?:Caused by: |Suppressed: )?([A-Za-z0-9_.$]+(?:Exception|Error))(?::.*)?", line)
        if match and match[1] not in types:
            types.append(match[1])
        match = re.fullmatch(r"\s*at ([A-Za-z0-9_.$/<>]+)\(([A-Za-z0-9_.$:-]+|Native Method|Unknown Source)\)\s*", line)
        if match:
            frames.append({"symbol": match[1], "source": match[2]})
    result.update(exceptionTypes=types, frames=frames,
                  sqlStates=sorted(set(re.findall(r"SQLSTATE=([A-Z0-9]{5})(?![A-Z0-9])", report.get("causeTypesAndSqlStates", "")))))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=Path.home() / ".testbranch/coordinator")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists():
        raise ValueError("Retain the previous export and choose a new output path")
    reports = sorted(args.directory.glob("run-*/failure-*.json"))
    if len(reports) > 4096:
        raise ValueError("Release report count exceeds the bounded export limit")
    exported = []
    for path in reports:
        if path.is_symlink() or path.parent.is_symlink():
            raise ValueError("Refusing symbolic-link evidence")
        with path.open("rb") as source:
            original = source.read(1_048_577)
        if len(original) > 1_048_576:
            raise ValueError("Release report exceeds the bounded export size")
        item = sanitize(json.loads(original))
        if path.name != "failure-" + item["correlationId"] + ".json":
            raise ValueError("Diagnostic file and correlation identity differ")
        item["protectedOriginalSha256"] = hashlib.sha256(original).hexdigest()
        exported.append(item)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps({"reports": exported, "exported": len(exported),
                                     "exceptionMessagesExported": False}, indent=2) + "\n", encoding="utf-8")
    print(f"Exported {len(exported)} allowlisted release reports; original payloads remain private.")


if __name__ == "__main__":
    main()
