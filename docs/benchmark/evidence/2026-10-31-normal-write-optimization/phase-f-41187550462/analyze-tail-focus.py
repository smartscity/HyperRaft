from pathlib import Path
import json,sys,collections
sys.path.insert(0,str(Path(__file__).resolve().parents[5]/'scripts/benchmark'))
from normal_stage_analysis import indexed
from normal_write_attribution import Intervals
root=Path(sys.argv[1]);summary=json.loads((root/'comparison.json').read_text());case=next(c for c in summary['cases'] if c['variant']=='CANDIDATE' and c['repetition']==1 and c['position']==5);leader=case['leader'];rid=1103
rows=collections.defaultdict(list);read=[];execute=[]
with (root/case['path']/'stages.jfr.jsonl').open() as stream:
 for line in stream:
  e=json.loads(line)
  if e.get('stage')=='APPLY_READ' and (e.get('thread') or '').startswith('hyperraft-'+leader+'-state-'):
   rows['APPLY_READ'].append(e)
   continue
  if e.get('node')!=leader:continue
  if e['type']=='io.hyperraft.WriteStage':e['startNanos']=e['endNanos']=e['atNanos']
  rows[e.get('stage')].append(e)
calc={e['requestId']:e for e in rows['COMPUTE']};inst={e['requestId']:e for e in rows['INSTALL']};bind={e['requestId']:e['firstIndex'] for e in rows['BIND']}
a=indexed(rows['COMMIT_SUBMITTED'],cumulative=True)[bind[rid]]['startNanos'];b=calc[rid]['startNanos']
measures={k:Intervals([(e['startNanos'],e['endNanos']) for e in rows[k]]).overlap(a,b)/1e6 for k in ['APPLY_READ','APPLY_EXECUTE']}
business=Intervals([(e['startNanos'],inst[r]['endNanos']) for r,e in calc.items()]).overlap(a,b)/1e6
out=dict(case=case['path'],requestId=rid,stage12Ms=(b-a)/1e6,intersectionsMs=measures,previousBusinessMs=business,uncoveredMs=(b-a)/1e6-sum(measures.values()),longestIntersectingInstalls=sorted([dict(requestId=e['requestId'],wallMs=(e['endNanos']-e['startNanos'])/1e6,overlapMs=max(0,min(b,e['endNanos'])-max(a,e['startNanos']))/1e6) for e in inst.values() if e['startNanos']<b and e['endNanos']>a],key=lambda x:x['overlapMs'],reverse=True)[:5],semantics='Same Leader State-thread interval intersections. Installation spans are wall time including scheduling, GC and software; this is not an exclusive CPU or GC attribution.')
Path(sys.argv[2]).write_text(json.dumps(out,indent=2)+'\n');print(json.dumps(out,indent=2))
