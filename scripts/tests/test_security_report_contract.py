"""Scanner checker controls, not executed vulnerability or CodeQL findings evidence."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import importlib.util

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('security_contract', ROOT / 'scripts/verify-security-report.py')
contract = importlib.util.module_from_spec(spec); spec.loader.exec_module(contract)


class SecurityReportTests(unittest.TestCase):
    def image(self):
        return dict(SchemaVersion=2, ArtifactType='container_image', Trivy={'Version': '0.77.0'}, CreatedAt='2026-12-07T00:00:00Z',
                    Metadata={'ImageID':'sha256:'+'a'*64, 'ImageConfig':{'config':{'Labels':{'io.curiousfixes.testbranch.image.source-sha256':'b'*64}}}},
                    Results=[{'Target':'synthetic Alpine target', 'Class':'os-pkgs', 'Type':'alpine'}])

    def bom(self):
        return {'bomFormat':'CycloneDX','specVersion':'1.6','components':[{'group':'example','name':'library','version':'1','purl':'pkg:maven/example/library@1?type=jar'}]}

    def osv(self):
        return {'results':[{'source':{'path':'bom.json','type':'sbom'},'packages':[{'package':{'name':'example:library','version':'1','ecosystem':'Maven','purl':'pkg:maven/example/library@1?type=jar'}}]}]}

    def sarif(self):
        return {'version':'2.1.0','runs':[{'tool':{'driver':{'name':'CodeQL'}},'results':[],'invocations':[{'executionSuccessful':True}]}]}

    def test_valid_container_scan_identity_and_source(self):
        self.assertEqual(1, contract.trivy(self.image(), 'sha256:'+'a'*64, 'b'*64)['scanTargets'])

    def test_missing_empty_and_unknown_scan_targets_fail(self):
        for targets in (None, [], {}, [{'Class':'unexecuted','Type':'alpine','Target':'fixture'}]):
            changed=self.image(); changed['Results']=targets
            with self.assertRaises(ValueError): contract.trivy(changed)

    def test_container_identity_and_source_drift_fail(self):
        for image, source in (('sha256:'+'c'*64,'b'*64),('sha256:'+'a'*64,'c'*64)):
            with self.assertRaises(ValueError): contract.trivy(self.image(),image,source)

    def test_container_findings_and_errors_fail(self):
        for key,value in (('Vulnerabilities',[{'VulnerabilityID':'synthetic'}]),('Vulnerabilities',{}),('Error','scanner failed')):
            changed=self.image();changed['Results'][0][key]=value
            with self.assertRaises(ValueError): contract.trivy(changed)

    def test_missing_container_version_metadata_timestamp_fail(self):
        for key in ('Trivy','Metadata','CreatedAt','SchemaVersion'):
            changed=self.image();del changed[key]
            with self.assertRaises((ValueError,KeyError)): contract.trivy(changed)

    def test_valid_exact_osv_package_coverage(self):
        self.assertEqual({'packages':1,'findings':0,'exactPackageIdentityCoverage':True},contract.osv_coverage(self.osv(),self.bom()))

    def test_same_count_wrong_osv_package_is_rejected(self):
        changed=self.osv();pkg=changed['results'][0]['packages'][0]['package'];pkg.update(name='example:unrelated',purl='pkg:maven/example/unrelated@1?type=jar')
        with self.assertRaises(ValueError): contract.osv_coverage(changed,self.bom())

    def test_missing_and_duplicate_osv_inventory_fail(self):
        for rows in ([],self.osv()['results'][0]['packages']*2):
            changed=self.osv();changed['results'][0]['packages']=rows
            with self.assertRaises(ValueError): contract.osv_coverage(changed,self.bom())

    def test_osv_findings_or_coordinate_disagreement_fail(self):
        changed=self.osv();changed['results'][0]['packages'][0]['vulnerabilities']=[{'id':'synthetic'}]
        with self.assertRaises(ValueError): contract.osv_coverage(changed,self.bom())
        changed=self.osv();changed['results'][0]['packages'][0]['package']['version']='different'
        with self.assertRaises(ValueError): contract.osv_coverage(changed,self.bom())

    def test_bom_empty_duplicates_and_malformed_coordinates_fail(self):
        for rows in ([],self.bom()['components']*2,[dict(self.bom()['components'][0],purl='pkg:maven/malformed')]):
            changed=self.bom();changed['components']=rows
            with self.assertRaises(ValueError): contract.bom_packages(changed)

    def test_sarif_requires_actual_runs_results_and_invocations(self):
        self.assertTrue(contract.sarif(self.sarif(),'CodeQL')['executionSuccessful'])
        for changed in ({'version':'2.1.0','runs':[]},dict(self.sarif(),runs=[{'tool':{'driver':{'name':'CodeQL'}}}])):
            with self.assertRaises(ValueError): contract.sarif(changed,'CodeQL')

    def test_sarif_failed_execution_wrong_tool_findings_and_errors_fail(self):
        values=[]
        for key,value in (('executionSuccessful',False),('exitCode',1),('exitCode',False),('toolExecutionNotifications',[{'level':'error'}])):
            changed=self.sarif();changed['runs'][0]['invocations'][0][key]=value;values.append(changed)
        changed=self.sarif();changed['runs'][0]['results']=[{'ruleId':'synthetic'}];values.append(changed)
        changed=self.sarif();changed['runs'][0]['tool']['driver']['name']='different';values.append(changed)
        for changed in values:
            with self.assertRaises(ValueError): contract.sarif(changed,'CodeQL')

    def test_json_duplicate_nonfinite_missing_and_oversized_inputs_fail(self):
        base=ROOT/'.audit/security-report-controls';base.mkdir(parents=True,exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as name:
            p=Path(name)/'input.json'
            for value in ('{"runs":[],"runs":[]}','{"value":NaN}','not JSON'):
                p.write_text(value)
                with self.assertRaises(ValueError): contract.read(p)
            p.unlink()
            with self.assertRaises(ValueError): contract.read(p)
            with p.open('wb') as stream:stream.truncate(67108865)
            with self.assertRaises(ValueError): contract.read(p)

    def test_empty_reports_cannot_write_success_evidence(self):
        base = ROOT / '.audit/security-report-controls'; base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as name:
            root = Path(name); scripts = root / 'scripts'; scripts.mkdir(); audit = root / '.audit'; audit.mkdir()
            shutil.copyfile(ROOT / 'scripts/collect-security-evidence.py', scripts / 'collect-security-evidence.py')
            contract = ROOT / 'scripts/verify-security-report.py'
            if contract.exists(): shutil.copyfile(contract, scripts / contract.name)
            for provider in ('postgres', 'redis', 'kafka', 'toxiproxy'):
                (audit / f'trivy-{provider}-patched.json').write_text(json.dumps({'CreatedAt': '2026-12-07T00:00:00Z', 'Metadata': {'ImageID': 'sha256:' + 'a' * 64}}))
            (audit / 'reference').mkdir()
            for prefix in ('', 'reference/'):
                (audit / prefix / 'bom.json').write_text('{"components":[]}')
            for file in ('osv.json', 'reference-osv.json'): (audit / file).write_text('{"results":[]}')
            result = subprocess.run([sys.executable, '-I', '-O', str(scripts / 'collect-security-evidence.py')], capture_output=True, timeout=20)
            self.assertNotEqual(0, result.returncode, 'Absent scans and empty inventories must fail')
            self.assertFalse((audit / 'security-summary.json').exists(), 'A failed gate must not emit success evidence')
            self.assertFalse((root / 'docs/security-qualification.md').exists())


if __name__ == '__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(SecurityReportTests))
    summary=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==14)
    output=ROOT/'target/security-report-contract-tests.json';output.parent.mkdir(exist_ok=True);output.write_text(json.dumps(summary,indent=2)+'\n')
    raise SystemExit(0 if summary['passed'] else 1)
