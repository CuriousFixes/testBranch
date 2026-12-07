"""Verify executed independent application XML, actual Maven fork identities and executable JAR contents."""
import argparse
import importlib.util
import io
import json
from pathlib import Path
import re
from urllib.parse import urlsplit
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def require(condition, message):
    if not condition: raise ValueError(message)


def properties(path):
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= 32768, 'Missing or oversized worker/session evidence')
    values = {}
    def decode(text):
        result = []; index = 0
        while index < len(text):
            char = text[index]; index += 1
            if char != '\\': result.append(char); continue
            require(index < len(text), 'Unexpected property continuation')
            char = text[index]; index += 1
            if char == 'u':
                digits = text[index:index+4]; require(re.fullmatch('[a-fA-F0-9]{4}', digits), 'Malformed property Unicode escape')
                result.append(chr(int(digits,16))); index += 4
            else: result.append({'t':'\t','n':'\n','r':'\r','f':'\f'}.get(char,char))
        return ''.join(result)
    for line in path.read_text(encoding='utf-8').splitlines():
        if not line or line.startswith(('#','!')): continue
        require('=' in line, 'Malformed evidence property')
        key,value = line.split('=',1); key=decode(key); value=decode(value)
        require(key and key not in values and len(values)<64, 'Duplicate or excessive evidence properties'); values[key]=value
    return values


def pid(value): return type(value) is str and re.fullmatch('[1-9][0-9]{0,18}',value) is not None


def endpoint(value, postgres=False):
    require(type(value) is str and len(value)<=1024, 'Invalid endpoint identity')
    parsed=urlsplit(value.removeprefix('jdbc:') if postgres else '//'+value)
    require(parsed.hostname in ('localhost','127.0.0.1','::1') and parsed.username is None and parsed.password is None, 'Expected loopback endpoint without credentials')
    require(parsed.port is not None and 1<=parsed.port<=65535, 'Invalid published port')
    if postgres: require(value.startswith('jdbc:postgresql://'), 'Expected PostgreSQL endpoint')


def executable(path):
    require(path.is_file() and not path.is_symlink() and 0<path.stat().st_size<=268435456, 'Missing or oversized executable application')
    with ZipFile(path) as jar:
        names=jar.namelist(); require(len(names)==len(set(names)) and len(names)<=20000,'Duplicate or excessive executable entries')
        require(sum(info.file_size for info in jar.infolist())<=536870912,'Oversized executable archive contents')
        require(not any(name.startswith('BOOT-INF/lib/testbranch-') for name in names),'TestBranch dependency leaked into executable runtime')
        require(jar.getinfo('BOOT-INF/classes/fixture/Application.class').file_size<=1048576 and jar.getinfo('META-INF/MANIFEST.MF').file_size<=65536,'Oversized executable entrypoint')
        require(jar.read('BOOT-INF/classes/fixture/Application.class').startswith(bytes.fromhex('cafebabe')),'Application bytecode missing')
        manifest=jar.read('META-INF/MANIFEST.MF').decode('utf-8')
        require('Main-Class: org.springframework.boot.loader.launch.JarLauncher' in manifest and 'Start-Class: fixture.Application' in manifest,'Missing executable entrypoints')
        drivers=[name for name in names if name.startswith('BOOT-INF/lib/postgresql-') and name.endswith('.jar')]
        require(len(drivers)==1 and 0<jar.getinfo(drivers[0]).file_size<=16777216,'Missing or ambiguous runtime driver')
        with ZipFile(io.BytesIO(jar.read(drivers[0]))) as driver:
            require(driver.getinfo('org/postgresql/Driver.class').file_size<=1048576,'Oversized runtime driver class')
            require(driver.read('org/postgresql/Driver.class').startswith(bytes.fromhex('cafebabe')),'Runtime JDBC driver bytecode missing')


