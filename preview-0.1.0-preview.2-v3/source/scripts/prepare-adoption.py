#!/usr/bin/env python3
"""Apply the recorded local adapter to a clean, exactly pinned external checkout."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("application", choices=["petclinic", "jhipster", "kafka-microservices"])
parser.add_argument("checkout", type=Path)
parser.add_argument("--check-only", action="store_true")
args = parser.parse_args()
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
git("apply", "--check", str(patch))
if not args.check_only:
    git("apply", str(patch))
print(f"{args.application}: pinned patch {'checked' if args.check_only else 'applied'}")
