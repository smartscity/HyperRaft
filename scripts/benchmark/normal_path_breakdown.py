"""Offline partitions of the preserved autonomous run; never infer an ACK peer.

Source traces own timestamps. This reducer owns only bounded per-sample maps and
validates ordering/coverage before pooling request-weighted durations. HyperRaft
ACK peer identity comes from the immediately preceding same-owner peer probe;
JRaft does not record that identity, so its follower cohort stays separate.
"""
from bisect import bisect_right
from collections import defaultdict
import argparse
import json
from pathlib import Path

from normal_stage_analysis import indexed, unique, distribution
from normal_write_attribution import Intervals, commit_window


def partition(points):
    if points != sorted(points):
        raise ValueError(f'unordered path boundaries: {points}')
    return [b - a for a, b in zip(points, points[1:])]


def observed_window(start, boundaries, end):
    """Intersect ordered internal milestones with a possibly late send marker."""
    partition(boundaries)
    if start > end or boundaries[-1] > end:
        raise ValueError('internal observation beyond ACK window')
    return partition([start] + [min(end, max(start, p)) for p in boundaries] + [end])


def ack_peers(writes, probes, owner, identities=False):
    peers = sorted((e for e in probes if e.get('thread') == owner
                    and e['stage'] == 'ACK' and e.get('status') in ('ADVANCED', 'DEFERRED')),
                   key=lambda e: e['atNanos'])
    times = [e['atNanos'] for e in peers]
    result = {}
    used = set()
    for event in writes:
        i = bisect_right(times, event['startNanos']) - 1
        if i < 0 or peers[i]['ackMatch'] != event['lastIndex'] or i in used:
            raise ValueError('missing, ambiguous or reused ACK peer probe')
        used.add(i)
        result[event['startNanos']] = ((peers[i]['peer'],peers[i]['requestId'])
                                        if identities else peers[i]['peer'])
    return result


