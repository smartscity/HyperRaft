from pathlib import Path
import importlib.util,json,tempfile,copy,datetime,hashlib
path=Path('docs/benchmark/analysis/2026-11-14-owner-turn-progress/publication/independent-cold-source-check.py')
spec=importlib.util.spec_from_file_location('independent_startup',path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
base=m.epoch_nanos('2026-01-01T00:00:00Z')
def stamp(n):
 seconds,frac=divmod(n,1_000_000_000)
 return datetime.datetime.fromtimestamp(seconds,datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S')+'.'+str(frac).zfill(9)+'Z'
metadata=dict(processId=42,startupClassLoadObservation=dict(schema=1,enabled=True,threshold='0 ns'),observedSettings={'jdk.ClassLoad#enabled':'true','jdk.ClassLoad#threshold':'0 ns'})
loads=[dict(loadedClass=name,time=stamp(base-2_000_000),durationNanos=1000) for name in m.STARTUP_TYPES]
raw=dict(engine='HYPERRAFT',baseline=dict(stableStartNanos=0));reported=dict(atomic=dict(epochOffsetNanos=base,clockAlignmentP95DeviationNanos=0))
rows=[]
with tempfile.TemporaryDirectory() as directory:
 folder=Path(directory)
 (folder/'stages.jfr.jsonl').write_text(''.join(json.dumps(dict(type='io.hyperraft.AtomicWriteProbe',startNanos=n,time=stamp(base+n)))+'\n' for n in [1000,1100,1200]))
 cases=[('fast-loads-visible',metadata,loads,reported,False),('missing-type',metadata,loads[1:],reported,True)]
 late=copy.deepcopy(loads);late[0]['time']=stamp(base)
 cases.append(('late-type',metadata,late,reported,True))
 filtered=copy.deepcopy(metadata);filtered['startupClassLoadObservation']['threshold']='100000 ns';filtered['observedSettings']['jdk.ClassLoad#threshold']='100000 ns'
 cases.append(('filtered-profile',filtered,loads,reported,True))
 forged=copy.deepcopy(metadata);forged['observedSettings']['jdk.ClassLoad#threshold']='100000 ns'
 cases.append(('claimed-vs-actual-settings',forged,loads,reported,True))
 badpid=copy.deepcopy(metadata);badpid['processId']=0
 cases.append(('bad-process',badpid,loads,reported,True))
 badclock=copy.deepcopy(reported);badclock['atomic']['epochOffsetNanos']+=1
 cases.append(('wrong-reported-clock',metadata,loads,badclock,True))
 for name,meta,events,summary,expect_fail in cases:
  audit=m.Audit();m.startup_coverage(folder,meta,raw,summary,dict(startNanos=0),1000,2000,events,audit,name)
  assert bool(audit.errors)==expect_fail,(name,audit.errors)
  rows.append(dict(case=name,status='PASS',expectedRejection=expect_fail,checks=audit.passed,errors=audit.errors))
result=dict(auditorSha256=hashlib.sha256(path.read_bytes()).hexdigest(),fixtureScriptSha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),status='PASS',scope='SYNTHETIC_CHECKER_QUALIFICATION_ONLY; not Actions or measured startup evidence',cases=rows)
out=path.parent/'startup-checker-qualification.json';out.write_text(json.dumps(result,indent=2)+'\n')
print('7 independent startup-checker positive/negative fixture cases PASS; synthetic only.')
