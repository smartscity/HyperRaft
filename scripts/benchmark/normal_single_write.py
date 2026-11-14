#!/usr/bin/env python3
"""Twelve fresh-JVM first writes: three trials, two engines, two probe profiles."""
import argparse
import json
import os
from pathlib import Path
import time

from execution import preflight, run_process, source_snapshot
from normal_five_changes import manifest
from normal_single_analysis import analyze
from normal_write_compare import binaries
from plan import read_json, write_json

BUDGET_SECONDS = 600


def schedule():
    return [dict(name=f'{profile}-{trial}-{engine}', profile=profile, trial=trial, engine=engine)
            for profile in ('probe-free', 'diagnostic') for trial in range(1,4)
            for engine in (('HYPERRAFT','JRAFT') if trial%2 else ('JRAFT','HYPERRAFT'))]


def fixtures(root, replication_window=1):
    for engine in ('HYPERRAFT','JRAFT'):
        files = sorted((root/engine).glob('*/single.json'))
        if not files:
            raise ValueError('missing single-write native fixture')
        result = analyze(files[-1].parent, expected_window=replication_window)
        print(engine+': complete first-write trace and empty baseline PASS', flush=True)
        if not result['diagnostic']:
            raise ValueError('fixture must contain complete stage evidence')
        if read_json(files[-1]).get('atomicProbeProfile'):
            from normal_atomic_analysis import analyze as atomic_analysis
            atomic_analysis(files[-1].parent, result)
            print(engine+': atomic hierarchy and parent closure PASS', flush=True)


def validate(output, report, write_summary=True, replication_window=1):
    receipt = read_json(output/'receipt.json')
    if (receipt['status']!='COMPLETE' or receipt['plan']!=schedule()
            or len(receipt['cases'])!=12 or receipt['source']!=receipt['finalSource']
            or receipt['binaries']!=receipt['finalBinaries'] or receipt['source']['dirty']
            or receipt['wallSeconds']>BUDGET_SECONDS):
        raise ValueError('incomplete or drifting bounded matrix')
    if read_json(output/'manifest.json') != manifest(output):
        raise ValueError('raw evidence digest mismatch')
    samples=[]
    common=None
    for plan, case in zip(schedule(),receipt['cases']):
        if case['plan']!=plan or case['exitCode']!=0 or case['error']:
            raise ValueError('case order or terminal status mismatch')
        folder=output/case['folder']
        env=read_json(folder/'environment.json')
        diagnostic=plan['profile']=='diagnostic'
        if (env['gitCommit']!=receipt['source']['commit'] or env['gitDirty'] is not False
                or env['engine']!=plan['engine'].lower()
                or env['diagnosticRecording'] is not diagnostic
                or env['physicalObservation'] is not diagnostic):
            raise ValueError('source/engine/probe profile mismatch')
        contract={k:env.get(k) for k in ('jdkVersion','jdkVendor','os','architecture','cpuModel',
                    'cpuCores','memoryBytes','filesystem','disk','isolation','consistency')}
        if any(contract[k] in (None,'UNKNOWN') for k in ('jdkVersion','cpuModel','cpuCores','filesystem','isolation')):
            raise ValueError('unknown host identity')
        if common is not None and contract!=common:
            raise ValueError('host changed across samples')
        common=contract
        log=(output/(plan['name']+'.log')).read_text(errors='replace')
        if '[Byte Buddy] ERROR' in log or 'SIGUSR2 handler' in log:
            raise ValueError('instrumentation/signal interference')
        value=analyze(folder, expected_window=replication_window)
        if read_json(folder/'single.json').get('atomicProbeProfile',False) != bool(receipt.get('atomicProbes') and diagnostic):
            raise ValueError('atomic/control profile mismatch')
        if receipt.get('atomicProbes') and diagnostic:
            from normal_atomic_analysis import analyze as atomic_analysis
            value['atomic'] = atomic_analysis(folder, value)
        if value['engine']!=plan['engine'] or value['diagnostic'] is not diagnostic:
            raise ValueError('case identity mismatch')
        samples.append(dict(**plan,folder=case['folder'],**{k:v for k,v in value.items() if k!='engine'}))
    if any(p.is_file() and p.stat().st_size for p in (output/'native-logs').rglob('*')):
        raise ValueError('native signal diagnostics ran')
    summary=dict(status='COMPLETE',source=receipt['source'],workflow=receipt['workflow'],
                 environment=common,measuredBusinessRequests=12,samples=samples,
                 percentiles='N/A',capacity='N/A',illustratedTrial=1)
    if receipt.get('atomicProbes'):
        summary['atomicProbes'] = True
    if write_summary:
        report.mkdir(parents=True,exist_ok=True)
        write_json(report/'single-summary.json',summary)
    print('PASS: 12/12 independent first-write samples; 6/6 complete traces',flush=True)
    return summary


