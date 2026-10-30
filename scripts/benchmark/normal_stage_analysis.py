"""Correlate complete normal-account traces without inventing missing boundaries."""
from collections import defaultdict
import json
import math
from pathlib import Path
import statistics

# The first five stages partition each request exactly. Remaining spans overlap.
STAGES = [
    ('admission', 'Submission / admission queue', True),
    ('consensus_apply', 'Accepted to business Apply', True),
    ('compute', 'Business computation', True),
    ('install', 'Immutable state installation', True),
    ('delivery', 'Applied result to observed completion', True),
    ('storage_queue', 'Storage setup / queue', False),
    ('storage_io', 'Leader synchronous log persistence', False),
    ('replication', 'First send to first successful ACK', False),
    ('commit_ready', 'Accepted to commit dispatch', False),
    ('commit_queue', 'Commit storage queue', False),
    ('commit_io', 'Commit metadata persistence', False),
    ('apply_dispatch', 'Commit dispatch to business Apply', False),
]


def distribution(values):
    values = sorted(values)
    if not values or any(v < 0 or not math.isfinite(v) for v in values):
        raise ValueError('empty, negative or non-finite stage')
    return dict(count=len(values), meanMs=statistics.mean(values) / 1e6,
                p50Ms=values[math.ceil(len(values) * .5) - 1] / 1e6,
                p99Ms=values[math.ceil(len(values) * .99) - 1] / 1e6,
                maxMs=values[-1] / 1e6)


def trace_rows(folder):
    folder = Path(folder)
    meta = json.loads((folder / 'stages.jfr.metadata.json').read_text())
    if meta.get('exportTruncated') is not False:
        raise ValueError('truncated or missing trace metadata')
    if any(meta.get('eventTypes', {}).get(event, 0) > 0
           for event in ('jdk.ExecutionSample', 'jdk.NativeMethodSample')):
        raise ValueError('asynchronous sampling contaminated stage-only recording')
    rows = []
    with (folder / 'stages.jfr.jsonl').open() as source:
        for line in source:
            event = json.loads(line)
            if event.get('thread') == 'SIGUSR2 handler':
                raise ValueError('native signal diagnostics contaminated stage recording')
            if event['type'] == 'io.hyperraft.AccountStage':
                rows.append(event)
            elif event['type'] == 'io.hyperraft.WriteStage':
                event['startNanos'] = event['endNanos'] = event['atNanos']
                event['requestId'] = 0
                rows.append(event)
    return rows


def unique(events, key):
    values = {}
    for event in events:
        identity = event[key]
        if identity in values:
            raise ValueError(f'duplicate {event["stage"]}: {identity}')
        values[identity] = event
    return values


def indexed(events, cumulative=False, first=False):
    result = {}
    high = 0
    for event in sorted(events, key=lambda e: e['startNanos']):
        end = event['lastIndex']
        start = high + 1 if cumulative else event['firstIndex']
        if end > 70000 or start < 0:
            raise ValueError('log index outside diagnostic bound')
        for index in range(start, end + 1):
            if index in result:
                if first:
                    continue
                raise ValueError(f'ambiguous {event["stage"]} at index {index}')
            result[index] = event
        high = max(high, end)
    return result


