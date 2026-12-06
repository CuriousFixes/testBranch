"""Executable adversarial controls for public diagnostic export; no Docker required."""
import copy
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "scripts/export-release-diagnostics.py"
spec = importlib.util.spec_from_file_location("diagnostic_export", SOURCE)
exporter = importlib.util.module_from_spec(spec)
spec.loader.exec_module(exporter)
CID = "a" * 64
CORRELATION = "17465389-6dab-47b5-9f6e-ad37ce3ec711"
SECRET = "application-private-payload-DO-NOT-EXPORT"


def report():
    return {"correlationId": CORRELATION, "timestamp": "2026-12-06T10:00:00Z", "operation": "release",
            "ownership": {"state": "CLEANUP_PENDING", "requestId": SECRET, "postgresContainerId": CID,
                          "postgresEndpoint": SECRET, "password": SECRET},
            "containers": [{"ownedId": CID, "inspectedId": CID, "imageId": "sha256:" + "b" * 64,
                            "status": "running", "startedAt": "2026-12-06T10:00:00Z", "exitCode": 0,
                            "publishedPorts": {"5432/tcp": [{"hostIp": "127.0.0.1", "hostPort": "12345"}]}}],
            "exception": {"id": 1, "type": "java.sql.SQLException", "message": SECRET,
                          "sqlState": "08006", "vendorCode": -17,
                          "stackFrames": [{"class": "io.example.Repository", "method": "close",
                                           "file": "Repository.java", "line": 42, "native": False}]}}


