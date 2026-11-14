"""Correlate the separate actual-publication observer without moving SENT.

Frames have explicit immutable identities across threads and retry attempts.
These spans cross the old 9A/8 boundary. They are an alternative accounting view,
not extra stages to add to 1–12, CPU attribution, or physical network RTT.
"""
from collections import defaultdict
import json
from pathlib import Path

from normal_repeated_analysis import distribution
from normal_stage_analysis import indexed, unique

TYPE='io.hyperraft.OutboundPublication'
FIELDS=('cluster','group','node','target','requestId','term','firstIndex','lastIndex')
STAGES={'ADMITTED','ATTEMPT','ENCODING','CLAIM_COMMIT','CLAIM_ABORT','OFFER_ACCEPTED','FRAME_CLOSED'}


def one(rows,label):
    if len(rows)!=1:raise ValueError('missing or ambiguous '+label)
    return rows[0]


def duration_inside(event,start,end):
    return max(0,min(end,event['endNanos'])-max(start,event['startNanos']))


def frame(events):
    """Prove each positive attempt follows a real commit or positive offer."""
    identity={key:events[0].get(key) for key in FIELDS}
    if any(any(event.get(key)!=value for key,value in identity.items()) for event in events):
        raise ValueError('immutable frame identity drift')
    if any(event.get('schemaVersion')!=1 or event.get('stage') not in STAGES
            or event['startNanos']>event['endNanos'] for event in events):
        raise ValueError('invalid outbound schema or interval')
    admission=one([e for e in events if e['stage']=='ADMITTED'],'frame admission')
    attempts=sorted((e for e in events if e['stage']=='ATTEMPT'),key=lambda e:e['attempt'])
    if [e['attempt'] for e in attempts]!=list(range(1,len(attempts)+1)):
        raise ValueError('missing or duplicated outbound attempt')
    if any(a['endNanos']>b['startNanos'] for a,b in zip(attempts,attempts[1:])):
        raise ValueError('overlapping same-frame attempts')
    if attempts and admission['endNanos']>attempts[0]['startNanos']:
        raise ValueError('outbound consumer precedes synchronized admission')
    success=[]
    for attempt in attempts:
        children=[e for e in events if e['attempt']==attempt['attempt'] and e['stage'] not in ('ATTEMPT','FRAME_CLOSED')]
        if any(e.get('threadId')!=attempt.get('threadId') or
                not attempt['startNanos']<=e['startNanos']<=e['endNanos']<=attempt['endNanos'] for e in children):
            raise ValueError('encoding/publication is outside its owning attempt')
        encodings=[e for e in children if e['stage']=='ENCODING']
        if len(encodings)>1:raise ValueError('ambiguous repeated frame encoding within attempt')
        publications=[e for e in children if e['stage'] in ('CLAIM_COMMIT','OFFER_ACCEPTED')]
        if attempt['position']>0 and not attempt.get('failed'):
            published=one(publications,'positive attempt actual publication')
            if published.get('failed') or any(e['stage']=='CLAIM_ABORT' for e in children):
                raise ValueError('aborted claim cannot qualify as publication')
            if not encodings and not attempt.get('retainedLease'):
                raise ValueError('unencoded successful frame without a retained lease')
            if any(e.get('failed') or e['endNanos']>published['startNanos'] for e in encodings):
                raise ValueError('publication precedes successful encoding completion')
            success.append(published)
        elif publications:
            raise ValueError('nonpositive or failed attempt cannot report publication')
    if len(success)>1:raise ValueError('same accepted frame published more than once')
    if success:
        publication=success[0]
        if publication['attempt']!=len(attempts):raise ValueError('attempt after successful publication')
        encodings=[e for e in events if e['stage']=='ENCODING' and not e.get('failed')]
        if not encodings:raise ValueError('successful frame has no observed encoding')
        end=publication['startNanos'];start=admission['endNanos']
        active=sum(duration_inside(e,start,end) for e in attempts)
        encoding=sum(duration_inside(e,start,end) for e in encodings)
        parts=dict(outboundWaiting=end-start-active,encoding=encoding,attemptOther=active-encoding)
        if any(value<0 for value in parts.values()) or sum(parts.values())!=end-start:
            raise ValueError('outbound partition does not close')
    else:
        publication=None;parts=None
    return dict(frameId=admission['frameId'],identity=identity,admission=admission,
                publication=publication,partsNanos=parts,attempts=len(attempts),
                retainedAttempts=sum(bool(e.get('retainedLease')) for e in attempts),
                failedAttempts=sum(bool(e.get('failed')) for e in attempts))


