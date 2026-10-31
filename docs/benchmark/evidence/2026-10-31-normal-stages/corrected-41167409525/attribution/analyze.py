"""Offline interval attribution for retained run 41167409525; no timed execution.

Run from the repository root with extracted normal-stages directory and output JSON.
Missing JRaft DiagnosticSpan measurements remain null, not zero.
"""
import sys, json, pathlib, collections, bisect, statistics
sys.path.insert(0, 'scripts/benchmark')
from normal_stage_analysis import indexed
root = pathlib.Path(sys.argv[1])
out = []
original = json.loads((root / 'comparison.json').read_text())
assert original['status'] == 'COMPLETE' and (not original['problems'])

class Intervals:

    def __init__(self, spans):
        spans = sorted(spans)
        self.starts = []
        self.ends = []
        self.total = [0]
        for a, b in spans:
            assert a <= b
            assert not self.ends or a >= self.ends[-1], ('overlap', a, self.ends[-1])
            self.starts.append(a)
            self.ends.append(b)
            self.total.append(self.total[-1] + b - a)

    def prefix(self, t):
        i = bisect.bisect_right(self.ends, t)
        return self.total[i] + (max(0, t - self.starts[i]) if i < len(self.starts) else 0)

    def overlap(self, a, b):
        return self.prefix(b) - self.prefix(a)
for folder in sorted(root.glob('[1-4]-*/*')):
    if not (folder / 'stage-summary.json').exists():
        continue
    s = json.loads((folder / 'stage-summary.json').read_text())
    engine = s['engine']
    leader = s['leader']
    ev = collections.defaultdict(list)
    reads = []
    exe = []
    monitors = []
    gc = []
    for line in (folder / 'stages.jfr.jsonl').open():
        e = json.loads(line)
        if e['type'] == 'jdk.GCPhasePause':
            gc.append(e['durationNanos'])
        if e['type'] == 'jdk.JavaMonitorEnter' and e['thread'].startswith('hyperraft-' + leader + '-state-') and (e.get('stack', [''])[0] == 'io.hyperraft.storage.log.FileLogStorage.entry'):
            monitors.append(e['durationNanos'])
        if e['type'] == 'io.hyperraft.DiagnosticSpan':
            if e['stage'] == 'APPLY_READ' and e['thread'].startswith('hyperraft-' + leader + '-state-'):
                reads.append(e)
            if e['stage'] == 'APPLY_EXECUTE' and e.get('node') == leader:
                exe.append(e)
        if e.get('node') == leader:
            if e['type'] == 'io.hyperraft.WriteStage':
                e['startNanos'] = e['endNanos'] = e['atNanos']
            ev[e.get('stage')].append(e)
    calc = {e['requestId']: e for e in ev['COMPUTE']}
    inst = {e['requestId']: e for e in ev['INSTALL']}
    bind = {e['requestId']: e['firstIndex'] for e in ev['BIND']}
    ends = sorted((e['endNanos'] for e in inst.values()))
    assert sorted(calc) == list(range(1, s['correlated'] + 1))
    assert [bind[r] for r in sorted(bind)] == sorted(bind.values())
    ready = indexed(ev['COMMIT_SUBMITTED' if engine == 'HYPERRAFT' else 'COMMIT_READY'], cumulative=True)
    maps = {k: indexed(ev[k], cumulative=True) for k in ['COMMIT_IO_BEGIN', 'COMMIT_DURABLE', 'COMMITTED']} if engine == 'HYPERRAFT' else {}
    ri = Intervals([(e['startNanos'], e['endNanos']) for e in reads])
    xi = Intervals([(e['startNanos'], e['endNanos']) for e in exe])
    bi = Intervals([(e['startNanos'], inst[rid]['endNanos']) for rid, e in calc.items()])
    sent = indexed(ev['SENT' if engine == 'HYPERRAFT' else 'SEND'], first=True)
    accepted = indexed(ev['RESERVED']) if engine == 'HYPERRAFT' else {e['requestId']: e for e in ev['ACCEPT']}
    if engine == 'HYPERRAFT':
        durable = indexed(ev['DURABLE'])
        ack = indexed(ev['ACK'], cumulative=True, first=True)
    ds = collections.defaultdict(list)
    backlog = []
    for rid, e in calc.items():
        idx = bind[rid]
        a = ready[idx]['startNanos']
        b = e['startNanos']
        r = ri.overlap(a, b)
        x = xi.overlap(a, b)
        business = bi.overlap(a, b)
        assert r + x <= b - a
        ds['dispatchToCompute'].append(b - a)
        ds['leaderReadOverlap'].append(r)
        ds['leaderExecuteOverlap'].append(x)
        ds['previousBusinessOverlap'].append(business)
        ds['uncovered'].append(b - a - r - x if engine == 'HYPERRAFT' else b - a - business)
        ds['acceptedToFirstSend'].append(sent[idx]['startNanos'] - accepted[idx if engine == 'HYPERRAFT' else rid]['startNanos'])
        if engine == 'HYPERRAFT':
            both = max(durable[idx]['endNanos'], ack[idx]['startNanos'])
            assert a >= both
            ds['durableAndAckToCommitDispatch'].append(a - both)
        backlog.append(rid - 1 - bisect.bisect_right(ends, a))
        if engine == 'HYPERRAFT':
            t = [a] + [maps[k][idx]['startNanos'] for k in maps] + [b]
            for k, u, v in zip(['commitQueue', 'commitIo', 'commitCallback', 'afterCallback'], t, t[1:]):
                ds[k].append(v - u)
    result = dict(case=folder.parent.name, engine=engine, count=len(calc), meansMs={k: statistics.mean(v) / 1000000.0 for k, v in ds.items()}, meanPredecessorsUninstalled=statistics.mean(backlog), readWallTotalMs=sum((e['endNanos'] - e['startNanos'] for e in reads)) / 1000000.0, readCpuTotalMs=sum((max(0, e['cpuNanos']) for e in reads)) / 1000000.0, executeWallTotalMs=sum((e['endNanos'] - e['startNanos'] for e in exe)) / 1000000.0, readMonitorWaitMs=sum(monitors) / 1000000.0, readMonitorEvents=len(monitors), maxReadMonitorWaitMs=max(monitors, default=0) / 1000000.0, gcPauseTotalMs=sum(gc) / 1000000.0)
    assert abs(result['meansMs']['dispatchToCompute'] - s['stages']['apply_dispatch']['meanMs']) < 1e-09
    if engine == 'JRAFT':
        for key in ('leaderReadOverlap', 'leaderExecuteOverlap'):
            result['meansMs'][key] = None
        for key in ('readWallTotalMs', 'readCpuTotalMs', 'executeWallTotalMs', 'readMonitorWaitMs', 'readMonitorEvents', 'maxReadMonitorWaitMs'):
            result[key] = None
    out.append(result)