class ExportTests(unittest.TestCase):
    def setUp(self):
        base = ROOT / ".audit/diagnostic-export-tests"
        base.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=base)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.run = self.root / "input/run-fixture"
        self.run.mkdir(parents=True)
        self.output = self.root / "public.json"

    def write(self, value=None):
        path = self.run / ("failure-" + CORRELATION + ".json")
        path.write_text(json.dumps(report() if value is None else value), encoding="utf-8")
        return path

    def invoke(self, expected=None):
        args = [sys.executable, "-I", str(SOURCE), "--directory", str(self.root / "input"), "--output", str(self.output)]
        if expected is not None:
            args += ["--expected-reports", str(expected)]
        return subprocess.run(args, capture_output=True, text=True, timeout=20)

    def verify(self, *extra):
        return subprocess.run([sys.executable, "-I", str(ROOT / "scripts/verify-release-diagnostics.py"),
                               "--directory", str(self.root / "input"), "--output", str(self.output), *extra],
                              capture_output=True, text=True, timeout=35)

    def test_invalid_test_counts_are_rejected(self):
        summary = self.root / "test-counts.json"
        command = [sys.executable, "-I", str(ROOT / "scripts/verify-test-counts.py"), str(summary), "--expected-tests", "21"]
        self.assertNotEqual(0, subprocess.run(command, capture_output=True).returncode)
        correct = dict(tests=21, failures=0, errors=0, skipped=0, passed=True)
        for key, invalid in (("tests", True), ("tests", 0), ("tests", -1), ("tests", "21"), ("skipped", 1),
                             ("failures", 1), ("errors", 1), ("passed", 1)):
            value = dict(correct); value[key] = invalid
            summary.write_text(json.dumps(value))
            self.assertNotEqual(0, subprocess.run(command, capture_output=True).returncode)
        summary.write_text(json.dumps(correct))
        self.assertEqual(0, subprocess.run(command, capture_output=True).returncode)

    def test_independent_checker_rejects_empty_exporter(self):
        empty = self.root / "empty.py"; empty.write_text("")
        self.assertNotEqual(0, self.verify("--exporter", str(empty)).returncode)
        self.assertFalse(self.output.exists())

    def test_independent_checker_rejects_noop_exporter(self):
        noop = self.root / "noop.py"
        noop.write_text("def main(): pass\n" + "# no output\n" * 20 + "main()\n")
        self.assertNotEqual(0, self.verify("--exporter", str(noop)).returncode)
        self.assertFalse(self.output.exists())

    def test_independent_checker_rejects_malformed_and_leaking_output(self):
        self.write(); self.assertEqual(0, self.invoke(1).returncode)
        correct = json.loads(self.output.read_text())
        for mutate in (lambda v: v.update(exported=True), lambda v: v.update(exported=0),
                       lambda v: v["reports"][0]["exception"].update(message=SECRET),
                       lambda v: v["reports"][0]["ownership"].update(requestId=SECRET),
                       lambda v: v["reports"][0]["exception"]["stackFrames"][0].update(line=True)):
            value = copy.deepcopy(correct); mutate(value)
            self.output.write_text(json.dumps(value))
            self.assertNotEqual(0, self.verify("--verify-only").returncode)
        self.output.write_text("not JSON")
        self.assertNotEqual(0, self.verify("--verify-only").returncode)

    def test_independent_checker_rejects_missing_expected_reports(self):
        self.assertNotEqual(0, self.verify("--expected-reports", "1").returncode)
        self.write(); self.assertEqual(0, self.invoke(1).returncode)
        self.write().unlink()
        self.assertNotEqual(0, self.verify("--verify-only").returncode)

    def test_independent_checker_accepts_typed_redacted_output(self):
        self.write()
        result = self.verify("--expected-reports", "1", "--forbid-text", SECRET)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(self.output.is_file())

    def test_actual_java_snapshot_obeys_export_contract(self):
        fixture = ROOT / "testbranch-coordinator/target/structured-diagnostic-fixture.json"
        self.assertTrue(fixture.is_file(), "Run FailureDiagnosticsTest before exporter controls")
        value = json.loads(fixture.read_text())
        self.write(value)
        result = self.verify("--expected-reports", "1", "--forbid-text", "PRIVATE-FIXTURE-SENTINEL")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("truncatedFrames", self.output.read_text())

    def test_structured_report_omits_all_arbitrary_text(self):
        value = report()
        value["exception"]["message"] = SECRET + "\n at fake.Secret.steal(Password.java:1)\n SQLSTATE=XXXXX"
        value["causeTypesAndSqlStates"] = "SQLSTATE=ZZZZZ " + SECRET
        value["exception"]["unexpected"] = SECRET
        self.write(value)
        result = self.invoke(1)
        self.assertEqual(0, result.returncode, result.stderr)
        text = self.output.read_text()
        for secret in (SECRET, "fake.Secret", "XXXXX", "ZZZZZ", '"requestId"', "Sha256", '"message"', "unexpected"):
            self.assertNotIn(secret, text)
        public = json.loads(text)
        self.assertEqual(1, public["exported"])
        self.assertEqual("08006", public["reports"][0]["exception"]["sqlState"])

    def test_legacy_messages_are_not_parsed(self):
        value = report(); value["exception"] = "java.sql.SQLException: " + SECRET + "\n at fake.Type.method(Fake.java:4)"
        selected = exporter.sanitize(value)
        self.assertTrue(selected["legacyExceptionOmitted"])
        self.assertNotIn("exception", selected)
        self.assertNotIn(SECRET, json.dumps(selected))

    def test_zero_reports_is_valid(self):
        result = self.invoke(0)
        self.assertEqual(0, result.returncode)
        self.assertEqual([], json.loads(self.output.read_text())["reports"])

    def test_missing_expected_report_fails_without_output(self):
        self.assertNotEqual(0, self.invoke(1).returncode)
        self.assertFalse(self.output.exists())

    def test_existing_output_is_preserved(self):
        self.output.write_text("preserved")
        self.assertNotEqual(0, self.invoke(0).returncode)
        self.assertEqual("preserved", self.output.read_text())

    def test_unavailable_output_fails(self):
        self.output.mkdir()
        self.assertNotEqual(0, self.invoke(0).returncode)

    def test_invalid_metadata_is_rejected(self):
        for key, invalid in (("correlationId", SECRET), ("timestamp", "2026-12-06T10:00:00"), ("operation", "acquire")):
            with self.subTest(key=key):
                value = report(); value[key] = invalid
                with self.assertRaises(ValueError): exporter.sanitize(value)
        for key, invalid in (("state", "secret-state"), ("postgresContainerId", "short"), ("redisCleanupPending", 1)):
            value = report(); value["ownership"][key] = invalid
            with self.assertRaises(ValueError): exporter.sanitize(value)

    def test_invalid_container_identity_state_and_ports_are_rejected(self):
        for key, invalid in (("inspectedId", "c" * 64), ("imageId", "not-image"), ("status", SECRET),
                             ("startedAt", "not-time"), ("exitCode", True),
                             ("publishedPorts", {"65536/tcp": []}),
                             ("publishedPorts", {"5432/tcp": [{"hostIp": "localhost", "hostPort": "1"}]}),
                             ("publishedPorts", {"5432/tcp": [{"hostIp": "::1", "hostPort": "0"}]})):
            with self.subTest(key=key, invalid=invalid):
                value = report(); value["containers"][0][key] = invalid
                with self.assertRaises(ValueError): exporter.sanitize(value)

    def test_malformed_structured_frames_and_sqlstate_are_rejected(self):
        for key, invalid in (("class", "fake.class\nSECRET"), ("method", "method()"), ("file", "/private/Secret.java"),
                             ("line", True), ("line", -3), ("native", 1), ("native", True)):
            value = report(); value["exception"]["stackFrames"][0][key] = invalid
            with self.assertRaises(ValueError): exporter.sanitize(value)
        value = report(); value["exception"]["sqlState"] = "08006\nSECRET"
        with self.assertRaises(ValueError): exporter.sanitize(value)

    def test_native_unknown_and_null_frame_locations(self):
        for line, native in ((-2, True), (-1, False), (0, False)):
            value = report(); frame = value["exception"]["stackFrames"][0]
            frame.update(line=line, native=native, file=None, method="<init>")
            self.assertIsNone(exporter.sanitize(value)["exception"]["stackFrames"][0]["file"])

    def test_references_and_truncation_are_preserved(self):
        value = report(); value["exception"].update(cause={"reference": 1, "cycle": True},
               suppressed=[{"truncated": "traversal"}], truncatedFrames=10000, truncatedText=True)
        result = exporter.sanitize(value)["exception"]
        self.assertEqual({"reference": 1, "cycle": True}, result["cause"])
        value["exception"]["cause"]["reference"] = 2
        with self.assertRaises(ValueError): exporter.sanitize(value)

    def test_duplicate_keys_and_oversized_inputs_are_rejected(self):
        path = self.write()
        path.write_text('{"correlationId":"first","correlationId":"second"}')
        self.assertNotEqual(0, self.invoke().returncode)
        self.assertFalse(self.output.exists())
        path.write_bytes(b"x" * (exporter.MAX_REPORT + 1))
        self.assertNotEqual(0, self.invoke().returncode)
        self.assertFalse(self.output.exists())

    def test_wrong_filename_and_excessive_report_counts_are_rejected(self):
        self.write().rename(self.run / "failure-wrong.json")
        self.assertNotEqual(0, self.invoke().returncode)
        for i in range(exporter.MAX_REPORTS + 1):
            (self.run / (f"failure-{i}.json")).write_text("{}")
        self.assertNotEqual(0, self.invoke().returncode)

    def test_deep_and_excessive_frame_graphs_are_rejected(self):
        value = report(); value["exception"]["stackFrames"] *= 129
        with self.assertRaises(ValueError): exporter.sanitize(value)
        value = report(); node = value["exception"]
        for _ in range(18):
            node["cause"] = {"type": "java.lang.Exception"}; node = node["cause"]
        with self.assertRaises(ValueError): exporter.sanitize(value)


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(ExportTests)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    summary = {"tests": result.testsRun, "failures": len(result.failures), "errors": len(result.errors),
               "skipped": len(result.skipped), "passed": result.wasSuccessful() and result.testsRun == 21}
    output = ROOT / "target/diagnostic-export-tests.json"
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(summary, indent=2) + "\n")
    raise SystemExit(0 if summary["passed"] else 1)
