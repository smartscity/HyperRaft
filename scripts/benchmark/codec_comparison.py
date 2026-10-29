#!/usr/bin/env python3
"""Bounded RECORD/SBE comparison using existing Runner and process utilities."""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import statistics
import time

from execution import preflight, run_process, source_snapshot
from plan import read_json, write_json
from reporting import result_problems

ORDER = ('RECORD', 'SBE', 'SBE', 'RECORD')
OBSERVED_KEYS = ('gitCommit', 'gitDirty', 'jdkVersion', 'jdkVendor', 'jvmArguments',
                 'os', 'architecture', 'cpuModel', 'cpuCores', 'memoryBytes',
                 'filesystem', 'disk', 'diskTotalBytes', 'aeronVersion', 'topology',
                 'isolation', 'storageSyncMode', 'consistency', 'typedWriteSettings',
                 'appendBatchEntries', 'appendBatchWaitNanos', 'diagnosticRecording',
                 'physicalObservation', 'businessPayloadBytes', 'paddingBytes')
PROPERTIES = dict(nodes=3, groups=1, payloadBytes=32, clients=4, inflight=8,
                  mode='CLOSED', targetTps=0, hotPercent=0, stripes=2,
                  warmupSeconds=5, measureSeconds=15, iterations=1, iteration=1)


def manifest(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(root.rglob('*')) if p.is_file()
            and p.name not in ('manifest.json', 'comparison.json', 'comparison.md')}


def summarize(root):
    """Fail closed on incomplete order, drift, invalid accounting or foreign bytes."""
    root = Path(root)
    receipt = read_json(root / 'comparison-receipt.json')
    problems, rows, environments = [], [], []
    if receipt.get('status') != 'COMPLETE' or receipt.get('source') != receipt.get('finalSource'):
        problems.append('incomplete execution or source drift')
    if receipt.get('order') != list(ORDER):
        problems.append('unexpected execution order')
    expected_manifest = read_json(root / 'manifest.json')
    if expected_manifest != manifest(root):
        problems.append('raw artifact checksum mismatch')
    for index, encoding in enumerate(ORDER, 1):
        candidates = list((root / f'{index}-{encoding}').glob('*/summary.json'))
        if len(candidates) != 1:
            problems.append(f'missing/duplicate case {index}-{encoding}')
            continue
        summary = read_json(candidates[0])
        env, results = summary['environment'], summary['iterations']
        if len(results) != 1:
            problems.append(f'invalid iteration count {index}')
            continue
        result = results[0]
        expected = PROPERTIES | {'name': 'codec-' + encoding.lower()}
        problems.extend(f'{index}: {p}' for p in result_problems(result, expected))
        if not result['valid'] or result['failed'] or result['backpressured'] or not result['succeeded']:
            problems.append(f'invalid native result {index}')
        if env.get('businessCodec') != encoding or env.get('measurementVersion') != 'counter-record-sbe-v1':
            problems.append(f'wrong codec contract {index}')
        if env.get('businessPayloadBytes') != 28 or env.get('paddingBytes') != 20:
            problems.append(f'wrong business input {index}')
        if any(type(env.get(k)) is not int or env[k] <= 0
               for k in ('encodedRequestBytes', 'encodedResultBytes')):
            problems.append(f'missing actual encoded sizes {index}')
        if env.get('gitCommit') != receipt['source']['commit'] or env.get('gitDirty'):
            problems.append(f'unclean or mismatched source {index}')
        if environments:
            problems.extend(f'environment mismatch {index}: {k}' for k in OBSERVED_KEYS
                            if env.get(k) != environments[0].get(k))
        for k in OBSERVED_KEYS:
            if env.get(k) is None or env.get(k) == 'UNKNOWN':
                problems.append(f'unknown observed environment {index}: {k}')
        environments.append(env)
        rows.append({'order': index, 'codec': encoding, 'environment': env, 'result': result})
    jmh = read_json(root / 'jmh.json') if (root / 'jmh.json').exists() else []
    identities = {(r.get('benchmark', '').split('.')[-1], r.get('params', {}).get('encoding'))
                  for r in jmh}
    if len(jmh) != 4 or identities != {(op, enc) for op in ('requestRoundTrip', 'resultRoundTrip')
                                                     for enc in ('RECORD', 'SBE')}:
        problems.append('incomplete JMH operations')
    for row in jmh:
        metric = row.get('primaryMetric', {})
        score = metric.get('score')
        if (metric.get('scoreUnit') != 'ns/op' or type(score) not in (int, float)
                or not math.isfinite(score) or score <= 0):
            problems.append('invalid JMH metric')
        if row.get('forks') != 1 or row.get('measurementIterations') != 3:
            problems.append('unexpected JMH repetitions')
    status = 'HOSTED_COMPARISON_VERIFIED' if not problems else 'INVALID'
    result = {'status': status, 'baselineEstablished': False, 'problems': problems,
              'scope': 'RECORD vs SBE; identical Aeron; shared hosted VM; ABBA two samples each',
              'iterations': rows, 'jmh': jmh, 'source': receipt.get('source')}
    write_json(root / 'comparison.json', result)
    lines = ['# RECORD / SBE over identical Aeron', '', f'**{status}**; formal baseline: **false**.',
             '', 'SBE is a codec; Aeron is transport. This compares business encodings with fixed Aeron,',
             'not SBE versus Aeron as substitutes. Same 28 business bytes: delta=1 + 20 padding bytes.',
             '3 replicas / same JVM / loopback UDP / 1 Group / 4 clients / 8 inflight / 2 stripes.',
             'Each case: fresh data/JVM, 5 s warmup + 15 s measurement; majority durable + leader apply.',
             'Scenario payloadBytes=32 is the legacy Counter representation, not the actual wire size.',
             '', '| Order | Codec | Request B | Result B | TPS | P50 ms | P95 ms | P99 ms | P99.9 ms | Max ms | Success | Failure |',
             '|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|']
    for row in rows:
        r, e = row['result'], row['environment']
        metrics = [r['successfulTps']] + [r[k] / 1e6 for k in ('p50Nanos', 'p95Nanos', 'p99Nanos', 'p999Nanos', 'maxNanos')]
        lines.append(f"| {row['order']} | {row['codec']} | {e.get('encodedRequestBytes')} | {e.get('encodedResultBytes')} | "
                     + ' | '.join(f'{v:.6f}' for v in metrics) + f" | {r['succeeded']} | {r['failed']} |")
    if not problems:
        medians = {enc: statistics.median(r['result']['successfulTps'] for r in rows if r['codec'] == enc)
                   for enc in ('RECORD', 'SBE')}
        lines += ['', f"Observed median TPS: RECORD {medians['RECORD']:.3f}; SBE {medians['SBE']:.3f}; "
                  f"relative difference {(medians['SBE']/medians['RECORD']-1)*100:+.2f}%.",
                  'Two samples per codec on a shared VM do not establish statistical superiority or sustainable capacity.']
    lines += ['', '## Codec-only JMH (no Aeron / no disk / no Raft)', '',
              '| Operation | Codec | ns/op | 99.9% error ns/op | Allocated B/op |', '|---|---|---:|---:|---:|']
    for row in jmh:
        m = row['primaryMetric']; alloc = row.get('secondaryMetrics', {}).get('gc.alloc.rate.norm', {}).get('score', 'UNKNOWN')
        lines.append(f"| {row['benchmark'].split('.')[-1]} | {row['params']['encoding']} | {m['score']:.3f} | {m.get('scoreError', 'UNKNOWN')} | {alloc} |")
    lines += ['', 'JMH: 1 fork/thread per case, 2 x 1 s warmup + 3 x 1 s measurement; average time and GC profiler.',
              'Round trips include encode + decode of the existing public codec contract, including allocations.',
              'Do not subtract JMH averages from end-to-end percentiles or label the remainder Aeron time.',
              'Exact Aeron-only latency is NOT_MEASURED; disk, scheduling and quorum remain in the end-to-end path.',
              'P99.9 and maxima from 15-second samples are observations, not tail SLAs. Raw bins and samples are retained.']
    if environments:
        e = environments[0]
        lines += ['', f"CPU: {e['cpuModel']}; logical CPUs: {e['cpuCores']}; RAM: {e['memoryBytes']} B.",
                  f"JDK: {e['jdkVersion']}; Aeron: {e['aeronVersion']}; OS: {e['os']}.",
                  f"Storage: {e['storageSyncMode']}; filesystem: {e['filesystem']}; device: {e['disk']}.",
                  f"Source: `{e['gitCommit']}`. Physical host/disk identity: UNKNOWN."]
    if problems:
        lines += ['', 'Invalid evidence:', *['- ' + p for p in problems]]
    (root / 'comparison.md').write_text('\n'.join(lines) + '\n')
    return not problems


