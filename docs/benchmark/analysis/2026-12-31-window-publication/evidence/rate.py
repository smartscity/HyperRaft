"""Validate full Linux controls and score matching blocks. Never substitute a subset."""
from pathlib import Path
from statistics import mean
import json,math,hashlib,sys,re
import cli
cli.DEPTH=192
def check(n):
 for line in Path(n).read_text().splitlines():
  sha,f=line.split('  ',1)
  assert hashlib.sha256(Path(f).read_bytes()).hexdigest()==sha,f
def cell(k):
 check(k+'.ok')
 host=Path(k+'.host').read_text()
 p=[float(x)for x in re.findall('some avg10=([0-9.]+)',host)]
 assert p[0]<3 and p[1]<1 and float(host.split('load average: ')[1].split(',')[0])<2.5 and 'compilers and JVM count 0 3' in host
 slots=2 if k[-2]=="1" else 4
 j=k.startswith('jraft_')
 d=Path(k)/('J' if j else 'T')
 assert json.loads((d/'status.json').read_text())['exitCodes']==[0,0,0]
 vs=[json.loads(f.read_bytes()) for f in sorted(d.glob('voter-*.json'))]
 assert len(vs)==len(set(v['pid']for v in vs))==3
 for v in vs:
  assert v['base']>=512 and v['end']==v['base']+16384 and v['history']==16896 and not v['diskTrace']
  assert v['engine']==('JRAFT' if j else 'HYPERRAFT') and v['jdk']=='21.0.13.1+2-1-24.04.1-Ubuntu'
  cli.verify_compilation(v['arguments'],'c1')
  exp=['-Dhyperraft.experimental.windowPublication=true'] if k.startswith(('v','grade')) else []
  assert exp+Path('retained.txt').read_text().splitlines()==[s for s in v['arguments']if s.startswith('-Dhyperraft.experimental.')] if not j else not any(s.startswith('-Dhyperraft.experimental.')for s in v['arguments'])
  assert all(x in v['arguments']for opt in cli.OPTS for x in [opt.replace("requests=2","requests="+str(slots))])
  assert all(x in v["arguments"] for x in ['-Dbenchmark.creditDepth=192'])
  assert v['scenario']==dict(name='three-process',groups=1,payload=29,inflight=192,requests=8192,preload=512,arrivalRate=0,appendEntries=32)
  assert v["settings"]["replicationPolicy"]["nativeConfiguredWindow"]==slots-int(j)
  if j:
   c=v['settings']
   assert c['sync'] and c['syncMeta'] and c['pipeline'] and c['applyBatch']==32 and c['maxEntriesSize']==32 and c['replicationPolicy']['sourceDerivedDataWindow']==slots
  else: assert v['settings']['maxEntriesSize']==32 and v['settings']['batchWaitNanos']==0 and v['settings']['journalV2'] and v['settings']['replicationPolicy']['sourceDerivedDataWindow']==slots
 assert len({v['base']for v in vs})==1 and len({v['end']for v in vs})==1
 assert all('SEVERE' not in q.read_text()for q in d.glob('*.log'))
 l,=[v for v in vs if 'preload'in v]
 cli.verify_driver(l['preload'],1,512)
 ws=[]
 for i,w in enumerate(l['samples']):
  cli.verify_driver(w['drive'],513+i*8192,8192)
  dt=w['drive']['elapsedNanos']
  assert all(v['samples'][i]['delta']['nanoTime']>=dt for v in vs)
  ws.append((dt,sum(v['samples'][i]['delta']['processCpuNanos']for v in vs),[r['completedNanos']-r['issuedNanos'] for r in w['drive']['rows']]))
 assert len(ws)==2
 return ws
def stats(samples):
 a=sorted(t for sample in samples for row in sample for t in row[2]);n=len(a)
 lat={m:a[math.ceil(q*n)-1]/1e6 for m,q in [('p50',.50),('p95',.95),('p99',.99),('p999',.999)]}
 def total(column):return sum(row[column]for sample in samples for row in sample)
 return dict(tps=n*1e9/total(0),first=n*5e8/sum(w[0][0]for w in samples),second=n*5e8/sum(w[1][0]for w in samples),cpu=total(1)/n/1000,avg=mean(a)/1e6,**lat)
def main(num):
 k='group'+num
 order=Path('run'+num+'.sh').read_text().split()
 names=[t for t in order if '_' in t]
 out={'order':names,'individual':{},'pooled':{},'decisions':{},'tests':{}}
 cache={}
 for key in names:
  if Path(key+'.ok').exists():
   w=cache[key]=cell(key)
   x=stats([w])
   out['individual'][key]=x
   print(key,*(round(x[t],2)for t in ['tps','second','cpu','p99','p999']))
 if len(cache)!=len(names):return
 assert Path('run'+num+'.status').read_text().strip()=='0'
 assert [line.split()[1]for line in Path('run'+num+'.log').read_text().splitlines()if line.startswith('measuring ')]==names
 allarms=list(dict.fromkeys(['baseline']+[n.split('_')[0]for n in names]))
 for arm in allarms:
  out['pooled'][arm]=stats([cache[arm+'_'+num+str(i)]for i in [1,2,3]])
 b=out['pooled']['baseline']
 speed=lambda arm:[out['individual'][arm+'_'+num+str(i)]['tps'] for i in [1,2,3]]
 ctrl=speed('baseline')
 noise=100*(max(ctrl)-min(ctrl))/mean(ctrl)
 print('pooled main',*(round(b[f],2)for f in b),'range%',round(noise,2))
 for arm in allarms[1:]:
  if arm=='jraft':continue
  check(arm+'.ok');check(arm+'/input.sha256')
  log=Path(arm+'.log').read_text()
  tests=re.findall('^SUCCESSFUL (.+)$',log,re.M)
  nlogs=1+int(bool(re.search(r'(PairedAcknowledgementTest|LeaderLookaheadTest|LeaderWritePipelineTest)$',Path(arm+'/selected.cases').read_text(),re.M)))
  assert tests and len(tests)==len(set(tests))
  for what in ('failed','skipped','aborted'):
    assert re.findall(r'\[\s*(\d+) tests '+what,log)==['0']*nlogs
  assert len(tests)==sum(int(n) for n in re.findall(r'\[\s*(\d+) tests successful',log))
  out['tests'][arm]=tests
  overrides={p.name:hashlib.sha256(p.read_bytes()).hexdigest()for p in Path(arm).glob('*.jar')}
  def dig(f):return {Path(l.split('  ')[1]).name:l.split('  ')[0]for l in Path(f).read_text().splitlines()}
  assert dig(arm+'.lib')==dict(dig('baseline.sha256'),**overrides)
  x=out['pooled'][arm]
  delta={m:100*(x[m]/b[m]-1)for m in b}
  wins=sum(a>z for a,z in zip(speed(arm),ctrl))
  sustained=sum(out['individual'][arm+'_'+num+str(i)]['second']>out['individual']['baseline_'+num+str(i)]['second'] for i in (1,2,3))
  decision=wins==3 and sustained==3 and delta['tps']>max(2,noise) and delta['second']>=0 and max(delta[f] for f in ['cpu','p99','p999'])<=3
  out['decisions'][arm]=dict(wins=wins,sustained=sustained,delta=delta,noise=noise,eligible=decision)
  print(arm,len(tests),round(x['tps'],2),wins,*(round(delta[f],2)for f in ['tps','second','cpu','p99','p999']),decision)
 Path(k+'.json').write_text(json.dumps(out,indent=2)+'\n')
if __name__=='__main__':main(sys.argv[1])
