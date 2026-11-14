"""Exact observed first-send windows; priority accounting is not exclusive causation."""
from bisect import bisect_right, bisect_left
from collections import Counter, defaultdict
from dataclasses import dataclass
import heapq
import json
from pathlib import Path

from normal_stage_analysis import indexed, unique, distribution


class Timeline:
    """Piecewise constant facts with explicit missing left-boundary state."""
    def __init__(self, points):
        ordered = sorted(points, key=lambda p: p[0])
        self.times, self.values = [], []
        for t, value in ordered:
            if self.times and t == self.times[-1]:
                self.values[-1] = value
            elif not self.values or value != self.values[-1]:
                self.times.append(t)
                self.values.append(value)

    def at(self, t):
        i = bisect_right(self.times, t)-1
        return self.values[i] if i >= 0 else None

    def cuts(self, a, b):
        return self.times[bisect_right(self.times,a):bisect_left(self.times,b)]


def activity(events):
    """Choose innermost relevant work by declared priority, preserving nesting."""
    points = defaultdict(list)
    for identity,e in enumerate(events):
        stage=e['stage']
        if stage=='H_PUBLICATION': priority,label=100,'PUBLICATION'
        elif stage in ('H_MEMORY','H_ACCEPTED_MEMORY','J_PREPARATION') or stage.endswith(('.tryNextInMemory','.next','.readBatch')):
            priority,label=90,'PREPARATION'
        elif stage.endswith('.advanceCommit'): priority,label=80,'COMMIT_CHECK'
        elif stage.endswith('ReplicaStorage.complete'): priority,label=70,'STORAGE_COMPLETION'
        elif stage.endswith('.drainAcknowledgement'): priority,label=60,'INBOX_ACK'
        elif stage.endswith('.drainAhead'): priority,label=60,'INBOX_APPEND'
        elif stage.endswith('.drainBatch'): priority,label=60,'INBOX_BATCH'
        elif stage.endswith('.heartbeat'): priority,label=50,'HEARTBEAT'
        elif stage=='H_PUMP': priority,label=40,'PUMP_OTHER'
        elif stage.endswith('AeronPeerDuty.poll'): priority,label=20,'NETWORK_INPUT'
        elif stage.endswith('AeronPeerDuty.drain'): priority,label=20,'NETWORK_OUTPUT'
        elif '.ReplicaSchedule.' in stage: priority,label=15,'READY_SCHEDULE'
        elif stage.endswith('ReplicaAgent.step'): priority,label=10,'OWNER_OTHER'
        elif stage.endswith('ReplicaRuntime.step'): priority,label=5,'OWNER_ENTRY'
        else: continue
        a,b=e['startNanos'],e['endNanos']
        if a>b: raise ValueError('unordered activity')
        if a==b: continue
        value=(label,e.get('peer',''),e.get('firstIndex',0),e.get('lastIndex',0))
        points[a].append((True,identity,priority,value));points[b].append((False,identity,priority,value))
    active=set();heap=[];output=[]
    for t, changes in sorted(points.items()):
        for begin,i,p,v in changes:
            if begin:
                active.add(i);heapq.heappush(heap,(-p,-t,i,v))
            else: active.discard(i)
        while heap and heap[0][2] not in active: heapq.heappop(heap)
        output.append((t,heap[0][3] if heap else None))
    return Timeline(output)


def initial_unknown(timeline, at):
    """Only the prefix before a later real observation is an initial unknown."""
    return bool(timeline.times and timeline.values[0] is not None and at < timeline.times[0])


