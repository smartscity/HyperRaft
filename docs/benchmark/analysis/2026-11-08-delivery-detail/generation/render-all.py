"""Render localized diagrams using the existing verified SVG DOM exporter."""
import json,os,subprocess,sys
from pathlib import Path
root=Path(sys.argv[1]).resolve();out=Path(sys.argv[2]).resolve();repo=Path(__file__).resolve().parents[5]
renderer=repo/'docs/benchmark/analysis/2026-11-08-notification/generation/render.cjs'
results=[]
for name in ('.','P-previous','D-detail','S-startup'):
 destination=out/('root' if name=='.' else name)
 subprocess.run([os.environ['REPORT_NODE'],str(renderer),str(root/name),str(destination)],check=True)
 receipt=json.loads((destination/'render-results.json').read_text());results.append(dict(directory=name,**receipt))
(root/'render-results.json').write_text(json.dumps(dict(total=sum(r['total'] for r in results),passed=sum(r['passed'] for r in results),directories=results),indent=2)+'\n')
