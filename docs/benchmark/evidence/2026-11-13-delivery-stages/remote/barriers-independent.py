"""Independently check new stage-5 endpoints against raw JFR and caller timestamps."""
import json,sys,hashlib,math,statistics
from pathlib import Path
raw,report,out=map(Path,sys.argv[1:4])
summary=json.loads((report/'pipeline-summary.json').read_text())
reported=json.loads((report/'delivery-barriers.json').read_text())
pooled=json.loads((report/'pooled-delivery.json').read_text())
manifest=json.loads((raw/'measurement/manifest.json').read_text())
keys=['installedToVisible','visibleToNotification','notificationToDecision','decisionToRetired','retiredToDelivery','deliveryToCaller']
cohorts={};checks=0;files=[]
for case in summary['samples']:
 if case['kind']!='diagnostic' or case['engine']!='HYPERRAFT':continue
 folder=raw/'measurement'/case['folder'];path=folder/'stages.jfr.jsonl'
 assert hashlib.sha256(path.read_bytes()).hexdigest()==manifest[case['folder']+'/stages.jfr.jsonl']
 rows=[json.loads(x) for x in (folder/'request-stages.jsonl').read_text().splitlines()]
 streams={}
 with path.open() as source:
  for line in source:
   x=json.loads(line);stage=x.get('stage')
   if stage in ['REQUEST','INSTALL','SERVER_RESPONSE','WRITE_APPLY_ENTRY_VISIBLE','WRITE_RESULT_PUBLISHED','WRITE_RETIRE_DELIVERY_ENQUEUE','WRITE_RESULT_DELIVER']:
    if stage=='INSTALL' and x.get('node')!=case['stages']['leader']:continue
    streams.setdefault(stage,[]).append(x)
 def one(stage,field,value,group=None):
  found=[x for x in streams[stage] if x.get(field)==value and (group is None or x.get('group')==group)]
  assert len(found)==1,(case['folder'],stage,value,len(found))
  return found[0]
 stored=reported[case['variant']][case['repetition']-1]
 # Validate ordering rather than relying silently on report list order.
 assert stored['count']==2048 and {x['requestId'] for x in stored['rows']}==set(range(1,2049))
 by_id={x['requestId']:x for x in stored['rows']}
 cohort=cohorts.setdefault(case['variant'],{k:[] for k in keys})
 for row in rows:
  rid,index=row['requestId'],row['index']
  decision=one('SERVER_RESPONSE','requestId',rid);group=decision['group']
  assert decision['firstIndex']==index
  points=[one('INSTALL','requestId',rid)['endNanos'],
   one('WRITE_APPLY_ENTRY_VISIBLE','firstIndex',index,group)['startNanos'],
   one('WRITE_RESULT_PUBLISHED','firstIndex',index,group)['startNanos'],decision['startNanos'],
   one('WRITE_RETIRE_DELIVERY_ENQUEUE','requestId',rid,group)['endNanos'],
   one('WRITE_RESULT_DELIVER','requestId',rid,group)['startNanos'],one('REQUEST','requestId',rid)['endNanos']]
  assert points==sorted(points),(case['folder'],rid,points)
  assert points[-1]-points[0]==row['stages']['delivery']
  for key,a,b in zip(keys,points,points[1:]):
   assert b-a==by_id[rid]['partsNanos'][key]
   cohort[key].append(b-a);checks+=1
 files.append(dict(folder=case['folder'],requests=len(rows),rawSha256=manifest[case['folder']+'/stages.jfr.jsonl']))
assert len(files)==9 and len(cohorts)==3
for variant,values in cohorts.items():
 for key,nanos in values.items():
  assert len(nanos)==6144
  nanos=sorted(nanos);expected=pooled[variant][key]
  for label,value in [('meanMs',statistics.mean(nanos)/1e6),('p99Ms',nanos[math.ceil(len(nanos)*.99)-1]/1e6)]:
   assert math.isclose(value,expected[label],rel_tol=1e-12,abs_tol=1e-9)
   checks+=1
result=dict(status='PASS',cases=9,requests=18432,comparisons=checks,files=files,
 scope='Raw JFR request completion and per-request exclusive six-part stage-5 closure; mean/P99 independently pooled. No repository reducer imported.',
 limits='Overlapping work overlays are not independently recomputed by this check; they remain alternative observational views, never additive attribution.')
out.write_text(json.dumps(result,indent=2)+'\n');print(json.dumps({k:result[k] for k in ['status','cases','requests','comparisons']}))
