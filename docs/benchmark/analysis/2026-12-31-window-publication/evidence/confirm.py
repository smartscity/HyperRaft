import json,hashlib,rate
from pathlib import Path
assert Path('confirm.status').read_text().strip()=='0'
rate.check('grade.sha256')
def dig(name):return {Path(l.split('  ')[1]).name:l.split('  ')[0]for l in Path(name).read_text().splitlines()}
installed=json.loads(Path('gradle.json').read_text())
build=dig('grade.lib')
assert len(build)==60
for k,h in build.items():
 assert h==installed['jars'][k]['gradle' if k.startswith('hyperraft-runtime-')else 'linux'] and (not installed['jars'][k]['diff'] or k.startswith('hyperraft-runtime-'))
keys=[s.split()[1] for s in Path('confirm.log').read_text().splitlines() if s.startswith('measuring ')]
assert keys==['baseline_41','grade_41','grade_42','baseline_42']
data={k:rate.cell(k)for k in keys}
out={'order':keys,'tests':{},'decisions':{},'individual':{k:rate.stats([x])for k,x in data.items()},'pooled':{a:rate.stats([x for k,x in data.items()if k.startswith(a+'_')])for a in ['baseline','grade']}}
print(out['individual'],out['pooled'])
Path('group4.json').write_text(json.dumps(out,indent=2)+'\n')
