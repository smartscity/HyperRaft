import json,sys
from pathlib import Path
sys.path.insert(0,'scripts/benchmark')
from normal_single_analysis import one

raw,root=map(Path,sys.argv[1:3]);s=json.loads((root/'single-summary.json').read_text());details=[]
for sample in s['samples']:
 if not sample['diagnostic'] or sample['engine']!='HYPERRAFT':continue
 es=[json.loads(l) for l in (raw/sample['folder']/'stages.jfr.jsonl').open()]
 req=one([e for e in es if e.get('stage')=='REQUEST'],'request');start=req['startNanos']
 own=one([e for e in es if e.get('stage')=='RESERVED' and e.get('node')==sample['leader']],'reserve')['thread']
 def point(stage):return one([e for e in es if e.get('stage')==stage and e.get('node')==sample['leader'] and e.get('lastIndex')==sample['index']],stage)['atNanos']
 enq=one([e for e in es if e.get('stage')=='STORAGE_ENQUEUE_APPEND' and e['thread']==own and e['firstIndex']==sample['index']],'enqueue')
 accept=point('RESERVED');io=point('IO_BEGIN');cut=min(io,enq['endNanos'])
 stage6=dict(beforeEnqueue=enq['startNanos']-accept,enqueueToIoOrReturn=cut-enq['startNanos'],
             afterEnqueueReturn=max(0,io-enq['endNanos']))
 assert min(stage6.values())>=0 and sum(stage6.values())==sample['stages']['storage_queue']
 cb,ce=point('COMMIT_IO_BEGIN'),point('COMMIT_DURABLE')
 force=[e for e in es if e['type']=='io.hyperraft.DiagnosticSpan' and e.get('node')==sample['leader']
        and e['stage'].startswith('FORCE_') and cb<=e['startNanos']<=e['endNanos']<=ce]
 commit={k:sum(e['endNanos']-e['startNanos'] for e in force if e['stage']==k) for k in ('FORCE_DATA','FORCE_METADATA','FORCE_DIRECTORY')}
 commit['other']=ce-cb-sum(commit.values());assert commit['other']>=0
 apply=one([e for e in es if e['type']=='io.hyperraft.DiagnosticSpan' and e['stage']=='APPLY_EXECUTE'
            and e['node']==sample['leader'] and e['firstIndex']<=sample['index']<=e['lastIndex']],'apply')
 details.append(dict(trial=sample['trial'],stage6=stage6,enqueueReturnOverlapsIo=enq['endNanos']>io,
                     commitStorage=commit,applyCall=dict(wall=apply['endNanos']-apply['startNanos'],cpu=apply['cpuNanos'])))
(root/'extra-details.json').write_text(json.dumps(details,indent=2)+'\n')
print(json.dumps(details,indent=2))
