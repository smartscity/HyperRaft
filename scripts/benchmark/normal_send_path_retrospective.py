import json,sys
from pathlib import Path
from collections import Counter,defaultdict
from bisect import bisect_right
from normal_send_path_analysis import earlier_flights,summarize
from normal_stage_analysis import unique,indexed
import argparse
p=argparse.ArgumentParser(description='Revisit the preserved first-send window without inventing missing owner events')
p.add_argument('--input',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
args=p.parse_args();root=args.input
s=json.loads((root/'summary.json').read_text());samples=[]
if str(s['workflow']['runId'])!='42376878427':raise ValueError('requires preserved original run')
for case in s['samples']:
 if case['kind']!='diagnostic' or case['variant']!='CANDIDATE_W1':continue
 folder=root/case['folder'];meta=json.loads((folder/'stage-summary.json').read_text());leader=meta['leader']
 events=[json.loads(x) for x in (folder/'stages.jfr.jsonl').open()];ev=defaultdict(list)
 for e in events:
  if e['type']=='io.hyperraft.WriteStage':e['startNanos']=e['endNanos']=e['atNanos']
  if e.get('node')==leader and e['type'] in ('io.hyperraft.WriteStage','io.hyperraft.AccountStage'):ev[e['stage']].append(e)
 bind=unique(ev['BIND'],'requestId');accepted=indexed(ev['RESERVED']);durable=indexed(ev['DURABLE']);sent=indexed(ev['SENT'],first=True)
 owner=ev['RESERVED'][0]['thread'];tracks=[e for e in events if e['type']=='io.hyperraft.PeerReplicationProbe' and e['thread']==owner and e['stage']=='TRACK'];peers={e['peer'] for e in tracks}
 audit=[];timelines=earlier_flights(events,owner,peers,audit);rows=[]
 for rid,b in bind.items():
  i=b['firstIndex'];a=accepted[i]['startNanos'];d=durable[i]['endNanos'];se=sent[i];end=se['startNanos'];start=min(end,max(a,d))
  candidates=[e for e in tracks if e['atNanos']<=end and e['firstIndex']==se['firstIndex'] and e['lastIndex']==se['lastIndex']]
  if not candidates:raise ValueError('missing original track/SENT identity')
  chosen=max(candidates,key=lambda e:e['atNanos']);peer=chosen['peer'];timeline=timelines[peer];parts=Counter()
  for flight in audit:
   if flight['peer']!=peer or flight['lastIndex']>=i:continue
   lo,hi=max(start,flight['start']),min(end,flight['end'])
   if lo>=hi:continue
   cuts=[lo,*timeline.cuts(lo,hi),hi]
   for x,y in zip(cuts,cuts[1:]):
    label=timeline.at(x)
    if not label:raise ValueError('missing original prior-RPC phase')
    parts[label]+=y-x
  remainder=end-start-sum(parts.values())
  if remainder<0:raise ValueError('overlapping original flights')
  parts['REMAINING_NOT_SPLIT']=remainder
  rows.append(dict(requestId=rid,index=i,peer=peer,accepted=a,durable=d,sent=end,preSend=end-a,
                   postDurable=end-start,sentBeforeDurable=end<d,parts=dict(parts),overlaps={}))
 assert len(rows)==2048
 samples.append(dict(rows=rows,repetition=case['repetition']))
 print('old run repetition',case['repetition'],'correlated',len(rows),flush=True)
result=dict(measuredRun='42376878427',measuredSource='0f960e471bb3db60445af70c0f5672224a79c46d',
 status='PARTIAL: old probes locate prior-flight phases; remaining owner/queue work uninstrumented',
 **summarize(samples),cases=[dict(repetition=x['repetition'],**summarize([x])) for x in samples])
args.output.write_text(json.dumps(result,indent=2)+'\n')
print('Retrospective correlation complete:',result['count'])
