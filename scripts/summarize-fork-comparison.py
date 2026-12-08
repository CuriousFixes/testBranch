"""Independently validate actual-fork reports and summarize one immutable measurement campaign."""
import argparse
import csv
import hashlib
import importlib.util
import json
import math
from pathlib import Path
import re
import statistics

ROOT=Path(__file__).resolve().parents[1]
STRATEGIES=('SEQUENTIAL','DUPLICATED','MANUAL_SHARED','TESTBRANCH')
COUNTS=('tests','failures','errors','skipped')


def require(condition,message):
    if not condition:raise ValueError(message)


def digest(path):
    with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()


def properties(path):
    result={}
    for line in path.read_text().splitlines():
        if not line or line.startswith('#'):continue
        key,value=line.split('=',1);require(key not in result,'Duplicate result property');result[key]=value
    return result


def spread(values):
    return dict(n=len(values),median=statistics.median(values),minimum=min(values),maximum=max(values))


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('evidence',type=Path);parser.add_argument('output',type=Path);parser.add_argument('--plot',action='store_true')
    args=parser.parse_args();require(not args.output.exists(),'Preserve the previous summary');args.output.mkdir(parents=True)
    spec=importlib.util.spec_from_file_location('reports',ROOT/'scripts/summarize-test-reports.py');reports=importlib.util.module_from_spec(spec);spec.loader.exec_module(reports)
    groups=[];attempts=[];all_rows=[];sources=set();qualifiers=set();versions=set();executions=0;cases=0;seen=set()
    for file in sorted(args.evidence.glob('*/result.json')):
        state=json.loads(file.read_text());base=file.parent
        if state.get('status') in ('COMPILED','COMPILED_AND_CONTRACT_TESTED'):continue
        workers=state['workers'];size=state['size'];profile=state['profile']
        require(type(workers) is int and workers in (1,2,4,8) and size in ('SMALL','MEDIUM','LARGE') and type(profile) is bool,'Invalid campaign configuration')
        config=(workers,size,profile);require(config not in seen,'Duplicate campaign configuration');seen.add(config)
        sources.add(state['librarySourceCommit']);qualifiers.add(state['qualificationCommit']);versions.add(state['version'])
        attempt={key:state.get(key) for key in ('workers','size','profile','status','completed','benchmarkExit','hostFreeBytes','requiredHostBytes')}
        attempt.update(resultSha256=digest(file),artifact=base.name)
        if state['status']!='PASSED':
            require(not state.get('completed') and not state.get('actualMavenExecutions'),'Failed attempt must not claim completed trials')
            require(not (base/'results.csv').exists() and not list((base/'maven-executions').glob('*')),'Partial trial evidence requires explicit handling; never discard its rows')
            attempt['measuredRows']=0
            if (base/'benchmark.log').exists():attempt['logSha256']=digest(base/'benchmark.log')
            attempts.append(attempt);continue
        require(state.get('completed') is True and state.get('artifactsUnchanged') is True and state.get('benchmarkExit')==0,'Incomplete successful attempt')
        with (base/'results.csv').open(newline='') as stream:rows=list(csv.DictReader(stream))
        require(len(rows)==12 and len({row['fork_run'] for row in rows})==12,'Require independent executions for all repeated trials')
        require({(row['strategy'],int(row['trial'])) for row in rows}=={(strategy,trial) for strategy in STRATEGIES for trial in (1,2,3)},'Missing/duplicate strategy trials')
        runs={item['path']:item for item in state['actualMavenExecutions']};require(len(runs)==16,'Missing warmup or measured Maven invocations')
        per_run={}
        for name,declared in runs.items():
            run=base/'maven-executions'/name;counts={key:0 for key in COUNTS};test_reports=list((run/'surefire-reports').glob('TEST-*.xml'))
            require(len(test_reports)==workers and (run/'complete.properties').is_file(),'Missing executed worker report')
            for report in test_reports:
                _,values=reports.validated_suite(report)
                for key in COUNTS:counts[key]+=values[key]
            expected=dict(tests=workers,failures=0,errors=0,skipped=0)
            require(counts==expected and declared['junit']==expected,'Declared and actual fork outcomes differ')
            samples=[properties(path) for path in run.glob('*.result.properties')]
            require(len(samples)==workers and len({sample['pid'] for sample in samples})==workers,'Missing/duplicate actual worker identity')
            for sample in samples:
                require(sample.get('status')=='PASS' and int(sample['pid'])>0,'Worker did not pass')
                for field in ('elapsedNanos','cpuNanos','forkAdmissionWaitNanos','springContextInitNanos','directDriverConnectionNanos'):
                    require(int(sample[field])>=0,'Missing/invalid measured phase')
            text=re.sub(r'\x1b\[[0-9;]*m','',(run/'maven.log').read_text())
            reported=re.findall(r'^\[INFO\] Total time:\s+([0-9:.]+)\s+(s|min)\s*$',text,re.MULTILINE)
            require(len(reported)==1,'Missing actual Maven build time')
            number,unit=reported[0]
            seconds=float(number) if unit=='s' else int(number.split(':')[0])*60+float(number.split(':')[1])
            per_run[name]=dict(samples=samples,mavenReportedSeconds=seconds)
            executions+=1;cases+=counts['tests']
        for row in rows:
            for field in ('total_ms','provision_ms','workload_ms','cleanup_ms','observer_overhead_ms','jvm_cpu_ms'):
                require(math.isfinite(float(row[field])) and float(row[field])>=0,'Invalid measured duration or CPU')
            require(abs(float(row['total_ms'])-sum(float(row[field]) for field in ('provision_ms','workload_ms','cleanup_ms','observer_overhead_ms')))<=.01,'Measured phase durations do not reconcile')
            require(row['status']=='PASS' and row['owned_leaks']=='0' and int(row['workers'])==workers and row['size']==size and row['mode']=='fresh-infrastructure','Invalid measured outcome')
            require(row['measurement']==('resources' if profile else 'timing'),'Profiling and timing were mixed')
            require(int(row['peak_owned_containers'])==(3 if row['strategy']=='SEQUENTIAL' else 3*workers if row['strategy']=='DUPLICATED' else workers+2),'Infrastructure count differs from the comparison design')
            require((int(row['stats_samples'])>0) if profile else row['stats_samples']=='0','Invalid profiling evidence')
            require(row['fork_run'] in per_run,'Measurement has no matching executed Maven workers')
            row.update(profile=profile,library_source=state['librarySourceCommit'],qualification_commit=state['qualificationCommit'])
            all_rows.append(row)
        for strategy in STRATEGIES:
            selected=[row for row in rows if row['strategy']==strategy];runs_selected=[per_run[row['fork_run']] for row in selected]
            samples=[sample for run in runs_selected for sample in run['samples']]
            group=dict(workers=workers,size=size,profile=profile,strategy=strategy,
                       ownerTotalSeconds=spread([float(row['total_ms'])/1000 for row in selected]),
                       mavenReportedSeconds=spread([run['mavenReportedSeconds'] for run in runs_selected]),
                       provisionSeconds=spread([float(row['provision_ms'])/1000 for row in selected]),
                       cleanupSeconds=spread([float(row['cleanup_ms'])/1000 for row in selected]),
                       directDriverConnectionMillis=spread([int(sample['directDriverConnectionNanos'])/1e6 for sample in samples]),
                       springContextInitMillis=spread([int(sample['springContextInitNanos'])/1e6 for sample in samples]),
                       forkAdmissionWaitMillis=spread([int(sample['forkAdmissionWaitNanos'])/1e6 for sample in samples]),
                       testWorkerCpuSeconds=spread([sum(int(sample['cpuNanos']) for sample in run['samples'])/1e9 for run in runs_selected]),
                       ownerCpuSeconds=spread([float(row['jvm_cpu_ms'])/1000 for row in selected]))
            if profile:group['observedProviderMemoryMiB']=spread([int(row['max_observed_container_memory_bytes'])/1048576 for row in selected])
            groups.append(group)
        attempt.update(measuredRows=12,csvSha256=digest(base/'results.csv'));attempts.append(attempt)
    require(len(sources)==len(qualifiers)==len(versions)==1,'Campaigns or library versions were pooled')
    require(seen=={(workers,size,False) for workers in (1,2,4,8) for size in ('SMALL','MEDIUM','LARGE')}|{(2,'MEDIUM',True)},'Missing requested configurations')
    summary=dict(librarySourceCommit=sources.pop(),qualificationCommit=qualifiers.pop(),version=versions.pop(),
                 timingRows=sum(not row['profile'] for row in all_rows),profilingRows=sum(row['profile'] for row in all_rows),
                 actualMavenInvocationsIncludingWarmups=executions,nestedJUnitCasesIncludingWarmupsAndProfiling=cases,
                 rootJUnitCases=0,attempts=attempts,groups=groups,
                 limits=['Three repetitions describe these bounded runs; ranges are observed minima/maxima, not confidence intervals',
                         'Fresh preallocated direct-provider leases; coordinator HTTP acquisition and Maven extension discovery are outside this comparison',
                         'Owner trial total includes provision, actual Maven workers and cleanup; Maven reported build time excludes launcher bootstrap',
                         'Owner/test-worker CPU excludes the controlling Maven JVM; it is not total Java CPU',
                         'Direct JDBC connection timing includes any socket incarnation checks; it is not an isolated network-only measurement',
                         'Each worker runs a complete per-worker workload, so total work grows with worker count; this is not fixed-suite strong scaling',
                         'Independent configurations used different runner VMs; avoid causal scaling claims across configurations',
                         'Profile rows remain separate; Docker values are sampled provider maxima, not total CI memory',
                         'Original endpoint transport was owner-private plaintext; later encrypted-transport verification is a separate campaign'])
    (args.output/'summary.json').write_text(json.dumps(summary,indent=2)+'\n')
    for profile,name in [(False,'timing.csv'),(True,'profiling.csv')]:
        selected=[row for row in all_rows if row['profile']==profile]
        with (args.output/name).open('w',newline='') as stream:
            writer=csv.DictWriter(stream,fieldnames=list(selected[0]));writer.writeheader();writer.writerows(selected)
    text=['| Workers | Size | Sequential | Full duplication | Manual shared | TestBranch |','|---:|---|---:|---:|---:|---:|']
    for workers in (1,2,4):
        for size in ('SMALL','MEDIUM','LARGE'):
            selected={group['strategy']:group for group in groups if group['workers']==workers and group['size']==size and not group['profile']}
            require(set(selected)==set(STRATEGIES),'Missing qualified comparison group')
            text.append('| '+str(workers)+' | '+size+' | '+' | '.join(f"{selected[strategy]['ownerTotalSeconds']['median']:.3f}" for strategy in STRATEGIES)+' |')
    (args.output/'table.md').write_text('\n'.join(text)+'\n')
    if args.plot:
        import matplotlib;matplotlib.use('Agg')
        import matplotlib.pyplot as plt
        figure,axes=plt.subplots(1,3,figsize=(13,5),sharey=True)
        labels=('Sequential','Full duplication','Manual shared','TestBranch');colors=('#687787','#b17b43','#6d8f9b','#536c50')
        for ax,size in zip(axes,('SMALL','MEDIUM','LARGE')):
            for index,strategy in enumerate(STRATEGIES):
                selected=[next(group for group in groups if group['size']==size and group['workers']==workers and group['strategy']==strategy and not group['profile']) for workers in (1,2,4)]
                values=[group['ownerTotalSeconds'] for group in selected];positions=[n+(index-1.5)*.19 for n in range(3)]
                ax.bar(positions,[v['median'] for v in values],width=.18,color=colors[index],label=labels[index],yerr=[[v['median']-v['minimum'] for v in values],[v['maximum']-v['median'] for v in values]],capsize=2)
            ax.set_title(size.title());ax.set_xticks(range(3),['1','2','4']);ax.set_xlabel('Requested workers');ax.grid(axis='y',alpha=.2);ax.set_axisbelow(True)
        axes[0].set_ylabel('Owner trial seconds: provision through cleanup')
        figure.legend(*axes[0].get_legend_handles_labels(),loc='upper center',ncol=4,frameon=False)
        figure.text(.5,.01,'Actual Maven JVMs; 3 randomized repetitions. Bars: medians; whiskers: observed range.\nEight-worker attempts produced no measured rows; profiling excluded. Preallocated direct-provider scope.\nEach worker runs one full workload; total work increases with worker count.',ha='center',fontsize=9)
        figure.tight_layout(rect=(0,.10,1,.9));figure.savefig(args.output/'comparison.svg');figure.savefig(args.output/'comparison.png',dpi=160);plt.close(figure)
    print(json.dumps({key:summary[key] for key in ('timingRows','profilingRows','actualMavenInvocationsIncludingWarmups','nestedJUnitCasesIncludingWarmupsAndProfiling')}))


if __name__=='__main__':main()
