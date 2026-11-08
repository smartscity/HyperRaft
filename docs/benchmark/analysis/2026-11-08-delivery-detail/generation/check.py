"""Check evidence arithmetic, containment, links and portable report artifacts."""
import csv,json,re,sys,xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path
from common import *
root=Path(sys.argv[1]).resolve();data=json.loads((root/'delivery-summary.json').read_text())
assert data['status']=='COMPLETE' and len(data['samples'])==36
for s in data['samples']:
 if s['profile']!='diagnostic':continue
 assert sum(s['stages'][k] for k in ('admission','commit_ready','apply_dispatch','compute','install','delivery'))==s['e2eNanos']
 assert s['stages']['consensus_apply']==s['stages']['commit_ready']+s['stages']['apply_dispatch']
 for r in s['deliveryDetail']['regions']:
  for view in ('operations','methods'):
   vs=r[view];assert sum(vs['totals'].values())==r['durationNanos']
   assert vs['totalNanos']==r['end']-r['begin']
   current=r['begin']
   for seg in vs['segments']:
    assert seg['begin']==current and seg['end']<=r['end']
    assert seg['durationNanos']==seg['end']-seg['begin'];current=seg['end']
   assert current==r['end']
   assert vs['additiveWithOtherViews'] is False
for lang in ('zh-CN','en'):
 text=(root/f'README.{lang}.md').read_text()
 assert all(f'## {i}. ' in text for i in range(1,13))
 assert 'P99/P99.9' in text and '12.747' in text
 if lang=='en':assert not re.search('[\u4e00-\u9fff]',text),'untranslated main report'
for file in root.rglob('*.md'):
 for link in re.findall(r'\]\(([^)]+)\)',file.read_text()):
  if '://' in link or link.startswith('#'):continue
  assert (file.parent/link.split('#')[0]).exists(),(file,link)
svgs=list(root.rglob('*.svg'))
for p in svgs:
 r=ET.parse(p).getroot();assert r.tag.endswith('svg')
 assert 'foreignObject' not in p.read_text(),p
for directory in ('P-previous','D-detail','S-startup'):
 for lang in ('zh-CN','en'):
  text=(root/directory/f'overview.{lang}.svg').read_text()
  assert '9.' in text and '12.' in text
print(json.dumps({'status':'PASS','cases':36,'diagnostics':18,'svgs':len(svgs),'links':'PASS','exclusivePartitions':'PASS','mainPathClosure':'PASS'}))
