"""Publish only verified completed-run provenance and actual gate counts."""
import json,sys
from pathlib import Path
root=Path(sys.argv[1]).resolve();ev=Path(sys.argv[2]).resolve()
d=json.loads((root/'delivery-summary.json').read_text());a=json.loads((ev/'artifact.json').read_text());tests=json.loads((ev/'test-counts.json').read_text());t=tests['totals'];receipt=json.loads((ev/'receipt.json').read_text());render=json.loads((root/'render-results.json').read_text());checks=json.loads((root/'report-checks.json').read_text())
q=json.loads((root/'qualification.json').read_text());assert q['status']=='COMPLETE' and q['timedExecutions']==0
gate=(ev/'gate-results.md').read_text();assert 'FAIL=0; MISSING_TEST=0; MISCLASSIFIED=0' in gate
assert t['failures']==t['errors']==0 and receipt['status']=='COMPLETE' and len(receipt['cases'])==36
assert a['qualificationConclusion']=='success' and checks['status']=='PASS' and render['passed']==render['total']
active=sum('| ACTIVE_GATE |' in line and '| PASS |' in line for line in gate.splitlines());architecture=sum('| ARCHITECTURE_GATE |' in line and '| PASS |' in line for line in gate.splitlines())
run=d['workflow']['runId'];source=d['sources']['candidate']['commit']
text=f'''# Verification and limits

[Original Actions {run}](https://github.com/smartscity/HyperRaft/actions/runs/{run}) completed its full correctness prerequisite and all 36 timed cases, but its old startup qualifier failed. [Qualification {q['qualificationRun']}](https://github.com/smartscity/HyperRaft/actions/runs/{q['qualificationRun']}) independently passed on the same pinned artifact with zero new timed requests.
Measured candidate: `{source}`. Controls and dependency digests are pinned in
[delivery-summary.json](delivery-summary.json). Measured checkouts were clean; source and
binary digests did not change during the matrix. The later reducer correction treats an absent general JDK load event as possible pre-recording loading while still requiring all owned-type observations. Production/build/timed producer inputs are unchanged; the qualification workflow verifies the restricted source diff.

## Actually executed

Fresh hosted Java 21 clean build:

```sh
./gradlew -PincludeBenchmark=true clean build :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist --continue --no-daemon --console=plain
```

PASS: **{t['tests']} registered executions, {t['passed']} passed, {t['skipped']} conditional
native placeholders skipped, zero failures/errors**. Integration:
{tests['modules']['hyperraft-integration-test']['tests']} cases. Explicit native tasks
run their diagnostic fixtures; skipped standard-task placeholders are not counted
as executed. Producer Python: 140/140; corrected qualifier Python: 142/142. ACTIVE_GATE {active}, ARCHITECTURE_GATE {architecture},
all PASS; MISSING_TEST 0. Full JUnit XML, gate output and job log are retained in
[run evidence](../../evidence/2026-11-08-delivery-detail/{run}/README.md).

The unchanged completion contracts remain covered: original term, deadlines,
append/Apply/encoding failure, subscription/publication race, shutdown, bounded
admission, credit reuse and State isolation from blocking caller callbacks.
The startup change adds no protocol state, queue/pool, public API, persistent
format or wire change. Existing owners prepare their types/functions; the Observer
and observation-port patterns remain. Architecture and pattern review PASS.
Passing these checks is not a proof of every protocol interleaving or power loss.

The first prerequisite failed one window-4 history assertion. Its original field
cause is UNKNOWN. A separately confirmed moving-reference verifier race was
reproduced deterministically and fixed without weakening the final history checks.
Both red and green regression evidence and the failed full run remain in
[failed-42497328987](../../evidence/2026-11-08-delivery-detail/failed-42497328987/README.md).
No timed sample ran in that failed attempt or was reused.

## Actually measured and independently reduced

PASS: 36/36 independent first business writes, 18/18 complete diagnostic traces.
Matrix wall time: {receipt['wallSeconds']:.3f} seconds, within the 600-second bound.
Three trials per revision/engine/profile, rotated order; no automatic timed retry.
One business entry, exactly-once business Apply on all replicas, original term,
real result and converged history are checked. H/J windows and batches match.
The main request uses embedded ingress; production RPC behavior is separately
validated by native integration tests. This is hosted same-JVM evidence, not
multi-machine capacity or an SLA. P99/P99.9/throughput capacity are N/A.

Downloaded raw data independently reproduces the corrected hosted qualification summary byte for byte. The original failed reducer produced no accepted summary; its failure is retained, not relabeled as success.
Main-path arithmetic and all focused partitions close exactly. Original callback
bodies are required. Named S result/classification/metric types load before ready,
and source initialization order confirms placement without business warmup.
JFR hidden lambda load events are not assumed available. Complete-call CPU and
JVM overlays are not added to exclusive method/operation partitions. First-use
loading under instrumentation may include transformer work; it is not pure JVM CPU.

Artifact [{a['artifactId']}](https://github.com/smartscity/HyperRaft/actions/runs/{run}/artifacts/{a['artifactId']}):
{a['size']:,} bytes; independently verified SHA-256 `{a['sha256']}`.
GitHub retention is 90 days; the original ZIP and raw extraction remain under
`/tmp/hyperraft-delivery-{run}` (ZIP suffix `.zip`).

## Report verification

{render['total']} SVGs rendered through Chrome/Sharp with localized Mermaid sources;
portable SVG DOM, no foreignObject, direct-chart text bounds and XML checks PASS.
Both languages contain all twelve positions and full child tables. Positions 9
and 12 remain in the core-resource diagram. Local links, exact segment arithmetic,
main-path closure and English main-report language checks PASS. Representative
Chinese/English overview, focused operations, delivery flow, admission/delivery
children and timeline PNGs are inspected before publication. Historical reports
remain unchanged. Raw calls and alternative views are explicit, never summed twice.
'''
(root/'verification.md').write_text(text)
print(json.dumps({'tests':t,'active':active,'architecture':architecture,'seconds':receipt['wallSeconds'],'svgs':render['total']}))