def partition(a,b,index,peer,windows,queues,work,blockers=None,allow_initial_unknown=False):
    if a>b: raise ValueError('negative first-send window')
    cuts=sorted({a,b,*windows.cuts(a,b),*queues.cuts(a,b),*work.cuts(a,b),
                 *(blockers.cuts(a,b) if blockers else [])})
    totals=Counter(); overlaps=Counter()
    for lo,hi in zip(cuts,cuts[1:]):
        state=windows.at(lo);queued=queues.at(lo);doing=work.at(lo);dt=hi-lo
        if state is None and not (allow_initial_unknown and initial_unknown(windows,lo)):
            raise ValueError('missing window state at request boundary')
        if allow_initial_unknown:
            if queued is None and not initial_unknown(queues,lo):
                raise ValueError('missing send queue state at request boundary')
            overlaps['initialWindowStateUnknown' if state is None else 'windowStateObserved']+=dt
            overlaps['initialQueueStateUnknown' if queued is None else 'queueStateObserved']+=dt
        blocked=state is not None and not state[0] and state[1]<=index
        if blocked: overlaps['windowBlocked']+=dt
        if doing: overlaps['ownerActive']+=dt
        if queued: overlaps['sendQueued']+=dt
        if state is None:
            label='UNKNOWN_INITIAL_WINDOW_STATE'
        elif blocked:
            label = ('DEFERRED_ACK' if state[2] else
                     ((blockers.at(lo) or 'WINDOW_TRANSITION') if blockers else 'EARLIER_FLIGHT'))
            if label=='PREVIOUS_ACK_INBOX_WAIT':
                label += '_'+(doing[0] if doing else 'OUTSIDE_OWNER')
        elif doing:
            label,active_peer,first,last=doing
            if label in ('PREPARATION','PUBLICATION'):
                label=('CURRENT_' if active_peer==peer and first<=index<=last else 'OTHER_')+label
        else:
            if queued is None:
                if not allow_initial_unknown: raise ValueError('missing send queue state at request boundary')
                label='UNKNOWN_INITIAL_QUEUE_STATE'
            else:
                label='OUTSIDE_OWNER_QUEUED' if queued else 'OUTSIDE_OWNER_NOT_QUEUED'
        totals[label]+=dt
    if sum(totals.values())!=b-a: raise ValueError('non-exhaustive first-send partition')
    return dict(totals),dict(overlaps)


def peer_capacity_overlaps(a,b,index,selected,windows,allow_initial_unknown=False):
    """Distinguish a blocked selected peer from both peers lacking capacity."""
    cuts=sorted({a,b,*(t for timeline in windows.values() for t in timeline.cuts(a,b))})
    totals=Counter()
    for lo,hi in zip(cuts,cuts[1:]):
        states={peer:timeline.at(lo) for peer,timeline in windows.items()}
        missing=[peer for peer,state in states.items() if state is None]
        if missing:
            if not allow_initial_unknown or any(not initial_unknown(windows[peer],lo) for peer in missing):
                raise ValueError('missing alternative-peer window state')
            totals['initialPeerCapacityUnknown']+=hi-lo
            continue
        if allow_initial_unknown:totals['peerCapacityObserved']+=hi-lo
        if all(not state[0] and state[1]<=index for state in states.values()):
            totals['allPeerWindowsBlocked']+=hi-lo
        if any(peer!=selected and state[0] and state[1]<=index for peer,state in states.items()):
            totals['otherPeerHasCapacity']+=hi-lo
    return totals


def earlier_flights(events, owner, peers, audit=None, require_ack=False,
                    required_windows=None, allow_retry_unknown=False, allow_multi_flight=False):
    """Select explicit multi-flight reconstruction without changing historical W1 results."""
    analyse = _earlier_window_flights if allow_multi_flight else _earlier_single_flights
    return analyse(events, owner, peers, audit=audit, require_ack=require_ack,
                   required_windows=required_windows, allow_retry_unknown=allow_retry_unknown)


def _flight_evidence(events, owner, peers):
    """Index follower/ACK observations once, independently of the number of flights."""
    per_node = defaultdict(lambda: defaultdict(list))
    for e in events:
        if e['type']=='io.hyperraft.WriteStage' and e.get('node') in peers:
            per_node[e['node']][e['stage']].append(e)
    lookup={peer:{k:indexed(per_node[peer][k],first=True) for k in
        ('FOLLOWER_RECEIVED','IO_BEGIN','DURABLE','ACK_SENT')} for peer in peers}
    forces=defaultdict(list)
    for e in events:
        if e['type']=='io.hyperraft.DiagnosticSpan' and e['stage'] in (
                'FORCE_DATA','FORCE_METADATA','FORCE_DIRECTORY'):
            forces[(e['node'],e['thread'])].append(e)
    force_lookup={key:sorted(vals,key=lambda e:e['startNanos']) for key,vals in forces.items()}
    force_times={key:[e['startNanos'] for e in vals] for key,vals in force_lookup.items()}
    ack_markers=defaultdict(lambda:defaultdict(list))
    ack_stages=('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage',
                'io.hyperraft.runtime.replica.ReplicaInbox.receive','H_ACK_HANDLE')
    for e in events:
        if e['type']=='io.hyperraft.SendPathProbe' and e['stage'] in ack_stages:
            if (e['stage']=='H_ACK_HANDLE' and e['thread']==owner) or (e['stage']!='H_ACK_HANDLE' and e['allowed']):
                ack_markers[(e['peer'],e['requestId'])][e['stage']].append(e)
    return lookup,force_lookup,force_times,ack_markers,ack_stages


