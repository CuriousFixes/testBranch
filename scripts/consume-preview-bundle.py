"""Reconsume immutable preview bytes and retain exact runtime image identities for scanning."""
import argparse
import datetime as dt
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import threading
import time
import traceback
import urllib.request
import uuid
import zipfile

ROOT=Path(__file__).resolve().parents[1]


def require(condition,message):
    if not condition:raise ValueError(message)


def module(name):
    spec=importlib.util.spec_from_file_location(name.replace('-','_'),ROOT/'scripts'/name)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value);return value


def control_version(status,body):
    require(status==200 and len(body)<=4096,'Unexpected bounded control response')
    value=json.loads(body)
    # The checksum-pinned source build uses no version ldflag and reports the literal "git".
    # Require that exact observed build value, rather than assuming a release-version format.
    require(isinstance(value,dict) and value.get('version')=='git','Unexpected pinned sidecar version')
    return 'git'


def sidecar(base,probe):
    """A new owned HTTP control exercise; it does not explain the historical refusal."""
    dockerfile=base/'source/testbranch-redis/src/test/resources/testbranch/images/toxiproxy/Dockerfile'
    fingerprint=hashlib.sha256(dockerfile.read_bytes()).hexdigest();nonce=uuid.uuid4().hex
    state=dict(runOwnership=nonce,lifecycle='PREPARING',completed=False)
    path=base/'sidecar-ownership.json';failures=[];identity=None
    def save():
        state['updatedAt']=dt.datetime.now(dt.timezone.utc).isoformat()
        path.write_text(json.dumps(state,indent=2)+'\n')
    def docker(*words,missing=False):
        value=subprocess.run(['docker',*words],capture_output=True,text=True,timeout=60)
        if value.returncode:
            if missing and probe.missing_owned_resource(value.stderr,'container',words[-1]):return None
            raise RuntimeError('Docker '+words[0]+' failed: '+value.stderr[:4096])
        return value.stdout.strip()
    def inspect():
        raw=docker('container','inspect',identity,missing=True)
        return None if raw is None else json.loads(raw)[0]
    def snapshot(info):
        return dict(containerId=info['Id'],imageId=info['Image'],created=info['Created'],state=info['State']['Status'],
                    startedAt=info['State']['StartedAt'],ports=info['NetworkSettings']['Ports'],mounts=info['Mounts'])
    save()
    try:
        state['daemonId']=docker('info','--format','{{.ID}}');save()
        with (base/'sidecar-build.log').open('wb') as log:
            subprocess.run(['docker','build','--label','io.curiousfixes.testbranch.image.source-sha256='+fingerprint,
                            '--iidfile',str(base/'sidecar-image.txt'),str(dockerfile.parent)],check=True,stdout=log,stderr=subprocess.STDOUT)
        image=(base/'sidecar-image.txt').read_text().strip();require(re.fullmatch('sha256:[a-f0-9]{64}',image),'Invalid sidecar image')
        state.update(imageId=image,dockerfileSha256=fingerprint,lifecycle='CREATING');save()
        identity=docker('create','--label','io.curiousfixes.testbranch.qualification.run='+nonce,'--publish','127.0.0.1::8474',image)
        require(re.fullmatch('[a-f0-9]{64}',identity),'No canonical created container identity; explicit recovery required')
        state.update(containerId=identity,lifecycle='CREATED');save();docker('start',identity)
        info=inspect();require(info is not None and info['Image']==image and info['Config']['Labels'].get('io.curiousfixes.testbranch.qualification.run')==nonce,'Sidecar identity mismatch')
        state['started']=snapshot(info);state['lifecycle']='STARTED';save()
        binding=info['NetworkSettings']['Ports']['8474/tcp'];require(len(binding)==1 and binding[0]['HostIp']=='127.0.0.1','Unexpected control binding')
        url='http://127.0.0.1:'+binding[0]['HostPort']+'/version';deadline=time.monotonic()+20;waiting=threading.Event()
        while True:
            try:
                with urllib.request.urlopen(url,timeout=1) as response:
                    body=response.read(4097);require(response.status==200 and len(body)<=4096,'Unexpected bounded control response')
                    status=response.status
                state['responseSha256']=hashlib.sha256(body).hexdigest();state['responseBytes']=len(body)
                state['healthyObservedAt']=dt.datetime.now(dt.timezone.utc).isoformat();save()
                state['healthyVersion']=control_version(status,body);save();break
            except (OSError,TimeoutError) as error:
                (base/'sidecar-readiness-original.txt').write_text(traceback.format_exc(limit=16)[-16384:])
                state['readinessFailureType']=type(error).__name__;state['readinessFailureCount']=state.get('readinessFailureCount',0)+1
                if state['readinessFailureCount']==1:(base/'sidecar-readiness-first-original.txt').write_text(traceback.format_exc(limit=16)[-16384:])
                save()
                if time.monotonic()>=deadline:raise
                waiting.wait(min(.1,max(0,deadline-time.monotonic())))
        current=inspect();require(current is not None and current['State']['StartedAt']==info['State']['StartedAt'],'Sidecar restarted; endpoint invalidated')
        docker('stop','--time','1',identity);current=inspect();require(current is not None and not current['State']['Running'],'Expected stopped control listener')
        state['stopped']=snapshot(current);state['lifecycle']='STOPPED';save()
        try:
            with urllib.request.urlopen(url,timeout=2) as response:response.read(4096)
        except OSError as original:
            state['controlledFailureType']=type(original).__name__;state['controlledFailureObservedAt']=dt.datetime.now(dt.timezone.utc).isoformat()
            (base/'sidecar-control-original.txt').write_text(traceback.format_exc(limit=16)[-16384:]);save()
        else:raise ValueError('Stopped owned control listener unexpectedly answered')
    except Exception as failure:
        failures.append(failure);state['failureType']=type(failure).__name__
        (base/'sidecar-original.txt').write_text(traceback.format_exc(limit=16)[-16384:]);save()
    finally:
        try:
            if identity is not None:
                require(docker('info','--format','{{.ID}}')==state['daemonId'],'Daemon changed; cleanup refused')
                current=inspect()
                if current is not None:
                    require(current['Id']==identity and current['Image']==state['imageId'] and current['Config']['Labels'].get('io.curiousfixes.testbranch.qualification.run')==nonce,'Ownership changed; cleanup refused')
                    require(not current['Mounts'],'Unexpected sidecar mounts; retain explicit ownership for review')
                    state['beforeRemoval']=snapshot(current);save();docker('rm','--force','--volumes',identity)
                require(inspect() is None,'Exact owned sidecar remains');state['exactContainerAbsent']=True
        except Exception as cleanup:
            failures.append(cleanup);state['cleanupFailureType']=type(cleanup).__name__
            (base/'sidecar-cleanup-original.txt').write_text(traceback.format_exc(limit=16)[-16384:])
        state['completed']=not failures and state.get('exactContainerAbsent') is True
        state['lifecycle']='CLEANED' if state.get('exactContainerAbsent') is True else 'UNRESOLVED'
        state['operationStatus']='FAILED' if failures else 'PASSED';save()
    if failures:raise ExceptionGroup('Owned sidecar exercise or cleanup failed; protected evidence retained',failures)
    return dict(name='toxiproxy',imageId=state['imageId'],dockerfile=str(dockerfile),dockerfileSha256=fingerprint,
                scope='Exact image used by this controlled healthy/stopped HTTP sidecar, not the historical incident')


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--preview',type=Path,required=True);parser.add_argument('--destination',type=Path,required=True)
    parser.add_argument('--forks',type=int,choices=(1,2,4,8),default=2);parser.add_argument('--record-phases',action='store_true');parser.add_argument('--repeat',type=int,choices=(1,2),default=1)
    args=parser.parse_args();preview=args.preview.resolve();base=args.destination.resolve()
    if os.name=='nt':os.environ.setdefault('DOCKER_HOST','npipe:////./pipe/docker_engine_linux')
    require(base.is_relative_to((ROOT/'.audit').resolve()),'Keep generated evidence in ignored .audit')
    artifacts=module('verify-preview-artifacts.py');probe=module('qualify-versioned-forks.py')
    manifest=artifacts.read_manifest(preview/'candidate.json');record=artifacts.read_manifest(preview/'bundle.json');bundle=preview/record['bundle']
    artifacts.validate_bundle(bundle,manifest,record,(preview/'candidate.json').read_bytes())
    require(bundle.with_suffix('.zip.sha256').read_text()==record['sha256']+'  '+bundle.name+'\n','Invalid checksum sidecar')
    require(manifest['preparationToolSha256']==probe.digest(ROOT/'scripts/qualify-versioned-forks.py'),'Probe tool differs from the frozen candidate')
    probe.private_directory(base)
    with zipfile.ZipFile(bundle) as archive:
        for row in manifest['artifacts']:
            target=base/'consumer-repository'/row['path'];target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(archive.read('repository/'+row['path']))
        (base/'source.zip').write_bytes(archive.read('source.zip'))
        for name in archive.namelist():
            if not name.startswith('examples/full-stack-spring/') or name.endswith('/'):continue
            target=base/'consumer-validated'/name.removeprefix('examples/full-stack-spring/');target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(archive.read(name))
    artifacts.validate_repository(base/'consumer-repository',manifest)
    with zipfile.ZipFile(base/'source.zip') as archive:
        for name in archive.namelist():require((base/'source'/name).resolve().is_relative_to(base/'source'),'Unsafe source archive path')
        archive.extractall(base/'source')
    require(probe.digest(base/'consumer-validated/pom.xml')==manifest['consumerPomTransform']['afterSha256'],'Consumer POM differs')
    for path in (base/'consumer-validated/src').rglob('*'):
        if path.is_file():require(path.read_bytes()==(base/'source/examples/full-stack-spring'/path.relative_to(base/'consumer-validated')).read_bytes(),'Business source changed')
    cache=base/'third-party-cache';cache.mkdir();home=Path.home()/'.m2/repository'
    for path in home.rglob('*'):
        if not path.is_file() or path.is_symlink():continue
        relative=path.relative_to(home)
        if relative.as_posix().startswith('io/curiousfixes/'):continue
        target=cache/relative;target.parent.mkdir(parents=True,exist_ok=True)
        try:os.link(path,target)
        except OSError:shutil.copyfile(path,target)
    module('prepare-developer-preview.py').settings(base/'consumer-settings.xml',cache)
    (base/'experiment.json').write_text(json.dumps(manifest,indent=2)+'\n')
    (base/'validated-setup.json').write_text(json.dumps(dict(valid=True,artifacts=33,version=manifest['version'],businessSourcesUnchanged=True))+'\n')
    observations={}
    for attempt in range(1,args.repeat+1):
        code=probe.run(argparse.Namespace(experiment=base,forks=args.forks,attempt=attempt,record_phases=args.record_phases));require(code==0,'Actual consumption incomplete')
        observations.update(json.loads((base/f'probe-forks{args.forks}-attempt{attempt}/pre-teardown-snapshots.json').read_text()))
    images=[]
    for name,port in [('postgres','5432/tcp'),('kafka','9092/tcp'),('redis','6379/tcp')]:
        identities={row['imageId'] for row in observations.values() if port in row['ports']};require(len(identities)==1,'Ambiguous runtime image')
        image=identities.pop();dockerfile=base/'source'/('testbranch-'+name)/('src/main/resources/testbranch/images/'+name+'/Dockerfile')
        fingerprint=hashlib.sha256(dockerfile.read_bytes()).hexdigest()
        labels=json.loads(subprocess.check_output(['docker','image','inspect','--format','{{json .Config.Labels}}',image],text=True))
        require(labels.get('io.curiousfixes.testbranch.image.source-sha256')==fingerprint,'Runtime image differs from the delivered source Dockerfile')
        images.append(dict(name=name,imageId=image,dockerfile=str(dockerfile),dockerfileSha256=fingerprint,scope='Exact image observed in the completed versioned consumer'))
    images.append(sidecar(base,probe))
    (base/'runtime-images.json').write_text(json.dumps(dict(sourceCommit=manifest['sourceCommit'],version=manifest['version'],bundleSha256=record['sha256'],images=images),indent=2)+'\n')
    print('Completed unchanged preview consumption and exact runtime image selection; scanning remains a separate gate.')


if __name__=='__main__':main()
