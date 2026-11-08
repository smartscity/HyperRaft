#!/usr/bin/env python3
"""Receipt detail and startup: 36 isolated first writes across three pinned revisions."""
import argparse
import os
from pathlib import Path
import time

from execution import preflight,run_process,source_snapshot
from normal_five_changes import manifest
from normal_single_analysis import analyze
from normal_atomic_analysis import analyze as atomic_analysis
from normal_delivery_analysis import analyze as delivery_analysis
from normal_write_compare import binaries,require_matching_dependencies
from plan import read_json,write_json

PINNED={'previous':'8b4309fdc69fccb1552059bf1d01b37f46f320e7','detail':'b0ea80735f33c2b63084c2192535d4e12062cce5'}
KEYS={'previous-notification':'previous','detail-only':'detail','startup-initialized':'candidate'}
BUDGET_SECONDS=600
VARIANTS=tuple(KEYS)


def schedule():
    result=[]
    for profile in ('probe-free','diagnostic'):
        for trial in range(1,4):
            offset=(trial-1)%len(VARIANTS)
            for variant in VARIANTS[offset:]+VARIANTS[:offset]:
                for engine in (('HYPERRAFT','JRAFT') if trial%2 else ('JRAFT','HYPERRAFT')):
                    result.append(dict(name=f'{variant}-{profile}-{trial}-{engine}',variant=variant,
                                       profile=profile,trial=trial,engine=engine))
    return result


def preparation(receipt,variant):
    from normal_preload import preparation as qualify
    return qualify(receipt,'startup-default')


def fixtures(root):
    from normal_notification import fixtures as qualify
    qualify(root)
    for suffix in ('', '-preload'):
        folder=sorted((root/('HYPERRAFT'+suffix)).glob('*/single.json'))[-1].parent
        sample=analyze(folder);sample['atomic']=atomic_analysis(folder,sample)
        delivery_analysis(folder,sample)
    print('PASS: exact focused operations and exclusive method segment partitions',flush=True)


def validate(output,report):
    r=read_json(output/'receipt.json')
    if (r['status']!='COMPLETE' or r['plan']!=schedule() or len(r['cases'])!=36
        or r['sources']!=r['finalSources'] or r['binaries']!=r['finalBinaries']
        or r['wallSeconds']>BUDGET_SECONDS or any(s['dirty'] for s in r['sources'].values())
        or any(r['sources'][key]['commit']!=sha for key,sha in PINNED.items())):
        raise ValueError('incomplete, drifting or unpinned matrix')
    if read_json(output/'manifest.json')!=manifest(output):raise ValueError('raw digest mismatch')
    for key in PINNED:require_matching_dependencies(r['binaries'][key],r['binaries']['candidate'])
    samples=[];common=None
    for plan,case in zip(schedule(),r['cases']):
        if case['plan']!=plan or case['exitCode']!=0 or case['error']:raise ValueError('case failed or order changed')
        folder=output/case['folder'];env=read_json(folder/'environment.json');diag=plan['profile']=='diagnostic'
        source=r['sources'][KEYS[plan['variant']]]
        if (env['gitCommit']!=source['commit'] or env['gitDirty'] is not False
            or env['engine']!=plan['engine'].lower() or env['diagnosticRecording'] is not diag
            or env['physicalObservation'] is not diag):raise ValueError('source/engine/profile mismatch')
        contract={k:env.get(k) for k in ('jdkVersion','jdkVendor','os','architecture','cpuModel','cpuCores',
                    'memoryBytes','filesystem','disk','isolation','consistency')}
        if any(contract[k] in (None,'UNKNOWN') for k in ('jdkVersion','cpuModel','filesystem','isolation')):
            raise ValueError('unknown runner')
        if common is not None and common!=contract:raise ValueError('runner contract drift')
        common=contract
        log=(output/(plan['name']+'.log')).read_text(errors='replace')
        if '[Byte Buddy] ERROR' in log or 'SIGUSR2 handler' in log:raise ValueError('observer interference')
        single=read_json(folder/'single.json');startup=preparation(single,plan['variant'])
        if single.get('atomicProbeProfile') is not diag:raise ValueError('atomic profile mismatch')
        value=analyze(folder)
        if value['engine']!=plan['engine'] or value['diagnostic'] is not diag:raise ValueError('sample mismatch')
        if diag:
            value['atomic']=atomic_analysis(folder,value)
            value['deliveryDetail']=delivery_analysis(folder,value,
                require_detail=plan['variant']!='previous-notification',
                require_startup=plan['variant']=='startup-initialized')
        samples.append(dict(**plan,folder=case['folder'],startup=startup,
                            **{k:v for k,v in value.items() if k!='engine'}))
    if any(p.is_file() and p.stat().st_size for p in (output/'native-logs').rglob('*')):
        raise ValueError('native signal diagnostics ran')
    summary=dict(status='COMPLETE',sources=r['sources'],workflow=r['workflow'],environment=common,
        measuredBusinessRequests=36,atomicProbes=True,samples=samples,percentiles='N/A',capacity='N/A',illustratedTrial=1)
    report.mkdir(parents=True,exist_ok=True);write_json(report/'delivery-summary.json',summary)
    print('PASS: 36/36 empty-history first writes; 18/18 complete atomic traces and focused views',flush=True)
    return summary


