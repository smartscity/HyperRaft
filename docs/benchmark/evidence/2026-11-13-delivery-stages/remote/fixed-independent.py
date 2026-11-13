import hashlib,json,math,statistics,sys
from pathlib import Path
root=Path(sys.argv[1])
analysis=Path(sys.argv[2]); measurement=root/'measurement'
summary=json.loads((analysis/'pipeline-summary.json').read_text())
expected=json.loads((analysis/'pooled-fixed.json').read_text())
manifest=json.loads((analysis/'measurement-manifest.json').read_text())
increments=json.loads((analysis/'stage-increments.json').read_text())
matched=[]; all_checks=[]
def same(label,a,b):
 assert math.isclose(a,b,rel_tol=1e-12,abs_tol=1e-9),(label,a,b)
 all_checks.append(dict(name=label,recomputed=a,reported=b))
def stats(values):
 values=sorted(values); n=len(values)
 assert n and all(x>=0 for x in values)
 return dict(count=n,meanMs=statistics.mean(values)/1e6,
             p99Ms=values[math.ceil(n*.99)-1]/1e6,
             p999Ms=values[math.ceil(n*.999)-1]/1e6)
cohorts={}; trial_stats={}
for sample in summary['samples']:
 if sample['kind']=='diagnostic':continue
 relative=sample['folder']+'/matrix.json'; path=measurement/relative
 digest=hashlib.sha256(path.read_bytes()).hexdigest()
 assert manifest[relative]==digest
 x=json.loads(path.read_text())
 assert all(x[k]=='PASS' for k in ['status','replicaAgreement','acknowledgedHistory','calculationPlacement'])
 assert x['engine']==sample['engine'] and x['accountHistory']=='SHARED'
 assert x['warmupRequestsPerGroup']==512
 rows=x['driver']['rows'];assert len(rows)==4096
 assert all(z['outcome']=='SUCCESS' and not z['failure'] for z in rows)
 first_request=4097 if sample['kind']=='fixed-history' else 1
 assert {z['request'] for z in rows}==set(range(first_request,first_request+4096))
 assert len({z['group'] for z in rows})==1
 values=[z['completedNanos']-z['issuedNanos'] for z in rows]
 trial=stats(values)
 for k in ['meanMs','p99Ms','p999Ms']:same(relative+':trial-'+k,trial[k],sample['issueLatency'][k])
 for k in ['processCpuNanos','allocatedBytes','gcCount','gcMillis']:
  same(relative+':delta-'+k,x['resourcesDelta'][k],x['resourcesAfter'][k]-x['resourcesBefore'][k])
  assert x['resourcesDelta'][k]>=0
 key=(sample['kind'],sample['variant']);cohorts.setdefault(key,[]).append((sample,x,values))
 trial_stats[(sample['kind'],sample['variant'],sample['repetition'])]=trial
 matched.append(dict(path=relative,sha256=digest,requests=4096))
assert len(matched)==24 and len(cohorts)==8
for (kind,variant),rows in cohorts.items():
 assert len(rows)==3 and {sample['repetition'] for sample,_,_ in rows}=={1,2,3}
 z=expected[kind][variant]; values=[v for _,_,vs in rows for v in vs]
 result=stats(values);assert result['count']==12288
 for k in ['meanMs','p99Ms','p999Ms']:same(kind+'/'+variant+':pooled-'+k,result[k],z['latency'][k])
 same(kind+'/'+variant+':TPS',12288e9/sum(x['driver']['elapsedNanos'] for _,x,_ in rows),z['tps'])
 for target,source,scale in [('cpuMsPerRequest','processCpuNanos',1e6*12288),('allocatedKiBPerRequest','allocatedBytes',1024*12288),('gcCount','gcCount',1),('gcMillis','gcMillis',1)]:
  same(kind+'/'+variant+':'+target,sum(x['resourcesDelta'][source] for _,x,_ in rows)/scale,z[target])
for increment in increments:
 observed=[]
 for rep in [1,2,3]:
  a,b=[trial_stats[(increment['workload'],v,rep)] for v in [increment['before'],increment['after']]]
  row=dict(repetition=rep,meanDeltaMs=b['meanMs']-a['meanMs'],p99DeltaMs=b['p99Ms']-a['p99Ms'])
  observed.append(row)
  old=next(v for v in increment['repetitions'] if v['repetition']==rep)
  for k in ['meanDeltaMs','p99DeltaMs']:same(increment['after']+'/'+increment['workload']+f'/{rep}/'+k,row[k],old[k])
 for k in ['meanDeltaMs','p99DeltaMs']:
  direction=dict(lower=sum(r[k]<0 for r in observed),higher=sum(r[k]>0 for r in observed),equal=sum(r[k]==0 for r in observed))
  assert direction==increment['directions'][k]
result=dict(status='PASS',scope='24 fixed-work matrix.json only; independent standard-library per-request percentile/resource/TPS/trial-direction recomputation',fullDiagnosticRawQualification='OUTSIDE_THIS_CHECK; see raw-revalidation.json and independent-diagnostics.json',workflow='43429919913',cases=24,requests=24*4096,cohorts=8,manifestMatches=matched,numericChecks=len(all_checks),checks=all_checks,source='No repository reducer or report arithmetic imported',method='Nearest-rank ceil(n*p)-1 on raw per-request completion-issued nanos; pool raw requests before quantiles; process counter sums normalized by request count')
out=Path(sys.argv[3]);out.write_text(json.dumps(result,indent=2)+'\n')
print(json.dumps({k:result[k] for k in ['status','cases','requests','cohorts','numericChecks']}))
