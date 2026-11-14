"""One request's complete lifetime; no previous-flight intersection attribution."""
from collections import defaultdict
import json
from pathlib import Path

from normal_stage_analysis import correlate, trace_rows
from normal_path_breakdown import ack_peers, observed_window
from normal_commit_observation import observe as commit_observation


def one(events, description):
    if len(events) != 1:
        raise ValueError(f'{description}: expected one, got {len(events)}')
    return events[0]


def request_rows(rows, start, end, index):
    """Retain request evidence, excluding only later higher-index sends.

    The recorder outlives fleet close. A shutdown election can send a new no-op
    after the sole request and the converged final snapshot. Such sends do not
    identify this request's leader. Keep every send during the request, and any
    later send that covers its index, so leader changes/replays still reject.
    Original raw events remain intact and exclusions are returned as evidence.
    """
    measured, later = [], []
    for event in rows:
        if event['startNanos'] < start and event['stage'] != 'BIND':
            continue
        if (event['stage'] in ('SEND', 'SENT') and event['startNanos'] > end
                and event.get('requestId', 0) == 0 and event.get('firstIndex', 0) > index):
            later.append(event)
        else:
            measured.append(event)
    return measured, later


def validate_receipt(result, expected_window=1):
    if (result['status'] != 'PASS' or result['successful'] != 1 or result['raftEntries'] != 1
            or result['warmupRequests'] != 0 or result['preloadRequests'] != 0
            or result['inflight'] != 1 or result['emptyBusinessBefore'] is not True
            or result['replicationWindowRequested'] != expected_window or result['accountHistory'] != 'SHARED'):
        raise ValueError('not a qualified first single write')
    baseline = result['baseline']
    if baseline['readyNanos'] - baseline['stableStartNanos'] < 500_000_000 or baseline['observations'] < 2:
        raise ValueError('readiness was not continuously observed')
    before, after = baseline['snapshot'], result['after']
    leaders = [r for r in before['replicas'] if r['isLeader']]
    leader = one(leaders, 'baseline leader')['node']
    if before['leaderTerm'] <= 0 or before['leaderTerm'] != after['leaderTerm']:
        raise ValueError('term changed')
    initial = leaders[0]['lastIndex']
    for snapshot, index in [(before, initial), (after, initial + 1)]:
        if len(snapshot['replicas']) != 3 or len({r['node'] for r in snapshot['replicas']}) != 3:
            raise ValueError('three distinct replicas required')
        for r in snapshot['replicas']:
            if (not r['healthy'] or r['leader'] != leader or r['isLeader'] != (r['node'] == leader)
                    or any(r[k] != index for k in ('lastIndex', 'committedIndex', 'appliedIndex'))):
                raise ValueError('replica positions not converged')
    if (len(result['calculations']) != 3 or any(c != {'applyCalculations': 1, 'preparedRequests': 0}
            for c in result['calculations'])):
        raise ValueError('business execution was not exactly once on every replica')
    row = one(result['driver']['rows'], 'driver row')
    if (row['request'] != 1 or row['outcome'] != 'SUCCESS' or row['failure']
            or result['driver']['pendingHighWater'] != 1
            or sum(result['driver']['issuedPerGroup'].values()) != 1
            or row['completedNanos'] - row['issuedNanos'] != result['e2eNanos']):
        raise ValueError('driver accounting mismatch')
    for key in ('replicaAgreement', 'acknowledgedHistory', 'calculationPlacement'):
        if result[key] != 'PASS':
            raise ValueError('native verification failed')
    if result['engine'] == 'JRAFT':
        settings = result['nativeSettings']
        expected = dict(maxReplicatorInflightMsgs=1, maxEntriesSize=32,
                        maxByteCountPerRpc=49152, applyBatch=32, pipeline=True,
                        sync=True, syncMeta=True, disruptorBufferSize=4096)
        if any(settings.get(k) != v for k, v in expected.items()):
            raise ValueError('unaligned native JRaft configuration')
    return leader, initial


