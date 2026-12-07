"""Bundle transaction/failure controls with synthetic evidence, never actual application qualification."""
import copy
import importlib.util
import json
from pathlib import Path
import shutil
import sys
import unittest
from unittest import mock
from zipfile import ZipFile

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True


def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module


preparer=load('preview_preparer',ROOT/'scripts/prepare-developer-preview.py')
fixture=load('artifact_fixture',ROOT/'scripts/tests/test_preview_artifact_contract.py')


class PreviewFinalizationTests(unittest.TestCase):
    def setUp(self):
        self.fixture=fixture.PreviewArtifactTests();self.fixture.setUp();self.addCleanup(self.fixture.doCleanups)
        self.base=self.fixture.base
        if not self.base.resolve().is_relative_to((ROOT/'.audit').resolve()):raise RuntimeError('Fixture cleanup escaped the intended workspace')
        self.manifest=copy.deepcopy(self.fixture.manifest)
        shutil.copytree(self.fixture.repo,self.base/'maven-repository')
        self.consumer=dict(independent_application=dict(tests=9,failures=0,errors=0,skipped=0),actual_forks_per_phase=2,distinct_evidenced_workers=8,executable_jar_smoke_test='passed',session_cleanup='verified')
        self.qualification=dict(status='PASSED',completed=True,sourceCommit=self.manifest['sourceCommit'],version=self.manifest['version'],junit=self.consumer['independent_application'],
                                mavenExitCode=0,actualForksPerPhase=2,evidencedWorkers=8,exactContainersAbsent=True,exactVolumesAbsent=True,artifactsUnchanged=True,observerStopped=True,observerErrors=[],
                                ownedContainerIds=[f'{i:064x}' for i in range(11)],ownedAnonymousVolumes=[dict(Name='b'*64,Driver='local',CreatedAt='2026-12-08T00:00:00Z')])
        preparer.save(self.base/'consumer.json',self.consumer);preparer.save(self.base/'qualification.json',self.qualification)
        self.manifest['central']=dict(skipUploadDefault=True,autoPublish=False,profileActivated=False,signingSkipped=True)
        self.manifest['buildTools']=[dict(path='scripts/'+name,sha256=preparer.digest(ROOT/'scripts'/name)) for name in preparer.artifacts.TOOLS]
        with ZipFile(self.base/'source.zip','w') as source:
            source.comment=self.manifest['sourceCommit'].encode('ascii')
            source.writestr('README.txt','Synthetic input fixture with a synthetic source comment; not an executed Git build')
            for row in self.manifest['buildTools']:source.write(ROOT/row['path'],row['path'])
        self.manifest['sourceArchiveSha256']=preparer.digest(self.base/'source.zip')
        self.files={'repository/'+row['path']:self.base/'maven-repository'/row['path'] for row in self.manifest['artifacts']}
        for name in ['consumer.json','qualification.json','source.zip']:self.files[name]=self.base/name
        for row in self.manifest['buildTools']:self.files[row['path']]=ROOT/row['path']
        for name in ['README.txt','examples/full-stack-spring/pom.xml','examples/full-stack-spring/.mvn/extensions.xml']:
            path=self.base/'bundle-inputs'/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text('Synthetic finalization control')
            self.files[name]=path
        preparer.save(self.base/'candidate.json',self.manifest)

    def assert_incomplete(self):self.assertIs(json.loads((self.base/'candidate.json').read_text())['completed'],False)

    def test_success_commits_manifest_only_after_zip_and_checksum(self):
        original=preparer.atomic_bytes;order=[]
        def observe(path,data):
            if path.name=='candidate.json' and json.loads(data)['completed']:
                meta=json.loads((self.base/'bundle.json').read_text());bundle=self.base/meta['bundle']
                self.assertTrue(bundle.is_file());self.assertTrue(bundle.with_suffix('.zip.sha256').is_file())
                self.assertEqual(preparer.digest(bundle),meta['sha256']);order.append('completion-last')
            return original(path,data)
        with mock.patch.object(preparer,'atomic_bytes',side_effect=observe):bundle,checksum=preparer.finalize(self.base,self.manifest,self.files)
        self.assertEqual(['completion-last'],order);self.assertEqual(checksum,preparer.digest(bundle))
        with ZipFile(bundle) as archive:self.assertEqual((self.base/'candidate.json').read_bytes(),archive.read('candidate.json'))
        self.assertTrue(json.loads((self.base/'candidate.json').read_text())['completed'])

    def test_zip_failure_cannot_mark_candidate_completed(self):
        with mock.patch.object(preparer,'ZipFile',side_effect=OSError('Injected ZIP creation failure')):
            with self.assertRaises(OSError):preparer.finalize(self.base,self.manifest,self.files)
        self.assert_incomplete();self.assertEqual([],list(self.base.glob('*.zip.sha256')))

    def test_checksum_failure_preserves_incomplete_manifest_and_failed_attempt(self):
        original=preparer.atomic_bytes
        def fail(path,data):
            if path.name.endswith('.zip.sha256'):raise OSError('Injected checksum write failure')
            return original(path,data)
        with mock.patch.object(preparer,'atomic_bytes',side_effect=fail):
            with self.assertRaises(OSError):preparer.finalize(self.base,self.manifest,self.files)
        self.assert_incomplete();self.assertEqual(2,len(list(self.base.glob('*.zip'))),'Both original source and failed bundle must be preserved')

    def test_missing_consumer_gates_and_noninteger_counts_are_rejected(self):
        for changed in [dict(self.consumer,session_cleanup='pending'),dict(self.consumer,actual_forks_per_phase=1),dict(self.consumer,independent_application=dict(tests=9,failures=False,errors=0,skipped=0))]:
            preparer.save(self.base/'consumer.json',changed)
            with self.assertRaises(ValueError):preparer.finalize(self.base,self.manifest,self.files)
            self.assert_incomplete()

    def test_incomplete_or_wrong_source_process_evidence_is_rejected(self):
        for key,value in [('completed',False),('sourceCommit','c'*40),('mavenExitCode',False),('exactVolumesAbsent',False),('observerErrors',['synthetic-observer-error'])]:
            changed=dict(self.qualification);changed[key]=value;preparer.save(self.base/'qualification.json',changed)
            with self.assertRaises(ValueError):preparer.finalize(self.base,self.manifest,self.files)
            self.assert_incomplete()

    def test_missing_bundle_artifact_and_corrupt_source_are_rejected(self):
        files=dict(self.files);files.pop(next(name for name in files if name.startswith('repository/')))
        with self.assertRaises(ValueError):preparer.finalize(self.base,self.manifest,files)
        self.assert_incomplete()
        (self.base/'source.zip').write_bytes(b'corrupted source')
        with self.assertRaises(ValueError):preparer.finalize(self.base,self.manifest,self.files)
        self.assert_incomplete()

    def test_an_existing_bundle_attempt_is_never_overwritten(self):
        bundle=self.base/f"testbranch-{self.manifest['version']}-{self.manifest['sourceCommit'][:12]}.zip";bundle.write_bytes(b'preserve attempt')
        with self.assertRaises(ValueError):preparer.finalize(self.base,self.manifest,self.files)
        self.assertEqual(b'preserve attempt',bundle.read_bytes());self.assert_incomplete()

    def test_completed_bundle_checker_rejects_changed_manifest_and_zip(self):
        bundle,_=preparer.finalize(self.base,self.manifest,self.files)
        record=preparer.artifacts.read_manifest(self.base/'bundle.json');raw=(self.base/'candidate.json').read_bytes();value=json.loads(raw)
        self.assertTrue(preparer.artifacts.validate_bundle(bundle,value,record,raw)['completed'])
        changed=copy.deepcopy(value);changed['completed']=False
        with self.assertRaises(ValueError):preparer.artifacts.validate_bundle(bundle,changed,record,preparer.encoded(changed))
        with bundle.open('ab') as stream:stream.write(b'corrupted appended bytes')
        with self.assertRaises(ValueError):preparer.artifacts.validate_bundle(bundle,value,record,raw)


if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(PreviewFinalizationTests))
    value=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==8)
    output=ROOT/'target/preview-finalization-tests.json';output.parent.mkdir(exist_ok=True);output.write_text(json.dumps(value,indent=2)+'\n')
    raise SystemExit(0 if value['passed'] else 1)
