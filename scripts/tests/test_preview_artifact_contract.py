"""Synthetic artifact inventory controls; no stub fixture is a release or Java execution result."""
import copy
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('preview_artifacts',ROOT/'scripts/verify-preview-artifacts.py')
contract=importlib.util.module_from_spec(spec);spec.loader.exec_module(contract)


class PreviewArtifactTests(unittest.TestCase):
    def setUp(self):
        base=ROOT/'.audit/preview-artifact-controls';base.mkdir(parents=True,exist_ok=True)
        self.temp=tempfile.TemporaryDirectory(dir=base);self.addCleanup(self.temp.cleanup)
        self.base=Path(self.temp.name);self.repo=self.base/'repository'
        self.manifest=dict(schemaVersion=1,sourceCommit='a'*40,version='0.1.0-preview.3',completed=False,artifacts=[])
        for row in contract.expected_artifacts(self.manifest['version']):
            c=row['coordinates'];path=self.repo/row['path'];path.parent.mkdir(parents=True,exist_ok=True)
            if c['type']=='pom':
                path.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>io.curiousfixes</groupId><artifactId>'+c['artifactId']+'</artifactId><version>'+c['version']+'</version></project>')
            else:
                symbol='io/curiousfixes/testbranch/'+contract.API[c['artifactId'].removeprefix('testbranch-')]
                with zipfile.ZipFile(path,'w') as jar:
                    if c['classifier']=='sources':jar.writestr(symbol+'.java','package '+symbol.rsplit('/',1)[0].replace('/','.')+'; public class '+symbol.rsplit('/',1)[1]+' { /* Synthetic checker fixture only */ }')
                    elif c['classifier']=='javadoc':
                        for name in ['index.html',symbol+'.html']:jar.writestr(name,'<html><body>Synthetic checker documentation '+('x'*128)+'</body></html>')
                    else:
                        jar.writestr(symbol+'.class',bytes.fromhex('cafebabe00000041'))
                        jar.writestr('META-INF/maven/io.curiousfixes/'+c['artifactId']+'/pom.properties','groupId=io.curiousfixes\nartifactId='+c['artifactId']+'\nversion='+c['version']+'\n')
            row.update(sourceCommit=self.manifest['sourceCommit'],bytes=path.stat().st_size,sha256=contract.digest(path))
            if c['type']=='jar':row['archive']=contract.archive_contents(path,c['artifactId'],c['classifier'],c['version'])
            self.manifest['artifacts'].append(row)

    def refresh(self,row):
        path=self.repo/row['path'];row.update(bytes=path.stat().st_size,sha256=contract.digest(path))

    def test_valid_structure_is_not_a_consumer_or_release_completion_claim(self):
        value=contract.validate_repository(self.repo,self.manifest)
        self.assertEqual(33,value['artifactFiles']);self.assertFalse(self.manifest['completed'])
        self.assertIn('not inferred',value['verificationScope'])

    def test_missing_duplicate_and_extra_inventory_rows_fail(self):
        for rows in ([],self.manifest['artifacts'][:-1],self.manifest['artifacts']+[self.manifest['artifacts'][0]],[self.manifest['artifacts'][0]]*33):
            with self.assertRaises(ValueError):contract.validate_repository(self.repo,dict(self.manifest,artifacts=rows))

    def test_wrong_hash_size_and_noninteger_size_fail(self):
        for key,value in [('sha256','b'*64),('bytes',True),('bytes',0),('bytes',99)]:
            changed=copy.deepcopy(self.manifest);changed['artifacts'][0][key]=value
            with self.assertRaises(ValueError):contract.validate_repository(self.repo,changed)
        changed=copy.deepcopy(self.manifest)
        next(row for row in changed['artifacts'] if row['coordinates']['classifier']=='sources')['archive']['entryCount']=True
        with self.assertRaises(ValueError):contract.validate_repository(self.repo,changed)

    def test_coordinate_and_source_mismatch_fail(self):
        for key,value in [('sourceCommit','b'*40),('coordinates',dict(groupId='wrong'))]:
            changed=copy.deepcopy(self.manifest);changed['artifacts'][0][key]=value
            with self.assertRaises(ValueError):contract.validate_repository(self.repo,changed)

    def test_traversal_does_not_read_or_modify_external_files(self):
        unrelated=self.base/'unrelated.txt';unrelated.write_text('preserved')
        changed=copy.deepcopy(self.manifest);changed['artifacts'][0]['path']='../unrelated.txt'
        with self.assertRaises(ValueError):contract.validate_repository(self.repo,changed)
        self.assertEqual('preserved',unrelated.read_text())

    def test_own_snapshot_fallback_files_are_rejected(self):
        p=self.repo/'io/curiousfixes/testbranch-core/0.1.0-SNAPSHOT/testbranch-core-0.1.0-SNAPSHOT.jar';p.parent.mkdir();p.write_bytes(b'synthetic stale snapshot')
        with self.assertRaises(ValueError):contract.validate_repository(self.repo,self.manifest)

    def test_self_consistent_wrong_external_pom_is_rejected(self):
        row=self.manifest['artifacts'][0];p=self.repo/row['path'];p.write_text(p.read_text().replace('testbranch-parent','wrong-artifact'));self.refresh(row)
        with self.assertRaises(ValueError):contract.validate_repository(self.repo,self.manifest)

    def test_parent_and_own_dependency_cannot_select_another_version(self):
        row=self.manifest['artifacts'][0];p=self.repo/row['path'];original=p.read_text()
        for body in ('<parent><groupId>io.curiousfixes</groupId><artifactId>testbranch-parent</artifactId><version>0.1.0-preview.2</version></parent>',
                     '<dependencies><dependency><groupId>io.curiousfixes</groupId><artifactId>testbranch-core</artifactId><version>0.1.0-SNAPSHOT</version></dependency></dependencies>'):
            p.write_text(original.replace('</project>',body+'</project>'));self.refresh(row)
            with self.assertRaises(ValueError):contract.validate_repository(self.repo,self.manifest)

    def test_self_consistent_missing_api_and_wrong_embedded_coordinates_fail(self):
        row=next(r for r in self.manifest['artifacts'] if r['coordinates']['type']=='jar' and r['coordinates']['classifier'] is None)
        path=self.repo/row['path']
        with zipfile.ZipFile(path) as jar:original={n:jar.read(n) for n in jar.namelist()}
        for mode in ('missing-api','wrong-embedded-version'):
            changed=dict(original)
            if mode=='missing-api':changed={n:v for n,v in changed.items() if not n.endswith('.class')}
            else:
                name=next(n for n in changed if n.endswith('pom.properties'));changed[name]=changed[name].replace(b'preview.3',b'preview.2')
            with zipfile.ZipFile(path,'w') as jar:
                for name,data in changed.items():jar.writestr(name,data)
            self.refresh(row)
            with self.assertRaises(ValueError):contract.validate_repository(self.repo,self.manifest)

    def test_manifest_duplicate_nonfinite_and_oversized_inputs_fail(self):
        p=self.base/'manifest.json'
        for text in ['{"version":1,"version":2}','{"value":NaN}']:
            p.write_text(text)
            with self.assertRaises(ValueError):contract.read_manifest(p)
        with p.open('wb') as stream:stream.truncate(1048577)
        with self.assertRaises(ValueError):contract.read_manifest(p)


if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(PreviewArtifactTests))
    value=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==10)
    output=ROOT/'target/preview-artifact-contract-tests.json';output.parent.mkdir(exist_ok=True);output.write_text(json.dumps(value,indent=2)+'\n')
    raise SystemExit(0 if value['passed'] else 1)
