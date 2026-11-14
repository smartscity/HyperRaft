#!/usr/bin/env python3
"""Exercise the bounded evidence format with synthetic bytes, never a JVM workload.

The full preflight crosses the legacy compressed-size ceiling and covers every
new case name. Source, transport log and restored bytes live outside measured
roots; only a small verified receipt is copied into benchmark provenance.
"""
import argparse
import hashlib
import json
from pathlib import Path

import evidence_log_archive as archive
from normal_five_changes import schedule, manifest
from normal_single_write import schedule as cold_schedule
from normal_write_performance_stages import EXPERIMENT, CODEC_EXPERIMENT


def run(work, receipt, payload_bytes):
    if not 0 < payload_bytes <= 257 * 1024**2:
        raise ValueError('synthetic payload must be bounded to 257 MiB')
    if work.exists() or receipt.exists():
        raise ValueError('preflight destinations must be new')
    work.mkdir(parents=True)
    source = work / 'synthetic'
    source.mkdir()
    plans = {'measurement': schedule(EXPERIMENT), 'codec': schedule(CODEC_EXPERIMENT),
             'cold': cold_schedule()}
    for population, plan in plans.items():
        folder = source / population
        folder.mkdir()
        for cell in plan:
            path = folder / cell['name'] / 'synthetic' / 'fixture.json'
            path.parent.mkdir(parents=True)
            path.write_text(json.dumps(dict(purpose='SYNTHETIC_NOT_BENCHMARK', cell=cell))+'\n')
        (folder / 'receipt.json').write_text(json.dumps(dict(
            status='SYNTHETIC_NOT_BENCHMARK', timedCases=0, plan=plan))+'\n')
    payload = source / 'measurement' / plans['measurement'][-1]['name'] / 'synthetic' / 'stages.jfr'
    remaining, index = payload_bytes, 0
    with payload.open('xb') as stream:
        while remaining:
            count = min(1024**2, remaining)
            stream.write(hashlib.shake_256(f'write-performance-preflight-{index}'.encode()).digest(count))
            remaining -= count
            index += 1
    for population in plans:
        folder = source / population
        (folder / 'manifest.json').write_text(json.dumps(manifest(folder), sort_keys=True)+'\n')
    log = work / 'synthetic.log'
    with log.open('x') as stream:
        header = archive.emit(source, 'write-performance-preflight', stream,
                              limits=archive.PERFORMANCE_LIMITS, purpose=archive.WRITE_PERFORMANCE)
    restored = work / 'restored'
    proof = archive.restore(log, restored, archive.PERFORMANCE_LIMITS)
    if proof['transport'] != header or archive.select(source, archive.PERFORMANCE_LIMITS,
            purpose=archive.WRITE_PERFORMANCE) != archive.select(restored, archive.PERFORMANCE_LIMITS,
            purpose=archive.WRITE_PERFORMANCE):
        raise ValueError('preflight restored population mismatch')
    restored_payload = restored / payload.relative_to(source)
    if restored_payload.stat().st_size != payload_bytes or archive.sha_file(payload) != archive.sha_file(restored_payload):
        raise ValueError('preflight payload mismatch')
    full = payload_bytes == 257 * 1024**2
    if full and header['archiveBytes'] <= archive.DEFAULT.compressed:
        raise ValueError('full preflight failed to cross the old archive capacity')
    value = dict(status='PASS', purpose='SYNTHETIC_TRANSPORT_ONLY', timedCases=0,
                 profile='write-performance-v1', matrixPaths={k: len(v) for k,v in plans.items()},
                 fullCapacityPreflight=full, payloadBytes=payload_bytes,
                 payloadSha256=archive.sha_file(payload), logBytes=log.stat().st_size,
                 logSha256=archive.sha_file(log), archive=header,
                 restoredFilesVerified=True, completeEndVerified=True)
    receipt.parent.mkdir(parents=True, exist_ok=True)
    with receipt.open('x') as stream:
        json.dump(value, stream, indent=2)
        stream.write('\n')
    return value


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work',type=Path,required=True)
    parser.add_argument('--receipt',type=Path,required=True)
    parser.add_argument('--payload-mib',type=int,choices=[257],required=True)
    args=parser.parse_args()
    print(json.dumps(run(args.work,args.receipt,args.payload_mib*1024**2),sort_keys=True))