def _earlier_single_flights(events, owner, peers, audit=None, require_ack=False,
                           required_windows=None, allow_retry_unknown=False, _evidence=None):
    """Locate the prior RPC while it prevents a later request from sending.

    W1 only. Peer/request identity is exact; follower markers are associated by
    the last log index on that peer, checked against the RPC range. Ambiguous
    retries fail strict callers or retain an explicit UNKNOWN interval when
    requested; neither path selects a convenient follower attempt.
    """
    lookup,force_lookup,force_times,ack_markers,ack_stages = (
        _flight_evidence(events,owner,peers) if _evidence is None else _evidence)
    probes=sorted((e for e in events if e['type']=='io.hyperraft.PeerReplicationProbe'
        and e['thread']==owner),key=lambda e:e['atNanos'])
    pending={};retried=set();points=defaultdict(list)
    for e in probes:
        peer=e['peer'];key=(peer,e['requestId']);t=e['atNanos']
        if e['stage']=='TRACK' and e['lastIndex']>=e['firstIndex']:
            if any(p==peer for p,_ in pending):raise ValueError('earlier-flight split requires W1')
            pending[key]=e
        elif e['stage']=='RETRY' and key in pending:
            if required_windows is None and not allow_retry_unknown:
                raise ValueError('retry needs per-attempt follower identity before attribution')
            retried.add(key)
        elif e['stage']=='ACK' and e.get('status') in ('ADVANCED','DEFERRED') and key in pending:
            start=pending.pop(key);i=start['lastIndex'];f=lookup[peer]
            if required_windows is not None and not any(
                    a < t and start['atNanos'] < b for a,b in required_windows.get(peer,[])):
                # A flight after every measured first-send window cannot explain
                # waiting before those sends. Preserve requests, scope only attribution.
                retried.discard(key)
                continue
            if key in retried:
                if not allow_retry_unknown:
                    raise ValueError('retry needs per-attempt follower identity before attribution')
                points[peer].extend([(start['atNanos'],'PREVIOUS_RETRY_UNRESOLVED'),(t,None)])
                if audit is not None:
                    audit.append(dict(peer=peer,requestId=start['requestId'],
                        start=start['atNanos'],end=t,status='UNKNOWN_RETRY_ATTEMPT'))
                retried.discard(key)
                continue
            for stage in ('FOLLOWER_RECEIVED','IO_BEGIN','DURABLE','ACK_SENT'):
                marker=f[stage][i]
                if not marker['firstIndex'] <= start['firstIndex'] <= i <= marker['lastIndex']:
                    raise ValueError('follower marker does not cover the prior RPC range')
            follower=[f[k][i]['startNanos'] for k in
                ('FOLLOWER_RECEIVED','IO_BEGIN','DURABLE','ACK_SENT')]
            if follower!=sorted(follower) or follower[-1]>t or start['atNanos']>t:
                raise ValueError('unordered earlier-flight path')
            # The post-publication TRACK marker can follow early follower work.
            # Intersect that work with the observed window, without negative time.
            bounds=[start['atNanos']]+[max(start['atNanos'],x) for x in follower]+[t]
            labels=['PREVIOUS_OUTBOUND','PREVIOUS_FOLLOWER_QUEUE','PREVIOUS_FOLLOWER_IO',
                    'PREVIOUS_FOLLOWER_COMPLETION','PREVIOUS_ACK_RETURN']
            for begin,label in zip(bounds,labels):points[peer].append((begin,label))
            io=f['IO_BEGIN'][i];force_key=(peer,io['thread'])
            ts=force_times.get(force_key,[]);fs=force_lookup.get(force_key,[])
            spans=fs[bisect_left(ts,follower[1]):bisect_left(ts,follower[2])]
            if any(e['endNanos']>follower[2] for e in spans) or any(
                    a['endNanos']>b['startNanos'] for a,b in zip(spans,spans[1:])):
                raise ValueError('overlapping or out-of-I/O persistence force span')
            # Replace the coarse I/O label at exactly the same timestamp; do not
            # count nested force calls in addition to their enclosing I/O span.
            if bounds[2]<bounds[3]:
                points[peer].append((bounds[2],'PREVIOUS_FOLLOWER_IO_OTHER'))
            for e in spans:
                a,b=max(bounds[2],e['startNanos']),min(bounds[3],e['endNanos'])
                if a<b:
                    points[peer].append((a,'PREVIOUS_FOLLOWER_'+e['stage']))
                    if b<bounds[3]:
                        points[peer].append((b,'PREVIOUS_FOLLOWER_IO_OTHER'))
            if require_ack:
                phases=ack_markers[key]
                if any(len(phases[stage])!=1 for stage in ack_stages):
                    raise ValueError('missing or duplicate ACK delivery/admission/handling identity')
                arrival,inbox,handling=[phases[stage][0] for stage in ack_stages]
                internal=[arrival['startNanos'],inbox['startNanos'],inbox['endNanos'],handling['startNanos']]
                if internal!=sorted(internal) or internal[-1]>t:
                    raise ValueError('unordered ACK delivery/queue/handling')
                # ACK_SENT is after publication; receive can already have happened.
                # Intersect internal boundaries with this existing observed window.
                split=[bounds[4]]+[max(bounds[4],x) for x in internal]+[t]
                names=['PREVIOUS_ACK_BEFORE_RECEIVE','PREVIOUS_ACK_ADMISSION_WAIT',
                       'PREVIOUS_ACK_ADMISSION_WORK','PREVIOUS_ACK_INBOX_WAIT','PREVIOUS_ACK_PROCESSING']
                for begin,label in zip(split,names):points[peer].append((begin,label))
            points[peer].append((t,None))
            if audit is not None:
                audit.append(dict(peer=peer,requestId=start['requestId'],firstIndex=start['firstIndex'],
                    lastIndex=start['lastIndex'],start=start['atNanos'],end=t))
    return {peer:Timeline(points[peer]) for peer in peers}