def run(output,data,report,previous,detail):
    root=Path(__file__).resolve().parents[2];roots={'previous':previous.resolve(),'detail':detail.resolve(),'candidate':root}
    output,data=output.resolve(),data.resolve();output.mkdir(parents=True,exist_ok=False)
    write_json(output/'preflight.json',preflight(data,False))
    sources={k:source_snapshot(v) for k,v in roots.items()}
    if any(s['dirty'] for s in sources.values()) or any(sources[key]['commit']!=sha for key,sha in PINNED.items()):
        raise ValueError('clean pinned checkouts required')
    installs={}
    for key,path in roots.items():
        jars=list((path/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib').glob('hyperraft-benchmark-*.jar'))
        if len(jars)!=1:raise ValueError('missing binary distribution')
        cp,hashes=binaries(path,jars[0]);installs[key]=(jars[0],cp,hashes)
    for key in PINNED:require_matching_dependencies(installs[key][2],installs['candidate'][2])
    receipt=dict(status='RUNNING',sources=sources,binaries={k:v[2] for k,v in installs.items()},
        plan=schedule(),cases=[],budgetSeconds=BUDGET_SECONDS,automaticRetry=False,
        workflow=dict(runId=os.environ.get('GITHUB_RUN_ID','LOCAL'),attempt=os.environ.get('GITHUB_RUN_ATTEMPT','1')))
    native=output/'native-logs';native.mkdir();java=str(Path(os.environ['JAVA_HOME'])/'bin/java');started=time.monotonic()
    try:
        for plan in schedule():
            remaining=BUDGET_SECONDS-(time.monotonic()-started)
            if remaining<=0:raise TimeoutError('bounded matrix exhausted')
            key=KEYS[plan['variant']];harness,cp,_=installs[key]
            options=['-Xms1g','-Xmx1g','--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
                '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED','-Dbenchmark.alignJraft=true',
                '-Dbenchmark.replication.requests=1','-Dbenchmark.append.entries=32',
                '-Dhyperraft.benchmark.accountHistory=SHARED']
            options += [f'-Djraft.signal.{k}.dir={native}' for k in ('node.describe','node.metrics','thread.pool.metrics')]
            if plan['profile']=='diagnostic':
                options += [f'-D{k}=true' for k in ('hyperraft.diagnostics','benchmark.observe',
                    'benchmark.normalWriteProbes','benchmark.replicationProbes','benchmark.admissionProbes',
                    'benchmark.sendPathProbes','benchmark.atomicWriteProbes')]
                options += [f'-javaagent:{harness}']
            name=plan['name'];command=[java,*options,'-cp',cp,'io.hyperraft.benchmark.NormalSingleWriteCase',
                plan['engine'],str(output/name),str(data/name)];before=time.monotonic()
            code,error=run_process(command,output/(name+'.log'),min(90,remaining),cwd=roots[key])
            files=list((output/name).glob('*/single.json'))
            case=dict(plan=plan,command=command,exitCode=code,error=error,wallSeconds=time.monotonic()-before,
                folder=str(files[0].parent.relative_to(output)) if len(files)==1 else None)
            receipt['cases'].append(case);write_json(output/'receipt.json',receipt)
            print(f'{name}: exit={code} error={error}',flush=True)
            if code!=0 or error or len(files)!=1:raise ValueError('case failed; no automatic timed retry')
            analyze(files[0].parent);preparation(read_json(files[0]),plan['variant'])
        receipt['finalSources']={k:source_snapshot(v) for k,v in roots.items()}
        receipt['finalBinaries']={k:binaries(roots[k],v[0])[1] for k,v in installs.items()}
        receipt['status']='COMPLETE'
    except BaseException as failure:
        receipt.update(status='INCOMPLETE',error=str(failure));raise
    finally:
        receipt['wallSeconds']=time.monotonic()-started
        write_json(output/'receipt.json',receipt);write_json(output/'manifest.json',manifest(output))
    return validate(output,report)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('action',choices=['fixtures','run','validate'])
    for name in ('output','report','data-root','previous','detail'):p.add_argument('--'+name,type=Path,required=name=='output')
    a=p.parse_args()
    if a.action=='fixtures':fixtures(a.output)
    elif a.action=='run':run(a.output,a.data_root,a.report,a.previous,a.detail)
    else:validate(a.output,a.report)
