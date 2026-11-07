"""Queue-aware storage evidence; never reinterpret overlapping receipts as one slot."""
from collections import Counter, deque
from normal_stage_analysis import indexed
from normal_repeated_analysis import distribution
from normal_write_attribution import Intervals


def union(spans):
    merged = []
    for start, end in sorted(spans):
        if start > end:
            raise ValueError('unordered retained storage receipt')
        if merged and start <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(end, merged[-1][1]))
        else:
            merged.append((start, end))
    return Intervals(merged)


def receipts(events, begin, end):
    """Match accepted commands and owner collection by their single-owner FIFO."""
    pending = deque()
    pairs = []
    left = 0
    for e in sorted(events, key=lambda e: e['startNanos']):
        if e.get('failed'):
            raise ValueError('failed storage queue observation')
        if e['stage'].startswith('STORAGE_ENQUEUE_'):
            pending.append(e)
        elif e['stage'] == 'STORAGE_COMPLETE':
            if not pending:
                left += 1
                if e['startNanos'] >= begin:
                    raise ValueError('unmatched interior queue completion')
            else:
                accepted = pending.popleft()
                pairs.append((accepted, e['startNanos']))
    right = len(pending)
    pairs += [(e, end) for e in pending if e['startNanos'] < end]
    if not pairs:
        raise ValueError('missing queue receipt observations')
    return pairs, dict(leftCensoredCompletions=left, rightCensoredReceipts=right)


def replication(folder, summary, events, account):
    from normal_replication_analysis import peer_windows
    leader = summary['leader']
    writes = [e for e in events if e['type'] == 'io.hyperraft.WriteStage' and e.get('node') == leader]
    owners = {e['thread'] for e in writes if e['stage'] == 'RESERVED'}
    if len(owners) != 1:
        raise ValueError('missing single queue admission owner')
    owner = owners.pop()
    requests = {e['requestId']: e for e in events
                if e['type'] == 'io.hyperraft.AccountStage' and e['stage'] == 'REQUEST'}
    if len(requests) != summary['correlated']:
        raise ValueError('queue request coverage mismatch')
    begin = min(e['startNanos'] for e in requests.values())
    end = max(e['endNanos'] for e in requests.values())
    probes = [e for e in events if e['type'] == 'io.hyperraft.NormalWriteProbe']
    if any(e.get('failed') or e['stage'] in ['STORAGE_PROBE_FAILED', 'STORAGE_REJECTED'] for e in probes):
        raise ValueError('failed queue or retrieval probe')
    peer = [e for e in events if e['type'] == 'io.hyperraft.PeerReplicationProbe' and e['thread'] == owner]
    if not peer or any(e['stage'] == 'PROBE_FAILED' for e in peer):
        raise ValueError('missing peer window probe')
    pairs, boundary = receipts([e for e in probes if e['thread'] == owner and
        (e['stage'].startswith('STORAGE_ENQUEUE_') or e['stage'] == 'STORAGE_COMPLETE')], begin, end)
    for e in writes:
        e['startNanos'] = e['endNanos'] = e['atNanos']
    reserved = indexed([e for e in writes if e['stage'] == 'RESERVED'])
    durable = indexed([e for e in writes if e['stage'] == 'DURABLE'])
    sent = indexed([e for e in writes if e['stage'] == 'SENT'], first=True)
    bindings = {e['requestId']: e['firstIndex'] for e in events if e['type'] == 'io.hyperraft.AccountStage'
                and e['stage'] == 'BIND' and e['node'] == leader}
    observed = Counter()
    owner_return, collection_entry_races = [], []
    for accepted, collected in pairs:
        if accepted['stage'] != 'STORAGE_ENQUEUE_APPEND':
            continue
        for index in range(accepted['firstIndex'], accepted['lastIndex']+1):
            if index in bindings.values():
                observed[index] += 1
        if accepted['lastIndex'] in durable:
            delta = collected - durable[accepted['lastIndex']]['atNanos']
            (owner_return if delta >= 0 else collection_entry_races).append(abs(delta))
    if set(observed) != set(bindings.values()) or set(observed.values()) != {1}:
        raise ValueError('incomplete or duplicate queued append coverage')
    occupied = union([(max(begin, e['startNanos']), min(end, t)) for e,t in pairs
                      if e['startNanos'] < end and t > begin])
    waits = {key: [] for key in ['admissionAnyRetainedStorage', 'admissionOutsideRetainedStorage',
                                'preSendAnyRetainedStorage', 'preSendOutsideRetainedStorage']}
    for rid, request in requests.items():
        index = bindings[rid]
        for label,a,b in [('admission', request['startNanos'], reserved[index]['atNanos']),
                          ('preSend', reserved[index]['atNanos'], sent[index]['atNanos'])]:
            if a > b:
                raise ValueError('unordered queue request observation')
            overlap = occupied.overlap(a,b)
            waits[label+'AnyRetainedStorage'].append(overlap)
            waits[label+'OutsideRetainedStorage'].append(b-a-overlap)
    coverage = Counter((e['peer'], i) for e in peer if e['stage'] == 'PREPARE'
                       for i in range(e['firstIndex'], e['lastIndex']+1))
    if len(coverage) != 2*summary['correlated'] or set(coverage.values()) != {1}:
        raise ValueError('incomplete peer preparation coverage')
    tracked = {(e['peer'], i) for e in peer if e['stage'] == 'TRACK'
               for i in range(e['firstIndex'], e['lastIndex']+1) if i in observed}
    if len(tracked) != 2*summary['correlated']:
        raise ValueError('incomplete peer data-track coverage')
    return dict(storageModel='AUTONOMOUS_ORDERED_QUEUE', ownerThread=owner,
        count=summary['correlated'], storageSlots=None, storageBoundaryCoverage=boundary,
        acceptedQueueCommands=len(pairs), measuredAppendEntries=len(observed),
        waitIntersections={k: distribution(v) for k,v in waits.items()},
        appendIoEndToOwnerCollectionEntry=distribution(owner_return) if owner_return else None,
        collectionEntryBeforeAppendMarker=dict(count=len(collection_entry_races),
            markerLag=distribution(collection_entry_races) if collection_entry_races else None),
        peerWindows=peer_windows(peer, begin, end, account.get('replicationWindowRequested',1),
                                 account.get('replicationWindowRequested',1)*48*1024),
        acknowledgementOutcomes=dict(Counter(e['status'] for e in peer if e['stage']=='ACK' and begin<=e['atNanos']<=end)),
        semantics='Retained receipt lifetimes overlap. Their union partitions observed waits but is not exclusive causal blocking or physical I/O. No single-slot APPEND/COMMIT partition exists here. Disk completion and owner receipt consumption are separate; boundary races are recorded, not negative waits. Peer RTT includes follower storage and ACK handling.')