def correlate(rows, engine, expected):
    if engine not in ('HYPERRAFT', 'JRAFT'):
        raise ValueError('unsupported engine')
    requests = unique([e for e in rows if e['stage'] == 'REQUEST'], 'requestId')
    if set(requests) != set(range(1, expected + 1)):
        raise ValueError('successful request coverage mismatch')
    send_name = 'SENT' if engine == 'HYPERRAFT' else 'SEND'
    leaders = {e['node'] for e in rows if e['stage'] == send_name}
    if len(leaders) != 1:
        raise ValueError(f'leader identity changed or missing: {leaders}')
    leader = leaders.pop()
    events = defaultdict(list)
    for e in rows:
        if e['node'] == leader:
            events[e['stage']].append(e)
    if events['IO_FAILED']:
        raise ValueError('native storage failure')
    bind = unique(events['BIND'], 'requestId')
    compute = unique(events['COMPUTE'], 'requestId')
    install = unique(events['INSTALL'], 'requestId')
    accept = (indexed(events['RESERVED']) if engine == 'HYPERRAFT'
              else unique(events['ACCEPT'], 'requestId'))
    io = indexed(events['IO_BEGIN'] if engine == 'HYPERRAFT' else events['IO'])
    durable = indexed(events['DURABLE']) if engine == 'HYPERRAFT' else io
    sent = indexed(events[send_name], first=True)
    ack = indexed(events['ACK'], cumulative=engine == 'HYPERRAFT', first=True)
    ready = indexed(events['COMMIT_SUBMITTED'] if engine == 'HYPERRAFT'
                    else events['COMMIT_READY'], cumulative=True)
    commit_start = indexed(events['COMMIT_IO_BEGIN'], cumulative=True)
    commit_end = indexed(events['COMMIT_DURABLE'], cumulative=True)
    samples = []
    for request, outer in sorted(requests.items()):
        try:
            index = bind[request]['firstIndex']
            start, end = outer['startNanos'], outer['endNanos']
            accepted = accept[index if engine == 'HYPERRAFT' else request]['startNanos']
            comp, inst = compute[request], install[request]
            if comp['endNanos'] != inst['startNanos']:
                raise ValueError('noncontiguous business boundaries')
            if not start <= accepted <= comp['startNanos'] <= comp['endNanos'] <= inst['endNanos'] <= end:
                raise ValueError('unordered request boundaries')
            commit = ready[index]['startNanos']
            stages = dict(admission=accepted - start,
                          consensus_apply=comp['startNanos'] - accepted,
                          compute=comp['endNanos'] - comp['startNanos'],
                          install=inst['endNanos'] - inst['startNanos'],
                          delivery=end - inst['endNanos'],
                          storage_queue=io[index]['startNanos'] - accepted,
                          storage_io=durable[index]['endNanos'] - io[index]['startNanos'],
                          replication=ack[index]['startNanos'] - sent[index]['startNanos'],
                          commit_ready=commit - accepted,
                          apply_dispatch=comp['startNanos'] - commit)
            if engine == 'HYPERRAFT':
                stages['commit_queue'] = commit_start[index]['startNanos'] - commit
                stages['commit_io'] = commit_end[index]['startNanos'] - commit_start[index]['startNanos']
            if any(value < 0 for value in stages.values()):
                raise ValueError('negative stage duration')
            if sum(stages[key] for key, _, additive in STAGES if additive) != end - start:
                raise ValueError('additive partition mismatch')
            samples.append(dict(requestId=request, index=index, total=end - start, stages=stages))
        except KeyError as error:
            raise ValueError(f'request {request}: missing boundary {error}') from error
    summary = dict(status='COMPLETE', engine=engine, leader=leader, expected=expected,
                   correlated=len(samples), total=distribution([r['total'] for r in samples]), stages={})
    for key, title, additive in STAGES:
        values = [r['stages'][key] for r in samples if key in r['stages']]
        summary['stages'][key] = dict(title=title, additive=additive,
                status='MEASURED' if values else 'NOT_APPLICABLE',
                **(distribution(values) if values else {}))
    return summary, samples


def analyze(folder, engine, expected):
    folder = Path(folder)
    try:
        summary, samples = correlate(trace_rows(folder), engine, expected)
    except (ValueError, KeyError) as error:
        (folder / 'stage-summary.json').write_text(json.dumps(dict(status='INCOMPLETE', error=str(error))) + '\n')
        raise
    (folder / 'stage-summary.json').write_text(json.dumps(summary, indent=2) + '\n')
    with (folder / 'request-stages.jsonl').open('w') as output:
        for sample in samples:
            output.write(json.dumps(sample) + '\n')
    return summary


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--fixtures', required=True)
    args = parser.parse_args()
    fixtures = sorted(Path(args.fixtures).glob('*/fixture.json'))
    if len(fixtures) != 2 or {json.loads(p.read_text())['engine'] for p in fixtures} != {'HYPERRAFT', 'JRAFT'}:
        raise SystemExit('both fixed-operation engine fixtures are required')
    for path in fixtures:
        fixture = json.loads(path.read_text())
        if fixture.get('status') != 'PASS' or fixture.get('successful') != 128:
            raise SystemExit('invalid fixed-operation fixture')
        result = analyze(path.parent, fixture['engine'], fixture['successful'])
        print(f'{path.parent.name}: {result["correlated"]}/{result["expected"]} COMPLETE')
