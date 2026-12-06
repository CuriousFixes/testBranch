import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("repository_hygiene", ROOT / "scripts/check-repository-hygiene.py")
HYGIENE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(HYGIENE)


class RepositoryHygieneTest(unittest.TestCase):
    def setUp(self):
        parent = (ROOT / ".audit").resolve(); parent.mkdir(exist_ok=True)
        self.temporary = tempfile.TemporaryDirectory(prefix="hygiene-test-", dir=parent)
        self.repository = Path(self.temporary.name).resolve()
        self.assertTrue(self.repository.is_relative_to(parent))
        self.addCleanup(self.temporary.cleanup)
        subprocess.run(["git", "init", "--quiet", str(self.repository)], check=True)
        subprocess.run(["git", "-C", str(self.repository), "config", "core.autocrlf", "false"], check=True)

    def stage(self, path, content):
        destination = self.repository / path; destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(content)
        subprocess.run(["git", "-C", str(self.repository), "add", "--", path], check=True)

    def test_intentional_source_and_curated_evidence_pass(self):
        self.stage("src/Example.java", b"class Example {}\n")
        self.stage("docs/evidence/result.json", b'{"passed":true}\n')
        self.assertTrue(HYGIENE.inspect(self.repository)["passed"])

    def test_generated_dependency_repository_is_rejected(self):
        self.stage("preview-test/build-repository/example.pom", b"<project/>\n")
        self.assertFalse(HYGIENE.inspect(self.repository)["passed"])

    def test_binary_and_disguised_archive_are_rejected(self):
        self.stage("lib/dependency.jar", b"PK\x03\x04data")
        self.assertFalse(HYGIENE.inspect(self.repository)["passed"])
        subprocess.run(["git", "-C", str(self.repository), "rm", "--cached", "--quiet", "lib/dependency.jar"], check=True)
        self.stage("docs/renamed.txt", b"PK\x03\x04not source")
        self.assertFalse(HYGIENE.inspect(self.repository)["passed"])

    def test_oversized_blob_is_rejected(self):
        self.stage("docs/accidental.txt", b"x" * (HYGIENE.MAX_BLOB_BYTES + 1))
        self.assertFalse(HYGIENE.inspect(self.repository)["passed"])


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(RepositoryHygieneTest)
    if suite.countTestCases() != 4:
        raise SystemExit("Expected all four hygiene controls")
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    output = ROOT / "target/repository-hygiene-tests.json"
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps({"tests": result.testsRun, "failures": len(result.failures),
                                  "errors": len(result.errors), "skipped": len(result.skipped),
                                  "passed": result.wasSuccessful()}, indent=2) + "\n")
    raise SystemExit(0 if result.wasSuccessful() and result.testsRun == 4 else 1)
