"""Expected-negative qualification only: a blocked optional-log handler must fail the old progress assertion, with verified cleanup."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]


def require(condition,message):
    if not condition:raise ValueError(message)


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--source',required=True);parser.add_argument('--directory',type=Path,required=True)
    args=parser.parse_args();require(re.fullmatch('[a-f0-9]{40}',args.source),'Invalid before-source identity')
    base=args.directory.resolve();require(base.is_relative_to((ROOT/'.audit').resolve()),'Keep failure evidence in ignored .audit')
    source=base/'source';output=base/'result.json';require(source.is_dir() and not output.exists(),'Missing frozen source or existing attempt')
    state=dict(sourceCommit=args.source,classification='EXPECTED_BEFORE_FAILURE experiment; not a library qualification pass',completed=False)
    def save():output.write_text(json.dumps(state,indent=2)+'\n')
    save()
    spec=importlib.util.spec_from_file_location('reference_contract',ROOT/'scripts/verify-reference-application.py');reference=importlib.util.module_from_spec(spec);spec.loader.exec_module(reference)
    spec=importlib.util.spec_from_file_location('fork_guard',ROOT/'scripts/qualify-versioned-forks.py');guard=importlib.util.module_from_spec(spec);spec.loader.exec_module(guard)
    available=guard.host_free_bytes();state.update(hostFreeBytes=available,requiredHostBytes=1476395008);save()
    if available<1476395008:state.update(status='BLOCKED_HEADROOM');save();return 2
    state['daemonId']=subprocess.check_output(['docker','info','--format','{{.ID}}'],text=True,timeout=15).strip();save()
    fixture=source/'testbranch-redis/src/test/java/io/curiousfixes/testbranch/redis/RedisDiagnosticBlockingIT.java'
    state['fixtureSha256']=hashlib.sha256(fixture.read_bytes()).hexdigest()
    require(state['fixtureSha256']==hashlib.sha256((ROOT/'qualification/reliability/fixtures/RedisDiagnosticBlockingIT.java').read_bytes()).hexdigest(),'Before fixture differs from reviewed regression')
    save()
    command=[shutil.which('mvn'),'-B','-ntp','-pl','testbranch-redis','-am','-Dtest=__NoUnitTestsSelected__','-Dsurefire.failIfNoSpecifiedTests=false','-Dit.test=RedisDiagnosticBlockingIT','-Dfailsafe.failIfNoSpecifiedTests=false','verify']
    with (base/'maven.log').open('wb') as stream:
        process=subprocess.Popen(command,cwd=source,env=os.environ|{'MAVEN_OPTS':'-Xmx256m -XX:ActiveProcessorCount=2'},stdout=stream,stderr=subprocess.STDOUT)
        state.update(launcherPid=process.pid,status='RUNNING');save()
        try:code=process.wait(timeout=900)
        except subprocess.TimeoutExpired:
            state.update(status='PENDING_PROCESS',launcherStillAlive=process.poll() is None);save();return 1
    state.update(mavenExitCode=code);save();require(code!=0,'Old source unexpectedly passed; investigate rather than manufacture a before failure')
    reports=list((source/'testbranch-redis/target/failsafe-reports').glob('TEST-*RedisDiagnosticBlockingIT.xml'))
    require(len(reports)==1,'Missing or duplicate controlled failure report')
    suite=ET.parse(reports[0]).getroot();require({k:suite.get(k) for k in ('tests','failures','errors','skipped')}==dict(tests='1',failures='0',errors='1',skipped='0'),'Different before failure population')
    cases=suite.findall('testcase');require(len(cases)==1,'Before test did not execute exactly once')
    error=cases[0].find('error');require(error is not None and error.get('type')=='java.util.concurrent.TimeoutException','Failure was not the controlled optional-log progress deadline')
    owned=reference.properties(source/'testbranch-redis/target/blocked-log-owned.properties')
    cid=owned.get('containerId');require(type(cid) is str and re.fullmatch('[a-f0-9]{64}',cid),'Missing controlled immutable container identity')
    require(owned.get('containerAbsent')=='true' and owned.get('volumesAbsent')=='true','Test did not verify cleanup after its expected failure')
    for command in [['docker','container','inspect',cid],*(['docker','volume','inspect',name] for name in owned['volumes'].split(',') if name)]:
        reply=subprocess.run(command,capture_output=True,text=True,timeout=15)
        require(reply.returncode!=0 and guard.missing_owned_resource(reply.stderr,command[1],command[-1]),'Exact controlled resource remains or inspection failed ambiguously')
    require(subprocess.check_output(['docker','info','--format','{{.ID}}'],text=True,timeout=15).strip()==state['daemonId'],'Docker daemon changed during the experiment')
    state.update(status='EXPECTED_BEFORE_FAILURE_REPRODUCED',completed=True,expectedJUnitErrors=1,ordinaryQualifiedTests=0,exactCleanupVerified=True,containerId=cid,imageId=owned.get('imageId'),reportSha256=hashlib.sha256(reports[0].read_bytes()).hexdigest())
    save();print(json.dumps(state,indent=2));return 0


if __name__=='__main__':raise SystemExit(main())
