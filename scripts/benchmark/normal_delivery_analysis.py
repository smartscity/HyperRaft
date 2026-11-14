"""Explicit, exclusive operation and method views; neither view is CPU-atomic."""
import json
from pathlib import Path
from normal_atomic_analysis import epoch_nanos,trees
from normal_stage_analysis import trace_rows

OPERATIONS=('WRITE_RESULT_RESERVE','WRITE_RETIRE_DEADLINE','WRITE_RETIRE_CLOSE',
 'WRITE_RETIRE_CREDIT','WRITE_RETIRE_QUEUE_METRIC','WRITE_RETIRE_CLIENT_METRIC',
 'WRITE_RETIRE_DELIVERY_CREATE','WRITE_RETIRE_DELIVERY_ENQUEUE')
STARTUP_TYPES=('io.hyperraft.runtime.state.ApplyResultNotification',
 'io.hyperraft.runtime.state.WriteApplication$State',
 'io.hyperraft.server.write.WriteCompletionTracker$1',
 'io.hyperraft.observability.metric.ClientObservation')
OPTIONAL_STARTUP_TYPES=('java.util.function.LongUnaryOperator',)


def qualify_startup(loads,tolerance):
    """Require owned types; JDK types may predate recording, but cannot load late."""
    if not isinstance(tolerance, int) or isinstance(tolerance, bool) or tolerance < 0:
        raise ValueError('invalid startup clock-alignment tolerance')
    for name in STARTUP_TYPES+OPTIONAL_STARTUP_TYPES:
        found=[e for e in loads if e['name']==name]
        if name in STARTUP_TYPES and not found:
            raise ValueError('MISSING startup class-load evidence: '+name+
                             '; strict qualification requires a fresh JVM recording, not assumed prior loading')
        for event in found:
            if event['marginBeforeReady']<=tolerance:
                raise ValueError('LATE startup class-load evidence: '+name+
                                 '; marginToStableStartNanos='+str(event['marginBeforeReady'])+
                                 '; clockAlignmentP95DeviationNanos='+str(tolerance))


def qualify_startup_profile(metadata):
    """A presence gate needs unfiltered class-load recording and complete export."""
    profile=metadata.get('startupClassLoadObservation',{})
    settings=metadata.get('observedSettings',{})
    if (metadata.get('exportTruncated') is not False or profile.get('schema')!=1
            or profile.get('enabled') is not True or profile.get('threshold')!='0 ns'
            or settings.get('jdk.ClassLoad#enabled')!='true'
            or settings.get('jdk.ClassLoad#threshold')!='0 ns'
            or type(metadata.get('processId')) is not int or metadata['processId']<=0):
        raise ValueError('INCOMPLETE startup observation profile: required ClassLoad enabled, '
                         'zero threshold, process identity and untruncated export')


def qualify_startup_coverage(metadata,events):
    """Every recorded class load must survive the bounded JSONL export."""
    recorded=metadata.get('eventTypes',{}).get('jdk.ClassLoad')
    exported=sum(event['type']=='jdk.ClassLoad' for event in events)
    if type(recorded) is not int or recorded<=0 or exported!=recorded:
        raise ValueError('INCOMPLETE startup ClassLoad export: recorded='+str(recorded)+
                         '; exported='+str(exported))


def exclusive(intervals,begin,end):
    """Partition a bounded region; later work is clipped, never charged here."""
    if begin>end:raise ValueError('negative focused boundary')
    selected=[x for x in intervals if x['begin']<end and x['end']>begin]
    cuts=sorted({begin,end,*[max(begin,min(end,x[k])) for x in selected for k in ('begin','end')]})
    segments=[];totals={}
    for a,b in zip(cuts,cuts[1:]):
        active=[x for x in selected if x['begin']<=a and x['end']>=b]
        leaf=max(active,key=lambda x:x['depth']) if active else None
        label=leaf['label'] if leaf else 'UNOBSERVED'
        segments.append(dict(begin=a,end=b,durationNanos=b-a,label=label))
        totals[label]=totals.get(label,0)+b-a
    if sum(totals.values())!=end-begin:raise ValueError('focused partition mismatch')
    return dict(segments=segments,totals=totals,totalNanos=end-begin,
                additiveWithinView=True,additiveWithOtherViews=False)


