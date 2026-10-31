"""Separate measured Leader Apply retrieval facts from request waiting intervals."""
from bisect import bisect_left
from collections import defaultdict
import json
from pathlib import Path

from normal_repeated_analysis import distribution


def retrieval(folder, variant, leader, indices, cache_present=None):
    if variant == 'JRAFT':
        return None
    if not indices or len(set(indices)) != len(indices):
        raise ValueError('missing or duplicate completed log indices')
    indices = set(indices)
    prefix = f'hyperraft-{leader}-state-'
    reads, probes, monitors, cache_monitors = [], [], [], []
    gc = []
    with (Path(folder) / "stages.jfr.jsonl").open() as stream:
        for line in stream:
            event = json.loads(line)
            kind = event['type']
            thread = event.get('thread') or ''
            if kind == 'jdk.GCPhasePause':
                gc.append(event['durationNanos'])
            if kind == 'io.hyperraft.NormalWriteProbe':
                if event.get('failed'):
                    raise ValueError('failed observed operation')
                probes.append(event)
            if not thread.startswith(prefix):
                continue
            if (kind == 'io.hyperraft.DiagnosticSpan' and event.get('stage') == 'APPLY_READ'
                    and event['firstIndex'] in indices):
                reads.append(event)
            if kind == 'jdk.JavaMonitorEnter':
                method = (event.get('stack') or [''])[0]
                if method.startswith('io.hyperraft.storage.log.FileLogStorage.'):
                    monitors.append(event['durationNanos'])
                elif method.startswith('io.hyperraft.storage.log.RecentLogEntries.'):
                    cache_monitors.append(event['durationNanos'])
    if len(reads) != len(indices) or {r['firstIndex'] for r in reads} != set(indices):
        raise ValueError('incomplete or duplicate Leader Apply read spans')
    by_thread = defaultdict(list)
    for probe in probes:
        if probe['stage'] == 'SEGMENT_READ':
            by_thread[probe['thread']].append(probe)
    starts = {}
    for thread, spans in by_thread.items():
        spans.sort(key=lambda event: event['startNanos'])
        starts[thread] = [event['startNanos'] for event in spans]
    cold, calls, byte_count = 0, 0, 0
    for read in reads:
        spans = by_thread[read['thread']]
        position = bisect_left(starts.get(read['thread'], []), read['startNanos'])
        contained = []
        while position < len(spans) and spans[position]['startNanos'] < read['endNanos']:
            span = spans[position]
            if (span['endNanos'] > read['endNanos'] or span['firstIndex'] != read['firstIndex']
                    or span['lastIndex'] != read['lastIndex'] or span['count'] != 1):
                raise ValueError('segment read crosses Apply retrieval boundary')
            contained.append(span)
            position += 1
        if len(contained) > 1:
            raise ValueError('multiple cold reads for one logical single-entry retrieval')
        cold += bool(contained)
        calls += len(contained)
        byte_count += sum(span['bytes'] for span in contained)
    if cache_present is None:
        # Legacy comparisons explicitly used the original non-cache baseline.
        cache_present = variant != 'BASELINE'
    if not cache_present and cold != len(reads):
        raise ValueError('baseline cold-read probe coverage incomplete')
    batches = [p for p in probes if p['stage'] == 'APPLY_BATCH' and p['thread'].startswith(prefix)]
    queues = [p for p in probes if p['stage'] == 'APPLY_QUEUE' and p['thread'].startswith(prefix)]
    if not batches or sum(p['count'] for p in batches) != len(indices):
        raise ValueError('Apply batch probe accounting mismatch')
    if not queues or any(p['queueWaitNanos'] < 0 for p in queues):
        raise ValueError('Apply queue residence unobserved')
    return dict(
        runtimeCachePresent=cache_present,
        logicalReads=len(reads), coldLogicalReads=cold, cacheHitLogicalReads=len(reads)-cold,
        inferredLeaderApplyCacheHitRate=(len(reads)-cold)/len(reads),
        segmentReadCalls=calls, segmentRecordBytes=byte_count, readsPerCompletedRequest=calls/len(indices),
        logicalReadWall=distribution([p['endNanos']-p['startNanos'] for p in reads]),
        applyTaskQueueResidence=distribution([p['queueWaitNanos'] for p in queues]),
        applyBatchCounts=[p['count'] for p in batches], applyTasks=len(batches),
        longStorageMonitorWaitMs=sum(monitors)/1e6, cacheMonitorWaitMs=sum(cache_monitors)/1e6,
        monitorThresholdMs=1,
        allReplicaCacheEvictions=sum(p['count'] for p in probes if p['stage'] == 'CACHE_EVICTION'),
        wholeJvmGcPauseMs=sum(gc)/1e6,
        semantics='Leader logical Apply reads; cache hits inferred from absence of a validated nested segment read; segment calls/bytes are not device IOPS; task queue residence is not per-request stage 12; monitor totals cover only >=1ms events')
