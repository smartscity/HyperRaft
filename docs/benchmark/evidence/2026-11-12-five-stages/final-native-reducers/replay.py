import hashlib,json,sys
from collections import Counter
from pathlib import Path
sys.path.insert(0,str(Path('scripts/benchmark').resolve()))
from normal_stage_analysis import analyze as stages
from normal_structural_review import child_values
from normal_single_analysis import analyze as single
from normal_atomic_analysis import analyze as atomic
from normal_write_attribution import attribution
from normal_commit_observation import summarize

root=Path('hyperraft-benchmark/build')
out=Path('docs/benchmark/evidence/2026-11-12-five-stages/final-native-reducers')
out.mkdir(parents=True,exist_ok=True)
results=[]
def hashes(folder,names):
    return {str(folder/name):hashlib.sha256((folder/name).read_bytes()).hexdigest() for name in names}
def latest(folder):
    matches=sorted(p for p in folder.iterdir() if p.is_dir())
    if len(matches)!=1:raise ValueError('full-clean fixture should have exactly one run: '+str(folder))
    return matches[0]
for engine in ('HYPERRAFT','JRAFT'):
    folder=latest(root/'fixed-stage-case-fixtures'/engine)
    summary=stages(folder,engine,128)
    rows=[json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
    values=child_values(folder,rows,summary['leader'],engine=='HYPERRAFT')
    attribution_result=attribution(folder)
    item=dict(case='normal-fixed',engine=engine,status='PASS',source=str(folder),requests=len(rows),
              raw_sha256=hashes(folder,['stages.jfr.jsonl','stages.jfr.metadata.json']))
    if engine=='HYPERRAFT':
        assert all(len(v)==128 for k,v in values.items() if k!='appendBatchEntries')
        assert sum(values['appendBatchEntries'])==128
        item.update(admissionSchema=2,appendBatches=len(values['appendBatchEntries']),
                    commitApplyObservation=summarize(values['commitObservations']))
        assert item['commitApplyObservation']==attribution_result['commitApplyObservation']
    results.append(item)
    (out/(engine.lower()+'-normal-children.json')).write_text(json.dumps(values,indent=2)+'\n')
    (out/(engine.lower()+'-normal-attribution.json')).write_text(json.dumps(attribution_result,indent=2)+'\n')
    print(json.dumps(item),flush=True)
for profile in ('HYPERRAFT','JRAFT','HYPERRAFT-preload','JRAFT-preload'):
    folder=latest(root/'single-write-fixtures'/profile)
    parent=single(folder)
    detail=atomic(folder,parent)
    assert detail['status']=='COMPLETE'
    item=dict(case='cold-fixed',profile=profile,engine=parent['engine'],status='PASS',source=str(folder),
              regions=len(detail['regions']),raw_sha256=hashes(folder,['single.json','stages.jfr.jsonl','stages.jfr.metadata.json']))
    if parent['engine']=='HYPERRAFT':
        assert detail['admissionBoundaries']['schemaVersion']==2
        observation=detail['commitApplyObservation']
        assert sum(observation['partsNanos'].values())==parent['stages']['apply_dispatch']
        assert observation['partsNanos']==parent['phase12']
        item.update(admissionSchema=2,commitOrder=observation['order'],parent12Exact=True,
                    signedCallbackMinusApplyNanos=observation['signedCallbackMinusApplyNanos'],
                    signedDurableMarkerMinusApplyNanos=observation['signedDurableMarkerMinusApplyNanos'])
    results.append(item)
    (out/(profile.lower()+'-cold-parent.json')).write_text(json.dumps(parent,indent=2)+'\n')
    # Full atomic data retain the exact interval boundaries and observed methods.
    (out/(profile.lower()+'-cold-atomic.json')).write_text(json.dumps(detail,indent=2)+'\n')
    print(json.dumps(item),flush=True)
manifest=dict(status='PASS',benchmark='NOT RUN',scope='Offline replay of full-clean fixed-operation native fixtures; no new engine execution',fixtures=results)
(out/'native-reducer-qualification.json').write_text(json.dumps(manifest,indent=2)+'\n')
print('ALL SIX NATIVE FIXTURE POPULATIONS PASS',flush=True)
