"""Synthetic artifact/POM controls, not Java execution or release qualification evidence."""
import copy
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import types
import unittest
from unittest import mock
import zipfile
sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/qualify-versioned-forks.py"
spec = importlib.util.spec_from_file_location("fork_probe", SCRIPT)
probe = importlib.util.module_from_spec(spec); spec.loader.exec_module(probe)
API = {"core": "core/WorkerEnvironment", "postgres": "postgres/PostgreSqlTestBranch", "junit5": "junit5/TestBranchEnvironment",
       "spring-boot": "spring/boot/TestBranchSpringEnvironment", "redis": "redis/RedisTestBranch", "kafka": "kafka/KafkaTestBranch",
       "coordinator": "coordinator/PostgreSqlCoordinator", "maven-extension": "maven/TestBranchLifecycleParticipant"}


class ProbeContractTests(unittest.TestCase):
    def setUp(self):
        base = ROOT / ".audit/versioned-probe-contract-tests"; base.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=base); self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name); self.repo = self.base / "consumer-repository"
        self.manifest = {"sourceCommit": "a" * 40, "version": "0.1.0-audit." + "a" * 12, "artifacts": [], "preparationToolSha256": probe.digest(SCRIPT)}
        version = self.manifest["version"]
        for name in ("testbranch-parent",) + tuple("testbranch-" + name for name in API):
            suffixes = (".pom",) if name == "testbranch-parent" else (".pom", ".jar", "-sources.jar", "-javadoc.jar")
            for suffix in suffixes:
                path = self.repo / "io/curiousfixes" / name / version / (name + "-" + version + suffix)
                path.parent.mkdir(parents=True, exist_ok=True)
                if suffix == ".pom":
                    path.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>io.curiousfixes</groupId><artifactId>' + name + '</artifactId><version>' + version + '</version></project>')
                else:
                    symbol = "io/curiousfixes/testbranch/" + API[name.removeprefix("testbranch-")]
                    with zipfile.ZipFile(path, "w") as jar:
                        if suffix == "-sources.jar": jar.writestr(symbol + ".java", "// Synthetic source fixture; not executed")
                        elif suffix == "-javadoc.jar":
                            jar.writestr("index.html", "<html>Synthetic contract fixture</html>"); jar.writestr(symbol + ".html", "<html>API fixture</html>")
                        else: jar.writestr(symbol + ".class", bytes.fromhex("cafebabe00000041"))
                self.manifest["artifacts"].append({"path": path.relative_to(self.repo).as_posix(), "bytes": path.stat().st_size, "sha256": probe.digest(path)})

    def row(self, ending):
        return next(row for row in self.manifest["artifacts"] if row["path"].endswith(ending))

    def refresh(self, row):
        path = self.repo / row["path"]; row.update(bytes=path.stat().st_size, sha256=probe.digest(path))

    def test_valid_structural_inventory(self):
        self.assertEqual(33, len(self.manifest["artifacts"]))
        probe.verify_inventory(self.repo, self.manifest)
        preview = copy.deepcopy(self.manifest); preview['version'] = '0.1.0-preview.3'
        for row in preview['artifacts']:
            original = self.repo / row['path']; row['path'] = row['path'].replace(self.manifest['version'], preview['version'])
            target = self.repo / row['path']; target.parent.mkdir(parents=True, exist_ok=True)
            data = original.read_bytes()
            if original.suffix == '.pom': data = data.replace(self.manifest['version'].encode(), preview['version'].encode())
            target.write_bytes(data); row.update(bytes=target.stat().st_size, sha256=probe.digest(target))
        probe.verify_inventory(self.repo, preview)

    def test_corrupted_hash_and_size_are_rejected(self):
        for key, value in (("bytes", True), ("bytes", 0), ("bytes", 99), ("sha256", "b" * 64), ("sha256", "malformed")):
            changed = copy.deepcopy(self.manifest); changed["artifacts"][0][key] = value
            with self.assertRaises(ValueError): probe.verify_inventory(self.repo, changed)

    def test_missing_extra_and_duplicate_inventory_rows_are_rejected(self):
        for rows in ([], self.manifest["artifacts"][:-1], self.manifest["artifacts"] + [self.manifest["artifacts"][0]], [self.manifest["artifacts"][0]] * 33):
            changed = dict(self.manifest, artifacts=rows)
            with self.assertRaises(ValueError): probe.verify_inventory(self.repo, changed)

    def test_path_traversal_does_not_read_or_mutate_external_file(self):
        unrelated = self.base / "unrelated.txt"; unrelated.write_text("preserved")
        changed = copy.deepcopy(self.manifest); changed["artifacts"][0]["path"] = "../unrelated.txt"
        with self.assertRaises(ValueError): probe.verify_inventory(self.repo, changed)
        self.assertEqual("preserved", unrelated.read_text())

    def test_self_consistent_wrong_pom_coordinates_are_rejected(self):
        row = self.row(".pom"); path = self.repo / row["path"]
        path.write_text(path.read_text().replace("testbranch-parent", "wrong-coordinate")); self.refresh(row)
        with self.assertRaises(ValueError): probe.verify_inventory(self.repo, self.manifest)

    def test_self_consistent_snapshot_dependency_is_rejected(self):
        row = self.row(".pom"); path = self.repo / row["path"]
        path.write_text(path.read_text().replace("</project>", "<dependencies><dependency><groupId>io.curiousfixes</groupId><artifactId>testbranch-core</artifactId><version>0.1.0-SNAPSHOT</version></dependency></dependencies></project>")); self.refresh(row)
        with self.assertRaises(ValueError): probe.verify_inventory(self.repo, self.manifest)

    def test_self_consistent_missing_api_bytecode_is_rejected(self):
        row = next(row for row in self.manifest["artifacts"] if row["path"].endswith(".jar") and not row["path"].endswith(("-sources.jar", "-javadoc.jar")))
        with zipfile.ZipFile(self.repo / row["path"], "w") as jar: jar.writestr("unrelated/Stub.class", bytes.fromhex("cafebabe00000041"))
        self.refresh(row)
        with self.assertRaises(ValueError): probe.verify_inventory(self.repo, self.manifest)

    def test_crlf_fork_parameterization_validates_both_plugin_system_properties(self):
        source = self.base / "source"; source.mkdir(); (source / "src").mkdir()
        (source / "src/unchanged.txt").write_text("business fixture")
        pom = (ROOT / "examples/full-stack-spring/pom.xml").read_text().replace("\r\n", "\n").replace("\n", "\r\n")
        (source / "pom.xml").write_bytes(pom.encode())
        result = probe.parameterize_consumer(source, self.base / "consumer")
        self.assertEqual(probe.digest(self.base / "consumer/pom.xml"), result["afterSha256"])
        self.assertEqual("business fixture", (self.base / "consumer/src/unchanged.txt").read_text())
        (source / "pom.xml").write_text(pom.replace("<forkCount>2</forkCount>", "<forkCount>1</forkCount>", 1))
        with self.assertRaises(ValueError): probe.parameterize_consumer(source, self.base / "bad-consumer")

    def test_resource_guard_refuses_before_maven_or_docker_launch(self):
        (self.base / "experiment.json").write_text(json.dumps(self.manifest))
        (self.base / "validated-setup.json").write_text('{"valid":true}')
        (self.base / "consumer-settings.xml").write_text('<settings/>')
        with mock.patch.object(probe, "host_free_bytes", return_value=0), mock.patch.object(probe, "private_directory", side_effect=lambda path: path.mkdir()), mock.patch.object(probe.subprocess, "Popen") as launch:
            with self.assertRaises(SystemExit) as result: probe.run(types.SimpleNamespace(experiment=self.base, forks=4, attempt=1))
            self.assertEqual(2, result.exception.code); launch.assert_not_called()
        value = json.loads((self.base / "probe-forks4-attempt1/result.json").read_text())
        self.assertEqual("BLOCKED_HEADROOM", value["status"]); self.assertFalse(value["completed"])

    def test_optimized_python_rejects_corrupt_manifest_before_launch(self):
        changed = dict(self.manifest, artifacts=[])
        (self.base / "experiment.json").write_text(json.dumps(changed))
        (self.base / "validated-setup.json").write_text('{"valid":true}')
        (self.base / "consumer-settings.xml").write_text('<settings/>')
        result = subprocess.run([sys.executable, "-I", "-O", str(SCRIPT), "run", "--experiment", str(self.base), "--forks", "4", "--attempt", "1"], capture_output=True, text=True, timeout=20)
        self.assertNotEqual(0, result.returncode); self.assertIn("verify_inventory", result.stderr)
        self.assertFalse((self.base / "probe-forks4-attempt1/project").exists())

    def phase_rows(self):
        rows = []
        phases = ('CLIENT_ACQUIRE', 'SERVER_ACQUIRE', 'SERVER_QUEUE_ARRIVAL', 'SERVER_QUEUE', 'SERVER_POSTGRES', 'SERVER_KAFKA', 'SERVER_REDIS', 'SERVER_MANIFEST', 'SERVER_RESPONSE', 'POSTGRES_SOCKET_CONNECT', 'POSTGRES_INCARNATION_INSPECT', 'POSTGRES_JDBC_CONNECT', 'POSTGRES_SERVER_IDENTITY', 'POSTGRES_DATABASE_CLONE', 'POSTGRES_HIKARI_INIT')
        for index in range(9):
            rows += [dict(traceId=str(index), phase=phase, outcome='completed') for phase in phases]
        return rows

    def test_phase_contract_counts_executable_application_acquisition(self):
        self.assertEqual(9, probe.verify_phase_rows(self.phase_rows(), 4))

    def test_phase_contract_rejects_missing_duplicates_mismatch_and_failure(self):
        valid = self.phase_rows()
        for changed in (valid[1:], valid + [valid[0]], [row for row in valid if row['phase'] != 'SERVER_MANIFEST']):
            with self.assertRaises(ValueError): probe.verify_phase_rows(changed, 4)
        for key, value in (('traceId', 'unmatched-client'), ('outcome', 'failed')):
            changed = copy.deepcopy(valid); changed[0][key] = value
            with self.assertRaises(ValueError): probe.verify_phase_rows(changed, 4)

    def test_only_exact_daemon_not_found_proves_owned_resource_absence(self):
        identity='a'*64
        self.assertTrue(probe.missing_owned_resource('Error response from daemon: No such container: '+identity,'container',identity))
        self.assertTrue(probe.missing_owned_resource('Error: No such object: '+identity,'container',identity))
        self.assertTrue(probe.missing_owned_resource('Error response from daemon: get '+identity+': no such volume','volume',identity))
        for text in ('Cannot connect: no such file or directory','Docker endpoint not found','Error response from daemon: No such container: '+'b'*64,'permission denied','Error response from daemon: No such container: '+identity+'\nconnection failed'):
            self.assertFalse(probe.missing_owned_resource(text,'container',identity))


if __name__ == "__main__":
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ProbeContractTests))
    summary = dict(tests=result.testsRun, failures=len(result.failures), errors=len(result.errors), skipped=len(result.skipped), passed=result.wasSuccessful() and result.testsRun == 13)
    output = ROOT / "target/versioned-probe-contract-tests.json"; output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(summary, indent=2) + "\n")
    raise SystemExit(0 if summary["passed"] else 1)
