#!/usr/bin/env python3
"""One bounded H/J first-send diagnosis using unchanged runtime implementations."""
import argparse
import gzip
from dataclasses import replace
import json
from pathlib import Path
from normal_five_changes import Experiment, execute, reduce_output, validate_fixtures
from normal_send_path_analysis import read, summarize

EXPERIMENT = Experiment((('H_W1','r5','HYPERRAFT','SHARED',1),
                         ('J_W1','r5','JRAFT','SHARED',1)),
                        admission=True, align_jraft=True, send_path=True, budget_seconds=1200)

ACK_EXPERIMENT = replace(EXPERIMENT,kinds=('diagnostic',),budget_seconds=600)

def validate(root, ack_only=False):
    summary=reduce_output(root,experiment=ACK_EXPERIMENT if ack_only else EXPERIMENT)
    receipt=json.loads((root/'receipt.json').read_text())
    result={'status':'COMPLETE','workflow':summary['workflow'],'variants':{},'cases':[]}
    traces=[]
    for variant in ('H_W1','J_W1'):
        cases=[s for s in summary['samples'] if s['kind']=='diagnostic' and s['variant']==variant]
        if len(cases)!=3:raise ValueError('missing deep repetition')
        samples=[]
        for case in cases:
            command=next(c['command'] for c in receipt['cases'] if c['name']==case['name'])
            if '-Dbenchmark.sendPathProbes=true' not in command:raise ValueError('deep agent disabled')
            data=read(root/case['folder'],require_ack=ack_only)
            if data['count']!=2048:raise ValueError('incomplete deep cohort')
            samples.append(data)
            result['cases'].append(dict(variant=variant,repetition=case['repetition'],
                **summarize([data]),gateChecks=data.get('gateChecks'),observedEvents=data['observedEvents']))
            traces.extend(dict(variant=variant,repetition=case['repetition'],**r) for r in data['rows'])
        result['variants'][variant]=summarize(samples)
    # Verify aligned effective settings, not only command-line intentions.
    for case in summary['samples']:
        native=json.loads((root/case['folder']/('account.json' if case['kind']=='diagnostic' else 'matrix.json')).read_text())
        settings=native.get('nativeSettings',{})
        expected=(dict(maxReplicatorInflightMsgs=1,maxEntriesSize=32,maxByteCountPerRpc=49152,
                       applyBatch=32,pipeline=True,sync=True,syncMeta=True,disruptorBufferSize=4096)
                  if case['engine']=='JRAFT' else {})
        if any(settings.get(k)!=v for k,v in expected.items()):raise ValueError('native alignment mismatch')
    return summary,result,traces


def export(root,destination,ack_only=False):
    summary,result,traces=validate(root,ack_only)
    destination.mkdir(parents=True,exist_ok=True)
    (destination/'deep-summary.json').write_text(json.dumps(result,indent=2)+'\n')
    (destination/'request-paths.jsonl.gz').write_bytes(gzip.compress(
        ''.join(json.dumps(r)+'\n' for r in traces).encode(),mtime=0))
    return summary,result


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('command',choices=['run','validate','fixtures'])
    p.add_argument('--output',type=Path,required=True);p.add_argument('--data-root',type=Path)
    p.add_argument('--report',type=Path)
    p.add_argument('--ack-only',action='store_true')
    a=p.parse_args()
    if a.command=='fixtures':
        validate_fixtures(a.output)
        for engine in ('HYPERRAFT','JRAFT'):
            files=list((a.output/engine).glob('*/stage-summary.json'))
            newest=max(files,key=lambda f:f.stat().st_mtime)
            data=read(newest.parent,require_ack=a.ack_only)
            if data['count']!=128:raise ValueError('fixture incomplete')
            print(engine+': deep first-send coverage 128/128 PASS',flush=True)
    else:
        if a.command=='run':
            execute({'r5':Path.cwd()},a.output.resolve(),a.data_root.resolve(),experiment=ACK_EXPERIMENT if a.ack_only else EXPERIMENT)
        export(a.output.resolve(),a.report.resolve(),a.ack_only)