def analyze(folder, expected_window=1):
    folder = Path(folder)
    receipt = json.loads((folder/'single.json').read_text())
    leader, initial = validate_receipt(receipt, expected_window)
    result = dict(engine=receipt['engine'], e2eNanos=receipt['e2eNanos'], baseline=receipt['baseline'],
                  noPreviousBusiness='PASS', oneEntryEachReplica='PASS', diagnostic=receipt['diagnostic'])
    if not receipt['diagnostic']:
        if list(folder.glob('stages.jfr*')):
            raise ValueError('probe-free sample unexpectedly recorded')
        return result
    rows = trace_rows(folder)
    outer = one([e for e in rows if e['stage'] == 'REQUEST'], 'REQUEST')
    ready = one([e for e in rows if e['stage'] == 'SINGLE_READY'], 'SINGLE_READY')
    start, end = outer['startNanos'], outer['endNanos']
    if (outer['requestId'] != 1 or start < ready['endNanos']
            or ready['endNanos'] != receipt['baseline']['readyNanos']
            or end-start != receipt['e2eNanos']):
        raise ValueError('request/readiness clock mismatch')
    # Earlier initialization is visible, not silently removed before qualification.
    for e in rows:
        if e.get('requestId', 0) > 0 and (e['requestId'] != 1
                or (e['stage'] != 'BIND' and e['startNanos'] < start)):
            raise ValueError('earlier business request observed')
        if e['stage'] in ('IO', 'DURABLE', 'COMMIT_DURABLE') and e['lastIndex'] <= initial:
            if e['endNanos'] >= start:
                raise ValueError('initialization persistence crossed issuance')
    # BIND is an untimed identity relation in the existing adapter (timestamps 0).
    measured, later = request_rows(rows, start, end, initial + 1)
    result['postRequestHigherIndexSends'] = later
    summary, requests = correlate(measured, receipt['engine'], 1)
    request = requests[0]
    if summary['leader'] != leader or request['index'] != initial + 1:
        raise ValueError('leader/index identity mismatch')
    index = request['index']
    by_node = defaultdict(lambda: defaultdict(list))
    for e in measured:
        by_node[e['node']][e['stage']].append(e)
    def point(node, stage, earliest=False):
        values = [e for e in by_node[node][stage] if e.get('firstIndex', 0) <= index <= e.get('lastIndex', 0)
                  or e.get('requestId', 0) == 1]
        return min(values, key=lambda e: e['startNanos']) if earliest else one(values, node+':'+stage)
    h = receipt['engine'] == 'HYPERRAFT'
    accepted = point(leader, 'RESERVED' if h else 'ACCEPT')['startNanos']
    sent = point(leader, 'SENT' if h else 'SEND', True)['startNanos']
    ack = point(leader, 'ACK', True)['startNanos']
    commit = point(leader, 'COMMIT_SUBMITTED' if h else 'COMMIT_READY')['startNanos']
    compute, install = point(leader, 'COMPUTE'), point(leader, 'INSTALL')
    points = dict(issue=start, accepted=accepted, sent=sent, ack=ack, commit=commit,
                  compute=compute['startNanos'], install=install['startNanos'], installed=install['endNanos'], result=end)
    result.update(index=index, leader=leader, stages=request['stages'],
                  milestonesNanos={k: v-start for k, v in points.items()},
                  phase9=dict(beforeSend=sent-accepted, replication=ack-sent, ackToDispatch=commit-ack),
                  initializationPersistenceSettled='PASS', followers={})
    events = [json.loads(line) for line in (folder/'stages.jfr.jsonl').open()]
    if any(e.get('failed') or e.get('stage') == 'PROBE_FAILED' for e in events
           if e['type'].startswith('io.hyperraft')):
        raise ValueError('diagnostic probe failed')
    spans = [e for e in events if e['type'] == 'io.hyperraft.DiagnosticSpan']
    def storage(node):
        io = point(node, 'IO_BEGIN' if h else 'IO')
        finish = point(node, 'DURABLE')['endNanos'] if h else io['endNanos']
        forces = [e for e in spans if e['stage'].startswith('FORCE_') and e['node'] == node
                  and e['thread'] == io['thread'] and io['startNanos'] <= e['startNanos'] <= e['endNanos'] <= finish]
        ordered = sorted(forces, key=lambda e: e['startNanos'])
        if any(a['endNanos'] > b['startNanos'] for a,b in zip(ordered, ordered[1:])):
            raise ValueError('overlapping force calls')
        return dict(begin=io['startNanos']-start, end=finish-start, duration=finish-io['startNanos'],
                    forceNanos={k:sum(e['endNanos']-e['startNanos'] for e in forces if e['stage']==k)
                                for k in ('FORCE_DATA','FORCE_METADATA','FORCE_DIRECTORY')} if h else None,
                    otherNanos=finish-io['startNanos']-sum(e['endNanos']-e['startNanos'] for e in forces) if h else None)
    result['leaderStorage'] = storage(leader)
    for node in [r['node'] for r in receipt['baseline']['snapshot']['replicas'] if r['node'] != leader]:
        io = storage(node)
        received = point(node, 'FOLLOWER_RECEIVED' if h else 'ACCEPT')['startNanos']-start
        io.update(received=received, queueNanos=io['begin']-received)
        if h:
            io['ackSent'] = point(node, 'ACK_SENT')['startNanos']-start
        result['followers'][node] = io
    if h:
        owner = point(leader, 'RESERVED')['thread']
        selected = ack_peers([point(leader, 'ACK', True)],
                [e for e in events if e['type']=='io.hyperraft.PeerReplicationProbe'], owner)[ack]
        f = result['followers'][selected]
        result['ackPeer'] = selected
        result['phase8'] = dict(zip(('outboundAndReceive', 'followerQueue', 'followerPersistence',
                                    'followerCompletion', 'returnAndLeaderConsumption'),
                observed_window(sent, [start+f[k] for k in ('received','begin','end','ackSent')], ack)))
        commit_begin = point(leader, 'COMMIT_IO_BEGIN')['startNanos']
        commit_end = point(leader, 'COMMIT_DURABLE')['startNanos']
        committed = point(leader, 'COMMITTED')['startNanos']
        observation = commit_observation([commit,commit_begin,commit_end,committed],compute['startNanos'])
        result['phase12Observation'] = observation
        result['phase12'] = observation['partsNanos']
        for stage in ('SERVER_SUBMIT','MAILBOX_OFFER','MAILBOX_DRAIN'):
            points[stage] = one([e for e in measured if e['stage']==stage],stage)['startNanos']
        result['phase1'] = dict(caller=points['SERVER_SUBMIT']-start,
                offer=points['MAILBOX_OFFER']-points['SERVER_SUBMIT'],
                queue=points['MAILBOX_DRAIN']-points['MAILBOX_OFFER'],
                reserve=accepted-points['MAILBOX_DRAIN'])
        # The current RPC, identified by peer/request, not a preceding batch's overlap.
        publications = [e for e in events if e.get('stage')=='H_PUBLICATION'
                        and e.get('peer')==selected and e.get('firstIndex',0)<=index<=e.get('lastIndex',0)]
        pub = one(publications, 'selected RPC publication')
        def marker(stage):
            return one([e for e in events if e.get('stage')==stage and e.get('peer')==selected
                       and e.get('requestId')==pub['requestId'] and e['startNanos']>=start], stage)
        arrived = marker('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage')['startNanos']
        queued = marker('io.hyperraft.runtime.replica.ReplicaInbox.receive')
        handled = marker('H_ACK_HANDLE')['startNanos']
        result['ackDetail'] = dict(returnToDelivery=arrived-(start+f['ackSent']),
                deliveryToLock=queued['startNanos']-arrived,
                enqueue=queued['endNanos']-queued['startNanos'],
                inboxWait=handled-queued['endNanos'], handle=ack-handled)
    else:
        result.update(ackPeer='UNKNOWN', phase8='UNKNOWN: ACK peer/receive markers unavailable',
                      phase12=dict(queueAndApplyHandoff=compute['startNanos']-commit), phase1='UNKNOWN: internal split unavailable')
    for name in ('phase9', 'phase12'):
        values = result[name]
        if any(v < 0 for v in values.values()):
            raise ValueError('unordered '+name)
    if sum(result['phase9'].values()) != request['stages']['commit_ready']:
        raise ValueError('phase 9 does not close')
    if sum(result['phase12'].values()) != request['stages']['apply_dispatch']:
        raise ValueError('phase 12 does not close')
    # Keep complete timed nested calls for audit without calling wall time pure CPU.
    result['timedCalls'] = [dict(stage=e['stage'],node=e.get('node',''),peer=e.get('peer',''),
            thread=e.get('thread',''),begin=e['startNanos']-start,end=e['endNanos']-start,
            cpuNanos=e.get('cpuNanos')) for e in events
            if e['type'] in ('io.hyperraft.SendPathProbe','io.hyperraft.DiagnosticSpan')
            and e.get('endNanos',0)>e.get('startNanos',0)
            and start<=e.get('startNanos',0)<=e.get('endNanos',0)<=end
            and e['endNanos']-e['startNanos']>=50_000]
    return result
