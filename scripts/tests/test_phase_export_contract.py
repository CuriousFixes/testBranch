"""Synthetic JFR export controls; not provider or performance qualification evidence."""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
FIXTURE = r'''
import jdk.jfr.*;
import java.nio.file.*;
class PhaseFixture {
 @Name("io.curiousfixes.testbranch.InfrastructurePhase") @StackTrace(false)
 static class Phase extends Event {
  String traceId="12345678-1234-4234-8234-123456789abc", phase="SERVER_QUEUE", outcome="completed", exceptionType="";
  long processId=1; int httpStatus=200;
 }
 @Name("jdk.InitialEnvironmentVariable") static class Sensitive extends Event { String value="PRIVATE-NEVER-EXPORT"; }
 public static void main(String[] args) throws Exception {
  try(var recording=new Recording()) {
   recording.enable(Phase.class).withoutStackTrace(); recording.enable(Sensitive.class).withoutStackTrace(); recording.start();
   if (!args[0].equals("empty")) {
    var event=new Phase();
    if(args[0].equals("malformed")) event.exceptionType="PRIVATE\n at fake.Stack.frame(Secret.java:42)";
    if(args[0].equals("sensitive")) new Sensitive().commit();
    event.commit();
   }
   recording.stop(); recording.dump(Path.of(args[1]));
  }
 }
}
'''


class PhaseExportTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.java = shutil.which("java")
        if cls.java is None:
            raise RuntimeError("Java 21 is required; a missing tool is not a skipped gate")

    def setUp(self):
        base = ROOT / ".audit/phase-export-contract"; base.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=base); self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        (self.base / "PhaseFixture.java").write_text(FIXTURE)

    def export(self, mode):
        recording = self.base / "fixture.jfr"; output = self.base / "output.json"
        subprocess.run([self.java, str(self.base / "PhaseFixture.java"), mode, str(recording)], capture_output=True, check=True, timeout=30)
        result = subprocess.run([self.java, str(ROOT / "scripts/ExportPhaseRecording.java"), str(recording), str(output)], capture_output=True, text=True, timeout=30)
        return result, output

    def test_actual_recording_exports_only_fixed_typed_fields(self):
        result, output = self.export("valid")
        self.assertEqual(0, result.returncode, result.stderr)
        value = json.loads(output.read_text())
        self.assertEqual(1, value["eventCount"]); self.assertEqual(1, len(value["events"]))
        self.assertEqual({"traceId", "phase", "processId", "startEpochNanos", "durationNanos", "outcome", "exceptionType", "httpStatus"}, set(value["events"][0]))
        self.assertGreaterEqual(value["events"][0]["durationNanos"], 0)
        self.assertEqual([], list(self.base.glob(".phase-export-*")))

    def test_forged_stack_message_cannot_be_an_exception_type(self):
        result, output = self.export("malformed")
        self.assertNotEqual(0, result.returncode); self.assertFalse(output.exists())
        self.assertNotIn("PRIVATE", result.stderr); self.assertEqual([], list(self.base.glob(".phase-export-*")))

    def test_sensitive_builtin_event_prevents_export(self):
        result, output = self.export("sensitive")
        self.assertNotEqual(0, result.returncode); self.assertFalse(output.exists())
        self.assertNotIn("PRIVATE", result.stderr)

    def test_empty_recording_is_not_phase_execution_evidence(self):
        result, output = self.export("empty")
        self.assertNotEqual(0, result.returncode); self.assertFalse(output.exists())

    def test_missing_oversized_and_existing_output_are_rejected(self):
        result, output = self.export("valid"); self.assertEqual(0, result.returncode)
        original = output.read_bytes()
        result = subprocess.run([self.java, str(ROOT / "scripts/ExportPhaseRecording.java"), str(self.base / "fixture.jfr"), str(output)], capture_output=True, timeout=30)
        self.assertNotEqual(0, result.returncode); self.assertEqual(original, output.read_bytes())
        recording = self.base / "oversized.jfr"
        with recording.open("wb") as stream: stream.truncate(67108865)
        for path in (recording, self.base / "missing.jfr"):
            result = subprocess.run([self.java, str(ROOT / "scripts/ExportPhaseRecording.java"), str(path), str(self.base / "absent.json")], capture_output=True, timeout=30)
            self.assertNotEqual(0, result.returncode); self.assertFalse((self.base / "absent.json").exists())


if __name__ == "__main__":
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(PhaseExportTests))
    summary = dict(tests=result.testsRun, failures=len(result.failures), errors=len(result.errors), skipped=len(result.skipped), passed=result.wasSuccessful() and result.testsRun == 5)
    output = ROOT / "target/phase-export-contract-tests.json"; output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(summary, indent=2) + "\n")
    raise SystemExit(0 if summary["passed"] else 1)
