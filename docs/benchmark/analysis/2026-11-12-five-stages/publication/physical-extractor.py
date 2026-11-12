#!/usr/bin/env python3
"""Offline physical-counter extraction only; never qualifies a benchmark run."""
import argparse
import collections
import hashlib
import json
import math
import pathlib
import re

METRICS = {
    'dataForces': ('hyperraft_storage_force_by_target_total', {'operation': 'DATA'}),
    'metadataForces': ('hyperraft_storage_force_by_target_total', {'operation': 'METADATA'}),
    'directoryForces': ('hyperraft_storage_force_by_target_total', {'operation': 'DIRECTORY'}),
    'allLogForces': ('hyperraft_storage_force_total', {}),
    'dataForceSeconds': ('hyperraft_storage_force_by_target_duration_seconds_sum', {'operation': 'DATA'}),
    'metadataForceSeconds': ('hyperraft_storage_force_by_target_duration_seconds_sum', {'operation': 'METADATA'}),
    'directoryForceSeconds': ('hyperraft_storage_force_by_target_duration_seconds_sum', {'operation': 'DIRECTORY'}),
    'appendBatches': ('hyperraft_storage_append_batch_size_count', {}),
    'appendEntries': ('hyperraft_storage_append_entries_total', {}),
    'appendBatchEntries': ('hyperraft_storage_append_batch_size_sum', {}),
    'logBytesWritten': ('hyperraft_storage_bytes_written_total', {}),
    'outboundReplicationMessages': ('hyperraft_transport_messages_total', {'direction': 'OUTBOUND', 'message_type': 'REPLICATION'}),
    'outboundAllMessages': ('hyperraft_transport_messages_total', {'direction': 'OUTBOUND'}),
    'outboundBytes': ('hyperraft_transport_bytes_total', {'direction': 'OUTBOUND'}),
    'outboundBackpressureAttempts': ('hyperraft_transport_backpressure_total', {'direction': 'OUTBOUND'}),
}
RESOURCES = ['allocatedBytes', 'processCpuNanos', 'gcCount', 'gcMillis', 'linuxIo_write_bytes', 'linuxIo_syscw']
CASE = re.compile(r'^(fixed-default|fixed-history|diagnostic)-(\d+)-(\d+)-(.+)$')
SAMPLE = re.compile(r'^([a-zA-Z_:][a-zA-Z0-9_:]*)(?:\{(.*)\})?\s+([^ ]+)(?:\s+\d+)?$')
LABEL = re.compile(r'(\w+)="((?:\\.|[^"\\])*)"(?:,|$)')


def parse(text):
    result = {}
    for line in text.splitlines():
        if not line or line.startswith('#'):
            continue
        found = SAMPLE.fullmatch(line)
        if not found:
            raise ValueError('invalid metric sample: ' + line[:100])
        name, raw_labels, raw_value = found.groups()
        labels = dict(LABEL.findall(raw_labels or ''))
        value = float(raw_value)
        key = (name, tuple(sorted(labels.items())))
        if key in result or not math.isfinite(value):
            raise ValueError('duplicate/nonfinite metric sample')
        result[key] = value
    return result


def select(samples, name, labels):
    hits = {key: value for key, value in samples.items()
            if key[0] == name and all(dict(key[1]).get(k) == v for k, v in labels.items())}
    return hits


def metric_delta(before, after, name, labels):
    a, b = select(before, name, labels), select(after, name, labels)
    if any(b[key] < a[key] for key in a.keys() & b.keys()):
        raise ValueError('counter decreased: ' + name)
    if not a or a.keys() != b.keys():
        return None
    return sum(b[key] - value for key, value in a.items())


def total(values):
    values = list(values)
    return sum(values) if values and all(isinstance(v, (int, float)) and v >= 0 for v in values) else None


