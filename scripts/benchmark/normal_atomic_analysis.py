"""Same-thread interval trees below the unchanged twelve first-write positions.

Leaf self time is measured wall time after subtracting instrumented children. It
still includes unobserved callees, JVM and observer overhead; never label it pure
CPU. JVM overlaps are a separate, approximate-clock evidence layer, not summands.
"""
from collections import defaultdict
from datetime import datetime, timezone
import json
from pathlib import Path
import statistics

from normal_single_analysis import one
from normal_stage_analysis import trace_rows
from normal_commit_observation import observe as commit_observation


def trees(events):
    per_thread=defaultdict(list)
    for e in events:
        if e['endNanos']<e['startNanos'] or e.get('failed'):
            raise ValueError('invalid atomic call')
        per_thread[e['thread']].append(dict(e,children=[]))
    result={}
    for thread,calls in per_thread.items():
        stack=[]
        for i,c in enumerate(sorted(calls,key=lambda c:(c['startNanos'],-c['endNanos']))):
            while stack and c['startNanos']>=stack[-1]['endNanos']:
                stack.pop()
            if stack and c['endNanos']>stack[-1]['endNanos']:
                raise ValueError('crossed synchronous calls on one thread')
            c['depth']=len(stack);c['callId']=i
            if stack:stack[-1]['children'].append(c)
            stack.append(c)
        result[thread]=calls
    return result


def partition(calls,start,end):
    """Exclusive deepest-method intervals plus explicit uninstrumented gaps."""
    if start>end:raise ValueError('negative parent')
    selected=[c for c in calls if c['startNanos']<end and c['endNanos']>start]
    cuts=sorted({start,end,*[max(start,min(end,c[k])) for c in selected for k in ('startNanos','endNanos')]})
    totals=defaultdict(int)
    for a,b in zip(cuts,cuts[1:]):
        active=[c for c in selected if c['startNanos']<=a and c['endNanos']>=b]
        deepest=max(active,key=lambda c:c['depth']) if active else None
        totals[deepest['method'] if deepest else 'UNOBSERVED']+=b-a
    if sum(totals.values())!=end-start:raise ValueError('leaf partition does not close')
    return dict(totals)


def epoch_nanos(value):
    date,fraction=(value[:-1].split('.')+[''])[:2] if '.' in value else (value[:-1],'')
    seconds=int(datetime.fromisoformat(date).replace(tzinfo=timezone.utc).timestamp())
    return seconds*1_000_000_000+int(fraction.ljust(9,'0'))


