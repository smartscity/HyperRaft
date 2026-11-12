import hashlib,json,math,statistics
from pathlib import Path
root=Path('/tmp/hyperraft-five-stages-preview-43258599799')
analysis=root/'analysis'; measurement=root/'measurement'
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
assert len(matched)==42 and len(cohorts)==14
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
result=dict(status='PASS',scope='42 fixed-work matrix.json only; independent standard-library per-request percentile/resource/TPS/trial-direction recomputation',fullDiagnosticRawQualification='PENDING; this is not all-artifact PASS',workflow='43258599799',cases=42,requests=42*4096,cohorts=14,manifestMatches=matched,numericChecks=len(all_checks),checks=all_checks,source='No repository reducer or report arithmetic imported',method='Nearest-rank ceil(n*p)-1 on raw per-request completion-issued nanos; pool raw requests before quantiles; process counter sums normalized by request count')
out=Path('/tmp/hyperraft-five-stages-fixed-independent.json');out.write_text(json.dumps(result,indent=2)+'\n')
find=Path('/tmp/hyperraft-five-stages-key-findings.json');v=json.loads(find.read_text());v['fixedRawValidation']=dict(status='PASS',cases=42,requests=172032,cohorts=14,numericChecks=len(all_checks),evidence=str(out));v['pooledPercentiles']='Fixed-work mean/P99/P99.9 independently recomputed from all 42 matrix raw histories; diagnostic raw recomputation remains PENDING';find.write_text(json.dumps(v,indent=2,ensure_ascii=False)+'\n')
md=Path('/tmp/hyperraft-five-stages-key-findings.md');text=md.read_text();text=text.replace('完整 raw 下载与本地独立资格重算仍 PENDING。下面的核对是汇总内部一致性，不是本地 Benchmark/raw PASS。','42 组固定负载 raw 已独立重算通过（172032 条请求、14 个池化 cohort），包含 Mean/P99/P99.9、TPS、CPU/heap/GC 和逐次方向。完整诊断 raw 的本地独立资格重算仍 PENDING，不能标全 raw PASS。').replace('complete raw download and independent local qualification remain PENDING. Checks below establish summary consistency, not local Benchmark/raw PASS.','42 fixed-work raw histories independently pass recomputation (172032 requests, 14 pooled cohorts), including Mean/P99/P99.9, TPS, CPU/heap/GC and trial directions. Complete diagnostic-raw independent qualification remains PENDING; this is not an all-raw PASS.').replace('P99/P99.9 尚未从逐请求 raw 独立重算。','固定负载 P99/P99.9 已从 42 份逐请求 matrix raw 独立重算一致；诊断 raw 重算仍待完成。');md.write_text(text)
print(json.dumps({k:result[k] for k in ['status','scope','cases','requests','cohorts','numericChecks','fullDiagnosticRawQualification']}))
