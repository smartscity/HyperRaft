#!/usr/bin/env python3
"""Bounded four-way account comparison using existing process and report utilities."""
from __future__ import annotations

import argparse
import math
import os
from pathlib import Path
import statistics
import time

from codec_comparison import manifest
from execution import preflight, run_process, source_snapshot
from plan import read_json, write_json

CASES = [('HYPERRAFT', 'NORMAL'), ('HYPERRAFT', 'PRECOMPUTED'),
         ('JRAFT', 'NORMAL'), ('JRAFT', 'PRECOMPUTED')]
ORDER = CASES + list(reversed(CASES))
COMMON_KEYS = ('gitCommit', 'gitDirty', 'jdkVersion', 'jdkVendor', 'jvmArguments',
               'os', 'architecture', 'cpuModel', 'cpuCores', 'memoryBytes',
               'filesystem', 'disk', 'diskTotalBytes', 'isolation', 'consistency',
               'measurementVersion', 'businessStateMachine', 'clientTransport',
               'warmupPolicy', 'latencyPolicy', 'typedWriteSettings',
               'diagnosticRecording', 'physicalObservation')
CONTRACT = dict(nodes=3, groups=1, inflight=64, warmupSeconds=5, measureSeconds=10)


def case_name(index, engine, mode):
    return f'{index}-{engine}-{mode}'


def result_problems(result, engine, mode):
    problems = []
    expected = CONTRACT | dict(engine=engine, mode=mode, status='PASS', errors=0,
                               batchLimit=1 if mode == 'NORMAL' else 32,
                               replicaAgreement='PASS', acknowledgedHistory='PASS',
                               calculationPlacement='PASS')
    for key, value in expected.items():
        if result.get(key) != value:
            problems.append(f'wrong {key}')
    count, entries = result.get('successful', 0), result.get('raftEntries', 0)
    if (type(count) is not int or not 0 < count <= 65536 or result.get('submitted') != count
            or type(entries) is not int or entries <= 0 or entries > count):
        return problems + ['invalid request/entry accounting']
    if mode == 'NORMAL' and entries != count:
        problems.append('normal path must retain one request per entry')
    if mode == 'PRECOMPUTED' and not 1 <= count / entries <= 32:
        problems.append('prepared business batch outside bounds')
    for key in ('requestsPerSecond', 'elapsedNanos', 'p50Nanos', 'p95Nanos', 'p99Nanos', 'p999Nanos'):
        value = result.get(key)
        if type(value) not in (int, float) or not math.isfinite(value) or value <= 0:
            problems.append(f'invalid metric {key}')
    if not problems:
        if not math.isclose(result['requestsPerSecond'], count * 1e9 / result['elapsedNanos'], rel_tol=1e-9):
            problems.append('TPS denominator mismatch')
        if not math.isclose(result.get('actualRequestsPerEntry', 0), count / entries, rel_tol=1e-9):
            problems.append('business batching ratio mismatch')
        if result['elapsedNanos'] < 10_000_000_000:
            problems.append('measurement shorter than requested')
        if sorted(result[key] for key in ('p50Nanos', 'p95Nanos', 'p99Nanos', 'p999Nanos')) != [
                result[key] for key in ('p50Nanos', 'p95Nanos', 'p99Nanos', 'p999Nanos')]:
            problems.append('unordered percentiles')
    histogram = result.get('histogram', [])
    if (not histogram or any(type(b.get('count')) is not int or b['count'] <= 0 for b in histogram)
            or sum(b.get('count', 0) for b in histogram) != count):
        problems.append('histogram accounting mismatch')
    calculations = result.get('calculations', [])
    if len(calculations) != 3:
        problems.append('missing replica calculation evidence')
    else:
        expected_apply = count if mode == 'NORMAL' else 0
        if any(c.get('applyCalculations') != expected_apply for c in calculations):
            problems.append('wrong apply calculation location')
        prepared = sorted(c.get('preparedRequests', -1) for c in calculations)
        if prepared != ([0, 0, 0] if mode == 'NORMAL' else [0, 0, count]):
            problems.append('wrong precomputation location')
    return problems