def analyze(folder, allow_retry_unknown=False):
    folder = Path(folder)
    meta = json.loads((folder / 'stage-summary.json').read_text())
    engine, leader = meta['engine'], meta['leader']
    events = [json.loads(line) for line in (folder / 'stages.jfr.jsonl').open()]
    by_node = defaultdict(lambda: defaultdict(list))
    for e in events:
        if e['type'] == 'io.hyperraft.WriteStage':
            e['startNanos'] = e['endNanos'] = e['atNanos']
        if e['type'] in ('io.hyperraft.WriteStage', 'io.hyperraft.AccountStage'):
            by_node[e.get('node')][e['stage']].append(e)
    ev = by_node[leader]
    bindings = unique(ev['BIND'], 'requestId')
    compute = unique(ev['COMPUTE'], 'requestId')
    install = unique(ev['INSTALL'], 'requestId')
    if len(bindings) != meta['correlated'] or bindings.keys() != compute.keys():
        raise ValueError('incomplete request cohort')
    sent = indexed(ev['SENT' if engine == 'HYPERRAFT' else 'SEND'], first=True)
    ack = indexed(ev['ACK'], cumulative=engine == 'HYPERRAFT', first=True)
    ready = indexed(ev['COMMIT_SUBMITTED' if engine == 'HYPERRAFT' else 'COMMIT_READY'], cumulative=True)
    accepted = indexed(ev['RESERVED']) if engine == 'HYPERRAFT' else unique(ev['ACCEPT'], 'requestId')
    local_io = indexed(ev['IO_BEGIN' if engine == 'HYPERRAFT' else 'IO'])
    durable = indexed(ev['DURABLE']) if engine == 'HYPERRAFT' else local_io
    business = Intervals([(compute[r]['startNanos'], install[r]['endNanos']) for r in compute])
    followers = {}
    for node, stages in by_node.items():
        if not node or node == leader or not stages.get('COMPUTE'):
            continue
        if engine == 'HYPERRAFT':
            # This separate cohort reports the first observed operation per
            # entry. A retried winning RPC never borrows these markers to invent
            # its own attempt identity below.
            followers[node] = {k: indexed(stages[k],first=allow_retry_unknown) for k in
                               ('FOLLOWER_RECEIVED', 'IO_BEGIN', 'DURABLE', 'ACK_SENT')}
        else:
            # ACCEPT may repeat after retries; retain the first observation per request.
            acc = {}
            for e in sorted(stages['ACCEPT'], key=lambda e: e['startNanos']):
                acc.setdefault(e['requestId'], e)
            followers[node] = {'ACCEPT': acc, 'IO': indexed(stages['IO'])}
    if len(followers) != 2:
        raise ValueError('expected two observed followers')
    winner = {};retry_times=defaultdict(list)
    force = defaultdict(list)
    if engine == 'HYPERRAFT':
        owners = {e['thread'] for e in ev['RESERVED']}
        if len(owners) != 1:
            raise ValueError('ambiguous protocol owner')
        owner=owners.pop()
        winner = ack_peers(ev['ACK'], [e for e in events if e['type'] == 'io.hyperraft.PeerReplicationProbe'], owner, identities=True)
        for e in events:
            if (e['type']=='io.hyperraft.PeerReplicationProbe' and e['thread']==owner
                    and e['stage']=='RETRY'):
                retry_times[(e['peer'],e['requestId'])].append(e['atNanos'])
        for e in events:
            if e['type'] == 'io.hyperraft.DiagnosticSpan' and e['stage'].startswith('FORCE_'):
                force[(e['node'], e['thread'])].append(e)
    expected = {r['requestId']: r for r in map(json.loads, (folder / 'request-stages.jsonl').open())}
    values = defaultdict(list)
    rows = []
    unknown_ack_requests=[]
    for rid, bind in sorted(bindings.items()):
        idx = bind['firstIndex']
        a = accepted[idx if engine == 'HYPERRAFT' else rid]['startNanos']
        s, k, c = (sent[idx]['startNanos'], ack[idx]['startNanos'], ready[idx]['startNanos'])
        row = {'requestId': rid, 'index': idx}
        for name, value in zip(('beforeSend', 'replication', 'ackToDispatch'), partition([a, s, k, c])):
            values['phase9.' + name].append(value)
        # Local durability may overlap replication; clip to the pre-send window.
        for name, value in zip(('beforeLocalIo', 'localIo', 'afterLocalIo'),
                               commit_window([a, local_io[idx]['startNanos'], durable[idx]['endNanos']], s)):
            values['preSend.' + name].append(value)
        retry_unknown = (engine=='HYPERRAFT' and allow_retry_unknown and
                         any(t<=k for t in retry_times[winner[k]]))
        if retry_unknown:
            unknown_ack_requests.append(rid)
            row.update(ackPeer=winner[k][0],phase8Status='UNKNOWN_RETRY_ATTEMPT')
        if engine == 'HYPERRAFT' and not retry_unknown:
            node = winner[k][0]
            f = followers[node]
            io = f['IO_BEGIN'][idx]
            end = f['DURABLE'][idx]['startNanos']
            points = [s, f['FOLLOWER_RECEIVED'][idx]['startNanos'], io['startNanos'],
                      end, f['ACK_SENT'][idx]['startNanos'], k]
            partition(points[1:])
            row['receiveBeforeSendMarkerNanos'] = max(0, s - points[1])
            parts = observed_window(s, points[1:-1], k)
            names = ('outboundAndReceive', 'followerQueue', 'followerPersistence',
                     'followerCompletion', 'returnAndLeaderConsumption')
            row.update(ackPeer=node, phase8=dict(zip(names, parts)))
            for name, value in row['phase8'].items():
                values['phase8.' + name].append(value)
            spans = [e for e in force[(node, io['thread'])]
                     if io['startNanos'] <= e['startNanos'] and e['endNanos'] <= end]
            ordered = sorted(spans, key=lambda e: e['startNanos'])
            if any(x['endNanos'] > y['startNanos'] for x, y in zip(ordered, ordered[1:])):
                raise ValueError('overlapping persistence force spans')
            costs = {kind: sum(max(0, min(k, e['endNanos'])-max(s, e['startNanos'])) for e in spans if e['stage'] == kind)
                     for kind in ('FORCE_DATA', 'FORCE_METADATA', 'FORCE_DIRECTORY')}
            costs['other'] = parts[2] - sum(costs.values())
            for name, value in costs.items():
                values['winnerPersistence.' + name].append(value)
        # These are all follower-entry observations, NOT the selected ACK path.
        for node, f in followers.items():
            if engine == 'HYPERRAFT':
                receive = f['FOLLOWER_RECEIVED'][idx]['startNanos']
                io, end = f['IO_BEGIN'][idx]['startNanos'], f['DURABLE'][idx]['endNanos']
            else:
                receive = f['ACCEPT'][rid]['startNanos']
                io, end = f['IO'][idx]['startNanos'], f['IO'][idx]['endNanos']
            queue, persist = partition([receive, io, end])
            values['allFollowers.queue'].append(queue)
            values['allFollowers.persistence'].append(persist)
        start_compute = compute[rid]['startNanos']
        overlap = business.overlap(c, start_compute)
        values['phase12.previousBusiness'].append(overlap)
        values['phase12.other'].append(start_compute-c-overlap)
        values['phase12.total'].append(start_compute-c)
        original = expected[rid]['stages']
        if (c-a != original['commit_ready'] or k-s != original['replication']
                or start_compute-c != original['apply_dispatch']):
            raise ValueError('path differs from original same-request boundaries')
        if engine == 'HYPERRAFT' and not retry_unknown and sum(row['phase8'].values()) != original['replication']:
            raise ValueError('ACK path does not partition original position 8')
        rows.append(row)
    return dict(engine=engine, count=len(rows), values=dict(values), requests=rows,
                unknownFirstAckAttemptRequests=unknown_ack_requests,
                followerCohort='First observed receipt and storage operation per follower/log entry; excludes additional retry operations')


