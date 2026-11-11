"""Exact observed first-send windows; priority accounting is not exclusive causation."""
from bisect import bisect_right, bisect_left
from collections import Counter, defaultdict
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


def partition(a,b,index,peer,windows,queues,work,blockers=None):
    if a>b: raise ValueError('negative first-send window')
    cuts=sorted({a,b,*windows.cuts(a,b),*queues.cuts(a,b),*work.cuts(a,b),
                 *(blockers.cuts(a,b) if blockers else [])})
    totals=Counter(); overlaps=Counter()
    for lo,hi in zip(cuts,cuts[1:]):
        state=windows.at(lo);queued=queues.at(lo);doing=work.at(lo);dt=hi-lo
        if state is None: raise ValueError('missing window state at request boundary')
        allowed,next_index,deferred=state
        blocked=not allowed and next_index<=index
        if blocked: overlaps['windowBlocked']+=dt
        if doing: overlaps['ownerActive']+=dt
        if queued: overlaps['sendQueued']+=dt
        if blocked:
            label = ('DEFERRED_ACK' if deferred else
                     ((blockers.at(lo) or 'WINDOW_TRANSITION') if blockers else 'EARLIER_FLIGHT'))
            if label=='PREVIOUS_ACK_INBOX_WAIT':
                label += '_'+(doing[0] if doing else 'OUTSIDE_OWNER')
        elif doing:
            label,active_peer,first,last=doing
            if label in ('PREPARATION','PUBLICATION'):
                label=('CURRENT_' if active_peer==peer and first<=index<=last else 'OTHER_')+label
        else:
            if queued is None: raise ValueError('missing send queue state at request boundary')
            label='OUTSIDE_OWNER_QUEUED' if queued else 'OUTSIDE_OWNER_NOT_QUEUED'
        totals[label]+=dt
    if sum(totals.values())!=b-a: raise ValueError('non-exhaustive first-send partition')
    return dict(totals),dict(overlaps)


def peer_capacity_overlaps(a,b,index,selected,windows):
    """Distinguish a blocked selected peer from both peers lacking capacity."""
    cuts=sorted({a,b,*(t for timeline in windows.values() for t in timeline.cuts(a,b))})
    totals=Counter()
    for lo,hi in zip(cuts,cuts[1:]):
        states={peer:timeline.at(lo) for peer,timeline in windows.items()}
        if any(state is None for state in states.values()):raise ValueError('missing alternative-peer window state')
        if all(not state[0] and state[1]<=index for state in states.values()):
            totals['allPeerWindowsBlocked']+=hi-lo
        if any(peer!=selected and state[0] and state[1]<=index for peer,state in states.items()):
            totals['otherPeerHasCapacity']+=hi-lo
    return totals


def earlier_flights(events, owner, peers, audit=None, require_ack=False,
                    required_windows=None, allow_retry_unknown=False):
    """Locate the prior RPC while it prevents a later request from sending.

    W1 only. Peer/request identity is exact; follower markers are associated by
    the last log index on that peer, checked against the RPC range. Ambiguous
    retries fail strict callers or retain an explicit UNKNOWN interval when
    requested; neither path selects a convenient follower attempt.
    """
    per_node = defaultdict(lambda: defaultdict(list))
    for e in events:
        if e['type']=='io.hyperraft.WriteStage' and e.get('node') in peers:
            per_node[e['node']][e['stage']].append(e)
    lookup={peer:{k:indexed(per_node[peer][k],first=True) for k in
        ('FOLLOWER_RECEIVED','IO_BEGIN','DURABLE','ACK_SENT')} for peer in peers}
    probes=sorted((e for e in events if e['type']=='io.hyperraft.PeerReplicationProbe'
        and e['thread']==owner),key=lambda e:e['atNanos'])
    forces=defaultdict(list)
    for e in events:
        if e['type']=='io.hyperraft.DiagnosticSpan' and e['stage'] in (
                'FORCE_DATA','FORCE_METADATA','FORCE_DIRECTORY'):
            forces[(e['node'],e['thread'])].append(e)
    force_lookup={key:(sorted(vals,key=lambda e:e['startNanos'])) for key,vals in forces.items()}
    force_times={key:[e['startNanos'] for e in vals] for key,vals in force_lookup.items()}
    ack_markers=defaultdict(lambda:defaultdict(list))
    ack_stages=('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage',
                'io.hyperraft.runtime.replica.ReplicaInbox.receive','H_ACK_HANDLE')
    for e in events:
        if e['type']=='io.hyperraft.SendPathProbe' and e['stage'] in ack_stages:
            if (e['stage']=='H_ACK_HANDLE' and e['thread']==owner) or (e['stage']!='H_ACK_HANDLE' and e['allowed']):
                ack_markers[(e['peer'],e['requestId'])][e['stage']].append(e)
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


def read(folder, require_ack=False, allow_retry_unknown=False):
    folder=Path(folder)
    metadata=json.loads((folder/'stages.jfr.metadata.json').read_text())
    if metadata.get('exportTruncated') is not False: raise ValueError('truncated deep recording')
    stage=json.loads((folder/'stage-summary.json').read_text());engine=stage['engine'];leader=stage['leader']
    events=[json.loads(line) for line in (folder/'stages.jfr.jsonl').open()]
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
        blockers=earlier_flights(events,owner,peers,require_ack=require_ack,
            required_windows=required_windows,allow_retry_unknown=allow_retry_unknown)
        for rid,i,a,d,s,peer,start in observations:
            parts,overlaps=partition(start,s,i,peer,windows[peer],queues[peer],work,blockers[peer])
            overlaps.update(peer_capacity_overlaps(start,s,i,peer,windows))
            rows.append(dict(requestId=rid,index=i,peer=peer,accepted=a,durable=d,sent=s,
                preSend=s-a,postDurable=s-start,sentBeforeDurable=s<d,parts=parts,overlaps=overlaps))
        return dict(engine=engine,count=len(rows),rows=rows,gateChecks=gate_checks,
                    observedEvents=len(deep),owner=owner)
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
