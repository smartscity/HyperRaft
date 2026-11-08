"""Archive compact immutable provenance and count actual JUnit task executions."""
import json,shutil,sys,xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

raw=Path(sys.argv[1]);destination=Path(sys.argv[2]);destination.mkdir(parents=True,exist_ok=True)
for name in ['receipt.json','manifest.json','preflight.json']:
 shutil.copy2(raw/'measurement'/name,destination/name)
for p in (raw/'provenance').iterdir():
 if p.is_file():shutil.copy2(p,destination/p.name)
counts=defaultdict(lambda:dict(tests=0,failures=0,errors=0,skipped=0,suites=0))
modules=defaultdict(lambda:dict(tests=0,failures=0,errors=0,skipped=0,suites=0))
flat=destination/'junit';flat.mkdir(exist_ok=True)
for p in (raw/'provenance/tests').rglob('TEST-*.xml'):
 relative=p.relative_to(raw/'provenance/tests');suite=ET.parse(p).getroot();task=p.parent.name
 for key in ['tests','failures','errors','skipped']:
  counts[task][key]+=int(suite.get(key,'0'));modules[relative.parts[0]][key]+=int(suite.get(key,'0'))
 counts[task]['suites']+=1
 modules[relative.parts[0]]['suites']+=1
 shutil.copy2(p,flat/('--'.join(relative.parts)))
assert counts and all(v[k]==0 for v in counts.values() for k in ['failures','errors'])
total={k:sum(v[k] for v in counts.values()) for k in ['tests','failures','errors','skipped','suites']}
result=dict(tasks=dict(counts),modules=dict(modules),total=total,interpretation='JUnit test executions by Gradle task; integration module is a subset; do not assume unique test methods across tasks')
(destination/'test-counts.json').write_text(json.dumps(result,indent=2)+'\n')
print(json.dumps(result,indent=2))
