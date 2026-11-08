"""Check measured hierarchy, bilingual coverage, links and rendered SVG artifacts."""
import json,re,sys,xml.etree.ElementTree as ET
from pathlib import Path
root=Path(sys.argv[1]).resolve();d=json.loads((root/'notification-summary.json').read_text())
assert d['status']=='COMPLETE' and len(d['samples'])==24
for sample in d['samples']:
 if sample['profile']!='diagnostic':continue
 a=sample['atomic'];assert a['status']=='COMPLETE'
 for r in a['regions']:
  assert sum(r['selfByMethod'].values())==r['durationNanos']
 if sample['engine']=='HYPERRAFT' and sample['variant']=='apply-notification':
  five=[r for r in a['regions'] if r['id'].startswith('5.')]
  assert {r['id'] for r in five}=={'5.1','5.2','5.3','5.4','5.5','5.6'}
  assert sum(r['durationNanos'] for r in five)==sample['stages']['delivery']
for lang in ('zh-CN','en'):
 p=root/f'README.{lang}.md';s=p.read_text()
 for i in range(1,13):assert re.search(r'^## '+str(i)+r'\. ',s,re.M)
 for image in ('comparison','flow.delivery'):
  assert (root/f'{image}.{lang}.svg').exists()
for p in root.rglob('*.md'):
 for target in re.findall(r'\]\(([^)]+)\)',p.read_text()):
  if '://' in target or target.startswith('#'):continue
  target=target.split('#')[0]
  assert (p.parent/target).exists(),(p,target)
 if '.en.' in p.name:assert not re.search(r'[\u4e00-\u9fff]',p.read_text()),p
svgs=list(root.rglob('*.svg'));assert len(svgs)==64,len(svgs)
for p in svgs:
 tree=ET.parse(p);assert tree.getroot().tag.endswith('svg')
 assert not list(tree.iter('{http://www.w3.org/2000/svg}foreignObject')),p
 if '.en.' in p.name:assert not re.search(r'[\u4e00-\u9fff]',p.read_text()),p
receipts=json.loads((root/'render-results.json').read_text());assert len(receipts)==3
assert sorted(r['total'] for r in receipts)==[4,30,30]
for receipt in receipts:
 assert receipt['passed']==receipt['total']==len(receipt['results'])
 assert all(r['status']=='PASS' for r in receipt['results'])
print('PASS: 24 samples, complete parent/child sums, bilingual 12 positions, links and 64 SVGs')