@dataclass
class _TrackedFlight:
    track: dict
    retried: bool = False
    reused_range: bool = False


@dataclass(frozen=True)
class _FlightClosure:
    flight: _TrackedFlight
    event: dict
    reason: str | None = None
    terminal: bool = True


class _WindowFlights:
    """Reconstruct native per-peer retirement, separate from causal attribution.

    ACK.term is the owner's current term. Its ackMatch is raw, and must be capped
    at the matched request's last index before cumulative prefix retirement.
    IGNORED never retires a live request. Reset boundaries without a dedicated
    probe retain UNKNOWN spans, rather than leaving ghost flights forever.
    """
    def __init__(self):
        self.pending = {}
        self.closed = []
        self.term = None
        self.highest = {}

    def _retire(self, keys, event, reason=None):
        for key in keys:
            self.closed.append(_FlightClosure(self.pending.pop(key), event, reason))

    def observe(self, event):
        stage = event['stage']
        if stage not in ('TRACK', 'RETRY', 'ACK', 'PREPARE'):
            return
        term = event.get('term')
        if not isinstance(term, int) or term < 0:
            raise ValueError('multi-flight correlation requires an explicit nonnegative term')
        if self.term is not None and term < self.term:
            raise ValueError('owner term moved backwards in multi-flight recording')
        if self.term is not None and term > self.term:
            self._retire(list(self.pending), event, 'UNKNOWN_EPOCH_RESET')
        self.term = term
        if stage == 'PREPARE':
            return
        peer = event['peer']
        key = (peer, term, event['requestId'])
        if stage == 'TRACK':
            if event['lastIndex'] < event['firstIndex']:
                return  # Empty probes are control traffic, not data occupancy.
            if key in self.pending:
                raise ValueError('duplicate live TRACK identity; RETRY must reuse the existing flight')
            previous = [identity for identity in self.pending if identity[0] == peer]
            if previous and event['firstIndex'] != max(
                    self.pending[identity].track['lastIndex'] for identity in previous) + 1:
                # Native track requires contiguous flights. A new noncontiguous
                # range proves a reset happened, but supplies no earlier reset time.
                self._retire(previous, event, 'UNKNOWN_UNOBSERVED_WINDOW_RESET')
            reused = event['firstIndex'] <= self.highest.get(peer, -1)
            self.highest[peer] = max(event['lastIndex'], self.highest.get(peer, -1))
            self.pending[key] = _TrackedFlight(event, reused_range=reused)
            return
        if stage == 'RETRY':
            if key in self.pending:
                first = self.pending[key].track
                if (event.get('firstIndex'), event.get('lastIndex')) != (
                        first['firstIndex'], first['lastIndex']):
                    raise ValueError('retry changed its immutable request range')
                self.pending[key].retried = True
            return
        status = event.get('status')
        if status == 'IGNORED':
            return
        if status not in ('ADVANCED', 'DEFERRED', 'REWOUND'):
            raise ValueError('unsupported native acknowledgement status: ' + str(status))
        peer_keys = [identity for identity in self.pending if identity[0] == peer]
        if status == 'REWOUND':
            self._retire(peer_keys, event, 'UNKNOWN_REWOUND')
            return
        if key not in self.pending:
            if peer_keys:
                raise ValueError('successful ACK lacks its tracked request while peer data is pending')
            return  # A successful empty probe, or work preceding recording.
        matched = self.pending[key].track
        ack = event.get('ackMatch')
        if not isinstance(ack, int) or ack < matched['firstIndex'] - 1:
            raise ValueError('successful ACK has no valid match index')
        through = min(ack, matched['lastIndex'])
        if through < matched['lastIndex']:
            self._retire(peer_keys, event, 'UNKNOWN_PARTIAL_ACK_RESET')
            return
        for identity in peer_keys:
            if self.pending[identity].track['lastIndex'] <= through:
                reason = None if identity == key else 'UNKNOWN_CUMULATIVE_ACK'
                self._retire([identity], event, reason)

    def finish_observation(self, horizon):
        for flight in self.pending.values():
            if flight.track['atNanos'] < horizon:
                # Observation ends; the actual request is not claimed retired.
                self.closed.append(_FlightClosure(flight, {'atNanos': horizon},
                                                  'UNKNOWN_UNOBSERVED_RETIREMENT', False))


