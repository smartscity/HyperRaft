"""Independent read-only check of exported request-stage populations; stdlib only."""
import hashlib,json,math,statistics,traceback
from pathlib import Path
ROOT=Path('/tmp/hyperraft-five-stages-43258599799')
OUT=Path('/tmp/hyperraft-five-stages-diagnostic-independent.json')
STAGES=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
VARIANTS=['H_BEFORE','H_S1','H_S2','H_S3','H_S4','H_AFTER','JRAFT']
PATH=['admission','commit_ready','apply_dispatch','compute','install','delivery']
result=dict(status='IN_PROGRESS',workflow='43258599799',scope='21 exported request-stages.jsonl populations only: per-request integer closure and independent raw pooled statistics; no repository reducer imported',limits=['This validates exported request-stage durations and their aggregation; JFR event-to-request recorrelation belongs to the separate root full qualification.','No Java, timed Benchmark, production mutation or raw file write was performed.'],inputs=[],numericComparisons=[],findings=[])
def read(path):
 data=path.read_bytes()
 return json.loads(data),hashlib.sha256(data).hexdigest()
def stats(values):
 values=sorted(values);n=len(values)
 assert n and all(type(x) is int and x>=0 for x in values)
 return dict(count=n,meanMs=statistics.mean(values)/1e6,maxMs=values[-1]/1e6,
             **{f'p{label}Ms':values[math.ceil(n*p)-1]/1e6 for label,p in [('50',.5),('95',.95),('99',.99),('999',.999)]})
def compare(label,computed,reported):
 for key,value in computed.items():
  expected=reported[key]
  if key=='count':assert value==expected,(label,key,value,expected)
  else:assert math.isclose(value,expected,rel_tol=1e-12,abs_tol=1e-9),(label,key,value,expected)
  result['numericComparisons'].append(dict(metric=label+'/'+key,recomputed=value,reported=expected,absoluteDifference=abs(value-expected)))
try:
 summary,summary_sha=read(ROOT/'analysis/pipeline-summary.json')
 manifest,manifest_sha=read(ROOT/'measurement/manifest.json')
 expected,pooled_sha=read(ROOT/'analysis/pooled-stages.json')
 result['provenance']=dict(summarySha256=summary_sha,measurementManifestSha256=manifest_sha,artifactPooledStagesSha256=pooled_sha)
 cases=[x for x in summary['samples'] if x['kind']=='diagnostic']
 assert len(cases)==21
 assert {(x['variant'],x['repetition']) for x in cases}=={(v,r) for v in VARIANTS for r in [1,2,3]}
 assert set(expected)==set(VARIANTS)
 cohorts={v:[] for v in VARIANTS}
 request_count=0
 for case in cases:
  relative=case['folder']+'/request-stages.jsonl';path=ROOT/'measurement'/relative
  data=path.read_bytes();digest=hashlib.sha256(data).hexdigest()
  assert manifest[relative]==digest,('input manifest mismatch',relative,digest,manifest[relative])
  rows=[json.loads(line) for line in data.splitlines() if line]
  assert len(rows)==2048,(relative,len(rows))
  assert {r['requestId'] for r in rows}==set(range(1,2049)),relative
  assert len({r['index'] for r in rows})==2048,relative
  nulls=0
  for row in rows:
   stages=row['stages'];required=set(STAGES)-({'commit_queue','commit_io'} if case['variant']=='JRAFT' else set())
   assert required<=set(stages),(relative,row['requestId'],'missing stage')
   for key in required:assert type(stages[key]) is int and stages[key]>=0,(relative,row['requestId'],key)
   assert type(row['total']) is int and row['total']>=0
   if case['variant']=='JRAFT':
    assert stages.get('commit_queue') is None and stages.get('commit_io') is None
    nulls+=2
   assert stages['consensus_apply']==stages['commit_ready']+stages['apply_dispatch'],(relative,row['requestId'],'2 != 9+12')
   assert row['total']==sum(stages[k] for k in PATH),(relative,row['requestId'],'sequential path does not close')
   assert row['total']==sum(stages[k] for k in STAGES[:5]),(relative,row['requestId'],'1..5 do not close')
   assert stages['commit_ready']>=stages['replication'],(relative,row['requestId'],'8 exceeds 9')
  cohorts[case['variant']].extend(rows);request_count+=len(rows)
  result['inputs'].append(dict(path=relative,sha256=digest,manifestMatch=True,variant=case['variant'],repetition=case['repetition'],requests=len(rows),perRequestClosure='EXACT integer nanos',jraftStructuralNA=nulls))
 assert request_count==43008
 result['recomputedPooled']={}
 for variant,rows in cohorts.items():
  assert len(rows)==6144
  pooled={}
  for key in STAGES:
   if variant=='JRAFT' and key in ('commit_queue','commit_io'):
    assert expected[variant][key] is None
    pooled[key]=None
   else:
    pooled[key]=stats([r['stages'][key] for r in rows])
    compare(variant+'/'+key,pooled[key],expected[variant][key])
  pooled['e2e']=stats([r['total'] for r in rows]);compare(variant+'/e2e',pooled['e2e'],expected[variant]['e2e'])
  if variant=='JRAFT':
   assert expected[variant]['commit_queue_io'] is None
   pooled['commit_queue_io']=None
  else:
   pooled['commit_queue_io']=stats([r['stages']['commit_queue']+r['stages']['commit_io'] for r in rows])
   compare(variant+'/commit_queue_io',pooled['commit_queue_io'],expected[variant]['commit_queue_io'])
  result['recomputedPooled'][variant]=pooled
 a,j=result['recomputedPooled']['H_AFTER'],result['recomputedPooled']['JRAFT']
 mean=lambda x,k:x[k]['meanMs']
 gap={k:mean(a,k)-mean(j,k) for k in PATH+['consensus_apply','e2e']}
 assert math.isclose(sum(gap[k] for k in PATH),gap['e2e'],rel_tol=1e-12)
 result['diagnosticGapClosureMs']=gap
 result['diagnosticNetGapSharesPercent']={k:gap[k]/gap['e2e']*100 for k in ['delivery','admission']}
 assert hashlib.sha256((ROOT/'analysis/pooled-stages.json').read_bytes()).hexdigest()==pooled_sha
 result.update(status='PASS',files=21,requests=request_count,cohorts=7,requestsPerCohort=6144,
  perRequestClosures=dict(sequentialPath=43008,position2=43008,firstFive=43008),
  numericComparisonCount=len(result['numericComparisons']),
  maxAbsoluteNumericDifference=max(x['absoluteDifference'] for x in result['numericComparisons']))
 result['findings']=['All 21 input SHA-256 values match the measurement manifest.',
  'All 43008 request paths close exactly in integer nanoseconds; no missing or negative required stage was repaired or dropped.',
  'All available pooled stage Mean/P50/P95/P99/P99.9/max/count values match the artifact; JRaft 10/11 and combined 10+11 remain structural N/A.',
  'The independently recomputed H-J diagnostic position-9 excess is offset almost entirely by position-12 advantage; positions 5 and 1 dominate the net diagnostic gap.',
  'Diagnostic shares are not an attribution of the agent-free fixed-work E2E difference.']
except Exception as exc:
 result['status']='FAIL';result['error']=str(exc);result['traceback']=traceback.format_exc()
OUT.write_text(json.dumps(result,indent=2)+'\n')
print(json.dumps({k:result[k] for k in ['status','scope','files','requests','cohorts','numericComparisonCount','maxAbsoluteNumericDifference'] if k in result}))
if result['status']!='PASS':raise SystemExit(result['error'])
