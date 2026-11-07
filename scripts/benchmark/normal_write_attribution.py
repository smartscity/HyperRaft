"""Exact same-JVM interval intersections; overlap is not proof of causal waiting.

Adapted from the immutable corrected-run attribution reducer. Each sample retains
its own request population; only count-weighted means may be combined. Operation
CPU/monitor totals are separate from amplified per-request waiting overlaps.
"""
import json
import pathlib
import collections
import bisect
import statistics

from normal_stage_analysis import indexed
from normal_repeated_analysis import distribution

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


def commit_window(boundaries, compute_start):
    """Intersect one request wait with publication/owner-return observations.

    An already-running Apply task can see durable metadata before the owner
    callback. Preserve that ordering as evidence; do not invent a negative wait
    or require a callback that is not a prerequisite for this particular entry.
    """
    if boundaries != sorted(boundaries) or compute_start < boundaries[0]:
        raise ValueError('unordered commit observations')
    clipped = [min(compute_start, point) for point in boundaries] + [compute_start]
    return [end - start for start, end in zip(clipped, clipped[1:])]


def commit_dispatch_observation(submitted, durable_marker, ack, commit_io, autonomous=False):
    """Distinguish a publication-marker race from invalid commit I/O ordering."""
    if submitted < ack or commit_io < durable_marker:
        raise ValueError('commit before required acknowledgement or append I/O completion')
    offset = submitted - max(durable_marker, ack)
    if offset < 0 and not autonomous:
        raise ValueError('commit dispatch precedes durable observation in slot model')
    return offset


def attribution(folder):
    folder = pathlib.Path(folder)
    s = json.loads((folder / 'stage-summary.json').read_text())
    engine = s['engine']
    leader = s['leader']
    ev = collections.defaultdict(list)
    reads = []
    exe = []
    monitors = []
    gc = []
    autonomous = False
    with (folder / 'stages.jfr.jsonl').open() as stream:
        for line in stream:
            e = json.loads(line)
            autonomous |= (e['type'] == 'io.hyperraft.NormalWriteProbe'
                           and e.get('stage', '').startswith('STORAGE_ENQUEUE_'))
            if e['type'] == 'jdk.GCPhasePause':
                gc.append(e['durationNanos'])
            if e['type'] == 'jdk.JavaMonitorEnter' and (e.get('thread') or '').startswith('hyperraft-' + leader + '-state-') and (e.get('stack') or [''])[0].startswith('io.hyperraft.storage.log.FileLogStorage.'):
                monitors.append(e['durationNanos'])
            if e['type'] == 'io.hyperraft.DiagnosticSpan':
                if e['stage'] == 'APPLY_READ' and (e.get('thread') or '').startswith('hyperraft-' + leader + '-state-'):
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
    callback_after_compute = []
    durable_marker_after_compute = []
    dispatch_before_append_marker = []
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
            # The autonomous queue may admit commit after durable metadata is
            # visible but before the worker records its post-append marker.
            # Actual commit I/O must still follow that append marker. Preserve
            # every request; a signed offset is not a negative duration.
            offset = commit_dispatch_observation(a, durable[idx]['endNanos'], ack[idx]['startNanos'],
                maps['COMMIT_IO_BEGIN'][idx]['startNanos'], autonomous)
            if offset < 0:
                dispatch_before_append_marker.append(-offset)
            ds['durableAndAckToCommitDispatch'].append(offset)
        backlog.append(rid - 1 - bisect.bisect_right(ends, a))
        if engine == 'HYPERRAFT':
            t = [a] + [maps[k][idx]['startNanos'] for k in maps]
            for key, value in zip(['commitQueueOverlap', 'commitIoOverlap',
                                   'commitCallbackOverlap', 'afterCallbackOverlap'], commit_window(t, b)):
                ds[key].append(value)
            if t[-1] > b:
                callback_after_compute.append(t[-1] - b)
            if t[-2] > b:
                durable_marker_after_compute.append(t[-2] - b)
    result = dict(case=folder.parent.name, engine=engine, count=len(calc), meansMs={k: statistics.mean(v) / 1000000.0 for k, v in ds.items()}, meanPredecessorsUninstalled=statistics.mean(backlog), readWallTotalMs=sum((e['endNanos'] - e['startNanos'] for e in reads)) / 1000000.0, readCpuTotalMs=sum((max(0, e['cpuNanos']) for e in reads)) / 1000000.0, executeWallTotalMs=sum((e['endNanos'] - e['startNanos'] for e in exe)) / 1000000.0, readMonitorWaitMs=sum(monitors) / 1000000.0, readMonitorEvents=len(monitors), maxReadMonitorWaitMs=max(monitors, default=0) / 1000000.0, gcPauseTotalMs=sum(gc) / 1000000.0)
    assert abs(result['meansMs']['dispatchToCompute'] - s['stages']['apply_dispatch']['meanMs']) < 1e-09
    if engine == 'JRAFT':
        for key in ('leaderReadOverlap', 'leaderExecuteOverlap'):
            result['meansMs'][key] = None
        for key in ('readWallTotalMs', 'readCpuTotalMs', 'executeWallTotalMs', 'readMonitorWaitMs', 'readMonitorEvents', 'maxReadMonitorWaitMs'):
            result[key] = None
    if dispatch_before_append_marker:
        result['meansMs']['durableAndAckToCommitDispatch'] = None
    result['distributions'] = {key: distribution(values) for key, values in ds.items()
                               if result['meansMs'].get(key) is not None}
    result['commitDispatchBeforeAppendMarker'] = dict(count=len(dispatch_before_append_marker),
        markerLag=distribution(dispatch_before_append_marker) if dispatch_before_append_marker else None,
        signedMeanMs=(statistics.mean(ds['durableAndAckToCommitDispatch']) / 1e6
                      if engine == 'HYPERRAFT' else None),
        semantics='All requests retained. If dispatch precedes the post-append marker, the nonnegative wait statistic is UNKNOWN; signedMeanMs is an observation offset, not saved or negative latency. Commit I/O must follow the append marker.')
    result['applyBeforeOwnerCallback'] = dict(count=len(callback_after_compute),
        callbackLag=distribution(callback_after_compute) if callback_after_compute else None)
    result['applyBeforeDurableMarker'] = dict(count=len(durable_marker_after_compute),
        markerLag=distribution(durable_marker_after_compute) if durable_marker_after_compute else None)
    result['publicationSemantics'] = ('Commit window categories are exact intersections, not full operation durations. '
        'An already-running Apply task reads volatile durable metadata without waiting for the owner callback; '
        'COMMIT_DURABLE is recorded after metadata publication and is not its linearization point.')
    return result