def analyze(folder,sample,require_detail=True,require_startup=False):
    folder=Path(folder)
    if require_startup:
        startup_metadata=json.loads((folder/'stages.jfr.metadata.json').read_text())
        qualify_startup_profile(startup_metadata)
    rows=trace_rows(folder)
    req=next(e for e in rows if e['stage']=='REQUEST');start=req['startNanos']
    ready=next(e for e in rows if e['stage']=='SINGLE_READY')['startNanos']
    events=[json.loads(line) for line in (folder/'stages.jfr.jsonl').open()]
    if require_startup:
        qualify_startup_coverage(startup_metadata,events)
    for e in events:e['thread']=(e.get('thread') or '')+'#'+str(e.get('threadId',-1))
    atomic=sample['atomic'];offset=atomic['epochOffsetNanos']
    focused=[]
    for region in atomic['regions']:
        if region['id'] not in ('1.1','5.5','5.6'):continue
        a,b=region['begin'],region['end'];thread=region['thread']
        calls=[e for e in events if e['type']=='io.hyperraft.AtomicWriteProbe'
               and e['thread']==thread and e['startNanos']<start+b and e['endNanos']>start+a]
        tree=trees(calls).get(thread,[])
        methods=[dict(begin=c['startNanos']-start,end=c['endNanos']-start,
                      label=c['method'],depth=c['depth']) for c in tree]
        spans=[e for e in events if e['type']=='io.hyperraft.DiagnosticSpan'
               and e.get('stage') in OPERATIONS and e.get('requestId')==1 and e['thread']==thread
               and e['startNanos']<start+b and e['endNanos']>start+a]
        operation_intervals=[dict(begin=e['startNanos']-start,end=e['endNanos']-start,
                                  label=e['stage'],depth=0) for e in spans]
        ordered=sorted(operation_intervals,key=lambda x:x['begin'])
        if any(x['end']>y['begin'] for x,y in zip(ordered,ordered[1:])):
            raise ValueError('overlapping retirement operations')
        method_view=exclusive(methods,a,b)
        if method_view['totals']!=region['selfByMethod']:
            raise ValueError('focused method view differs from parent reducer')
        operation_view=exclusive(operation_intervals,a,b)
        if require_detail and sample['engine']=='HYPERRAFT':
            expected={'WRITE_RESULT_RESERVE'} if region['id']=='1.1' else set(OPERATIONS[1:]) if region['id']=='5.5' else set()
            if not expected<=set(operation_view['totals']):raise ValueError('missing focused operations')
            if region['id']=='5.6' and not any(c['label'].endswith('ClientObservation.completed') for c in methods):
                raise ValueError('missing result metric boundary')
            if region['id']=='5.6':
                for owner in ('WriteReceipt', 'WriteCompletionTracker', 'HyperRaftNormalLane', 'FixedAccountDriver'):
                    if not any('.'+owner+'.lambda$' in c['label'] for c in methods):
                        raise ValueError('missing original callback body: '+owner)
        overlays=[dict(type=e['type'],label=e.get('loadedClass') or e.get('monitorClass') or e['type'],
                       begin=e['begin'],end=e['end'],thread=e['thread'],additive=False)
                  for e in atomic['jvmOverlaps'] if e['thread']==thread and e['begin']<b and e['end']>a]
        complete=[dict(stage=e['stage'],begin=e['startNanos']-start,end=e['endNanos']-start,
                       inclusiveNanos=e['endNanos']-e['startNanos'],cpuNanos=e.get('cpuNanos',-1),
                       includesChildren=True)
                  for e in spans if a<=e['startNanos']-start<=e['endNanos']-start<=b]
        focused.append(dict(id=region['id'],begin=a,end=b,thread=thread,durationNanos=b-a,
            operations=operation_view,methods=method_view,completeOperations=complete,jvmOverlays=overlays,
            interpretation='Alternative partitions, not additive to each other; method self retains unobserved callees.'))
    loads=[]
    for e in events:
        name=e.get('loadedClass','') or ''
        if e['type']!='jdk.ClassLoad' or not (name in STARTUP_TYPES+OPTIONAL_STARTUP_TYPES or name.startswith('io.hyperraft.observability.metric.ClientObservation$$Lambda')):continue
        end=epoch_nanos(e['time'])-offset+e['durationNanos']
        loads.append(dict(name=name,endRelativeRequest=end-start,marginBeforeReady=ready-end,
                          durationNanos=e['durationNanos']))
    if require_startup and sample['engine']=='HYPERRAFT':
        qualify_startup(loads,atomic['clockAlignmentP95DeviationNanos'])
    return dict(status='COMPLETE',regions=focused,startupLoads=loads,
                startupEvidenceScope='Class loading before stableStart; not proof of all initialization',
                cpuInstructionAtomic=False,overlappingViewsMustNotBeAdded=True)
