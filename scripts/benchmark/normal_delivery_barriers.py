"""Request-correlated result barriers; wall intervals are not CPU attribution."""
from collections import defaultdict
import json
from pathlib import Path

from normal_repeated_analysis import distribution

PARTS = ('installedToVisible', 'visibleToNotification', 'notificationToDecision',
         'decisionToRetired', 'retiredToDelivery', 'deliveryToCaller')


def partition(points):
    if len(points) != 7 or points != sorted(points):
        raise ValueError('unordered delivery milestones')
    return dict(zip(PARTS, (b - a for a, b in zip(points, points[1:]))))


def analyze(folder):
    folder = Path(folder)
    metadata = json.loads((folder / 'stage-summary.json').read_text())
    if metadata['engine'] != 'HYPERRAFT':
        return dict(status='N/A', reason='JRaft has no HyperRaft result barriers')
    with (folder / 'stages.jfr.jsonl').open() as source:
        events = [json.loads(line) for line in source]
    with (folder / 'request-stages.jsonl').open() as source:
        requests = [json.loads(line) for line in source]
    installs = defaultdict(list)
    spans = defaultdict(list)
    for event in events:
        if event['type'] == 'io.hyperraft.AccountStage' and event.get('node') == metadata['leader'] and event.get('stage') == 'INSTALL':
            installs[event['requestId']].append(event)
        if event['type'] == 'io.hyperraft.DiagnosticSpan':
            spans[event.get('stage')].append(event)
    def one(values, label):
        if len(values) != 1:
            raise ValueError('missing or ambiguous ' + label)
        return values[0]
    rows = []
    values = defaultdict(list)
    for request in requests:
        rid, index = request['requestId'], request['index']
        installed = one(installs[rid], 'install')
        group = installed['group']
        def span(stage, by_index=False):
            return one([event for event in spans[stage] if event['group'] == group and
                        event['firstIndex' if by_index else 'requestId'] == (index if by_index else rid)], stage)
        visible = span('WRITE_APPLY_ENTRY_VISIBLE', True)
        notified = span('WRITE_RESULT_PUBLISHED', True)
        decision = span('SERVER_RESPONSE')
        retired = span('WRITE_RETIRE_DELIVERY_ENQUEUE')
        delivery = span('WRITE_RESULT_DELIVER')
        if visible['threadId'] != installed['threadId'] or notified['threadId'] != installed['threadId']:
            raise ValueError('Apply owner identity mismatch')
        if retired['threadId'] != delivery['threadId']:
            raise ValueError('retirement/delivery worker identity mismatch')
        start = installed['endNanos']
        end = start + request['stages']['delivery']
        parts = partition([start, visible['startNanos'], notified['startNanos'],
                           decision['startNanos'], retired['endNanos'], delivery['startNanos'], end])
        if sum(parts.values()) != request['stages']['delivery']:
            raise ValueError('position 5 does not close')
        for key, value in parts.items():
            values[key].append(value)
        rows.append(dict(requestId=rid, index=index, group=group, partsNanos=parts))
    if len(rows) != metadata['correlated'] or len({r['requestId'] for r in rows}) != len(rows):
        raise ValueError('incomplete delivery cohort')
    return dict(status='PASS', count=len(rows), rows=rows,
                parts={key: distribution(data) for key, data in values.items()})