def summarize(root):
    """Reject missing samples, wrong paths, drift, invalid writes and altered artifacts."""
    root = Path(root)
    receipt = read_json(root / 'comparison-receipt.json')
    problems, rows, environments = [], [], []
    if (receipt.get('status') != 'COMPLETE' or receipt.get('source') != receipt.get('finalSource')
            or receipt.get('source', {}).get('dirty') is not False):
        problems.append('incomplete execution or unclean/source drift')
    if receipt.get('order') != [list(case) for case in ORDER]:
        problems.append('unexpected execution order')
    exits = receipt.get('cases', [])
    if len(exits) != len(ORDER) or any(
            run.get('case') != case_name(index, *ORDER[index - 1])
            or run.get('exitCode') != 0 or run.get('error') is not None
            for index, run in enumerate(exits, 1)):
        problems.append('missing or unsuccessful process exits')
    if not (root / 'manifest.json').exists() or read_json(root / 'manifest.json') != manifest(root):
        problems.append('raw artifact checksum mismatch')
    for index, (engine, mode) in enumerate(ORDER, 1):
        case = case_name(index, engine, mode)
        candidates = list((root / case).glob('*/account.json'))
        if len(candidates) != 1:
            problems.append(f'missing/duplicate case {case}')
            continue
        result = read_json(candidates[0])
        env = read_json(candidates[0].parent / 'environment.json')
        problems.extend(f'{case}: {p}' for p in result_problems(result, engine, mode))
        if (env.get('engine') != engine.lower() or env.get('executionMode') != mode
                or env.get('measurementVersion') != 'account-four-way-v1'
                or env.get('clientTransport') != 'embedded-server-ingress-no-client-rpc'):
            problems.append(f'wrong measurement boundary {case}')
        expected_storage = ('segmented-wal-force-and-atomic-durable-metadata-v1' if engine == 'HYPERRAFT'
                            else 'rocksdb-sync-log-and-sync-meta')
        if env.get('storageSyncMode') != expected_storage:
            problems.append(f'wrong durability {case}')
        if env.get('gitCommit') != receipt.get('source', {}).get('commit') or env.get('gitDirty') is not False:
            problems.append(f'unclean/mismatched source {case}')
        for key in COMMON_KEYS:
            if env.get(key) is None or env.get(key) == 'UNKNOWN':
                problems.append(f'unknown environment {case}: {key}')
            if environments and env.get(key) != environments[0].get(key):
                problems.append(f'environment mismatch {case}: {key}')
        environments.append(env)
        rows.append(dict(order=index, engine=engine, mode=mode, result=result, environment=env))
    status = 'HOSTED_QUICK_OBSERVATION_COMPLETE' if not problems else 'INVALID'
    medians = []
    if not problems:
        for engine, mode in CASES:
            samples = [row['result'] for row in rows if (row['engine'], row['mode']) == (engine, mode)]
            medians.append(dict(engine=engine, mode=mode, samples=2,
                                tps=statistics.median(r['requestsPerSecond'] for r in samples),
                                tpsMin=min(r['requestsPerSecond'] for r in samples),
                                tpsMax=max(r['requestsPerSecond'] for r in samples),
                                p50Ms=statistics.median(r['p50Nanos'] / 1e6 for r in samples),
                                p99Ms=statistics.median(r['p99Nanos'] / 1e6 for r in samples)))
    write_json(root / 'comparison.json', dict(status=status, baselineEstablished=False,
               formalComparison='NOT_COMPARABLE', problems=problems, iterations=rows,
               medians=medians, source=receipt.get('source')))
    lines = ['# Four-way account write comparison', '', f'**{status}**; formal baseline: **false**.', '',
             'Same account model and encoding; 3 actual replicas / 1 JVM / 1 Group / 64 inflight.',
             'Each sample: 5 s warmup on a separate fleet, then fresh state and 10 s measurement.',
             'Embedded submit to result; native replication/disk included, client RPC excluded.',
             'Success requires majority durable commit plus Leader apply. TPS includes final drain.',
             'NORMAL: one Request per log, business computation during apply on every replica.',
             'PRECOMPUTED: up to 32 ordered requests per result log; COW before append, results applied on replicas.',
             'This compares complete strategies including business batching, not calculation placement alone.',
             'JRaft is SOFA 1.4.1, not the Phoenix internal fork or its production account system.', '',
             '| Order | Engine | Mode | TPS | P50 ms | P99 ms | P99.9 ms | Requests | Raft entries | Requests/entry | Status |',
             '|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---|']
    for row in rows:
        r = row['result']
        lines.append(f"| {row['order']} | {row['engine']} | {row['mode']} | "
                     + ' | '.join(f'{r.get(k, 0) / scale:.3f}' for k, scale in (
                         ('requestsPerSecond', 1), ('p50Nanos', 1e6), ('p99Nanos', 1e6), ('p999Nanos', 1e6)))
                     + f" | {r.get('successful', 0)} | {r.get('raftEntries', 0)} | "
                     + f"{r.get('actualRequestsPerEntry', 0):.3f} | {r.get('status', 'INVALID')} |")
    if medians:
        lines += ['', '| Engine | Mode | Median TPS | TPS range | Median sample P50 ms | Median sample P99 ms |',
                  '|---|---|---:|---|---:|---:|']
        for r in medians:
            lines.append(f"| {r['engine']} | {r['mode']} | {r['tps']:.3f} | {r['tpsMin']:.3f}–{r['tpsMax']:.3f}"
                         + f" | {r['p50Ms']:.3f} | {r['p99Ms']:.3f} |")
    lines += ['', 'HyperRaft: Aeron + forced segmented WAL/durable metadata. JRaft: Bolt TCP + RocksDB sync/syncMeta.',
              'Physical storage and transport differ. Shared hosted CPU/disk and two short samples do not prove capacity or superiority.',
              'Receipt/outbox copies grow with successful history; faster cases end with larger histories.',
              'Both start empty, but these timed samples are not fixed-state-cost microbenchmarks.',
              'Formal dedicated/distributed comparison: NOT_COMPARABLE. Failure/recovery/long soak: NOT_RUN.']
    if problems:
        lines += ['', 'Invalid evidence:', *['- ' + p for p in problems]]
    (root / 'comparison.md').write_text('\n'.join(lines) + '\n')
    return not problems


