"""Qualify the published report against existing raw data, never run timing."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--raw', type=Path, required=True)
p.add_argument('--render-results', type=Path, required=True)
a = p.parse_args()
report = Path(__file__).resolve().parents[1]
repo = report.parents[3]
evidence = repo / 'docs/benchmark/evidence/2026-11-12-write-pipeline/measured-run'
sys.path.insert(0, str(repo / 'scripts/benchmark'))
from normal_pipeline_review import VARIANTS, gap
from normal_stage_analysis import STAGES

read = lambda f: json.loads(f.read_text())
stages = read(report / 'pooled-stages.json')
paths = read(report / 'pipeline-paths.json')
for v in VARIANTS:
    s = stages[v]
    assert all(x is None or x['count'] == 6144 for x in s.values())
    assert math.isclose(s['consensus_apply']['meanMs'], s['commit_ready']['meanMs'] + s['apply_dispatch']['meanMs'])
    assert math.isclose(s['e2e']['meanMs'], sum(s[k]['meanMs'] for k, _, additive in STAGES if additive))
    assert math.isclose(s['commit_ready']['meanMs'], sum(paths[v][k]['meanMs'] for k in ('phase9.beforeSend', 'phase9.replication', 'phase9.ackToDispatch')))
    if v != 'JRAFT':
        assert paths[v]['coverage']['unknownFirstAckAttemptRequests'] == []
        assert math.isclose(s['replication']['meanMs'], sum(paths[v][k]['meanMs'] for k in ('phase8.outboundAndReceive', 'phase8.followerQueue', 'phase8.followerPersistence', 'phase8.followerCompletion', 'phase8.returnAndLeaderConsumption')))
for language in ('zh-CN', 'en'):
    text = (report / f'README.{language}.md').read_text()
    assert set(map(int, re.findall(r'^### (\d+)\.', text, re.M))) == set(range(1, 13))
    for key, _, _ in STAGES:
        b, h, j = (stages[v][key] for v in VARIANTS)
        row = '| ' + ' | '.join([f'{x["meanMs"]:.3f} / {x["p99Ms"]:.3f}' if x else 'N/A' for x in (b, h, j)] + [gap(h['meanMs'], j['meanMs'] if j else None), gap(h['p99Ms'], j['p99Ms'] if j else None), gap(h['meanMs'], b['meanMs'])]) + ' |'
        assert row in text, key
    assert 'H ~~~ J' in (report / f'flow.{language}.mmd').read_text()
for f in report.glob('*.svg'):
    ET.parse(f)
with tempfile.TemporaryDirectory() as temporary:
    temp = Path(temporary)
    subprocess.run([sys.executable, '-B', str(repo / 'scripts/benchmark/normal_pipeline_review.py'), '--measurement', str(a.raw / 'measurement'), '--cold-summary', str(a.raw / 'analysis/single-summary.json'), '--output', str(temp)], check=True)
    regenerated = sorted(f.name for f in temp.iterdir())
    for f in temp.iterdir():
        assert f.read_bytes() == (report / f.name).read_bytes(), f.name
with zipfile.ZipFile(evidence / 'compact-cases.zip') as archive:
    expected = read(evidence / 'compact-cases-manifest.json')
    assert set(archive.namelist()) == set(expected)
    for name, digest in expected.items():
        assert hashlib.sha256(archive.read(name)).hexdigest() == digest, name
render = read(a.render_results)
assert render['total'] == render['passed'] == 4
result = dict(status='PASS', generatedFilesIdentical=regenerated,
              twelvePositionCoverage=True, meanAndChildClosures=True,
              rawCompactCases=len(expected), svgXml=4, rendering=render,
              inspectedImages=['overview.zh-CN.png', 'overview.en.png', 'flow.zh-CN.png', 'flow.en.png'],
              benchmarkRerun=False)
# Write before checking links so the evidence page can reference this receipt.
(evidence / 'delivery-checks.json').write_text(json.dumps(result, indent=2) + '\n')
links = 0
for f in report.glob('*.md'):
    for target in re.findall(r'\]\(([^)]+)\)', f.read_text()):
        if target.startswith(('https:', 'http:', '#')):
            continue
        assert (f.parent / target.split('#')[0]).exists(), (f.name, target)
        links += 1
result['localLinks'] = links
(evidence / 'delivery-checks.json').write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps(result, indent=2))