def analyze_events(metadata,events,requests):
    if metadata['engine']!='HYPERRAFT':
        return dict(status='N/A',reason='No equivalent actual Bolt publication observer; J parent stages remain measured')
    observed=[e for e in events if e['type']==TYPE]
    if not observed or any(e.get('stage')=='OBSERVATION_FAILED' for e in observed):
        raise ValueError('missing or failed actual-publication observations')
    leader=metadata['leader'];by_frame=defaultdict(list)
    for event in observed:
        if event['node']==leader and event['lastIndex']>=event['firstIndex']:
            if event['frameId']<=0:raise ValueError('missing immutable outbound frame identity')
            by_frame[event['frameId']].append(event)
    frames=[frame(values) for values in by_frame.values()]
    groups={(f['identity']['cluster'],f['identity']['group']) for f in frames}
    if len(groups)!=1:raise ValueError('single-Group cohort has missing or multiple outbound identities')
    for event in events:
        if event['type']=='io.hyperraft.WriteStage':event['startNanos']=event['endNanos']=event['atNanos']
    writes=[e for e in events if e['type'] in ('io.hyperraft.WriteStage','io.hyperraft.AccountStage') and e.get('node')==leader]
    accepted=indexed([e for e in writes if e['stage']=='RESERVED'])
    sent=indexed([e for e in writes if e['stage']=='SENT'],first=True)
    calls=[e for e in events if e['type']=='io.hyperraft.SendPathProbe' and e['stage']=='H_PUBLICATION'
           and e['lastIndex']>=e['firstIndex']]
    starts=unique([e for e in events if e['type']=='io.hyperraft.AccountStage' and e['stage']=='REQUEST'],'requestId')
    required_indices={row['index'] for row in requests}
    bound=[]
    for observed_frame in frames:
        identity=observed_frame['identity'];admission=observed_frame['admission']
        if not any(identity['firstIndex']<=i<=identity['lastIndex'] for i in required_indices):continue
        candidates=[call for call in calls if all(call.get(k)==identity[k]
                    for k in ('requestId','term','firstIndex','lastIndex'))
                    and call.get('threadId')==admission.get('threadId')
                    and call['startNanos']<=admission['startNanos']<=admission['endNanos']<=call['endNanos']]
        call=one(candidates,'owner-to-outbound immutable frame link')
        bound.append(dict(observed_frame,peer=call['peer'],ownerCall=call))
    rows=[]
    for request in requests:
        rid,index=request['requestId'],request['index']
        candidates=[f for f in bound if f['identity']['firstIndex']<=index<=f['identity']['lastIndex'] and f['publication']]
        if not candidates:raise ValueError('successful request has no correlated actual publication')
        selected=min(candidates,key=lambda f:f['publication']['startNanos'])
        published=selected['publication']['startNanos'];admitted=selected['admission']['endNanos']
        issued=starts[rid]['startNanos'];reserved=accepted[index]['startNanos'];marker=sent[index]['startNanos']
        if not issued<=reserved<=admitted<=published:raise ValueError('unordered request to actual publication')
        parts=dict(requestToOutboundAdmission=admitted-issued,**selected['partsNanos'])
        if sum(parts.values())!=published-issued:raise ValueError('request/publication child partition mismatch')
        rows.append(dict(requestId=rid,index=index,frameId=selected['frameId'],peer=selected['peer'],
            partsNanos=parts,requestToActualPublicationNanos=published-issued,
            acceptedToActualPublicationNanos=published-reserved,
            oldSentToActualPublicationSignedNanos=published-marker,
            actualBeforeOldSent=published<marker))
    if len(rows)!=metadata['correlated'] or len({r['requestId'] for r in rows})!=len(rows):
        raise ValueError('incomplete actual-publication request cohort')
    return dict(status='PASS',schemaVersion=1,count=len(rows),rows=rows,
        frames=[dict(frameId=f['frameId'],identity=f['identity'],peer=f['peer'],attempts=f['attempts'],
            retainedAttempts=f['retainedAttempts'],failedAttempts=f['failedAttempts'],
            actualPublicationNanos=f['publication']['startNanos'] if f['publication'] else None) for f in bound],
        scope='Earliest observed successful publication per entry across peers; markers follow the native call; SENT is unchanged. Alternative overlapping view, not network RTT or CPU.')


def analyze(folder):
    folder=Path(folder)
    metadata=json.loads((folder/'stage-summary.json').read_text())
    recording=json.loads((folder/'stages.jfr.metadata.json').read_text())
    if recording.get('exportTruncated') is not False:raise ValueError('truncated actual-publication evidence')
    events=[json.loads(line) for line in (folder/'stages.jfr.jsonl').open()]
    requests=[json.loads(line) for line in (folder/'request-stages.jsonl').open()]
    return analyze_events(metadata,events,requests)


def summarize(cases):
    if all(case['status']=='N/A' for case in cases):return dict(status='N/A',count=0)
    if any(case['status']!='PASS' for case in cases):raise ValueError('incomplete actual-publication population')
    rows=[row for case in cases for row in case['rows']]
    signed=[row['oldSentToActualPublicationSignedNanos'] for row in rows]
    return dict(status='PASS',count=len(rows),
        requestToActualPublication=distribution([r['requestToActualPublicationNanos'] for r in rows]),
        acceptedToActualPublication=distribution([r['acceptedToActualPublicationNanos'] for r in rows]),
        parts={key:distribution([r['partsNanos'][key] for r in rows]) for key in rows[0]['partsNanos']},
        actualBeforeOldSentCount=sum(r['actualBeforeOldSent'] for r in rows),
        oldSentToActualPublicationSigned=dict(meanMs=sum(signed)/len(signed)/1e6,minMs=min(signed)/1e6,maxMs=max(signed)/1e6),
        frameCount=sum(len(c['frames']) for c in cases),
        retryAttempts=sum(max(0,f['attempts']-1) for c in cases for f in c['frames']))