assert [c['case'] for c in out] == ['1-HYPERRAFT', '2-JRAFT', '3-JRAFT', '4-HYPERRAFT']
pooled = {}
for engine in ('HYPERRAFT', 'JRAFT'):
    cases = [c for c in out if c['engine'] == engine]
    n = sum((c['count'] for c in cases))
    pooled[engine] = dict(count=n, meansMs={k: None if cases[0]['meansMs'][k] is None else sum((c['meansMs'][k] * c['count'] for c in cases)) / n for k in cases[0]['meansMs']})
    if engine == 'HYPERRAFT':
        pooled[engine].update({k: sum((c[k] for c in cases)) for k in ('readWallTotalMs', 'readCpuTotalMs', 'readMonitorWaitMs', 'readMonitorEvents')})
        m = pooled[engine]['meansMs']
        assert abs(m['leaderReadOverlap'] + m['leaderExecuteOverlap'] + m['uncovered'] - m['dispatchToCompute']) < 1e-09
    else:
        m = pooled[engine]['meansMs']
        assert abs(m['previousBusinessOverlap'] + m['uncovered'] - m['dispatchToCompute']) < 1e-09
i = Intervals([(10, 20), (30, 40)])
assert i.overlap(15, 35) == 10 and i.overlap(20, 30) == 0 and (i.overlap(0, 50) == 20)
assert Intervals([]).overlap(0, 50) == 0
try:
    Intervals([(10, 20), (19, 25)])
except AssertionError:
    pass
else:
    raise AssertionError('overlapping owner intervals accepted')
result = dict(status='PASS', source=original['source'], runId=41167409525, cases=out, pooled=pooled, methodology='Exact intersection of same-JVM monotonic request waiting intervals and serial Leader operation spans. JFR monitor totals are separate thresholded recording totals, not per-request causes.', jfrMonitorThresholdMs=1, formalComparison='NOT_COMPARABLE', newTimedBenchmark='NOT_RUN')
pathlib.Path(sys.argv[2]).write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps(pooled, indent=2))