def execute(output, data_root, classpath):
    output, data_root = Path(output).resolve(), Path(data_root).resolve()
    output.mkdir(parents=True, exist_ok=False)
    preflight(data_root, False)
    source = source_snapshot()
    if source['dirty']:
        raise ValueError('comparison requires clean source')
    start = time.monotonic()
    receipt = dict(status='RUNNING', source=source, order=ORDER, budgetSeconds=360,
                   timedSeconds=120, cases=[])
    write_json(output / 'comparison-receipt.json', receipt)
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.environ.get('JAVA_HOME') else 'java'
    jvm = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
           '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED']
    try:
        for index, (engine, mode) in enumerate(ORDER, 1):
            case = case_name(index, engine, mode)
            remaining = 360 - (time.monotonic() - start)
            if remaining <= 0:
                raise TimeoutError('account comparison budget exhausted')
            command = [java, *jvm, '-cp', classpath, 'io.hyperraft.benchmark.AccountComparisonCase',
                       engine, mode, str(output / case), str(data_root / case)]
            before = time.monotonic()
            code, error = run_process(command, output / f'{case}.log', min(remaining, 70))
            receipt['cases'].append(dict(case=case, command=command, exitCode=code, error=error,
                                         wallSeconds=time.monotonic() - before))
            write_json(output / 'comparison-receipt.json', receipt)
            if code != 0 or error:
                raise RuntimeError(f'{case}: exit={code}, error={error}')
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
        raise RuntimeError('invalid four-way evidence; see comparison.md')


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
