"""Run a bounded four-strategy actual-Maven-fork comparison using completed preview bytes."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def module(name):
    spec = importlib.util.spec_from_file_location(name.replace('-', '_'), ROOT/'scripts'/name)
    result = importlib.util.module_from_spec(spec); spec.loader.exec_module(result); return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--preview', type=Path, required=True)
    parser.add_argument('--destination', type=Path, required=True)
    parser.add_argument('--workers', type=int, choices=(1,2,4,8), required=True)
    parser.add_argument('--size', choices=('SMALL','MEDIUM','LARGE'), required=True)
    parser.add_argument('--profile', action='store_true')
    parser.add_argument('--compile-only', action='store_true', help='Compile contract only; does not qualify any benchmark trial')
    args = parser.parse_args(); preview=args.preview.resolve(); destination=args.destination.resolve()
    require(destination.is_relative_to((ROOT/'.audit').resolve()), 'Preserve generated work in ignored .audit')
    artifacts=module('verify-preview-artifacts.py'); probe=module('qualify-versioned-forks.py')
    manifest=artifacts.read_manifest(preview/'candidate.json'); record=artifacts.read_manifest(preview/'bundle.json')
    bundle=preview/record['bundle']
    artifacts.validate_bundle(bundle,manifest,record,(preview/'candidate.json').read_bytes())
    require(bundle.with_suffix('.zip.sha256').read_text()==record['sha256']+'  '+bundle.name+'\n','Checksum mismatch')
    probe.private_directory(destination)
    required=(args.workers+2)*1024**3+args.workers*384*1024**2+512*1024**2
    state=dict(librarySourceCommit=manifest['sourceCommit'],version=manifest['version'],bundleSha256=record['sha256'],
               qualificationCommit=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),
               workers=args.workers,size=args.size,profile=args.profile,completed=False,
               hostFreeBytes=probe.host_free_bytes(),requiredHostBytes=required,status='BLOCKED_HEADROOM')
    result=destination/'result.json'
    def save(): result.write_text(json.dumps(state,indent=2)+'\n')
    save()
    if state['hostFreeBytes']<required: return 2
    stage=destination/'project';shutil.copytree(ROOT/'qualification/forks',stage,ignore=shutil.ignore_patterns('target'))
    pom=stage/'pom.xml';before=pom.read_bytes();pom.write_bytes(before.replace(b'0.1.0-SNAPSHOT',manifest['version'].encode('ascii')))
    state['pomTransform']=dict(beforeSha256=hashlib.sha256(before).hexdigest(),afterSha256=hashlib.sha256(pom.read_bytes()).hexdigest())
    state['qualificationSources']=[dict(path=str(p.relative_to(stage)),sha256=hashlib.sha256(p.read_bytes()).hexdigest()) for p in sorted(stage.rglob('*')) if p.is_file()]
    repository=destination/'repository';repository.mkdir()
    with zipfile.ZipFile(bundle) as archive:
        for row in manifest['artifacts']:
            target=repository/row['path'];target.parent.mkdir(parents=True,exist_ok=True)
            target.write_bytes(archive.read('repository/'+row['path']))
    artifacts.validate_repository(repository,manifest)
    cache=destination/'third-party-cache';cache.mkdir()
    home=Path.home()/'.m2/repository'
    for path in home.rglob('*'):
        if not path.is_file() or path.is_symlink():continue
        relative=path.relative_to(home)
        if relative.as_posix().startswith('io/curiousfixes/'):continue
        target=cache/relative;target.parent.mkdir(parents=True,exist_ok=True)
        try:os.link(path,target)
        except OSError:shutil.copyfile(path,target)
    settings=destination/'settings.xml';module('prepare-developer-preview.py').settings(settings,cache)
    maven=shutil.which('mvn.cmd' if os.name=='nt' else 'mvn');java=shutil.which('java')
    require(maven is not None and java is not None,'Maven and Java are required')
    env=os.environ|{'MAVEN_OPTS':'-Xmx512m -XX:ActiveProcessorCount=2','TESTCONTAINERS_RYUK_DISABLED':'true'}
    if os.name=='nt':env['DOCKER_HOST']='npipe:////./pipe/docker_engine_linux'
    state['mavenVersion']=subprocess.check_output([maven,'-version'],env=env,stderr=subprocess.STDOUT,text=True)
    state['javaVersion']=subprocess.check_output([java,'-version'],env=env,stderr=subprocess.STDOUT,text=True)
    state['docker']=json.loads(subprocess.check_output(['docker','info','--format','{"id":{{json .ID}},"memoryBytes":{{.MemTotal}},"cpuCount":{{.NCPU}},"serverVersion":{{json .ServerVersion}}}'],env=env,text=True))
    if state['docker']['memoryBytes']<required:
        state['status']='BLOCKED_DOCKER_CAPACITY';save();return 2
    command=[maven,'-B','-ntp','--settings',str(settings),'-Dmaven.repo.local='+str(repository),'-DskipTests','package',
             'org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath','-Dmdep.outputFile=classpath.txt']
    state['status']='COMPILING';save()
    with (destination/'compile.log').open('wb') as log:
        compile_process=subprocess.Popen(command,cwd=stage,env=env,stdout=log,stderr=subprocess.STDOUT)
        state['compilePid']=compile_process.pid;save()
        try:state['compileExit']=compile_process.wait(timeout=600)
        except subprocess.TimeoutExpired:
            state['status']='PENDING_COMPILE';save();return 3
    save();require(state['compileExit']==0,'Benchmark compilation failed; preserve evidence')
    contracts=destination/'envelope-contract'
    with (destination/'envelope-contract.log').open('wb') as log:
        checked=subprocess.Popen([maven,'-B','-ntp','--settings',str(settings),'-Dmaven.repo.local='+str(repository),'-Dtest=WorkerEnvelopeTest','-Dbenchmark.run='+str(contracts),'test'],cwd=stage,env=env,stdout=log,stderr=subprocess.STDOUT)
        state.update(status='CONTRACT_RUNNING',envelopeContractPid=checked.pid);save()
        try:state['envelopeContractExit']=checked.wait(timeout=300)
        except subprocess.TimeoutExpired:
            state['status']='PENDING_CONTRACT';save();return 3
    save();require(state['envelopeContractExit']==0,'Worker envelope security contract failed')
    reports=module('summarize-test-reports.py');_,counts=reports.validated_suite(contracts/'surefire-reports/TEST-qualification.WorkerEnvelopeTest.xml')
    require(counts==dict(tests=3,failures=0,errors=0,skipped=0),'Incomplete envelope contract')
    state['envelopeContractJUnit']=counts;save()
    if args.compile_only:
        state.update(status='COMPILED_AND_CONTRACT_TESTED',completed=False,measuredRows=0);save();return 0
    classpath=str(stage/'target/classes')+os.pathsep+(stage/'classpath.txt').read_text().strip()
    command=[java,'-Xmx512m','-XX:ActiveProcessorCount=2','-Dbenchmark.project='+str(stage),'-Dbenchmark.maven='+maven,
             '-Dbenchmark.repository='+str(repository),'-Dbenchmark.settings='+str(settings),'-cp',classpath,
             'qualification.ForkScaleBenchmark',str(destination/'results.csv'),'3',str(args.workers),str(args.profile).lower(),args.size]
    state['status']='RUNNING';save()
    with (destination/'benchmark.log').open('wb') as log:
        process=subprocess.Popen(command,cwd=stage,env=env,stdout=log,stderr=subprocess.STDOUT)
        state['benchmarkPid']=process.pid;save()
        try:state['benchmarkExit']=process.wait(timeout=2400)
        except subprocess.TimeoutExpired:
            state['status']='PENDING_BENCHMARK';save();return 3
    state['status']='FAILED' if state['benchmarkExit'] else 'VERIFYING';save()
    require(state['benchmarkExit']==0,'Benchmark failed; all failed attempts and ownership witnesses retained')
    import csv
    with (destination/'results.csv').open(newline='') as stream: rows=list(csv.DictReader(stream))
    require(len(rows)==12 and all(row['status']=='PASS' and row['owned_leaks']=='0' for row in rows),'Incomplete/failed measurements')
    require({(row['strategy'],int(row['trial'])) for row in rows}=={(strategy,trial) for strategy in ('SEQUENTIAL','DUPLICATED','MANUAL_SHARED','TESTBRANCH') for trial in (1,2,3)},'Missing randomized repeated strategies')
    reports=module('summarize-test-reports.py');runs=[]
    for run in sorted((destination/'results.csv.forks').glob('run-*')):
        require((run/'complete.properties').is_file(),'Incomplete fork execution')
        counts=dict(tests=0,failures=0,errors=0,skipped=0)
        files=list((run/'surefire-reports').glob('TEST-*.xml'));require(len(files)==args.workers,'Missing actual fork XML')
        for path in files:
            _,current=reports.validated_suite(path)
            for key in counts:counts[key]+=current[key]
        require(counts==dict(tests=args.workers,failures=0,errors=0,skipped=0),'Wrong actual-fork test outcomes')
        runs.append(dict(path=run.name,junit=counts))
    require(len(runs)==16,'Require four explicit warmups and twelve separately retained measured Maven invocations')
    artifacts.validate_repository(repository,manifest)
    state.update(status='PASSED',completed=True,measuredRows=12,actualMavenExecutions=runs,artifactsUnchanged=True,
                 scope='Fresh preallocated direct-provider comparison with actual Surefire worker JVMs; coordinator HTTP acquisition is outside this benchmark')
    save();print(json.dumps(state,indent=2));return 0


if __name__=='__main__':raise SystemExit(main())
