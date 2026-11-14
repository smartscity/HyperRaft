"""Verify proposal links, quoted baseline numbers and rendered artifacts, not runtime behavior."""
import argparse
import hashlib
import json
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import unquote, urlparse

parser = argparse.ArgumentParser()
parser.add_argument('--visual-reviewed', action='store_true', help='Record manual inspection of both final PNGs')
args = parser.parse_args()
here = Path(__file__).resolve().parent
repo = here.parents[3]
docs = [repo/'docs/engineering'/f'Write-Path-Performance-Plan-2026-11-14{suffix}.md' for suffix in ['', '.en']]
report = repo/'docs/benchmark/analysis/2026-11-14-owner-turn-progress'
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
fixed = json.loads((report/'pooled-fixed.json').read_text())
review = json.loads((report/'publication/measured-review.json').read_text())
stages = json.loads((report/'pooled-stages.json').read_text())
expected = []
for workload in ['fixed-default', 'fixed-history']:
    for variant in ['H_AFTER', 'JRAFT']:
        item = fixed[workload][variant]
        expected += [f"{item['latency']['meanMs']:.3f}", f"{item['latency']['p99Ms']:.3f}", f"{item['cpuMsPerRequest']:.3f}", f"{item['allocatedKiBPerRequest']:.3f}"]
    expected += [f"{fixed[workload]['JRAFT']['latency']['meanMs']/2:.3f}"]
for item in review['diagramRows']:
    expected += [f"{item['requestToFirstSendMeanMs']:.3f}"]
for variant in ['H_AFTER','JRAFT']:
    for stage in ['delivery','apply_dispatch']:
        expected += [f"{stages[variant][stage]['meanMs']:.3f}"]
    expected += [f"{stages[variant]['apply_dispatch']['p99Ms']:.3f}"]
local_links = 0
pinned_links = 0
for document in docs:
    text = document.read_text()
    for number in expected:
        assert number in text, (document.name, 'missing measured number', number)
    assert 'NOT RUN' in text and 'PROPOSED' in text
    assert '100 μs' in text and 'application.completionPublished()' in text
    for link in re.findall(r'\]\(([^)]+)\)', text):
        parsed = urlparse(link)
        if not parsed.scheme:
            path = (document.parent/unquote(parsed.path)).resolve()
            if path != here/'verification.json':
                assert path.exists(), (document.name, link)
            local_links += 1
        elif parsed.netloc == 'github.com' and '/HyperRaft/blob/' in parsed.path:
            commit, path = parsed.path.split('/HyperRaft/blob/',1)[1].split('/',1)
            content = subprocess.check_output(['git','show',f'{commit}:{path}'],cwd=repo,text=True)
            line = int(parsed.fragment.removeprefix('L')) if parsed.fragment else 1
            assert 0 < line <= len(content.splitlines())
            assert content.splitlines()[line-1].strip(), (path,line)
            pinned_links += 1
render = json.loads((here/'render-verification.json').read_text())
assert render['status']=='PASS'
for item in render['results']:
    for extension in ['svg','png','mmd']:
        path = here/f"architecture.{item['language']}.{extension}"
        assert sha(path) == item[f'{extension}Sha256']
    ET.parse(here/f"architecture.{item['language']}.svg")
    assert item['nodeCount']==14 and item['labelBounds']=='PASS'
subprocess.run(['git','diff','--exit-code','--',str(report)],cwd=repo,check=True,stdout=subprocess.PIPE)
source_changes = subprocess.check_output(['git','diff','--name-only','HEAD','--','*.java'],cwd=repo,text=True)
assert not source_changes.strip(), source_changes
result = {
 'status':'PASS',
 'scope':'Documentation verification only; no runtime or performance claim',
 'sourceBaseline':'f334377f2ce449ef7ee131d7c77b1fff4273f6b5',
 'referencedBenchmarkRun':'43551596129',
 'newBenchmarkRun':False,
 'implementation':'NOT IMPLEMENTED',
 'javaTests':'NOT RUN','build':'NOT RUN','activeGate':'NOT RUN','architectureGate':'NOT RUN',
 'proposalArchitectureReview':'Reviewed; ownership, bounded resources and contract-change gates retained',
 'proposalPatternReview':'Reviewed; Composite, State, Strategy/Adapter, Observer and bounded lease ownership',
 'quotedNumberChecks':len(expected)*len(docs),
 'localLinks':local_links,'pinnedSourceLinks':pinned_links,
 'svgXml':'PASS: ElementTree',
 'renderEvidence':render,
 'visualInspection':'PASS: both final PNGs manually inspected, no clipped labels or overlapping boxes' if args.visual_reviewed else 'NOT VERIFIED',
 'oldReportTrackedFiles':'UNCHANGED',
 'productionJava':'UNCHANGED',
 'documents':{p.name:sha(p) for p in docs},
 'baselineInputs':{str(p.relative_to(report)):sha(p) for p in [report/'pooled-fixed.json',report/'pooled-stages.json',report/'publication/measured-review.json']},
 'scripts':{p.name:sha(p) for p in [here/'render.mjs',Path(__file__)]}
}
(here/'verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print(json.dumps({k:result[k] for k in ['status','quotedNumberChecks','localLinks','pinnedSourceLinks','svgXml','visualInspection','newBenchmarkRun']},ensure_ascii=False))
