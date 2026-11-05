"""Exact additive admission boundaries; resource intersections remain non-additive."""
import json
from collections import defaultdict

from normal_repeated_analysis import distribution


def correlate(events, requests):
    points = defaultdict(dict)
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
    expected = {r['requestId'] for r in requests}
    if any(set(points[name]) != expected for name in names):
        raise ValueError('incomplete admission boundaries')
    spans = defaultdict(list)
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
    return {'status': 'COMPLETE', 'requests': len(requests),
            'spans': {name: distribution(values) for name, values in spans.items()},
            'limit': 'serverToOffer includes cloning, monitor acquisition and admission work; '
                     'mailboxResidence includes batching and blocked/runnable owner time'}


def analyze(folder):
    events = [json.loads(line) for line in (folder/'stages.jfr.jsonl').read_text().splitlines()]
    starts = {e['requestId']: e['startNanos'] for e in events
              if e.get('type') == 'io.hyperraft.AccountStage' and e['stage'] == 'REQUEST'}
    rows = [dict(json.loads(line)) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
    for row in rows:
        row['startNanos'] = starts[row['requestId']]
    return correlate(events, rows)
