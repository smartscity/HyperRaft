import hashlib,json,pathlib,subprocess,sys,xml.etree.ElementTree as ET
repo=pathlib.Path.cwd();report=repo/'docs/benchmark/analysis/2026-11-13-delivery-stages';evidence=repo/'docs/benchmark/evidence/2026-11-13-delivery-stages/remote'
sys.path.insert(0,str(repo/'scripts/benchmark'))
from normal_structural_review import check_local_links
check_local_links(report)
parts=json.loads((report/'delivery-wait-detail.json').read_text());parents=json.loads((report/'delivery-barriers.json').read_text())
groups={'visibleToNotification':['notificationLaterApply','notificationPriorNotices','notificationRemaining'],
 'notificationToDecision':['decisionOtherRetirement','decisionPriorCallbacks','decisionWaitRemaining'],
 'decisionToRetired':['ownRetirement','decisionRemaining'],
 'retiredToDelivery':['otherRetirement','priorCallbacksExcludingRetirement','dispatchRemaining']}
requests=0
for variant,detail in parts.items():
 assert len(detail['cases'])==3
 for child,parent in zip(detail['cases'],parents[variant]):
  assert child['status']=='PASS' and child['count']==2048
  expected={r['requestId']:r for r in parent['rows']}
  assert len(child['rows'])==2048
  for row in child['rows']:
   old=expected[row['requestId']];assert old['index']==row['index']
   for key,names in groups.items():
    assert all(row['partsNanos'][k]>=0 for k in names)
    assert sum(row['partsNanos'][k] for k in names)==old['partsNanos'][key]
   requests+=1
assert requests==18432
for path in report.glob('*.svg'):ET.parse(path)
assert len(list(report.glob('*.svg')))==8
render=json.loads((report/'publication/render-results.json').read_text())
# Figure source/exports must still be the ones actually reviewed in the browser.
rendered=pathlib.Path('/tmp/hyperraft-delivery-final-render')
for path in report.glob('*.mmd'):
 assert path.read_bytes()==(pathlib.Path('/tmp/hyperraft-delivery-final-replay')/path.name).read_bytes()
for path in report.glob('*.svg'):
 if path.stem.startswith(('delivery.','flow.')):assert path.read_bytes()==(rendered/path.name).read_bytes()
 else:assert path.read_bytes()==(pathlib.Path('/tmp/hyperraft-delivery-final-replay')/path.name).read_bytes()
producer_diff=subprocess.check_output(['git','diff','--name-only','044d6ce9412a59d603031fadb1d6715c646f6bd3','--','hyperraft-*','build.gradle.kts','settings.gradle.kts','gradle','.github/workflows','docs/benchmark/dispatch'],text=True)
assert not producer_diff,producer_diff
for lang in ('zh-CN','en'):
 text=(report/f'README.{lang}.md').read_text()
 for n in range(1,13):assert f'### {n}. ' in text
 assert all(f'5.N{n} ' in text for n in range(1,7))
for name in ['independent-fixed','independent-diagnostics','independent-barriers','original-report-replay','raw-revalidation','publication-base-replay','archive-validation']:
 assert json.loads((evidence/(name+'.json')).read_text())['status']=='PASS'
receipt=dict(status='PASS',requestDetailClosures=requests,detailParents=4,figures=8,visualReview='8/8 reviewed',links='PASS',xml='PASS',producerBuildWorkflowDispatchDiffFromMeasured=[],unitTests=200,physicalMutationChecks=8,
 measuredSource='044d6ce9412a59d603031fadb1d6715c646f6bd3',performanceAdoption='NOT_ACCEPTED',
 productionBaseline='89c171ec6c92a31142f6a4ca12d71f3ca4ae0bed',
 reportFiles={str(p.relative_to(report)):hashlib.sha256(p.read_bytes()).hexdigest() for p in report.rglob('*') if p.is_file() and p.name!='publication-validation.json'})
(evidence/'publication-validation.json').write_text(json.dumps(receipt,indent=2)+'\n')
(report/'publication/publication-validation.json').write_text(json.dumps(receipt,indent=2)+'\n')
print('PASS links, 8 XML/figure bindings, 18432 request detail closures, source identity, 12 positions')
