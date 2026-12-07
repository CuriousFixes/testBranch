"""Independent synthetic XML controls; these fixtures are not executed Java test evidence."""
import argparse
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "scripts/summarize-test-reports.py"
MODULES = {"testbranch-core": ("surefire",), "testbranch-postgres": ("surefire", "failsafe"),
           "testbranch-kafka": ("failsafe",), "testbranch-redis": ("failsafe",),
           "testbranch-coordinator": ("surefire", "failsafe"), "testbranch-junit5": ("failsafe",),
           "testbranch-spring-boot": ("failsafe",), "testbranch-integration-tests": ("failsafe",)}


class ReportContractTests(unittest.TestCase):
    def setUp(self):
        base = ROOT / ".audit/report-contract-tests"; base.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=base); self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "scripts").mkdir(); shutil.copyfile(SOURCE, self.root / "scripts/summarize-test-reports.py")
        for module, kinds in MODULES.items():
            for kind in kinds:
                name = "UnitTest" if kind == "surefire" else "IntegrationIT"
                source = self.root / module / "src/test/java" / (name + ".java")
                source.parent.mkdir(parents=True, exist_ok=True); source.write_text("package fixture; class " + name + " {}")
                report = self.root / module / "target" / (kind + "-reports") / ("TEST-fixture." + name + ".xml")
                report.parent.mkdir(parents=True)
                suite = ET.Element("testsuite", name="fixture." + name, tests="1", failures="0", errors="0", skipped="0")
                ET.SubElement(suite, "testcase", classname="fixture." + name, name="executed")
                ET.ElementTree(suite).write(report)
        self.report = self.root / "testbranch-core/target/surefire-reports/TEST-fixture.UnitTest.xml"
        self.original = self.report.read_bytes()

    def invoke(self):
        return subprocess.run([sys.executable, "-I", str(self.root / "scripts/summarize-test-reports.py")],
                              capture_output=True, text=True, timeout=10)

    def test_valid_executed_counts_pass(self):
        result = self.invoke(); self.assertEqual(0, result.returncode, result.stderr)
        value = json.loads(result.stdout)
        self.assertEqual(3, value["root_reactor"]["surefire"]["tests"])
        self.assertEqual(7, value["root_reactor"]["failsafe"]["tests"])

    def test_missing_counts_are_rejected(self):
        for key in ("tests", "failures", "errors", "skipped"):
            suite = ET.fromstring(self.original); del suite.attrib[key]; ET.ElementTree(suite).write(self.report)
            self.assertNotEqual(0, self.invoke().returncode)

    def test_negative_and_noncanonical_counts_are_rejected(self):
        for value in ("-1", "+1", "1.0", "true", "\u0661"):
            suite = ET.fromstring(self.original); suite.set("tests", value); ET.ElementTree(suite).write(self.report)
            self.assertNotEqual(0, self.invoke().returncode)

    def test_zero_case_suite_is_rejected(self):
        suite = ET.fromstring(self.original); suite.remove(suite.find("testcase")); suite.set("tests", "0")
        ET.ElementTree(suite).write(self.report); self.assertNotEqual(0, self.invoke().returncode)

    def test_mismatched_declared_test_count_is_rejected(self):
        suite = ET.fromstring(self.original); suite.set("tests", "2"); ET.ElementTree(suite).write(self.report)
        self.assertNotEqual(0, self.invoke().returncode)

    def test_hidden_failure_error_and_skip_are_rejected(self):
        for tag in ("failure", "error", "skipped"):
            suite = ET.fromstring(self.original); ET.SubElement(suite.find("testcase"), tag)
            ET.ElementTree(suite).write(self.report); self.assertNotEqual(0, self.invoke().returncode)

    def test_retried_failures_are_not_ordinary_passes(self):
        for tag in ("flakyFailure", "flakyError", "rerunFailure", "rerunError"):
            suite = ET.fromstring(self.original); ET.SubElement(suite.find("testcase"), tag)
            ET.ElementTree(suite).write(self.report); self.assertNotEqual(0, self.invoke().returncode)

    def test_duplicate_suites_are_rejected(self):
        self.report.with_name("TEST-duplicate.xml").write_bytes(self.original)
        self.assertNotEqual(0, self.invoke().returncode)

    def test_missing_report_is_rejected(self):
        self.report.unlink(); self.assertNotEqual(0, self.invoke().returncode)

    def test_unexpected_suite_is_rejected(self):
        suite = ET.fromstring(self.original); suite.set("name", "fixture.UnexpectedTest")
        ET.ElementTree(suite).write(self.report.with_name("TEST-unexpected.xml"))
        self.assertNotEqual(0, self.invoke().returncode)

    def test_duplicate_cases_are_rejected(self):
        suite = ET.fromstring(self.original); suite.set("tests", "2")
        ET.SubElement(suite, "testcase", classname="fixture.UnitTest", name="executed")
        ET.ElementTree(suite).write(self.report); self.assertNotEqual(0, self.invoke().returncode)

    def test_malformed_or_entity_xml_is_rejected(self):
        for text in ("not XML", '<!DOCTYPE testsuite [<!ENTITY fake "expanded">]><testsuite name="fake" tests="1"/>'):
            self.report.write_text(text); self.assertNotEqual(0, self.invoke().returncode)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(); parser.add_argument("--source", type=Path, default=SOURCE)
    args = parser.parse_args(); SOURCE = args.source.resolve()
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ReportContractTests))
    summary = dict(tests=result.testsRun, failures=len(result.failures), errors=len(result.errors), skipped=len(result.skipped),
                   passed=result.wasSuccessful() and result.testsRun == 12)
    path = ROOT / "target/report-contract-tests.json"; path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps(summary, indent=2) + "\n")
    raise SystemExit(0 if summary["passed"] else 1)
