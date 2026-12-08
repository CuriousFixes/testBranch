"""Build an unpublished preview from one commit; commit its completion manifest only after verified consumers and ZIP."""
import argparse
import copy
import datetime as dt
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from xml.etree import ElementTree as ET
from zipfile import ZipFile, ZIP_DEFLATED

ROOT=Path(__file__).resolve().parents[1]
sys.dont_write_bytecode=True


def module(name):
    spec=importlib.util.spec_from_file_location(name.replace('-','_'),ROOT/'scripts'/name)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value);return value


artifacts=module('verify-preview-artifacts.py')
probe=module('qualify-versioned-forks.py')
reference=module('verify-reference-application.py')
require=artifacts.require
digest=artifacts.digest


def encoded(value):return (json.dumps(value,indent=2,sort_keys=True)+'\n').encode('utf-8')


def atomic_bytes(path,data):
    pending=path.with_name('.'+path.name+'.pending')
    # Never overwrite an incomplete prior attempt or silently delete its partial write.
    with pending.open('xb') as stream:
        stream.write(data);stream.flush();os.fsync(stream.fileno())
    os.replace(pending,path)


def save(path,value):atomic_bytes(path,encoded(value))


def execute(command,cwd,log,manifest,inventory,stage):
    env=os.environ|{'MAVEN_OPTS':'-Xmx512m -XX:ActiveProcessorCount=2'}
    with log.open('wb') as output:
        process=subprocess.Popen(command,cwd=cwd,env=env,stdout=output,stderr=subprocess.STDOUT)
        witness=dict(stage=stage,launcherPid=process.pid,launchedAt=dt.datetime.now(dt.timezone.utc).isoformat(),status='RUNNING')
        manifest.setdefault('processes',[]).append(witness);save(inventory,manifest)
        try:code=process.wait(timeout=1800)
        except subprocess.TimeoutExpired:
            witness.update(status='PENDING_PROCESS',launcherStillAlive=process.poll() is None)
            manifest.update(status='PENDING_PROCESS',completed=False);save(inventory,manifest)
            raise RuntimeError('Tracked process remains pending; preserve witnesses and use explicit recovery')
        witness.update(status='EXITED',exitCode=code);save(inventory,manifest)
    require(code==0,'Build failed; preserve its original private log')


def settings(path,cache=None):
    root=ET.Element('settings')
    if cache is not None:
        profile=ET.SubElement(ET.SubElement(root,'profiles'),'profile');ET.SubElement(profile,'id').text='third-party-cache'
        for plural,singular in [('repositories','repository'),('pluginRepositories','pluginRepository')]:
            entry=ET.SubElement(ET.SubElement(profile,plural),singular);ET.SubElement(entry,'id').text='third-party-cache';ET.SubElement(entry,'url').text=cache.as_uri()
            ET.SubElement(ET.SubElement(entry,'snapshots'),'enabled').text='false'
        ET.SubElement(ET.SubElement(root,'activeProfiles'),'activeProfile').text='third-party-cache'
    ET.ElementTree(root).write(path,encoding='utf-8',xml_declaration=True)


def consumer_proof(consumer,result,manifest):
    artifacts.validate_consumer_evidence(consumer,result,manifest)


