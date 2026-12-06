"""Validate staged Git objects; generated outputs belong outside tracked source."""
import argparse
import json
import re
import subprocess
from pathlib import Path, PurePosixPath

MAX_BLOB_BYTES = 2 * 1024 * 1024
MAX_TREE_BYTES = 25 * 1024 * 1024
FORBIDDEN_PARTS = {".audit", ".m2", ".git", "target", "build-repository", "maven-repository", "node_modules", "__pycache__"}
FORBIDDEN_SUFFIXES = {".jar", ".class", ".zip", ".exe", ".dll", ".so", ".dylib", ".pyc", ".pdb"}


def inspect(repository):
    def git(*args, **kwargs):
        return subprocess.check_output(["git", "-C", str(repository), *args], **kwargs)
    records, violations = [], []
    for entry in git("ls-files", "--stage", "-z").decode("utf-8").split("\0"):
        if not entry:
            continue
        metadata, name = entry.split("\t", 1)
        mode, oid, stage = metadata.split()
        path = PurePosixPath(name)
        if stage != "0" or mode not in {"100644", "100755"}:
            violations.append({"path": name, "reason": "Unmerged or unsupported Git object mode"})
        if any(part in FORBIDDEN_PARTS for part in path.parts) or path.parts[0].startswith("preview-"):
            violations.append({"path": name, "reason": "Generated cache/output path is tracked"})
        if path.suffix.lower() in FORBIDDEN_SUFFIXES or path.name == "_remote.repositories":
            violations.append({"path": name, "reason": "Generated binary or Maven cache metadata is tracked"})
        if not re.fullmatch(r"[a-f0-9]{40,64}", oid):
            raise ValueError("Invalid staged object identity")
        records.append({"path": name, "oid": oid})
    ids = sorted({row["oid"] for row in records})
    output = git("cat-file", "--batch-check", input=("\n".join(ids) + "\n").encode()) if ids else b""
    sizes = {}
    for line in output.decode().splitlines():
        oid, kind, size = line.split()
        if kind != "blob":
            raise ValueError("Tracked object is not a file blob")
        sizes[oid] = int(size)
    total = 0
    for row in records:
        size = sizes[row["oid"]]
        total += size
        if size > MAX_BLOB_BYTES:
            violations.append({"path": row["path"], "reason": "Blob exceeds the source/evidence size limit", "bytes": size})
    if total > MAX_TREE_BYTES:
        violations.append({"path": ".", "reason": "Tracked tree exceeds the intentional source/evidence budget", "bytes": total})
    # Do not stream hundreds of megabytes after obvious cache/binary violations.
    if not violations and ids:
        process = subprocess.Popen(["git", "-C", str(repository), "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        try:
            for oid in ids:
                process.stdin.write((oid + "\n").encode()); process.stdin.flush()
                header = process.stdout.readline().decode().split()
                if header[:2] != [oid, "blob"]:
                    raise ValueError("Unexpected Git object response")
                content = process.stdout.read(int(header[2]))
                if process.stdout.read(1) != b"\n":
                    raise ValueError("Truncated Git blob stream")
                if content.startswith((b"PK\x03\x04", b"\x7fELF", b"MZ", b"\xca\xfe\xba\xbe")):
                    for row in records:
                        if row["oid"] == oid:
                            violations.append({"path": row["path"], "reason": "Executable/archive content disguised as source"})
        finally:
            process.stdin.close()
            process.stdout.close()
            try:
                code = process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill(); process.wait(timeout=3)
                raise ValueError("Git object inspection exceeded its deadline")
            if code != 0:
                raise ValueError("Git object inspection failed")
    return {"passed": not violations, "trackedFiles": len(records), "trackedBytes": total,
            "maxBlobBytes": MAX_BLOB_BYTES, "maxTreeBytes": MAX_TREE_BYTES, "violations": violations}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repository", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    result = inspect(args.repository.resolve())
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: value for key, value in result.items() if key != "violations"}))
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
