#!/usr/bin/env python3
"""Bounded H/J/J/H normal-write stage measurement and fail-closed evidence report."""
import argparse
import hashlib
import os
from pathlib import Path
import time
from account_comparison import COMMON_KEYS, result_problems
from execution import preflight, run_process, source_snapshot, git
from normal_stage_analysis import analyze
from normal_stage_report import render
from plan import read_json, write_json

ORDER = ['HYPERRAFT', 'JRAFT', 'JRAFT', 'HYPERRAFT']
RAW_NAMES = {'preflight.json', 'receipt.json', 'account.json', 'environment.json', 'stages.jfr',
             'stages.jfr.jsonl', 'stages.jfr.metadata.json'}


def manifest(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(Path(root).rglob('*')) if p.is_file()
            and (p.name in RAW_NAMES or p.suffix == '.log' or 'native-logs' in p.parts)}


def summarize(root):
    root = Path(root)
    receipt = read_json(root / 'receipt.json')
    problems, cases, environments = [], [], []
    if (receipt.get('status') != 'COMPLETE' or receipt.get('order') != ORDER
            or receipt.get('source') != receipt.get('finalSource')
            or receipt.get('source', {}).get('dirty') is not False):
        problems.append('incomplete execution / order / source drift')
    exits = receipt.get('cases', [])
    if len(exits) != 4 or any(c.get('case') != f'{i}-{ORDER[i-1]}'
            or c.get('exitCode') != 0 or c.get('error') for i, c in enumerate(exits, 1)):
        problems.append('missing or failed case')
    if not (root / 'manifest.json').exists() or manifest(root) != read_json(root / 'manifest.json'):
        problems.append('raw artifact checksum mismatch')
    for log in root.glob('*.log'):
        if '[Byte Buddy] ERROR' in log.read_text(errors='replace'):
            problems.append(f'agent transformation failure: {log.name}')
    if any(p.is_file() and p.stat().st_size for p in (root / 'native-logs').rglob('*')):
        problems.append('native diagnostic dumps contaminated stage measurement')
    for i, engine in enumerate(ORDER, 1):
        matches = list((root / f'{i}-{engine}').glob('*/account.json'))
        if len(matches) != 1:
            problems.append(f'missing/duplicate result {i}-{engine}')
            continue
        folder = matches[0].parent
        result, env = read_json(matches[0]), read_json(folder / 'environment.json')
        problems += [f'{i}-{engine}: {p}' for p in result_problems(result, engine, 'NORMAL')]
        if (env.get('measurementVersion') != 'normal-account-stages-v2'
                or env.get('recordingProfile') != 'explicit-stage-events-no-async-sampling'
                or env.get('executionMode') != 'NORMAL' or env.get('engine') != engine.lower()
                or env.get('diagnosticRecording') is not True
                or env.get('clientTransport') != 'embedded-server-ingress-no-client-rpc'
                or env.get('gitCommit') != receipt.get('source', {}).get('commit')
                or env.get('gitDirty') is not False):
            problems.append(f'invalid measurement contract {i}')
        storage = ('segmented-wal-force-and-atomic-durable-metadata-v1' if engine == 'HYPERRAFT'
                   else 'rocksdb-sync-log-and-sync-meta')
        if env.get('storageSyncMode') != storage:
            problems.append(f'wrong durability {i}')
        for key in COMMON_KEYS:
            if env.get(key) is None or env.get(key) == 'UNKNOWN':
                problems.append(f'unknown environment {i}: {key}')
            if environments and env.get(key) != environments[0].get(key):
                problems.append(f'environment mismatch {i}: {key}')
        environments.append(env)
        try:
            stages = analyze(folder, engine, result['successful'])
            import json
            requests = [json.loads(line) for line in (folder / 'request-stages.jsonl').read_text().splitlines()]
            cases.append(dict(order=i, engine=engine, result=result, stages=stages, requests=requests,
                              environment=env, path=str(folder.relative_to(root))))
        except (ValueError, KeyError, OSError) as error:
            problems.append(f'incomplete timeline {i}: {error}')
    summary = dict(status='COMPLETE' if not problems else 'INCOMPLETE', source=receipt.get('source'),
                   problems=problems, formalComparison='NOT_COMPARABLE', baselineEstablished=False,
                   cases=[{k: v for k, v in c.items() if k != 'requests'} for c in cases])
    if not problems:
        render(root, summary, cases)
    else:
        (root / 'comparison.md').write_text('# Normal-write stage comparison: INCOMPLETE\n\n'
                                            + '\n'.join('- ' + p for p in problems) + '\n')
    write_json(root / 'comparison.json', summary)
    return not problems


def execute(output, data_root, classpath, agent):
    output, data_root = Path(output).resolve(), Path(data_root).resolve()
    output.mkdir(parents=True, exist_ok=False)
    preflight(data_root, False)
    source = source_snapshot()
    write_json(output / 'preflight.json', dict(source=source, gitStatus=git('status', '--porcelain').decode()))
    if source['dirty']:
        raise ValueError('timed diagnostics require clean source')
    start = time.monotonic()
    receipt = dict(status='RUNNING', source=source, order=ORDER, budgetSeconds=300,
                   timedSeconds=60, cases=[])
    write_json(output / 'receipt.json', receipt)
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.environ.get('JAVA_HOME') else 'java'
    jvm = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
           '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED', '-Dhyperraft.diagnostics=true',
           '-Dbenchmark.observe=true', f'-javaagent:{agent}']
    native_logs = output / 'native-logs'
    native_logs.mkdir()
    for name in ('node.describe', 'node.metrics', 'thread.pool.metrics'):
        jvm.append(f'-Djraft.signal.{name}.dir={native_logs}')
    try:
        for i, engine in enumerate(ORDER, 1):
            name = f'{i}-{engine}'
            remaining = 300 - (time.monotonic() - start)
            if remaining <= 0:
                raise TimeoutError('normal-stage diagnostic budget exhausted')
            command = [java, *jvm, '-cp', classpath, 'io.hyperraft.benchmark.NormalStageCase',
                       engine, str(output / name), str(data_root / name)]
            before = time.monotonic()
            code, error = run_process(command, output / f'{name}.log', min(remaining, 70))
            receipt['cases'].append(dict(case=name, command=command, exitCode=code, error=error,
                                         wallSeconds=time.monotonic() - before))
            write_json(output / 'receipt.json', receipt)
            if code != 0 or error:
                raise RuntimeError(f'{name} failed; no automatic timed retry')
            folder = next((output / name).glob('*/account.json')).parent
            analyze(folder, engine, read_json(folder / 'account.json')['successful'])
        receipt['finalSource'] = source_snapshot()
        if receipt['finalSource'] != source:
            raise RuntimeError('source drift')
        receipt['status'] = 'COMPLETE'
    except BaseException as error:
        receipt.update(status='INCOMPLETE', error=str(error), finalSource=source_snapshot())
        raise
    finally:
        receipt['wallSeconds'] = time.monotonic() - start
        write_json(output / 'receipt.json', receipt)
        write_json(output / 'manifest.json', manifest(output))
    if not summarize(output):
        raise RuntimeError('incomplete comparison; see comparison.md')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('run', 'report'))
    parser.add_argument('--output', required=True)
    parser.add_argument('--data-root')
    parser.add_argument('--classpath')
    parser.add_argument('--agent')
    args = parser.parse_args()
    if args.mode == 'run':
        if not all((args.data_root, args.classpath, args.agent)):
            parser.error('run requires data-root, classpath and agent')
        execute(args.output, args.data_root, args.classpath, args.agent)
    elif not summarize(args.output):
        raise SystemExit(1)