def verify(root, forks=2, worker_count=4):
    require(forks in (1,2,4,8) and worker_count in (4,8) and forks<=worker_count,'Unsupported fixture fork/worker count')
    workers=('One','Two','Three','Four','Five','Six','Seven','Eight')[:worker_count]
    spec=importlib.util.spec_from_file_location('root_report_contract',ROOT/'scripts/summarize-test-reports.py')
    checker=importlib.util.module_from_spec(spec);spec.loader.exec_module(checker)
    summaries=list((root/'target/testbranch-results').glob('*.properties'))
    require(len(summaries)==1,'Missing or stale session result');summary=properties(summaries[0])
    require(summary.get('cleanup')=='verified' and pid(summary.get('ownerPid')),'Unverified cleanup or owner identity')
    totals=dict(tests=0,failures=0,errors=0,skipped=0);all_workers=[]
    for phase,suffix in (('surefire','Test'),('failsafe','IT')):
        expected={'fixture.'+name+suffix for name in workers}
        if phase=='failsafe':expected.add('fixture.ExecutableJarIT')
        reports=list((root/'target'/(phase+'-reports')).glob('TEST-*.xml'));require(len(reports)==len(expected),'Missing or excessive consumer reports')
        actual=[]
        for report in reports:
            suite,counts=checker.validated_suite(report);actual.append(suite.get('name'))
            require(counts==dict(tests=1,failures=0,errors=0,skipped=0),'Original consumer testcase did not execute successfully')
            for key in totals:totals[key]+=counts[key]
        require(len(actual)==len(set(actual)) and set(actual)==expected,'Duplicate or unexpected consumer suites')
        paths=list((root/'target/evidence'/phase).glob('*.properties'))
        require({path.stem for path in paths}=={name+suffix for name in workers} and len(paths)==worker_count,'Missing or duplicate worker evidence')
        rows=[properties(path) for path in paths]
        require(all(pid(row.get('pid')) and row['pid']!=summary['ownerPid'] for row in rows),'Invalid worker PID or worker inside Maven owner')
        require(len({row['pid'] for row in rows})==forks,'Actual fork cardinality differs')
        for row in rows:
            require(re.fullmatch('[a-z][a-z0-9_]{0,62}',row.get('database','')),'Invalid PostgreSQL database identity')
            require(re.fullmatch('[a-f0-9]{64}',row.get('redisContainerId','')) and re.fullmatch('[a-f0-9]{40}',row.get('redisRunId','')),'Invalid Redis container/run identity')
            for key in ('topic','group'):require(re.fullmatch('[a-zA-Z0-9._-]{1,249}',row.get(key,'')),'Invalid Kafka identity')
            endpoint(row.get('server'),True);endpoint(row.get('redis'))
        all_workers+=rows
    require(totals==dict(tests=2*worker_count+1,failures=0,errors=0,skipped=0),'Incorrect executed application count')
    for key in ('database','topic','group','redisContainerId','redisRunId'):
        require(len({row[key] for row in all_workers})==2*worker_count,'Worker resource identity was reused')
    for key in ('server','broker'):require(len({row.get(key) for row in all_workers})==1 and all(row.get(key) for row in all_workers),'Infrastructure identity was not shared')
    executable(root/'target/full-stack-spring-example-1.jar')
    return dict(independent_application=totals,actual_forks_per_phase=forks,distinct_evidenced_workers=2*worker_count,
                executable_jar_smoke_test='passed',session_cleanup='verified',testPopulation='Internal independent Maven consumer; not upstream Petclinic')


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('output',type=Path,nargs='?')
    parser.add_argument('--root',type=Path,default=ROOT/'examples/full-stack-spring');parser.add_argument('--forks',type=int,default=2);parser.add_argument('--worker-count',type=int,default=4)
    args=parser.parse_args();value=verify(args.root,args.forks,args.worker_count);text=json.dumps(value,indent=2)+'\n'
    if args.output:args.output.write_text(text,encoding='utf-8')
    print(text,end='');return 0


if __name__=='__main__':raise SystemExit(main())