def finalize(destination,manifest,files):
    inventory=destination/'candidate.json'
    require(manifest.get('completed') is False,'Only an incomplete candidate may be finalized')
    artifacts.validate_repository(destination/'maven-repository',manifest)
    consumer=artifacts.read_manifest(destination/'consumer.json');result=artifacts.read_manifest(destination/'qualification.json')
    consumer_proof(consumer,result,manifest)
    require(manifest.get('central')==dict(skipUploadDefault=True,autoPublish=False,profileActivated=False,signingSkipped=True),'Publication configuration was not checked')
    mandatory={'repository/'+row['path'] for row in manifest['artifacts']}|{'consumer.json','qualification.json','source.zip','README.txt','examples/full-stack-spring/pom.xml','examples/full-stack-spring/.mvn/extensions.xml'}
    require(mandatory<=set(files),'Final bundle is missing intended artifacts, evidence or runnable example')
    for row in manifest['artifacts']:
        require(files['repository/'+row['path']].resolve()==(destination/'maven-repository'/row['path']).resolve(),'Bundle selects a different artifact input')
    require(digest(files['source.zip'])==manifest.get('sourceArchiveSha256'),'Source archive differs')
    for row in manifest.get('buildTools',[]):require(row['path'] in files and digest(files[row['path']])==row['sha256'],'Build tool input differs')
    for row in manifest.get('exampleFiles',[]):require(row['path'] in files and digest(files[row['path']])==row['sha256'],'Runnable example input differs')
    final=copy.deepcopy(manifest);final.update(completed=True,status='COMPLETE_LOCAL_CANDIDATE',published=False)
    final['consumer']=consumer
    final['bundleFiles']=[dict(path=name,bytes=path.stat().st_size,sha256=digest(path)) for name,path in sorted(files.items())]
    final_bytes=encoded(final)
    bundle=destination/f"testbranch-{manifest['version']}-{manifest['sourceCommit'][:12]}.zip"
    partial=bundle.with_suffix('.zip.pending')
    require(not bundle.exists() and not partial.exists(),'Preserve the prior bundle attempt')
    try:
        with ZipFile(partial,'x',compression=ZIP_DEFLATED) as output:
            output.writestr('candidate.json',final_bytes)
            for name,path in sorted(files.items()):
                require(name and '\\' not in name and not name.startswith('/') and '..' not in Path(name).parts,'Unsafe bundle path')
                output.write(path,name)
        with ZipFile(partial) as archive:
            require(set(archive.namelist())=={'candidate.json',*files} and len(archive.namelist())==1+len(files),'Unexpected or duplicate bundle entries')
            require(archive.testzip() is None and archive.read('candidate.json')==final_bytes,'Corrupt candidate bundle')
            for row in final['bundleFiles']:
                data=archive.read(row['path']);require(len(data)==row['bytes'] and hashlib.sha256(data).hexdigest()==row['sha256'],'Bundle content differs from inventory')
        checksum=digest(partial);os.replace(partial,bundle)
        atomic_bytes(bundle.with_suffix('.zip.sha256'),(checksum+'  '+bundle.name+'\n').encode('ascii'))
        record=dict(bundle=bundle.name,sha256=checksum,bytes=bundle.stat().st_size,candidateSha256=hashlib.sha256(final_bytes).hexdigest(),sourceCommit=manifest['sourceCommit'])
        save(destination/'bundle.json',record)
        artifacts.validate_bundle(bundle,final,record,final_bytes)
        # Authoritative completion is the last atomic filesystem transition. ZIP/sidecars cannot imply completion alone.
        atomic_bytes(inventory,final_bytes)
    except Exception as failure:
        manifest.update(completed=False,status='BUNDLE_INCOMPLETE')
        try:save(inventory,manifest)
        except Exception as diagnostic:failure.add_note('Manifest update also failed; preserve its pending file. causeType='+type(diagnostic).__name__)
        raise
    return bundle,checksum


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--source',default='HEAD');parser.add_argument('--version',default='0.1.0-preview.5')
    parser.add_argument('--destination',type=Path,required=True);parser.add_argument('--dependency-cache',type=Path,default=Path.home()/'.m2/repository')
    args=parser.parse_args();require(re.fullmatch('HEAD|[a-f0-9]{40}',args.source),'Use HEAD or a full immutable commit')
    artifacts.expected_artifacts(args.version);require(int(args.version.rsplit('.',1)[1])>=5,'Preview.3 and preview.4 are frozen completed candidates; use preview.5 or later for a new source')
    destination=args.destination.resolve();require(destination.is_relative_to((ROOT/'.audit').resolve()),'Keep generated previews in ignored .audit')
    if os.name=='nt':require(not any(c in str(destination) for c in '&|<>^%!"'),'Unsupported Windows command-path metacharacter')
    source=subprocess.check_output(['git','rev-parse','--verify',args.source+'^{commit}'],cwd=ROOT,text=True).strip()
    epoch=subprocess.check_output(['git','show','-s','--format=%ct',source],cwd=ROOT,text=True).strip()
    probe.private_directory(destination);inventory=destination/'candidate.json'
    manifest=dict(schemaVersion=1,sourceCommit=source,version=args.version,classification='EXPERIMENTAL',published=False,completed=False,status='PREPARING',transforms=[],artifacts=[],
                  preparationScriptSha256=digest(Path(__file__)),preparationToolSha256=digest(ROOT/'scripts/qualify-versioned-forks.py'))
    save(inventory,manifest);archive=destination/'source.zip'
    subprocess.run(['git','archive','--format=zip','--output='+str(archive),source],cwd=ROOT,check=True)
    manifest['sourceArchiveSha256']=digest(archive);stage=destination/'source';stage.mkdir()
    with ZipFile(archive) as package:
        for row in package.infolist():require((stage/row.filename).resolve().is_relative_to(stage),'Source archive path escapes staging')
        package.extractall(stage)
    tools=list(artifacts.TOOLS)
    manifest['buildTools']=[dict(path='scripts/'+name,sha256=digest(ROOT/'scripts'/name)) for name in tools]
    require(all((stage/row['path']).is_file() and digest(stage/row['path'])==row['sha256'] for row in manifest['buildTools']),'Build tools must match the immutable source commit; commit corrections before building')
    for path in stage.rglob('*.xml'):
        if path.name not in ('pom.xml','extensions.xml'):continue
        before=path.read_bytes();after=before.replace(b'0.1.0-SNAPSHOT',args.version.encode('ascii'))
        if before!=after:
            path.write_bytes(after);manifest['transforms'].append(dict(path=path.relative_to(stage).as_posix(),beforeSha256=hashlib.sha256(before).hexdigest(),afterSha256=digest(path)))
    require(manifest['transforms'],'No version transformations found');save(inventory,manifest)
    settings(destination/'settings.xml',args.dependency_cache.resolve() if args.dependency_cache.is_dir() else None)
    maven=shutil.which('mvn');require(maven is not None,'Maven is required')
    build=destination/'build-repository';repository=destination/'maven-repository'
    version_report=subprocess.check_output([maven,'-version'],stderr=subprocess.STDOUT,text=True)
    mvn_version=re.search(r'Apache Maven ([0-9.]+)',version_report);java_version=re.search(r'Java version: ([^,\s]+)',version_report)
    require(mvn_version is not None and mvn_version[1].startswith('3.9.') and java_version is not None and java_version[1].startswith('21.'),'Build requires Maven3.9.x and Java21')
    available=probe.host_free_bytes();manifest['buildAdmission']=dict(hostFreeBytes=available,requiredHostBytes=1476395008)
    if available<1476395008:
        manifest.update(status='BLOCKED_BUILD_HEADROOM');save(inventory,manifest);return 2
    manifest['build']=dict(mavenVersion=mvn_version[1],javaVersion=java_version[1],outputTimestamp=epoch,javadocTimestamp=False,profile='artifacts,!central-release',signingSkipped=True,reproducibilityClaim='Not independently demonstrated bit-for-bit')
    command=[maven,'-B','-ntp','--settings',str(destination/'settings.xml'),'-Dmaven.repo.local='+str(build),'-Partifacts,!central-release','-Dtestbranch.central.skipUpload=true','-Dgpg.skip=true','-DskipTests','-Dinvoker.skip=true','-Dproject.build.outputTimestamp='+epoch,'-Dnotimestamp=true','install']
    execute(command,stage,destination/'artifact-build.log',manifest,inventory,'artifact_build')
    for row in artifacts.expected_artifacts(args.version):
        original=build/row['path'];target=repository/row['path'];require(original.is_file() and not original.is_symlink(),'Missing built artifact')
        target.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(original,target)
        row.update(bytes=target.stat().st_size,sha256=digest(target),sourceCommit=source)
        if row['coordinates']['type']=='jar':row['archive']=artifacts.archive_contents(target,row['coordinates']['artifactId'],row['coordinates']['classifier'],args.version)
        manifest['artifacts'].append(row)
        save(inventory,manifest)
    artifacts.validate_repository(repository,manifest);manifest['artifactAssemblyVerified']=True;save(inventory,manifest)
    cache=destination/'third-party-cache'
    for path in build.rglob('*'):
        if not path.is_file():continue
        relative=path.relative_to(build)
        if relative.as_posix().startswith('io/curiousfixes/'):continue
        require(not path.is_symlink(),'Dependency cache link rejected');target=cache/relative;target.parent.mkdir(parents=True,exist_ok=True)
        try:os.link(path,target)
        except OSError:shutil.copyfile(path,target)
    settings(destination/'consumer-settings.xml',cache)
    # The actual-fork harness consumes only this bare own-artifact copy; its cache cannot supply missing own files.
    shutil.copytree(repository,destination/'consumer-repository')
    manifest['consumerPomTransform']=probe.parameterize_consumer(stage/'examples/full-stack-spring',destination/'consumer-validated')
    manifest['consumerDependencyCache']='All io/curiousfixes paths excluded; third-party dependencies resolve independently'
    save(inventory,manifest);save(destination/'experiment.json',manifest);save(destination/'validated-setup.json',dict(valid=True,artifacts=33,version=args.version,businessSourcesUnchanged=True))
    attempt=destination/'probe-forks2-attempt1'
    try:
        code=probe.run(argparse.Namespace(experiment=destination,forks=2,attempt=1,record_phases=False))
        require(code==0,'Consumer was blocked or incomplete; preserve the attempt and ownership witnesses')
    except BaseException as failure:
        if (attempt/'result.json').is_file():
            state=artifacts.read_manifest(attempt/'result.json')
            manifest.update(status=state.get('status','CONSUMER_INCOMPLETE'),completed=False,
                            consumerAttempt=dict(path='probe-forks2-attempt1/result.json',sha256=digest(attempt/'result.json')))
            try:save(inventory,manifest)
            except Exception as diagnostic:failure.add_note('Candidate state update also failed; causeType='+type(diagnostic).__name__)
        raise
    result=artifacts.read_manifest(attempt/'result.json')
    consumer=reference.verify(attempt/'project',2,4);consumer_proof(consumer,result,manifest)
    # Deliver only immutable intended own files, not the populated consumer dependency repository.
    artifacts.validate_repository(attempt/'repository',manifest);artifacts.validate_repository(repository,manifest)
    qualification={key:result[key] for key in ['status','completed','sourceCommit','version','junit','mavenExitCode','daemonId','actualForksPerPhase','evidencedWorkers','ownedContainerIds','ownedAnonymousVolumes','exactContainersAbsent','exactVolumesAbsent','artifactsUnchanged','observerStopped','observerErrors']}
    save(destination/'consumer.json',consumer);save(destination/'qualification.json',qualification)
    parent=ET.parse(stage/'pom.xml').getroot();ns={'m':'http://maven.apache.org/POM/4.0.0'}
    require(parent.findtext('m:properties/m:testbranch.central.skipUpload',namespaces=ns)=='true','Central upload must default to skipped')
    central=next(p for p in parent.findall('m:profiles/m:profile',ns) if p.findtext('m:id',namespaces=ns)=='central-release')
    require(central.findtext('.//m:autoPublish',namespaces=ns)=='false','Automatic publication must be disabled')
    manifest['central']=dict(skipUploadDefault=True,autoPublish=False,profileActivated=False,signingSkipped=True)
    files={'repository/'+row['path']:repository/row['path'] for row in manifest['artifacts']}
    files.update({'consumer.json':destination/'consumer.json','qualification.json':destination/'qualification.json','source.zip':archive})
    for name in tools:files['scripts/'+name]=ROOT/'scripts'/name
    for path in (destination/'consumer-validated').rglob('*'):
        if path.is_file():files['examples/full-stack-spring/'+path.relative_to(destination/'consumer-validated').as_posix()]=path
    manifest['exampleFiles']=[dict(path=name,sha256=digest(path)) for name,path in sorted(files.items()) if name.startswith('examples/')]
    for name in ('LICENSE','NOTICE'):
        if (stage/name).is_file():files[name]=stage/name
    instructions=destination/'README.txt'
    instructions.write_text('EXPERIMENTAL local developer preview; no publication or signing.\nThe external candidate.json is authoritative and must match the ZIP copy.\nVerify before extracting: python -I scripts/verify-preview-artifacts.py --bundle PATH-TO-ZIP --manifest candidate.json --bundle-record bundle.json\nKeep the .zip.sha256 sidecar alongside the ZIP. Use repository/ as an isolated Maven local repository; third-party dependencies require normal independent resolution.\nFrom examples/full-stack-spring run: mvn "-Dmaven.repo.local=/absolute/path/to/repository" clean verify\nThen from bundle root: python -I scripts/verify-reference-application.py consumer-rerun.json\nsource.zip is the exact untransformed source; candidate.json records version transformations and build settings.\nHistorical incidents remain open: see source docs/RELIABILITY_CLOSURE.md.\n',encoding='utf-8')
    files['README.txt']=instructions;save(inventory,manifest)
    bundle,checksum=finalize(destination,manifest,files)
    print(json.dumps(dict(bundle=str(bundle),sha256=checksum,sourceCommit=source,version=args.version,artifactFiles=33,published=False),indent=2));return 0


if __name__=='__main__':raise SystemExit(main())
