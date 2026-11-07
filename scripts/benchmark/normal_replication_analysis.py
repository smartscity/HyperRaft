"""Reconstruct single-Group storage slots and peer windows from scalar observations.

Intervals show concurrent constraints, not uniquely additive root causes. No
request is removed because its completion crosses the nominal measurement end.
"""
from bisect import bisect_left
from collections import Counter, defaultdict
import json
import math
from pathlib import Path
import statistics

from normal_repeated_analysis import distribution
from normal_stage_analysis import indexed
from normal_write_attribution import Intervals


def counts(values):
    values = sorted(values)
    if not values:
        return None
    return dict(count=len(values), mean=statistics.mean(values),
                p50=values[math.ceil(len(values)*.5)-1],
                p99=values[math.ceil(len(values)*.99)-1], maximum=values[-1])


def storage_slots(events, begin, end):
    """Pair by saved entry timestamps, not callback completion order."""
    slots, active = [], None
    left, right = 0, 0
    for event in sorted(events, key=lambda e: e['startNanos']):
        timestamp = event['startNanos']
        if event['stage'] == 'STORAGE_SUBMIT':
            if active is not None:
                raise ValueError('overlapping replica storage slots')
            active = timestamp
        elif event['stage'] == 'STORAGE_COMPLETE':
            if active is None:
                left += 1
                if left > 1 or slots:
                    raise ValueError('unmatched interior storage completion')
                start = begin
            else:
                start = active
            if max(start, begin) < min(timestamp, end):
                slots.append((max(start, begin), min(timestamp, end)))
            active = None
    if active is not None and active < end:
        slots.append((max(active, begin), end))
        right += 1
    return slots, dict(leftCensoredCompletions=left, rightCensoredSlots=right)


def peer_windows(events, begin, end, max_requests=1, max_bytes=48*1024):
    pending, spans = defaultdict(dict), defaultdict(list)
    peers = set()
    retries, empty_retries, stale, left, right = 0, 0, 0, 0, 0
    batches, byte_sizes, roundtrips = [], [], []
    peak_count, peak_bytes = 0, 0

    def retire(peer, identity, until):
        request = pending[peer].pop(identity)
        if request['lastIndex'] >= request['firstIndex']:
            start, stop = max(begin, request['atNanos']), min(end, until)
            if start < stop:
                spans[peer].append((start, stop))
        return request

    for event in sorted(events, key=lambda e: e['atNanos']):
        if event['atNanos'] > end:
            break
        stage, peer = event['stage'], event['peer']
        peers.add(peer)
        identity = (event.get('term'), event.get('requestId'))
        flights = pending[peer]
        if stage == 'TRACK':
            for key, previous in list(flights.items()):
                if previous['lastIndex'] < previous['firstIndex']:
                    retire(peer, key, event['atNanos'])
            if identity in flights or len(flights) >= max_requests:
                raise ValueError('data flight replaced before acknowledgement or window count exceeded')
            if flights and event['firstIndex'] != max(r['lastIndex'] for r in flights.values())+1:
                raise ValueError('noncontiguous retained data window')
            flights[identity] = event
            retained_bytes = sum(r['bytes'] + 21*max(0, r['lastIndex']-r['firstIndex']+1)
                                 for r in flights.values())
            if retained_bytes > max_bytes:
                raise ValueError('retained window byte budget exceeded')
            peak_count, peak_bytes = max(peak_count, len(flights)), max(peak_bytes, retained_bytes)
            if event['lastIndex'] >= event['firstIndex'] and event['atNanos'] >= begin:
                batches.append(event['lastIndex']-event['firstIndex']+1)
                byte_sizes.append(event['bytes'])
        elif stage == 'ACK':
            request = flights.get(identity)
            if request is None or event.get('status') == 'IGNORED':
                stale += event['atNanos'] >= begin
                continue
            matched = min(event.get('ackMatch', request['lastIndex']), request['lastIndex'])
            reset = event.get('status') == 'REWOUND' or matched < request['lastIndex']
            for key, prior in list(flights.items()):
                if reset or prior['lastIndex'] <= matched:
                    retired = retire(peer, key, event['atNanos'])
                    if (event.get('status') != 'REWOUND' and retired['lastIndex'] >= retired['firstIndex']
                            and retired['atNanos'] >= begin):
                        roundtrips.append(event['atNanos']-retired['atNanos'])
        elif stage == 'RETRY':
            if event['atNanos'] >= begin:
                if event['lastIndex'] >= event['firstIndex']:
                    retries += 1
                else:
                    empty_retries += 1
            if identity not in flights:
                if flights:
                    raise ValueError('retry identity changed inside the retained window')
                left += 1
                flights[identity] = dict(event, atNanos=begin)
    for peer, flights in pending.items():
        for identity in list(flights):
            if flights[identity]['lastIndex'] >= flights[identity]['firstIndex']:
                right += 1
            retire(peer, identity, end)
    if len(peers) != 2 or not batches or not roundtrips:
        raise ValueError('incomplete two-peer window observations')
    def occupied(intervals):
        merged = []
        for start, stop in sorted(intervals):
            if merged and start <= merged[-1][1]:
                merged[-1] = (merged[-1][0], max(merged[-1][1], stop))
            else:
                merged.append((start, stop))
        return Intervals(merged).overlap(begin, end)/(end-begin)
    occupancy = {peer: occupied(spans[peer]) for peer in peers}
    return dict(dataFlightOccupancy=occupancy, configuredDataWindow=max_requests,
                configuredWindowBytes=max_bytes, observedPeakFlights=peak_count, observedPeakRetainedBytes=peak_bytes,
                sendBatchEntries=counts(batches), sendBatchPayloadBytes=counts(byte_sizes),
                trackedDataRequests=len(batches), retries=retries,
                emptyProbeRetries=empty_retries,
                retryPerTrackedDataRequest=retries/len(batches),
                ignoredOrUntrackedAcks=stale, leftCensoredRetries=left, rightCensoredFlights=right,
                trackedToOwnerAck=distribution(roundtrips))


