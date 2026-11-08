"""Locate initialization relative to readiness, preserving JFR clock uncertainty."""
import json,sys
from pathlib import Path

root=Path(sys.argv[1]).resolve();raw=Path(sys.argv[2]).resolve()
repo=Path(__file__).resolve().parents[5];sys.path.insert(0,str(repo/'scripts/benchmark'))
from normal_atomic_analysis import epoch_nanos
from normal_stage_analysis import trace_rows

d=json.loads((root/'preload-summary.json').read_text());result=[]
targets=['io.hyperraft.runtime.replica.ReplicaInboxWork$Appends',
         'io.hyperraft.benchmark.account.AccountComputation',
         'com.alipay.sofa.jraft.core.NodeImpl$LogEntryAndClosureHandler',
         'com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage']
for sample in d['samples']:
 if sample['profile']!='diagnostic':continue
 folder=raw/sample['folder'];rows=trace_rows(folder)
 request=next(e for e in rows if e['stage']=='REQUEST')['startNanos']
 ready=next(e for e in rows if e['stage']=='SINGLE_READY')['startNanos']
 offset=sample['atomic']['epochOffsetNanos'];events=[]
 for line in (folder/'stages.jfr.jsonl').open():
  e=json.loads(line)
  if e['type']!='jdk.ClassLoad' or e.get('loadedClass') not in targets:continue
  a=epoch_nanos(e['time'])-offset;b=a+e['durationNanos']
  events.append(dict(loadedClass=e['loadedClass'],thread=e['thread'],threadId=e['threadId'],
    beginRelativeRequestNanos=a-request,endRelativeRequestNanos=b-request,
    durationNanos=e['durationNanos'],beforeReady=b<ready,
    marginBeforeReadyNanos=ready-b))
 if sample['variant']!='cold-control':
  required=targets[:2] if sample['engine']=='HYPERRAFT' else targets[1:2]
  for name in required:
   found=[e for e in events if e['loadedClass']==name]
   assert found and all(e['marginBeforeReadyNanos']>sample['atomic']['clockAlignmentP95DeviationNanos'] for e in found),(sample['name'],name,'not before readiness beyond clock uncertainty')
 result.append(dict(name=sample['name'],engine=sample['engine'],variant=sample['variant'],trial=sample['trial'],
  clockAlignmentP95DeviationNanos=sample['atomic']['clockAlignmentP95DeviationNanos'],
  events=events))
(root/'startup-evidence.json').write_text(json.dumps(result,indent=2)+'\n')
print('PASS: selected Runtime/account class loading ends before readiness in all S/B diagnostic trials')