def _merge_flight_timelines(paths, peers, audit):
    """Partition wall time once; concurrent flights have no invented sole cause."""
    changes = {peer: defaultdict(list) for peer in peers}
    for identity, timeline in paths:
        for at, value in zip(timeline.times, timeline.values):
            changes[identity[0]][at].append((identity, value))
    result = {}
    for peer in peers:
        active = {}
        points = []
        previous = None
        for at, values in sorted(changes[peer].items()):
            if audit is not None and previous is not None and at > previous and len(active) > 1:
                audit.append(dict(peer=peer, start=previous, end=at,
                    status='MULTIPLE_EARLIER_FLIGHTS',
                    active=[dict(term=identity[1], requestId=identity[2], phase=phase)
                            for identity, phase in sorted(active.items())]))
            for identity, value in values:
                if value is None:
                    active.pop(identity, None)
                else:
                    active[identity] = value
            label = ('MULTIPLE_EARLIER_FLIGHTS' if len(active) > 1
                     else next(iter(active.values()), None))
            points.append((at, label))
            previous = at
        result[peer] = Timeline(points)
    return result


def _earlier_window_flights(events, owner, peers, audit=None, require_ack=False,
                           required_windows=None, allow_retry_unknown=False):
    """Opt-in multi-flight trace with exact retirement and bounded UNKNOWN causes.

    The recording must describe one Group and one protocol owner. No probe here
    carries Group identity; shared-owner multi-Group attribution is unsupported.
    """
    evidence = _flight_evidence(events, owner, peers)
    probes = sorted((event for event in events
                     if event['type'] == 'io.hyperraft.PeerReplicationProbe'
                     and event['thread'] == owner), key=lambda event: event['atNanos'])
    window = _WindowFlights()
    for event in probes:
        if event['stage'] == 'PROBE_FAILED':
            raise ValueError('peer replication probe failed; cannot replace missing evidence with UNKNOWN')
        if event.get('peer') in peers:
            window.observe(event)
    horizon = max((event.get('endNanos', event.get('atNanos', 0)) for event in events), default=0)
    if required_windows is not None:
        horizon = max(horizon, max((end for spans in required_windows.values()
                                  for _, end in spans), default=0))
    window.finish_observation(horizon)
    paths = []
    for closed in window.closed:
        start = closed.flight.track
        end = closed.event['atNanos']
        peer = start['peer']
        if required_windows is not None and not any(
                begin < end and start['atNanos'] < finish
                for begin, finish in required_windows.get(peer, [])):
            continue
        if end < start['atNanos']:
            raise ValueError('retirement precedes tracking')
        reason = closed.reason
        if reason is None and closed.flight.reused_range:
            # Follower markers have index ranges but no term/request identity.
            # A rewind/epoch may repeat those indexes with another payload.
            reason = 'UNKNOWN_REUSED_LOG_RANGE'
        if closed.flight.retried:
            if not allow_retry_unknown:
                raise ValueError('retry needs per-attempt follower identity before attribution')
            reason = 'PREVIOUS_RETRY_UNRESOLVED'
        if reason is not None:
            path = Timeline([(start['atNanos'], reason), (end, None)])
        else:
            # Reuse the verified W1 phase splitter only for the one flight whose
            # own ACK identity closed it. Shared indexes avoid rescanning JFR.
            path = _earlier_single_flights([start, closed.event], owner, {peer},
                    require_ack=require_ack, _evidence=evidence)[peer]
        identity = (peer, start['term'], start['requestId'])
        paths.append((identity, path))
        if audit is not None:
            reset_bound = closed.reason in ('UNKNOWN_EPOCH_RESET', 'UNKNOWN_UNOBSERVED_WINDOW_RESET')
            observed_ack = closed.event.get('stage') == 'ACK' and not reset_bound
            audit.append(dict(peer=peer, term=start['term'], requestId=start['requestId'],
                firstIndex=start['firstIndex'], lastIndex=start['lastIndex'], start=start['atNanos'], end=end,
                status=reason or 'OBSERVED_ACK_PATH', terminal=closed.terminal,
                retiredByRequestId=closed.event.get('requestId') if observed_ack else None,
                ackMatch=closed.event.get('ackMatch') if observed_ack else None,
                boundaryKind=('OBSERVATION_END' if not closed.terminal else
                              'RESET_UPPER_BOUND' if reset_bound else 'ACK_OBSERVED'),
                endObservationStage=closed.event.get('stage'),
                retirementReason=closed.reason, retried=closed.flight.retried))
    return _merge_flight_timelines(paths, peers, audit)