def analyze(folder,parent):
    folder=Path(folder)
    receipt=json.loads((folder/'single.json').read_text())
    if receipt.get('atomicProbeProfile') is not True:raise ValueError('atomic profile missing')
    rows=trace_rows(folder)
    def identity(e):
        if e.get('threadId',-1)<0 and e.get('thread'):
            raise ValueError('unique thread identity missing')
        e['thread']=(e.get('thread') or '')+'#'+str(e.get('threadId',-1))
        return e
    rows=[identity(e) for e in rows]
    request=one([e for e in rows if e['stage']=='REQUEST'],'request')
    start,end=request['startNanos'],request['endNanos'];leader=parent['leader'];idx=parent['index']
    def event(node,stage,first=False):
        found=[e for e in rows if e['node']==node and e['stage']==stage and
               (e.get('requestId')==1 or e.get('firstIndex',0)<=idx<=e.get('lastIndex',0))]
        return min(found,key=lambda e:e['startNanos']) if first else one(found,node+':'+stage)
    def pt(stage):return event(leader,stage)['startNanos']
    h=parent['engine']=='HYPERRAFT'
    accepted=pt('RESERVED' if h else 'ACCEPT')
    owner=event(leader,'RESERVED' if h else 'ACCEPT')['thread']
    compute=event(leader,'COMPUTE');install=event(leader,'INSTALL')
    last=max([end]+[start+f['end'] for f in parent['followers'].values()])
    events=[]
    for line in (folder/'stages.jfr.jsonl').open():
        e=json.loads(line)
        if e['type']=='io.hyperraft.AtomicWriteProbe':
            if e['endNanos']>=start and e['startNanos']<=last:events.append(identity(e))
        elif e['type'].startswith('jdk.') or e['type']=='io.hyperraft.DiagnosticSpan':events.append(identity(e))
    atomic=[e for e in events if e['type']=='io.hyperraft.AtomicWriteProbe']
    tree=trees(atomic)
    measured=[e for e in atomic if start<=e['startNanos']<end]
    required=['io.hyperraft.benchmark.account.AccountComputation.prepare',
              'io.hyperraft.benchmark.account.AccountCodec.encode']
    required+=['io.hyperraft.runtime.replica.LeaderLogReservations.reserve','io.hyperraft.storage.file.DurableFileIo$1.force'] if h else ['com.alipay.sofa.jraft.core.NodeImpl.apply','org.rocksdb.RocksDB.write']
    for method in required:
        if not any(e['method']==method for e in measured):raise ValueError('missing measured leaf '+method)
    regions=[]
    def region(id,a,b,thread,kind='METHODS',additive=True):
        if a>b:raise ValueError('unordered region '+id)
        calls=tree.get(thread,[]) if kind=='METHODS' else []
        costs=partition(calls,a,b)
        complete=[]
        for c in calls:
            if a<=c['startNanos']<=c['endNanos']<=b:
                children=c['children'];wall=c['endNanos']-c['startNanos']
                complete.append(dict(method=c['method'],descriptor=c['descriptor'],thread=thread,
                    begin=c['startNanos']-start,end=c['endNanos']-start,inclusiveNanos=wall,
                    selfNanos=wall-sum(x['endNanos']-x['startNanos'] for x in children),
                    cpuNanos=c['cpuNanos'],depth=c['depth']))
        regions.append(dict(id=id,begin=a-start,end=b-start,durationNanos=b-a,thread=thread,
                            kind=kind,additiveToParent=additive,selfByMethod=costs,completeCalls=complete))
    if h:
        p=[start]+[one([e for e in rows if e['stage']==k],k)['startNanos'] for k in
                   ('SERVER_SUBMIT','MAILBOX_OFFER','MAILBOX_DRAIN')]+[accepted]
        for i in range(4):region('1.'+str(i+1),p[i],p[i+1],request['thread'] if i<2 else owner,
                                  'HANDOFF' if i==2 else 'METHODS')
    else:
        call=one([e for e in measured if e['method']=='com.alipay.sofa.jraft.core.NodeImpl.apply'],'J apply')
        cut=min(accepted,call['endNanos'])
        region('1.1',start,cut,request['thread']);region('1.2',cut,accepted,owner)
    region('3.1',compute['startNanos'],compute['endNanos'],compute['thread'])
    region('4.1',install['startNanos'],install['endNanos'],install['thread'])
    if h:
        applied=pt('APPLIED');region('5.1',install['endNanos'],applied,install['thread'])
        publications=[e for e in events if e.get('stage')=='WRITE_RESULT_PUBLISHED'
                      and e.get('firstIndex')==idx and applied<=e['startNanos']<=end]
        if publications:
            published=one(publications,'result publication')
            response=one([e for e in events if e.get('stage')=='SERVER_RESPONSE'
                          and e.get('requestId')==1 and applied<=e['startNanos']<=end], 'response decision')
            delivery=one([e for e in events if e.get('stage')=='WRITE_RESULT_DELIVER'
                          and e.get('requestId')==1 and applied<=e['startNanos']<=end], 'result delivery')
            region('5.2',applied,published['startNanos'],install['thread'])
            consumed=[e for e in atomic if e['method']=='io.hyperraft.server.write.WriteNotice.consumed'
                      and e['thread']==response['thread'] and start<=e['startNanos']<=response['startNanos']]
            if not consumed:raise ValueError('missing result notice consumption')
            # An append-completion notice may already be executing when Apply
            # publishes. Clip only that observed overlap; do not invent a wait.
            pickup=max(published['startNanos'],max(e['startNanos'] for e in consumed))
            region('5.3',published['startNanos'],pickup,'','HANDOFF')
            region('5.4',pickup,response['startNanos'],response['thread'])
            region('5.5',response['startNanos'],delivery['startNanos'],response['thread'])
            region('5.6',delivery['startNanos'],end,event(leader,'BIND')['thread'])
        else:
            region('5.2',applied,end,request['thread'])
    else:region('5.1',install['endNanos'],end,install['thread'])
    io=event(leader,'IO_BEGIN' if h else 'IO');durable=pt('DURABLE') if h else io['endNanos']
    region('6.1',accepted,io['startNanos'],owner)
    region('7.1',io['startNanos'],durable,io['thread'])
    sent=start+parent['milestonesNanos']['sent'];ack=start+parent['milestonesNanos']['ack'];commit=start+parent['milestonesNanos']['commit']
    region('9.1',accepted,sent,owner);region('9.2',sent,ack,'','HANDOFF')
    region('9.3',ack,commit,owner)
    if h:
        f=parent['followers'][parent['ackPeer']];fp=parent['ackPeer']
        fio=event(fp,'IO_BEGIN')
        vals=[sent]+[max(sent,start+f[k]) for k in ('received','begin','end','ackSent')]+[ack]
        for i in range(5):region('8.'+str(i+1),vals[i],vals[i+1],fio['thread'] if i==2 else '',
                                 'METHODS' if i==2 else 'HANDOFF')
        cb=event(leader,'COMMIT_IO_BEGIN');ce=pt('COMMIT_DURABLE');committed=pt('COMMITTED')
        commit_view=commit_observation([commit,cb['startNanos'],ce,committed],compute['startNanos'])
        region('10.1',commit,cb['startNanos'],owner)
        region('11.1',cb['startNanos'],ce,cb['thread'])
        for identifier,key,thread in [('12.3','ownerPickup',owner),('12.4','applyHandoff',compute['thread'])]:
            begin,finish=commit_view['intervalsNanos'][key]
            region(identifier,begin,finish,thread)
        if commit_view['durableMarkerAfterApply']:
            # Full 11.1 remains the original service span, even when its marker
            # arrives after Apply. This alternative overlap belongs only to 12.
            begin,finish=commit_view['intervalsNanos']['persistence']
            region('12.2',begin,finish,cb['thread'])
            regions[-1]['meaning']='execution/publication observation window; actual force/publication split UNKNOWN'
    else:
        region('8.1',sent,ack,'','HANDOFF')
        region('12.1',commit,compute['startNanos'],compute['thread'])
    for n,(peer,f) in enumerate(parent['followers'].items(),1):
        fio=event(peer,'IO_BEGIN' if h else 'IO')
        region('8.F'+str(n),start+f['begin'],start+f['end'],fio['thread'],additive=False)
    # Keep complete call trees independent of overlapping position views.
    calls=[]
    for thread,values in tree.items():
        for c in values:
            if start<=c['startNanos']<=c['endNanos']<=end:
                calls.append(dict(method=c['method'],descriptor=c['descriptor'],thread=thread,
                    begin=c['startNanos']-start,end=c['endNanos']-start,depth=c['depth'],
                    inclusiveNanos=c['endNanos']-c['startNanos'],cpuNanos=c['cpuNanos'],
                    selfNanos=c['endNanos']-c['startNanos']-sum(x['endNanos']-x['startNanos'] for x in c['children'])))
    offsets=[epoch_nanos(e['time'])-e['startNanos'] for e in measured]
    offset=int(statistics.median(offsets));deviations=sorted(abs(o-offset) for o in offsets)
    uncertainty=deviations[int((len(deviations)-1)*.95)]
    jvm=[]
    for e in events:
        if not e['type'].startswith('jdk.'):continue
        a=epoch_nanos(e['time'])-offset;b=a+e['durationNanos']
        if a<end and b>start:
            jvm.append(dict(type=e['type'],thread=e['thread'],begin=a-start,end=b-start,
                            overlapNanos=min(end,b)-max(start,a),loadedClass=e.get('loadedClass'),
                            monitorClass=e.get('monitorClass'),parkedClass=e.get('parkedClass'),
                            stack=e.get('stack',[])))
    # Bounds and old parent identities remain invariant, even with extra observers.
    for position,key in [(1,'admission'),(3,'compute'),(4,'install'),(5,'delivery'),(6,'storage_queue'),
                         (7,'storage_io'),(8,'replication'),(9,'commit_ready')]:
        total=sum(r['durationNanos'] for r in regions if r['id'].startswith(str(position)+'.') and r['additiveToParent'])
        if total!=parent['stages'][key]:raise ValueError('parent mismatch '+str(position))
    if h:
        for identifier,key in [('10.1','commit_queue'),('11.1','commit_io')]:
            if one([r for r in regions if r['id']==identifier],identifier)['durationNanos'] != parent['stages'][key]:
                raise ValueError('parent mismatch '+identifier)
        commit_regions=('10.1','12.2' if commit_view['durableMarkerAfterApply'] else '11.1','12.3','12.4')
        total=sum(r['durationNanos'] for r in regions if r['id'] in commit_regions)
        commit_view['atomicParent12Regions']=list(commit_regions)
    else:total=one([r for r in regions if r['id']=='12.1'],'12')['durationNanos']
    if total!=parent['stages']['apply_dispatch']:raise ValueError('parent mismatch 12')
    result = dict(status='COMPLETE',regions=regions,calls=calls,jvmOverlaps=jvm,
                epochOffsetNanos=offset,clockAlignmentP95DeviationNanos=uncertainty,
                interpretation='deepest observed method self wall plus explicit UNOBSERVED; CPU for complete calls only')
    if h:
        result['commitApplyObservation'] = commit_view
        from normal_admission_analysis import correlate as admission_boundaries
        result['admissionBoundaries'] = admission_boundaries(rows, [dict(
            requestId=request['requestId'], index=idx, startNanos=start, stages=parent['stages'])])
    return result
