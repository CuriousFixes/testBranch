"""Bounded paired timing of the same two pinned upstream Petclinic methods and PostgreSQL image."""
import argparse
import csv
import hashlib
import re
import importlib.util
import json
import os
from pathlib import Path
import random
import shutil
import statistics
import subprocess
import sys
import zipfile

ROOT=Path(__file__).resolve().parents[1]


def require(condition,message):
    if not condition:raise ValueError(message)


def module(name):
    spec=importlib.util.spec_from_file_location(name.replace('-','_'),ROOT/'scripts'/name)
    result=importlib.util.module_from_spec(spec);spec.loader.exec_module(result);return result


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--preview',type=Path,required=True);parser.add_argument('--destination',type=Path,required=True)
    args=parser.parse_args();require(sys.platform.startswith('linux'),'This paired timing experiment uses Linux PID ownership binding')
    preview=args.preview.resolve();base=args.destination.resolve();require(base.is_relative_to((ROOT/'.audit').resolve()),'Keep experiment files in ignored .audit')
    artifacts=module('verify-preview-artifacts.py');probe=module('qualify-versioned-forks.py');reports=module('summarize-test-reports.py')
    manifest=artifacts.read_manifest(preview/'candidate.json');record=artifacts.read_manifest(preview/'bundle.json');bundle=preview/record['bundle']
    artifacts.validate_bundle(bundle,manifest,record,(preview/'candidate.json').read_bytes())
    require(bundle.with_suffix('.zip.sha256').read_text()==record['sha256']+'  '+bundle.name+'\n','Checksum mismatch')
    probe.private_directory(base);state=dict(librarySourceCommit=manifest['sourceCommit'],version=manifest['version'],bundleSha256=record['sha256'],
        qualificationCommit=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),completed=False,status='PREPARING',attempts=[])
    def save(): (base/'result.json').write_text(json.dumps(state,indent=2)+'\n')
    save();state['admission']=dict(hostFreeBytes=probe.host_free_bytes(),requiredHostBytes=2147483648)
    if state['admission']['hostFreeBytes']<2147483648:state['status']='BLOCKED_HEADROOM';save();return 2
    repository=base/'prepared-repository';repository.mkdir()
    with zipfile.ZipFile(bundle) as archive:
        for row in manifest['artifacts']:
            target=repository/row['path'];target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(archive.read('repository/'+row['path']))
    artifacts.validate_repository(repository,manifest)
    cache=base/'third-party-cache';cache.mkdir();home=Path.home()/'.m2/repository'
    for path in home.rglob('*'):
        if not path.is_file() or path.is_symlink():continue
        relative=path.relative_to(home)
        if relative.as_posix().startswith('io/curiousfixes/'):continue
        target=cache/relative;target.parent.mkdir(parents=True,exist_ok=True)
        try:os.link(path,target)
        except OSError:shutil.copyfile(path,target)
    settings=base/'settings.xml';module('prepare-developer-preview.py').settings(settings,cache)
    env=os.environ|{'MAVEN_OPTS':'-Xmx512m -XX:ActiveProcessorCount=2','TESTCONTAINERS_RYUK_DISABLED':'true'}
    maven=shutil.which('mvn');java=shutil.which('java');require(maven and java,'Maven/Java unavailable')
    def execute(name,command,cwd,timeout=600):
        with (base/(name+'.log')).open('wb') as log:
            process=subprocess.Popen(command,cwd=cwd,env=env,stdout=log,stderr=subprocess.STDOUT)
            state['activeProcess']=dict(operation=name,pid=process.pid);save()
            try:code=process.wait(timeout=timeout)
            except subprocess.TimeoutExpired:
                state['status']='PENDING_PROCESS';save();raise RuntimeError('Owned process remains tracked; preserve its handle')
        state['activeProcess']=None;state['lastExitCode']=code
        if code!=0:state.update(status='FAILED',failedOperation=name)
        save();require(code==0,'Experiment command failed; retain original evidence: '+name)
    # Build exactly the packaged default image through its frozen implementation, outside every timed run.
    # This preparation creates no PostgreSQL service container and does not change a library artifact.
    prep=base/'image-preparation';source=prep/'src/main/java/io/curiousfixes/testbranch/postgres/CandidateImageBuild.java';source.parent.mkdir(parents=True)
    source.write_text('package io.curiousfixes.testbranch.postgres; public final class CandidateImageBuild { public static void main(String[] args) throws Exception { java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]),PackagedImage.build()); }}\n')
    (prep/'pom.xml').write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion><groupId>qualification</groupId><artifactId>image-preparation</artifactId><version>1</version><properties><maven.compiler.release>21</maven.compiler.release></properties><dependencies><dependency><groupId>io.curiousfixes</groupId><artifactId>testbranch-postgres</artifactId><version>'+manifest['version']+'</version></dependency></dependencies><build><plugins><plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.14.1</version></plugin></plugins></build></project>')
    execute('image-preparation-compile',[maven,'-B','-ntp','--settings',str(settings),'-Dmaven.repo.local='+str(repository),'package','org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath','-Dmdep.outputFile=classpath.txt'],prep)
    execute('image-preparation-build',[java,'-Xmx256m','-XX:ActiveProcessorCount=2','-Dapi.version=1.44','-cp',str(prep/'target/classes')+os.pathsep+(prep/'classpath.txt').read_text().strip(),'io.curiousfixes.testbranch.postgres.CandidateImageBuild',str(base/'postgres-image.txt')],prep)
    image=(base/'postgres-image.txt').read_text().strip();require(re.fullmatch('sha256:[a-f0-9]{64}',image),'Invalid prepared image')
    state['dockerDaemonId']=subprocess.check_output(['docker','info','--format','{{.ID}}'],text=True).strip()
    labels=json.loads(subprocess.check_output(['docker','image','inspect','--format','{{json .Config.Labels}}',image],text=True))
    pg=next(row for row in manifest['artifacts'] if row['coordinates']['artifactId']=='testbranch-postgres' and row['coordinates']['type']=='jar' and row['coordinates']['classifier'] is None)
    with zipfile.ZipFile(repository/pg['path']) as archive:definition=archive.read('testbranch/images/postgres/Dockerfile')
    require(labels.get('io.curiousfixes.testbranch.image.source-sha256')==hashlib.sha256(definition).hexdigest(),'Prepared image differs from the actual packaged Dockerfile')
    state['postgresDockerfileSha256']=hashlib.sha256(definition).hexdigest();save()
    image_evidence=base/'runtime-image-reference.json';image_evidence.write_text(json.dumps(dict(windowsImages=[dict(name='postgres',imageId=image)],platform=sys.platform,scope='Legacy key; exact default image built through frozen preview bytes'),indent=2)+'\n')
    entry=next(row for row in json.loads((ROOT/'docs/evidence/advanced/adoption-patches.json').read_text()) if row['application']=='petclinic')
    upstream=base/'upstream';execute('upstream-init',['git','init',str(upstream)],ROOT);execute('upstream-remote',['git','remote','add','origin',entry['upstream']],upstream)
    execute('upstream-fetch',['git','fetch','--depth=1','origin',entry['upstream_commit']],upstream);execute('upstream-checkout',['git','checkout','--detach','FETCH_HEAD'],upstream)
    checkouts={};repositories={}
    for mode in ('original','adapted'):
        checkout=base/(mode+'-checkout');execute(mode+'-worktree',['git','worktree','add','--detach',str(checkout),entry['upstream_commit']],upstream);checkouts[mode]=checkout
        repo=base/(mode+'-repository');repositories[mode]=repo
        if mode=='adapted':
            shutil.copytree(repository,repo);artifacts.validate_repository(repo,manifest)
            execute('adapter',[sys.executable,'-I',str(ROOT/'scripts/prepare-adoption.py'),'petclinic',str(checkout),'--library-version',manifest['version']],ROOT)
        else:repo.mkdir()
    selected=['testFindAll','testOwnerDetails'];order=[('warmup',0,mode) for mode in ('original','adapted')]
    for trial in (1,2,3):
        modes=['original','adapted'];random.Random(20261208+trial).shuffle(modes);order.extend(('timing',trial,mode) for mode in modes)
    order.extend(('profile',1,mode) for mode in ('original','adapted'))
    rows=[]
    for kind,trial,mode in order:
        out=base/(kind+'-'+str(trial)+'-'+mode)
        command=[sys.executable,'-I',str(ROOT/'scripts/observe-adoption-windows.py'),'petclinic',mode,str(checkouts[mode]),str(out),
            '--maven-repository',str(repositories[mode]),'--maven-settings',str(settings),'--image-evidence',str(image_evidence),
            '--business-methods',','.join(selected),'--clean']
        if kind!='profile':command+=['--timing-only']
        if mode=='original':command+=['--original-postgres-image',image]
        else:command+=['--library-version',manifest['version'],'--library-artifact-evidence',str(preview/'candidate.json')]
        state['currentAttempt']=dict(kind=kind,trial=trial,mode=mode,output=str(out));save()
        execute(out.name+'-observer',command,ROOT)
        value=json.loads((out/'summary.json').read_text());require(value['complete'] and value['tests']==dict(tests=2,failures=0,errors=0,skipped=0) and value['cleanupErrors']==[],'Incomplete application execution')
        require(value['dockerDaemonId']==state['dockerDaemonId'],'Docker daemon changed between comparison executions')
        require(len(value['ownedContainers'])==1 and value['ownedContainers'][0]['image']==image and len(value['ownedContainersVerifiedAbsent'])==1,'Image equivalence or owned cleanup failed')
        report=next(checkouts[mode].glob('target/surefire-reports/TEST-*PostgresIntegrationTests.xml'));suite,counts=reports.validated_suite(report)
        require({case.get('name') for case in suite.findall('testcase')}==set(selected),'Original business method identities differ')
        shutil.copyfile(report,out/report.name)
        row=dict(kind=kind,trial=trial,mode=mode,elapsedMillis=value['commandElapsedMillis'],tests=counts['tests'],complete=True,
                 imageId=image,summarySha256=probe.digest(out/'summary.json'),xmlSha256=probe.digest(report))
        rows.append(row);state['attempts']=rows;save()
    artifacts.validate_repository(repository,manifest);artifacts.validate_repository(repositories['adapted'],manifest)
    state.update(completed=True,status='PASSED',upstreamCommit=entry['upstream_commit'],imageId=image,selectedOriginalMethods=selected,
        timing={mode:dict(n=3,medianSeconds=statistics.median(row['elapsedMillis']/1000 for row in rows if row['kind']=='timing' and row['mode']==mode),seconds=[row['elapsedMillis']/1000 for row in rows if row['kind']=='timing' and row['mode']==mode]) for mode in ('original','adapted')},
        limits=['One selected upstream class; no multi-class parallel application claim','Identical PostgreSQL image, original two business methods and clean build policy; dependency caches warmed before timing',
                'Timing retains minimal ownership observation; CPU/RAM profiling is separate','Original private-server superuser and adapted restricted database role differ; no privilege-policy equivalence claim',
                'Three paired randomized repetitions are bounded experimental observations, not a universal adoption speedup'])
    save()
    with (base/'measurements.csv').open('w',newline='') as stream:
        writer=csv.DictWriter(stream,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    print(json.dumps(state['timing'],indent=2));return 0


if __name__=='__main__':raise SystemExit(main())