def pair_publications(markers, publications):
    """Pair non-reentrant calls by thread/range and occurrence, never proximity."""
    groups=defaultdict(lambda:[[],[]])
    for side,events in enumerate((markers,publications)):
        for e in events:
            groups[(e['thread'],e['firstIndex'],e['lastIndex'])][side].append(e)
    result={}
    for markers,calls in groups.values():
        markers.sort(key=lambda e:e['startNanos']);calls.sort(key=lambda e:e['startNanos'])
        if len(markers)!=len(calls):raise ValueError('publication/marker occurrence mismatch')
        if any(a['endNanos']>b['startNanos'] for a,b in zip(calls,calls[1:])):
            raise ValueError('nested publication identity is ambiguous')
        for marker,call in zip(markers,calls):result[id(marker)]=call
    return result


def read(folder, require_ack=False, allow_retry_unknown=False, allow_multi_flight=False,
         allow_initial_unknown=False):
    folder=Path(folder)
    metadata=json.loads((folder/'stages.jfr.metadata.json').read_text())
    if metadata.get('exportTruncated') is not False: raise ValueError('truncated deep recording')
    stage=json.loads((folder/'stage-summary.json').read_text());engine=stage['engine'];leader=stage['leader']
    with (folder/'stages.jfr.jsonl').open() as source:
        events=[json.loads(line) for line in source]
    if allow_multi_flight:
        groups={event.get('group') for event in events
                if event['type']=='io.hyperraft.WriteStage' and event.get('group')}
        if len(groups)>1:
            raise ValueError('multi-flight probes cannot correlate a shared owner across multiple Groups')
    deep=[e for e in events if e['type']=='io.hyperraft.SendPathProbe']
    if not deep or any(e.get('failed') for e in deep): raise ValueError('missing or failed deep observations')
    ev=defaultdict(list)
    for e in events:
        if e['type']=='io.hyperraft.WriteStage':e['startNanos']=e['endNanos']=e['atNanos']
        if e.get('node')==leader and e['type'] in ('io.hyperraft.WriteStage','io.hyperraft.AccountStage'):
            ev[e['stage']].append(e)
    binds=unique(ev['BIND'],'requestId')
    if len(binds)!=stage['correlated']:raise ValueError('missing requests')
    accepted=indexed(ev['RESERVED']) if engine=='HYPERRAFT' else unique(ev['ACCEPT'],'requestId')
    sent=indexed(ev['SENT' if engine=='HYPERRAFT' else 'SEND'],first=True)
    durable=indexed(ev['DURABLE' if engine=='HYPERRAFT' else 'IO'])
    rows=[]
    if engine=='HYPERRAFT':
        owners={e['thread'] for e in ev['RESERVED']}
        if len(owners)!=1:raise ValueError('ambiguous owner')
        owner=owners.pop();own=[e for e in deep if e['thread']==owner]
        if not any(e['stage']=='io.hyperraft.runtime.replica.ReplicaRuntime.step' for e in own):
            raise ValueError('missing protocol entry boundary')
        work=activity(own)
        peers={e['peer'] for e in own if e['stage']=='WINDOW'}
        if len(peers)!=2:raise ValueError('missing effective peers')
        windows={p:Timeline([(e['endNanos'],(e['allowed'],e['nextIndex'],e['deferred']))
            for e in own if e['stage']=='WINDOW' and e['peer']==p]) for p in peers}
        queues={p:Timeline([(e['endNanos'],e['allowed']) for e in own
            if e['stage']=='QUEUE_STATE' and e['peer']==p]) for p in peers}
        if allow_initial_unknown and any(not timeline.times for timeline in queues.values()):
            raise ValueError('missing send queue observations for effective peer')
        # Actual readyForAppend results independently check snapshot logic.
        gate_checks=0
        for e in own:
            if e['stage']=='GATE_APPEND':
                state=windows[e['peer']].at(e['startNanos'])
                if state is not None:
                    if state[0]!=e['allowed']:raise ValueError('window snapshot disagrees with actual gate')
                    gate_checks+=1
        if gate_checks == 0:raise ValueError('no independent window gate checks')
        pubs=[e for e in own if e['stage']=='H_PUBLICATION' and e['lastIndex']>=e['firstIndex']]
        by_index=defaultdict(list)
        for p in pubs:
            for i in range(p['firstIndex'],p['lastIndex']+1):by_index[i].append(p)
        observations=[];required_windows=defaultdict(list)
        for rid,bind in sorted(binds.items()):
            i=bind['firstIndex'];a=accepted[i]['startNanos'];d=durable[i]['endNanos'];s=sent[i]['startNanos']
            preceding=[e for e in by_index[i] if e['endNanos']<=s]
            if not preceding:raise ValueError('no same-owner publication before first SENT')
            pub=max(preceding,key=lambda e:e['endNanos']);peer=pub['peer']
            if pub['firstIndex']!=sent[i]['firstIndex'] or pub['lastIndex']!=sent[i]['lastIndex']:
                raise ValueError('publication range differs from SENT')
            start=min(s,max(a,d))
            observations.append((rid,i,a,d,s,peer,start))
            if start<s:
                required_windows[peer].append((start,s))
        flight_audit=[] if allow_multi_flight else None
        blockers=earlier_flights(events,owner,peers,audit=flight_audit,require_ack=require_ack,
            required_windows=required_windows,allow_retry_unknown=allow_retry_unknown,
            allow_multi_flight=allow_multi_flight)
        for rid,i,a,d,s,peer,start in observations:
            parts,overlaps=partition(start,s,i,peer,windows[peer],queues[peer],work,blockers[peer],
                                    allow_initial_unknown=allow_initial_unknown)
            overlaps.update(peer_capacity_overlaps(start,s,i,peer,windows,
                                                   allow_initial_unknown=allow_initial_unknown))
            rows.append(dict(requestId=rid,index=i,peer=peer,accepted=a,durable=d,sent=s,
                preSend=s-a,postDurable=s-start,sentBeforeDurable=s<d,parts=parts,overlaps=overlaps))
        result=dict(engine=engine,count=len(rows),rows=rows,gateChecks=gate_checks,
                    observedEvents=len(deep),owner=owner)
        if allow_multi_flight:
            result['flightAudit']=flight_audit
        if allow_initial_unknown:
            coverage=Counter()
            for row in rows:
                coverage['requestWindowNanos']+=row['postDurable']
                for key in ('windowStateObserved','initialWindowStateUnknown','queueStateObserved',
                            'initialQueueStateUnknown','peerCapacityObserved','initialPeerCapacityUnknown'):
                    coverage[key+'Nanos']+=row['overlaps'].get(key,0)
            for observed,unknown in (('windowStateObserved','initialWindowStateUnknown'),
                                     ('queueStateObserved','initialQueueStateUnknown'),
                                     ('peerCapacityObserved','initialPeerCapacityUnknown')):
                if coverage[observed+'Nanos']+coverage[unknown+'Nanos']!=coverage['requestWindowNanos']:
                    raise ValueError('non-exhaustive initial observation coverage')
            result['observationCoverage']=dict(coverage,
                firstWindowObservationNanos={p:windows[p].times[0] for p in sorted(peers)},
                firstQueueObservationNanos={p:queues[p].times[0] for p in sorted(peers)},
                scope='Sum of per-request wait intersections; observation domains overlap and are not additive')
        return result
    # JRaft has no protocol-owner loop equivalent. Decompose the same time window
    # by actual send-preparation/read spans on the first publisher's thread.
    pubs=[e for e in deep if e['stage']=='J_PUBLICATION' and e['node']==leader and e['lastIndex']>=e['firstIndex']]
    prep=[e for e in deep if e['stage']=='J_PREPARATION' and e['node']==leader]
    publication_by_marker=pair_publications(ev['SEND'],pubs)
    for rid,bind in sorted(binds.items()):
        i=bind['firstIndex'];a=accepted[rid]['startNanos'];d=durable[i]['endNanos'];se=sent[i];s=se['startNanos']
        pub=publication_by_marker[id(se)]
        # Separate entry advice may run in either order. Occurrence pairing on
        # the same thread/range plus a shared enclosing call identifies the peer.
        candidates=[e for e in prep if e['peer']==pub['peer'] and e['thread']==pub['thread']
                    and e['startNanos']<=min(s,pub['startNanos'])<=max(s,pub['endNanos'])<=e['endNanos']]
        if len(candidates)!=1:raise ValueError('ambiguous JRaft preparation')
        call=candidates[0];start=min(s,max(a,d))
        p=max(0,min(s,call['endNanos'])-max(start,call['startNanos']))
        rows.append(dict(requestId=rid,index=i,peer=pub['peer'],accepted=a,durable=d,sent=s,
            preSend=s-a,postDurable=s-start,sentBeforeDurable=s<d,
            parts={'J_SEND_PREPARATION':p,'J_BEFORE_PREPARATION':s-start-p},overlaps={}))
    return dict(engine=engine,count=len(rows),rows=rows,observedEvents=len(deep))


def summarize(samples):
    rows=[r for s in samples for r in s['rows']]
    keys=sorted({k for r in rows for k in r['parts']})
    return dict(count=len(rows),sentBeforeDurable=sum(r['sentBeforeDurable'] for r in rows),
        preSend=distribution([r['preSend'] for r in rows]),
        postDurable=distribution([r['postDurable'] for r in rows]),
        parts={k:distribution([r['parts'].get(k,0) for r in rows]) for k in keys},
        overlaps={k:distribution([r['overlaps'].get(k,0) for r in rows])
                  for k in sorted({k for r in rows for k in r['overlaps']})})


if __name__=='__main__':
    import argparse
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--folder',type=Path,required=True)
    a=p.parse_args();result=read(a.folder)
    print(json.dumps(summarize([result]),indent=2))
