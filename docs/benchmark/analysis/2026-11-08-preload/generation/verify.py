"""Check delivered links, bilingual coverage and measurement hierarchy."""
import json,re,sys,xml.etree.ElementTree as ET
from pathlib import Path

root=Path(sys.argv[1]).resolve();d=json.loads((root/'preload-summary.json').read_text())
assert d['status']=='COMPLETE' and len(d['samples'])==36
diagnostic=[s for s in d['samples'] if s['profile']=='diagnostic'];assert len(diagnostic)==18
for s in diagnostic:
 a=s['stages'];assert a['consensus_apply']==a['commit_ready']+a['apply_dispatch']
 assert s['e2eNanos']==sum(a[k] for k in ['admission','commit_ready','apply_dispatch','compute','install','delivery'])
 for r in s['atomic']['regions']:assert sum(r['selfByMethod'].values())==r['durationNanos']
for lang in ('zh-CN','en'):
 text=(root/f'README.{lang}.md').read_text()
 for i in range(1,13):assert re.search(rf'^### {i}\. ',text,re.M)
 for p in root.rglob(f'*.{lang}.md'):
  text=p.read_text()
  if lang=='en':assert not re.search('[\u3400-\u9fff]',text),p
  for link in re.findall(r'\]\(([^)]+)\)',text):
   if '://' in link or link.startswith('#'):continue
   assert (p.parent/link.split('#')[0]).exists(),(p,link)
svgs=list(root.rglob('*.svg'));assert len(svgs)==94,len(svgs)
for p in svgs:
 ET.fromstring(p.read_text())
 if p.name.endswith('.en.svg'):assert not re.search('[\u3400-\u9fff]',p.read_text()),p
render=json.loads((root/'render-results.json').read_text())
assert sum(x['passed'] for x in render)==94
loads=json.loads((root/'startup-evidence.json').read_text())
assert len(loads)==18
for s in loads:
 if s['variant']=='cold-control':continue
 names=['io.hyperraft.benchmark.account.AccountComputation']
 if s['engine']=='HYPERRAFT':names+=['io.hyperraft.runtime.replica.ReplicaInboxWork$Appends']
 for name in names:
  selected=[e for e in s['events'] if e['loadedClass']==name]
  assert selected and all(e['marginBeforeReadyNanos']>s['clockAlignmentP95DeviationNanos'] for e in selected),(s['name'],name)
print('PASS: 36 receipts, 18 atomic hierarchies, 12 positions per language, local links, English text, 94 SVG renders, startup load timing')
