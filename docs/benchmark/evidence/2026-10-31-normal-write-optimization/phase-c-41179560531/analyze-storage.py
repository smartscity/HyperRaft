import sys,json,pathlib,collections,bisect
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[5]/'scripts/benchmark'))
from normal_repeated_analysis import distribution
root=pathlib.Path(sys.argv[1]);summary=json.loads((root/'comparison.json').read_text());results=[]
for case in summary['cases']:
 if case['variant']=='JRAFT':continue
 leader=case['leader'];force=[];begins={};ends={};admitted=[];window=[None,None]
 with (root/case['path']/'stages.jfr.jsonl').open() as stream:
  for line in stream:
   e=json.loads(line)
   if e['type']=='io.hyperraft.AccountStage' and e['stage']=='REQUEST':
    window[0]=min(window[0] or e['startNanos'],e['startNanos']);window[1]=max(window[1] or e['endNanos'],e['endNanos'])
   if e.get('node')!=leader:continue
   if e['type']=='io.hyperraft.WriteStage':
    stage=e['stage'];key=(e['firstIndex'],e['lastIndex'])
    if stage in ['IO_BEGIN','COMMIT_IO_BEGIN']:begins[(stage,key)]=e['atNanos']
    if stage in ['DURABLE','COMMIT_DURABLE']:ends[(stage,key)]=e['atNanos']
    if stage=='RESERVED':admitted.append(e['lastIndex']-e['firstIndex']+1)
   if e['type']=='io.hyperraft.DiagnosticSpan' and e['stage'].startswith('FORCE_'):force.append(e)
 force.sort(key=lambda e:e['startNanos']);starts=[e['startNanos'] for e in force];rows=collections.defaultdict(list)
 for (kind,key),a in begins.items():
  endkind='DURABLE' if kind=='IO_BEGIN' else 'COMMIT_DURABLE';b=ends[(endkind,key)]
  spans=force[bisect.bisect_left(starts,a):bisect.bisect_left(starts,b)]
  assert all(e['endNanos']<=b for e in spans)
  assert all(spans[i]['endNanos']<=spans[i+1]['startNanos'] for i in range(len(spans)-1))
  wall=sum(e['endNanos']-e['startNanos'] for e in spans);assert wall<=b-a
  rows[kind].append(dict(duration=b-a,force=wall,remaining=b-a-wall,counts=dict(collections.Counter(e['stage'] for e in spans)),entries=key[1]-key[0]+1))
 out=dict(variant=case['variant'],sample=f"{case['repetition']}-{case['position']}",completed=case['successful'],appendBatches=len(admitted),appendEntries=sum(admitted),meanAppendEntries=sum(admitted)/len(admitted),operations={})
 assert out['appendEntries']==out['completed']
 for kind,values in rows.items():
  out['operations'][kind]=dict(count=len(values),wall=distribution([x['duration'] for x in values]),force=distribution([x['force'] for x in values]),remaining=distribution([x['remaining'] for x in values]),forceCounts=dict(sum((collections.Counter(x['counts']) for x in values),collections.Counter())))
 results.append(out);print(out['sample'],out['variant'],'audited',flush=True)
pathlib.Path(sys.argv[2]).write_text(json.dumps(dict(semantics='Leader operation wall spans, with contained sequential force wall spans and residual. Residual is not exclusively open/write/close or CPU. Forces are software wall time, not isolated device service. Per-operation and per-request statistics differ. No timing rerun.',cases=results),indent=2)+'\n')
