"""Synthetic consumer-verifier controls; these are not executed application tests."""
import io
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]


class ReferenceVerifierTests(unittest.TestCase):
    def setUp(self):
        base = ROOT / '.audit/reference-verifier-controls'; base.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=base); self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name); scripts = self.base / 'scripts'; scripts.mkdir()
        for name in ('verify-reference-application.py', 'summarize-test-reports.py'):
            shutil.copyfile(ROOT / 'scripts' / name, scripts / name)
        self.script = scripts / 'verify-reference-application.py'
        self.project = self.base / 'examples/full-stack-spring'
        for phase, suffix in (('surefire','Test'),('failsafe','IT')):
            reports = self.project / 'target' / (phase + '-reports'); reports.mkdir(parents=True)
            evidence = self.project / 'target/evidence' / phase; evidence.mkdir(parents=True)
            names = [worker + suffix for worker in ('One','Two','Three','Four')]
            if phase == 'failsafe': names.append('ExecutableJarIT')
            for name in names:
                (reports / ('TEST-fixture.' + name + '.xml')).write_text('<testsuite name="fixture.'+name+'" tests="1" failures="0" errors="0" skipped="0"><testcase classname="fixture.'+name+'" name="syntheticControl"/></testsuite>')
            for i,name in enumerate(names[:4]):
                index=i+(4 if phase=='failsafe' else 0)
                (evidence/(name+'.properties')).write_text(f'pid={200+i%2}\ndatabase=tb_database_{index}\ntopic=topic-{index}\ngroup=group-{index}\nredisContainerId={index:064x}\nredisRunId={index:040x}\nserver=jdbc\\:postgresql\\://localhost\\:12345\nbroker=fixture-shared-broker\nredis=localhost\\:{12000+index}\n')
        results=self.project/'target/testbranch-results';results.mkdir()
        (results/'run.properties').write_text('cleanup=verified\nownerPid=100\n')
        embedded=io.BytesIO()
        with zipfile.ZipFile(embedded,'w') as jar:jar.writestr('org/postgresql/Driver.class',bytes.fromhex('cafebabe00000041'))
        with zipfile.ZipFile(self.project/'target/full-stack-spring-example-1.jar','w') as jar:
            jar.writestr('BOOT-INF/lib/postgresql-fixture.jar',embedded.getvalue())
            jar.writestr('BOOT-INF/classes/fixture/Application.class',bytes.fromhex('cafebabe00000041'))
            jar.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\nMain-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.Application\n')

    def run_verifier(self):
        return subprocess.run([sys.executable,'-I','-O',str(self.script),str(self.base/'result.json')],capture_output=True,text=True,timeout=20)

    def test_hidden_testcase_failure_is_not_a_consumer_pass(self):
        p=self.project/'target/surefire-reports/TEST-fixture.OneTest.xml'
        p.write_text(p.read_text().replace('/></testsuite>','><failure message="private-application-payload"/></testcase></testsuite>'))
        result=self.run_verifier()
        self.assertNotEqual(0,result.returncode,'An XML failure cannot be hidden by declared zero counts or optimized Python')
        self.assertFalse((self.base/'result.json').exists())

    def rejected(self):
        result=self.run_verifier();self.assertNotEqual(0,result.returncode,result.stdout)
        self.assertFalse((self.base/'result.json').exists())

    def test_valid_structural_fixture_is_accepted_without_claiming_java_execution(self):
        result=self.run_verifier();self.assertEqual(0,result.returncode,result.stderr)
        value=json.loads((self.base/'result.json').read_text())
        self.assertEqual(dict(tests=9,failures=0,errors=0,skipped=0),value['independent_application'])

    def test_hidden_skipped_testcase_is_rejected(self):
        p=self.project/'target/surefire-reports/TEST-fixture.OneTest.xml'
        p.write_text(p.read_text().replace('/></testsuite>','><skipped/></testcase></testsuite>'));self.rejected()

    def test_absent_zero_and_compensated_counts_are_rejected(self):
        p=self.project/'target/surefire-reports/TEST-fixture.OneTest.xml';original=p.read_text()
        for value in (original.replace('tests="1"','tests="0"'),original.replace(' tests="1"',''),original.replace('failures="0"','failures="-1"')):
            p.write_text(value);self.rejected()

    def test_duplicate_properties_cannot_hide_prior_values(self):
        p=self.project/'target/evidence/surefire/OneTest.properties';p.write_text('pid=999\n'+p.read_text());self.rejected()

    def test_nonnumeric_worker_pids_are_not_actual_forks(self):
        for p in (self.project/'target/evidence').rglob('*.properties'):p.write_text(p.read_text().replace('pid=200','pid=worker-a').replace('pid=201','pid=worker-b'))
        self.rejected()

    def test_missing_worker_evidence_is_rejected(self):
        (self.project/'target/evidence/surefire/OneTest.properties').unlink();self.rejected()

    def test_reused_resources_are_rejected(self):
        p=self.project/'target/evidence/surefire/OneTest.properties';p.write_text(p.read_text().replace('tb_database_0','tb_database_1'));self.rejected()

    def test_invalid_published_endpoint_is_rejected(self):
        for p in (self.project/'target/evidence').rglob('*.properties'):p.write_text(p.read_text().replace('12345','70000'))
        self.rejected()

    def test_executable_requires_real_entrypoint_and_driver_archive(self):
        path=self.project/'target/full-stack-spring-example-1.jar'
        with zipfile.ZipFile(path) as jar:entries={name:jar.read(name) for name in jar.namelist()}
        for key,value in (('BOOT-INF/lib/postgresql-fixture.jar',b''),('BOOT-INF/classes/fixture/Application.class',b'not bytecode')):
            changed=dict(entries);changed[key]=value
            with zipfile.ZipFile(path,'w') as jar:
                for name,data in changed.items():jar.writestr(name,data)
            self.rejected()

    def test_cleanup_must_be_verified_and_owner_must_be_distinct(self):
        p=self.project/'target/testbranch-results/run.properties'
        for value in ('cleanup=pending\nownerPid=100\n','cleanup=verified\nownerPid=200\n'):
            p.write_text(value);self.rejected()


if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ReferenceVerifierTests))
    value=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==11)
    output=ROOT/'target/reference-verifier-contract-tests.json';output.parent.mkdir(exist_ok=True);output.write_text(json.dumps(value,indent=2)+'\n')
    raise SystemExit(0 if value['passed'] else 1)
