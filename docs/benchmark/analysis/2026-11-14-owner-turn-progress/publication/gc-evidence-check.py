#!/usr/bin/env python3
"""Bounded evidence inventory only; no conversion of emission time to request time."""
import argparse,collections,hashlib,json
from pathlib import Path
MAX_JSONL=1024**3
MAX_EVENTS=2_000_000

def digest(path):
    value=hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b''):value.update(chunk)
    return value.hexdigest()

def run(root,relative):
    folder=(root/relative).resolve()
    if not folder.is_relative_to(root.resolve()):raise ValueError('case escapes evidence root')
    manifest=json.loads((root/'manifest.json').read_text())
    hashes={}
    for name in ('account.json','environment.json','stages.jfr','stages.jfr.jsonl','stages.jfr.metadata.json'):
        p=folder/name;sha=digest(p);key=p.relative_to(root.resolve()).as_posix()
        if manifest.get(key)!=sha:raise ValueError('selected input manifest mismatch: '+key)
        hashes[name]=dict(sha256=sha,bytes=p.stat().st_size)
    raw=json.loads((folder/'account.json').read_text());meta=json.loads((folder/'stages.jfr.metadata.json').read_text())
    if raw.get('status')!='PASS' or meta.get('exportTruncated') is not False:raise ValueError('invalid native receipt or truncated export')
    p=folder/'stages.jfr.jsonl'
    if p.stat().st_size>MAX_JSONL:raise ValueError('JSONL exceeds audit bound')
    counts=collections.Counter();requests={};gc=[];points=0
    with p.open() as stream:
        for n,line in enumerate(stream,1):
            if n>MAX_EVENTS:raise ValueError('event bound exceeded')
            e=json.loads(line);kind=e['type'];counts[kind]+=1
            if kind=='io.hyperraft.AccountStage':
                if e.get('stage')=='REQUEST':
                    rid=e['requestId']
                    if rid in requests:raise ValueError('duplicate request identity')
                    requests[rid]=e
                elif e.get('startNanos',0)>0 and e.get('startNanos')==e.get('endNanos'):points+=1
            elif kind=='jdk.GCPhasePause':
                if type(e.get('durationNanos')) is not int or e['durationNanos']<0:raise ValueError('invalid GC duration')
                gc.append({k:e.get(k) for k in ('time','durationNanos','gcId','name')})
    if dict(counts)!=meta.get('eventTypes') or sum(counts.values())!=meta.get('exportedEvents'):raise ValueError('raw export type or total coverage mismatch')
    rows=raw['driver']['rows'];byid={row['request']:row for row in rows}
    if len(byid)!=len(rows) or set(byid)!=set(requests) or len(rows)!=raw['successful'] or raw.get('fixedRequests')!=len(rows):raise ValueError('request cohort mismatch')
    origins=set()
    for rid,row in byid.items():
        event=requests[rid]
        if row['outcome']!='SUCCESS' or row.get('failure'):raise ValueError('failed request')
        for tracekey,driverkey in (('startNanos','issuedNanos'),('endNanos','completedNanos')):
            origins.add(event[tracekey]-row[driverkey])
        if event['endNanos']<event['startNanos']:raise ValueError('negative request span')
    if len(origins)!=1:raise ValueError('driver and request monotonic clocks differ')
    return dict(case=relative,engine=raw['engine'],inputHashes=hashes,
        checks=dict(selectedManifestHashes='PASS',untruncatedExport='PASS',fullEventTypeAndTotalCoverage='PASS',requestIdentityMembership='PASS',requestDriverClockAndDuration='PASS'),
        requestCount=len(requests),accountStagePointCandidates=points,
        clockAlignment=dict(status='UNKNOWN',reason='AccountStage REQUEST is emitted after terminal completion is later consumed by the driver. Point events also lack a bracketing clock calibration; emission lag has no recorded upper bound.',offsetNanos='UNKNOWN',uncertaintyBoundNanos='UNKNOWN',missingFields=['GC start/end on the same System.nanoTime clock as REQUEST, or a bracketing epoch/monotonic clock calibration with an observed maximum uncertainty']),
        gcEventPopulation=dict(scope='Entire retained diagnostic recording, including post-driver replica verification; not the exact measured-request window',events=len(gc),maxPauseNanos=max((e['durationNanos'] for e in gc),default=None),rawEvents=gc,exportCoverage='PASS'),
        requestGcOverlap='UNKNOWN',tailRequestGcOverlap='UNKNOWN',causalGcShare='UNKNOWN',probeFreeP99Attribution='NOT_EVALUATED',
        recordingGcSettings={k:v for k,v in meta.get('observedSettings',{}).items() if k.startswith('jdk.GCPhasePause#')},recordingCoverageLimit='Export coverage and request membership are verified. Actual GC settings are UNKNOWN when the settings mapping is empty. No JFR retention-boundary evidence is exported. Absent GC events are not promoted to zero pause for every request.')

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--root',type=Path,required=True);p.add_argument('--case',action='append',required=True);p.add_argument('--output',type=Path,required=True);p.add_argument('--evidence-class',choices=['OLD_FIXTURE_ONLY','ACTIONS_RAW_DIAGNOSTIC_INVENTORY'],required=True);a=p.parse_args()
    if not 1<=len(a.case)<=3:raise ValueError('one to three explicit cases required')
    out=dict(schemaVersion=1,evidenceClass=a.evidence_class,status='PASS_WITH_UNKNOWN_ALIGNMENT',benchmarkExecuted=False,performanceAcceptance='NOT_EVALUATED',scriptSha256=digest(Path(__file__)),manifestSha256=digest(a.root/'manifest.json'),receiptSha256=digest(a.root/'receipt.json'),cases=[run(a.root,c) for c in a.case])
    a.output.write_text(json.dumps(out,indent=2)+'\n');print(json.dumps(dict(status=out['status'],evidenceClass=out['evidenceClass'],cases=[dict(case=c['case'],requests=c['requestCount'],gcEvents=c['gcEventPopulation']['events'],gcMaxPauseNanos=c['gcEventPopulation']['maxPauseNanos'],requestGcOverlap='UNKNOWN') for c in out['cases']],output=str(a.output))))