def execute(output, data_root, classpath):
    output, data_root = Path(output).resolve(), Path(data_root).resolve()
    output.mkdir(parents=True, exist_ok=False)
    preflight(data_root, False)
    start = time.monotonic()
    source = source_snapshot()
    if source['dirty']:
        raise ValueError('comparison requires a clean source snapshot')
    receipt = {'status': 'RUNNING', 'source': source, 'order': list(ORDER),
               'budgetSeconds': 300, 'timedSeconds': 100}
    write_json(output / 'comparison-receipt.json', receipt)
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.environ.get('JAVA_HOME') else 'java'
    jvm = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
           '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED']
    def invoke(args, log, limit):
        remaining = 300 - (time.monotonic() - start)
        if remaining <= 0:
            raise TimeoutError('comparison budget exhausted')
        code, error = run_process([java, *jvm, '-cp', classpath, *args], log, min(remaining, limit))
        if code != 0 or error:
            raise RuntimeError(f'{Path(log).name}: exit={code}, error={error}')
    try:
        for index, encoding in enumerate(ORDER, 1):
            case = f'{index}-{encoding}'
            invoke(['io.hyperraft.benchmark.CodecComparisonCase', encoding,
                    str(output / case), str(data_root / case)], output / f'{case}.log', 65)
        invoke(['org.openjdk.jmh.Main', '.*CodecRoundTripBenchmark.*', '-rf', 'json',
                '-rff', str(output / 'jmh.json'), '-prof', 'gc', '-foe', 'true'],
               output / 'jmh.log', 60)
        receipt['finalSource'] = source_snapshot()
        if receipt['finalSource'] != source:
            raise RuntimeError('source drift during comparison')
        receipt['status'] = 'COMPLETE'
    except BaseException as error:
        receipt.update(status='INVALID', error=str(error), finalSource=source_snapshot())
        raise
    finally:
        receipt['wallSeconds'] = time.monotonic() - start
        write_json(output / 'comparison-receipt.json', receipt)
        write_json(output / 'manifest.json', manifest(output))
    if not summarize(output):
        raise RuntimeError('invalid comparison; see comparison.md')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('run', 'report'))
    parser.add_argument('--output', required=True)
    parser.add_argument('--data-root')
    parser.add_argument('--classpath')
    args = parser.parse_args()
    if args.mode == 'run':
        if not args.data_root or not args.classpath:
            parser.error('run requires --data-root and --classpath')
        execute(args.output, args.data_root, args.classpath)
    elif not summarize(args.output):
        raise SystemExit(1)
