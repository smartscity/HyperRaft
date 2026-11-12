"""Exact additive admission boundaries; resource intersections remain non-additive."""
import json
from collections import defaultdict

from normal_repeated_analysis import distribution


def correlate(events, requests):
    points = defaultdict(dict)
    observations = defaultdict(dict)
    names = ['SERVER_SUBMIT', 'MAILBOX_OFFER', 'MAILBOX_DRAIN']
    for event in events:
        if event.get('stage') == 'ADMISSION_PROBE_FAILED':
            raise ValueError('admission probe failed')
        if event.get('stage') not in names:
            continue
        stage, rid = event['stage'], event['requestId']
        if rid in points[stage]:
            raise ValueError('duplicate admission identity')
        points[stage][rid] = event['startNanos']
        observations[stage][rid] = event
    expected = {r['requestId'] for r in requests}
    if any(set(points[name]) != expected for name in names):
        raise ValueError('incomplete admission boundaries')
    versions = {event.get('admissionSchema', 0) or 1
                for stage in names for event in observations[stage].values()}
    if len(versions) != 1 or not versions <= {1, 2}:
        raise ValueError('mixed or unsupported admission schema')
    version = versions.pop()
    if version == 1 and any(event.get('batchDrainedNanos', 0)
                            for stage in names for event in observations[stage].values()):
        raise ValueError('batch boundary without schema-v2 declaration')
    spans = defaultdict(list)
    corrected = defaultdict(list)
    marker_lag = []
    for row in requests:
        rid, start = row['requestId'], row['startNanos']
        times = [start, *[points[name][rid] for name in names],
                 start + row['stages']['admission']]
        if times != sorted(times):
            raise ValueError('unordered admission boundaries')
        parts = [b-a for a, b in zip(times, times[1:])]
        if sum(parts) != row['stages']['admission']:
            raise ValueError('admission partition mismatch')
        for name, value in zip(['driverToRuntime', 'serverToOffer', 'mailboxResidence',
                                'extractedToReserved'], parts):
            spans[name].append(value)
        if version == 2:
            event = observations['MAILBOX_DRAIN'][rid]
            batch_at = event.get('batchDrainedNanos')
            if batch_at is None or batch_at == 0:
                raise ValueError('missing schema-v2 batch boundary')
            if not times[2] <= batch_at <= times[3]:
                raise ValueError('unordered batch drain boundary')
            corrected_parts = [parts[0], parts[1], batch_at-times[2], times[4]-batch_at]
            if sum(corrected_parts) != row['stages']['admission']:
                raise ValueError('corrected admission partition mismatch')
            for name, value in zip(['driverToRuntime', 'serverToOffer', 'offerToBatchDrain',
                                    'batchDrainToReserved'], corrected_parts):
                corrected[name].append(value)
            marker_lag.append(times[3]-batch_at)
    result = {'status': 'COMPLETE', 'schemaVersion': version, 'requests': len(requests),
            'spans': {name: distribution(values) for name, values in spans.items()},
            'limit': 'serverToOffer includes cloning, monitor acquisition and admission work; '
                     'legacy mailboxResidence includes offer/drain execution and per-request observation; '
                     'batchDrainToReserved includes the observation loop and reservation work; '
                     'neither partition is exclusive CPU or lock-wait time'}
    if version == 2:
        qualify_batches(events, requests, observations['MAILBOX_DRAIN'])
        result['correctedSpans'] = {name: distribution(values) for name, values in corrected.items()}
        result['drainMarkerLag'] = distribution(marker_lag)
        result['alternativePartition'] = True
    return result


def qualify_batches(events, requests, drains):
    """Check one timestamp and owner per real reservation batch, never infer batches."""
    if any('index' not in row for row in requests):
        raise ValueError('schema-v2 requires reserved request indices')
    by_index = {row['index']: row['requestId'] for row in requests}
    if len(by_index) != len(requests):
        raise ValueError('duplicate reserved request index')
    covered = set()
    for event in events:
        if event.get('type') != 'io.hyperraft.WriteStage' or event.get('stage') != 'RESERVED':
            continue
        batch = [by_index[i] for i in range(event['firstIndex'], event['lastIndex']+1) if i in by_index]
        if not batch:
            continue
        if covered.intersection(batch):
            raise ValueError('duplicate admission batch')
        if len({drains[rid]['batchDrainedNanos'] for rid in batch}) != 1:
            raise ValueError('different drain timestamps within one batch')
        if 'threadId' not in event or any(drains[rid].get('threadId') != event['threadId'] for rid in batch):
            raise ValueError('different or missing batch drain owner')
        covered.update(batch)
    if covered != set(drains):
        raise ValueError('incomplete reservation batch coverage')


def analyze(folder):
    events = [json.loads(line) for line in (folder/'stages.jfr.jsonl').read_text().splitlines()]
    starts = {e['requestId']: e['startNanos'] for e in events
              if e.get('type') == 'io.hyperraft.AccountStage' and e['stage'] == 'REQUEST'}
    rows = [dict(json.loads(line)) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
    for row in rows:
        row['startNanos'] = starts[row['requestId']]
    return correlate(events, rows)