def run(output, data, report, atomic=False, qualification=None, reduce_results=True, jvm_options=(), observe_free=None, replication_window=1):
    root=Path(__file__).resolve().parents[2]
    output,data=output.resolve(),data.resolve()
    output.mkdir(parents=True,exist_ok=False)
    write_json(output/'preflight.json',preflight(data,False))
    source=source_snapshot(root)
    if source['dirty']:
        raise ValueError('timed run requires clean checkout')
    if qualification is not None and qualification.get('source') != source:
        raise ValueError('source changed after cold runtime qualification')
    harnesses=list((root/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib').glob('hyperraft-benchmark-*.jar'))
    if len(harnesses)!=1:
        raise ValueError('missing harness')
    harness=harnesses[0]
    cp,hashes=binaries(root,harness)
    receipt=dict(status='RUNNING',source=source,binaries=hashes,plan=schedule(),cases=[],
                 budgetSeconds=BUDGET_SECONDS,automaticRetry=False,
                 workflow=dict(runId=os.environ.get('GITHUB_RUN_ID','LOCAL'),
                               attempt=os.environ.get('GITHUB_RUN_ATTEMPT','1')))
    receipt['atomicProbes'] = atomic
    if qualification is not None:
        receipt['runtimeQualification'] = qualification
    native=output/'native-logs'
    native.mkdir()
    java=str(Path(os.environ['JAVA_HOME'])/'bin/java')
    started=time.monotonic()
    try:
        for sample in schedule():
            remaining=BUDGET_SECONDS-(time.monotonic()-started)
            if remaining<=0:
                raise TimeoutError('matrix budget exhausted')
            diagnostic=sample['profile']=='diagnostic'
            options=['-Xms1g','-Xmx1g','--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
                '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED','-Dbenchmark.alignJraft=true',
                f'-Dbenchmark.replication.requests={replication_window}','-Dbenchmark.append.entries=32',
                '-Dhyperraft.benchmark.accountHistory=SHARED']
            options += [f'-Djraft.signal.{key}.dir={native}' for key in
                        ('node.describe','node.metrics','thread.pool.metrics')]
            options += list(jvm_options)
            if not diagnostic and observe_free is not None:
                options += ['-Dbenchmark.observe=' + str(observe_free).lower()]
            if diagnostic:
                options += [f'-D{k}=true' for k in ('hyperraft.diagnostics','benchmark.observe',
                        'benchmark.normalWriteProbes','benchmark.replicationProbes',
                        'benchmark.admissionProbes','benchmark.sendPathProbes')]
                options += [f'-javaagent:{harness}']
                if atomic:
                    options += ['-Dbenchmark.atomicWriteProbes=true']
            name=sample['name']
            command=[java,*options,'-cp',cp,'io.hyperraft.benchmark.NormalSingleWriteCase',
                     sample['engine'],str(output/name),str(data/name)]
            before=time.monotonic()
            code,error=run_process(command,output/(name+'.log'),min(90,remaining),cwd=root)
            files=list((output/name).glob('*/single.json'))
            case=dict(plan=sample,command=command,exitCode=code,error=error,
                      wallSeconds=time.monotonic()-before,
                      folder=str(files[0].parent.relative_to(output)) if len(files)==1 else None)
            receipt['cases'].append(case)
            write_json(output/'receipt.json',receipt)
            print(f'{name}: exit={code} error={error}',flush=True)
            if code!=0 or error or len(files)!=1:
                raise ValueError('sample failed; no automatic timed retry')
            analyze(files[0].parent, expected_window=replication_window)
        receipt['finalSource']=source_snapshot(root)
        receipt['finalBinaries']=binaries(root,harness)[1]
        receipt['status']='COMPLETE'
    except BaseException as failure:
        receipt.update(status='INCOMPLETE',error=str(failure))
        raise
    finally:
        receipt['wallSeconds']=time.monotonic()-started
        write_json(output/'receipt.json',receipt)
        write_json(output/'manifest.json',manifest(output))
    return validate(output,report,replication_window=replication_window) if reduce_results else None


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['fixtures','run','validate'])
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--data-root',type=Path)
    parser.add_argument('--report',type=Path)
    parser.add_argument('--atomic',action='store_true')
    parser.add_argument('--replication-window',type=int,choices=(1,2),default=1)
    args=parser.parse_args()
    if args.action=='fixtures':
        fixtures(args.output,args.replication_window)
    elif args.action=='run':
        run(args.output,args.data_root,args.report,args.atomic,replication_window=args.replication_window)
    else:
        validate(args.output,args.report,replication_window=args.replication_window)