def pooled(rows):
    n = sum(row['successful'] for row in rows)
    resources = {key: total(row['resourcesDelta'].get(key) for row in rows) for key in RESOURCES}
    counters = {}
    for scope in ['threeNodes', 'stableLeader']:
        counters[scope] = {key: total(row.get(scope, {}).get(key) for row in rows) for key in METRICS}
    return dict(cases=len(rows), successful=n, resourcesTotal=resources,
                resourcesPerSuccessfulRequest={k: v / n if v is not None else None for k, v in resources.items()},
                physicalTotal=counters,
                physicalPerSuccessfulRequest={scope: {k: v / n if v is not None else None for k, v in counts.items()}
                                              for scope, counts in counters.items()})


def extract(root):
    rows = []
    for path in sorted(root.glob('*/*/matrix.json')):
        match = CASE.fullmatch(path.parent.parent.name)
        if not match:
            continue
        kind, repetition, position, variant = match.groups()
        raw = path.read_bytes()
        case = json.loads(raw)
        driver = case['driver']
        if case['status'] != 'PASS' or not driver['rows'] or any(row['outcome'] != 'SUCCESS' for row in driver['rows']):
            raise ValueError('not a successful fixed workload: ' + str(path))
        n = len(driver['rows'])
        if n != case['scenario']['requests'] * case['scenario']['groups']:
            raise ValueError('population mismatch')
        before, after = case['resourcesBefore'], case['resourcesAfter']
        expected = {k: after[k] - v if isinstance(v, int) and isinstance(after.get(k), int) and after[k] >= v else 'UNKNOWN'
                    for k, v in before.items()}
        if expected != case['resourcesDelta']:
            raise ValueError('resource delta mismatch')
        row = dict(folder=str(path.parent.relative_to(root)), sha256=hashlib.sha256(raw).hexdigest(),
                   kind=kind, repetition=int(repetition), position=int(position), variant=variant,
                   engine=case['engine'], successful=n, groups=case['scenario']['groups'],
                   preloadRequestsPerGroup=case['scenario']['preload'],
                   warmupRequestsPerGroup=case['warmupRequestsPerGroup'],
                   driverElapsedNanos=driver['elapsedNanos'],
                   resourceWindowNanos=case['resourcesDelta']['nanoTime'], resourcesDelta=case['resourcesDelta'])
        row['qualificationNotes'] = []
        physical_before, physical_after = case['physicalBefore'], case['physicalAfter']
        if case['engine'] == 'JRAFT':
            row['physicalStatus'] = physical_after.get('status', 'UNKNOWN')
        elif set(physical_before) != {'node-1', 'node-2', 'node-3'} or set(physical_after) != set(physical_before):
            row['physicalStatus'] = 'UNKNOWN: no complete three-node scrape pair'
        else:
            node_values, leaders_before, leaders_after = {}, [], []
            leadership_unchanged = True
            for node in sorted(physical_before):
                a, b = parse(physical_before[node]), parse(physical_after[node])
                node_values[node] = {k: metric_delta(a, b, name, labels) for k, (name, labels) in METRICS.items()}
                append_entries = node_values[node]['appendEntries']
                batch_entries = node_values[node]['appendBatchEntries']
                if append_entries is None or batch_entries is None:
                    row['qualificationNotes'].append(node + ': UNKNOWN append-count closure; appendEntries or appendBatchEntries unavailable')
                elif append_entries != batch_entries:
                    raise ValueError('append counter and batch-size sum disagree')
                forces = [node_values[node][key] for key in ['dataForces', 'metadataForces', 'directoryForces']]
                force_sum = total(forces)
                all_forces = node_values[node]['allLogForces']
                if force_sum is None or all_forces is None:
                    row['qualificationNotes'].append(node + ': UNKNOWN force-count closure; target force or aggregate count unavailable')
                elif force_sum != all_forces:
                    raise ValueError('target-force aggregate does not close')
                for samples, leaders in [(a, leaders_before), (b, leaders_after)]:
                    roles = select(samples, 'hyperraft_raft_role', {})
                    if len(roles) == 1 and next(iter(roles.values())) == 1:
                        leaders.append(node)
                changes = metric_delta(a, b, 'hyperraft_raft_leader_changes_total', {})
                terms_a, terms_b = select(a, 'hyperraft_raft_term', {}), select(b, 'hyperraft_raft_term', {})
                leadership_unchanged &= changes == 0 and bool(terms_a) and terms_a == terms_b
            row['physicalStatus'] = 'OBSERVED: three sequential node scrape deltas; not per-request attribution'
            row['perNode'] = node_values
            row['threeNodes'] = {k: total(v[k] for v in node_values.values()) for k in METRICS}
            row['allMeasuredAppendsInScrapes'] = (None if any(v['appendEntries'] is None for v in node_values.values())
                                                 else all(v['appendEntries'] == n for v in node_values.values()))
            row['stableLeader'] = {}
            if (case['scenario']['groups'] == 1 and leadership_unchanged
                    and len(leaders_before) == 1 and leaders_before == leaders_after):
                row['stableLeaderNode'] = leaders_before[0]
                row['stableLeader'] = node_values[leaders_before[0]]
        rows.append(row)
    if not rows:
        raise ValueError('no matrix.json cases under root')
    groups = collections.defaultdict(list)
    for row in rows:
        groups[(row['kind'], row['variant'])].append(row)
    aggregate = {kind: {variant: pooled(group) for (k, variant), group in groups.items() if k == kind}
                 for kind in sorted({k for k, _ in groups})}
    return dict(schemaVersion=1, status='OFFLINE_EXTRACTION_ONLY_NOT_BENCHMARK_QUALIFICATION', root=str(root.resolve()),
                nullMeaning='UNKNOWN/N/A; not zero', cases=rows, pooled=aggregate,
                scope={
                    'physical': 'Completed log FileChannel force observations and durable append operations. Three node snapshots are sequential, before resource capture and after driver/resources; later than snapshots follower tail is not counted. Counts normalized by successful requests are amortized, not directly assigned to requests.',
                    'warmup': '512 requests/group on separate closed fleet. Measurement fleet startup and optional 4096/group preload complete before baseline snapshots. Baseline subtraction excludes accumulated warmup/preload work, but same-JVM JIT/heap/GC effects remain.',
                    'resources': 'Whole JVM including 3 replicas, benchmark driver and shared/native engine Java threads; bracketing capture includes its own small read overhead, excludes metrics scraping and final verification. No per-thread or transport-only allocation. Heap allocation only; direct/native/mmap allocation is UNKNOWN.',
                    'force': 'Each successful force callback counts once. Counts do not represent all host fsync, device cache flushes or requests. Duration sums across replicas are aggregate wall time inside successful force calls, not pure device service or E2E latency; scheduler/JVM delays may be included.',
                    'transport': 'Successful Aeron publication acceptance, REPLICATION includes request/ACK/heartbeat, not UDP packet/retransmit count. All-node inbound+outbound would double count logical transfers; use outbound only.',
                    'observer': 'No Javaagent/stage probes for fixed-work cells; benchmark.observe=true still enables HyperRaft physical metrics. JRaft native physical counters unavailable; observer overhead has not been isolated.',
                    'S4': 'S3->S4 adjacent process heap allocation change is measurable; transport-specific removed allocation, direct allocation and zero-GC attribution are UNKNOWN.',
                    'S5': 'S4->H_AFTER adjacent real DATA/METADATA force totals are measurable; exact number of fused commands and commit targets merged is UNKNOWN without command identity. Batching/replication counts can change too; force savings alone do not exclusively explain latency.'})

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('root', type=pathlib.Path)
    parser.add_argument('output', type=pathlib.Path)
    args = parser.parse_args()
    result = extract(args.root)
    args.output.write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({'cases': len(result['cases']), 'output': str(args.output),
                      'allHyperRaftCasesHaveCompleteMeasuredAppends': (
                          None if any(row['engine'] != 'JRAFT' and row.get('allMeasuredAppendsInScrapes') is None
                                      for row in result['cases'])
                          else all(row['engine'] == 'JRAFT' or row.get('allMeasuredAppendsInScrapes') is True
                                   for row in result['cases']))}))
