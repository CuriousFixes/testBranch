#!/usr/bin/env python3
"""Apply the recorded local adapter to a clean, exactly pinned external checkout."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("application", choices=["petclinic", "jhipster", "kafka-microservices"])
parser.add_argument("checkout", type=Path)
parser.add_argument("--check-only", action="store_true")
parser.add_argument("--library-version", default="0.1.0-SNAPSHOT",
                    help="Explicit unpublished preview version; default retains the historical adapter")
args = parser.parse_args()
if args.library_version != "0.1.0-SNAPSHOT" and re.fullmatch(r"0\.1\.0-preview\.[1-9][0-9]{0,5}", args.library_version) is None:
    raise SystemExit("Use the historical snapshot or an explicit preview coordinate.")
entries = json.loads((root / "docs/evidence/advanced/adoption-patches.json").read_text())
entry = next(item for item in entries if item["application"] == args.application)


def git(*arguments):
    return subprocess.check_output(["git", "-C", str(args.checkout.resolve()), *arguments], text=True).strip()


if git("rev-parse", "HEAD") != entry["upstream_commit"]:
    raise SystemExit("Checkout does not match the recorded upstream commit.")
if git("status", "--porcelain"):
    raise SystemExit("Checkout must be clean; this adapter does not overwrite local work.")
patch = root / entry["patch"]
if hashlib.sha256(patch.read_bytes()).hexdigest() != entry["patch_sha256"]:
    raise SystemExit("Patch identity differs from the execution record.")
original = patch.read_bytes()
expected_versions = {"petclinic": 2, "jhipster": 2, "kafka-microservices": 1}[args.application]
if original.count(b"0.1.0-SNAPSHOT") != expected_versions:
    raise SystemExit("Unexpected version transformation scope in the recorded adapter.")
adapted = original.replace(b"0.1.0-SNAPSHOT", args.library_version.encode("ascii"))
with tempfile.TemporaryDirectory(prefix="testbranch-adapter-") as directory:
    selected = Path(directory) / "adapter.patch"; selected.write_bytes(adapted)
    git("apply", "--check", str(selected))
    if not args.check_only:
        git("apply", str(selected))
print(json.dumps(dict(application=args.application, upstreamCommit=entry["upstream_commit"],
                      operation="checked" if args.check_only else "applied", libraryVersion=args.library_version,
                      recordedPatchSha256=hashlib.sha256(original).hexdigest(),
                      versionedPatchSha256=hashlib.sha256(adapted).hexdigest()), sort_keys=True))