def analyze(folder):
    folder = Path(folder)
    summary = json.loads((folder/'stage-summary.json').read_text())
    if summary['engine'] == 'JRAFT':
        return None
    account = {}
    if (folder/'account.json').exists():
        account = json.loads((folder/'account.json').read_text())
        if account.get('groups') != 1 or account.get('nodes') != 3:
            raise ValueError('replication reducer requires one Group and three nodes')
    with (folder/'stages.jfr.jsonl').open() as stream:
        events = [json.loads(line) for line in stream]
    if any(e['type'] == 'io.hyperraft.NormalWriteProbe'
           and e.get('stage', '').startswith('STORAGE_ENQUEUE_') for e in events):
        from normal_autonomous_analysis import replication
        return replication(folder, summary, events, account)
    leader = summary['leader']
    writes = [e for e in events if e['type'] == 'io.hyperraft.WriteStage' and e.get('node') == leader]
    reserved = [e for e in writes if e['stage'] == 'RESERVED']
    owners = {e['thread'] for e in reserved}
    if len(owners) != 1:
        raise ValueError('missing or ambiguous single-Group owner thread')
    owner = owners.pop()
    requests = {e['requestId']: e for e in events
                if e['type'] == 'io.hyperraft.AccountStage' and e['stage'] == 'REQUEST'}
    if len(requests) != summary['correlated']:
        raise ValueError('request coverage mismatch')
    begin = min(e['startNanos'] for e in requests.values())
    end = max(e['endNanos'] for e in requests.values())
    probes = [e for e in events if e['type'] == 'io.hyperraft.NormalWriteProbe']
    peer = [e for e in events if e['type'] == 'io.hyperraft.PeerReplicationProbe' and e['thread'] == owner]
    if any(e.get('failed') or e['stage'] == 'STORAGE_REJECTED' for e in probes):
        raise ValueError('failed storage observation')
    if not peer or any(e['stage'] == 'PROBE_FAILED' for e in peer):
        raise ValueError('missing or failed peer probe')
    slots, boundaries = storage_slots([e for e in probes if e['thread'] == owner
                                      and e['stage'].startswith('STORAGE_')], begin, end)
    if not slots:
        raise ValueError('missing storage slot observations')
    io = []
    io_ends = {(e['stage'], e['firstIndex'], e['lastIndex']): e['atNanos'] for e in writes
               if e['stage'] in ('DURABLE', 'COMMIT_DURABLE')}
    operation_ends = {}
    for event in writes:
        if event['stage'] in ('IO_BEGIN', 'COMMIT_IO_BEGIN'):
            io.append((event['atNanos'], 'APPEND' if event['stage'] == 'IO_BEGIN' else 'COMMIT'))
            end_kind = 'DURABLE' if event['stage'] == 'IO_BEGIN' else 'COMMIT_DURABLE'
            operation_ends[event['atNanos']] = io_ends.get(
                (end_kind, event['firstIndex'], event['lastIndex']))
    reads = [e for e in probes if e['stage'] == 'REPLICATION_READ'
             and e['thread'].startswith(f'hyperraft-{leader}-')]
    io += [(e['startNanos'], 'READ') for e in reads]
    operation_ends.update({e['startNanos']: e['endNanos'] for e in reads})
    io.sort()
    starts = [t for t, _ in io]
    typed = defaultdict(list)
    owner_returns = []
    owner_return_spans = []
    completion_entry_before_io_end = []
    right_clipped_operations = 0
    for a, b in slots:
        inside = io[bisect_left(starts, a):bisect_left(starts, b)]
        if len(inside) > 1:
            raise ValueError('multiple operations inside one replica storage slot')
        typed[inside[0][1] if inside else 'UNKNOWN'].append((a, b))
        if inside:
            operation_end = operation_ends[inside[0][0]]
            if operation_end is None:
                raise ValueError('missing observed storage operation end')
            # The successful complete call can enter just before its future
            # becomes done. Record this measurement-boundary race explicitly.
            if operation_end > b:
                if b == end:
                    right_clipped_operations += 1
                else:
                    completion_entry_before_io_end.append(operation_end-b)
            else:
                owner_returns.append(b-operation_end)
                owner_return_spans.append((operation_end, b))
    intervals = {key: Intervals(typed[key]) for key in ['APPEND', 'COMMIT', 'READ', 'UNKNOWN']}
    returns = Intervals(owner_return_spans)
    for event in writes:
        event['startNanos'] = event['atNanos']
    accepts = indexed(reserved)
    sends = indexed([e for e in writes if e['stage'] == 'SENT'], first=True)
    bindings = {e['requestId']: e['firstIndex'] for e in events
                if e['type'] == 'io.hyperraft.AccountStage' and e['stage'] == 'BIND' and e['node'] == leader}
    waits = defaultdict(list)
    for rid, request in requests.items():
        index = bindings[rid]
        accepted, sent = accepts[index]['atNanos'], sends[index]['atNanos']
        for label, a, b in [('admission', request['startNanos'], accepted), ('preSend', accepted, sent)]:
            if a > b:
                raise ValueError('unordered request waiting boundaries')
            busy = 0
            for kind, spans in intervals.items():
                overlap = spans.overlap(a, b)
                waits[f'{label}Storage{kind}'].append(overlap)
                busy += overlap
            if busy > b-a:
                raise ValueError('overlapping storage categories')
            waits[f'{label}OutsideStorageSlots'].append(b-a-busy)
            waits[f'{label}Total'].append(b-a)
            waits[f'{label}PostIoOwnerReturnOverlap'].append(returns.overlap(a, b))
    prepare = [e for e in peer if e['stage'] == 'PREPARE']
    coverage = Counter()
    reasons, weights = Counter(), Counter()
    for event in prepare:
        count = event['lastIndex']-event['firstIndex']+1
        for index in range(event['firstIndex'], event['lastIndex']+1):
            coverage[(event['peer'], index)] += 1
        gap = event['nextIndex'] != event['firstIndex']
        pending = event['pendingId'] != 0 and event['pendingLast'] >= event['pendingFirst']
        reason = ('OFFERED' if event['offered'] else 'PROGRESS_AND_INFLIGHT' if gap and pending
                  else 'PROGRESS' if gap else 'INFLIGHT' if pending else 'OTHER')
        reasons[reason] += 1
        weights[reason] += count
    if len(coverage) != 2*summary['correlated'] or set(coverage.values()) != {1}:
        raise ValueError('incomplete or duplicated per-peer append opportunities')
    measured_indices = set(bindings.values())
    tracked = {(event['peer'], index) for event in peer if event['stage'] == 'TRACK'
               for index in range(event['firstIndex'], event['lastIndex']+1)
               if index in measured_indices}
    if len(tracked) != 2*summary['correlated']:
        raise ValueError('incomplete per-peer data-track coverage before replica verification')
    return dict(ownerThread=owner, count=summary['correlated'], measurementWindowNanos=end-begin,
                storageSlots=len(slots), storageBoundaryCoverage=boundaries,
                storageSlotTypes={key: len(value) for key, value in typed.items()},
                postIoToOwnerCompleteEntry=distribution(owner_returns) if owner_returns else None,
                completeEntryBeforeIoMarker=dict(count=len(completion_entry_before_io_end),
                    lag=distribution(completion_entry_before_io_end) if completion_entry_before_io_end else None),
                operationEndAfterMeasurement=right_clipped_operations,
                waitIntersections={key: distribution(value) for key, value in waits.items()},
                prepareBatchOpportunities=dict(reasons), prepareEntryOpportunities=dict(weights),
                peerWindows=peer_windows(peer, begin, end, account.get('replicationWindowRequested', 1),
                    account.get('replicationWindowRequested', 1)*48*1024),
                acknowledgementOutcomes=dict(Counter(e['status'] for e in peer
                    if e['stage'] == 'ACK' and begin <= e['atNanos'] <= end)),
                replicationMemory=dict(
                    calls=sum(e['stage'] == 'REPLICATION_MEMORY' for e in probes),
                    hits=sum(e['stage'] == 'REPLICATION_MEMORY' and e['count'] > 0 for e in probes)),
                replicationReads=dict(calls=len(reads), entries=sum(e['count'] for e in reads),
                    payloadBytes=sum(e['bytes'] for e in reads),
                    wall=distribution([e['endNanos']-e['startNanos'] for e in reads]) if reads else None),
                semantics='Single Group. Storage intersections partition each wait by slot type; '
                          'peer occupancy overlaps those constraints and must not be added. '
                          'Track-to-owner-ACK includes transport, follower persistence and owner consumption; '
                          'it is not network RTT. Prepare opportunities count two peers per entry. '
                          'Post-I/O owner-return is nested inside storage slots, not additive to them; '
                          'complete entry timestamps can precede an I/O end marker by a recorded race. '
                          'Boundary-censored windows are explicit; no runtime safety state is changed.')