def run(root, output):
    root, output = Path(root), Path(output)
    summary = json.loads((root / 'summary.json').read_text())
    if str(summary.get('workflow', {}).get('runId')) != '42376878427':
        raise ValueError('this report reducer requires preserved run 42376878427')
    result = {'measuredRun': '42376878427', 'newBenchmark': 'NOT RUN', 'variants': {}, 'cases': []}
    request_rows = []
    for variant in ('BASE_W1', 'WIDE_W1', 'CANDIDATE_W1', 'J_SHARED'):
        samples = [s for s in summary['samples'] if s['kind'] == 'diagnostic' and s['variant'] == variant]
        pooled = defaultdict(list)
        if len(samples) != 3:
            raise ValueError('missing repetition')
        for sample in samples:
            data = analyze(root / sample['folder'])
            if data['count'] != 2048:
                raise ValueError('unexpected per-sample population')
            for key, vals in data['values'].items():
                pooled[key].extend(vals)
            result['cases'].append(dict(variant=variant, repetition=sample['repetition'],
                count=data['count'], receiveBeforeSendMarkerCount=sum(r.get('receiveBeforeSendMarkerNanos', 0)>0 for r in data['requests']),
                statistics={k: distribution(v) for k,v in data['values'].items()}))
            request_rows.extend(dict(variant=variant, repetition=sample['repetition'], **r) for r in data['requests'])
        result['variants'][variant] = {key: distribution(vals) for key, vals in pooled.items()}
    output.mkdir(parents=True, exist_ok=True)
    (output / 'breakdown.json').write_text(json.dumps(result, indent=2)+'\n')
    import gzip
    (output / 'request-correlation.jsonl.gz').write_bytes(gzip.compress(
        ''.join(json.dumps(r)+'\n' for r in request_rows).encode(), mtime=0))
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', required=True)
    parser.add_argument('--output', required=True)
    args = parser.parse_args()
    run(args.input, args.output)
