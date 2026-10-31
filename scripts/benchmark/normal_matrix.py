#!/usr/bin/env python3
"""Fixed-work original/final/JRaft matrix, independent of instrumented timing.

Every intention is retained. Different accepted histories invalidate latency
ranking, not the evidence of overload. All measured children run serially on one
host; first invalid child stops the bounded job without automatic timing retries.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import time

from execution import preflight, run_process, source_snapshot
from normal_repeated_analysis import distribution, dispersion
from normal_write_compare import binaries, require_matching_dependencies, storage_features
from plan import read_json, write_json

LATIN = [['BASELINE', 'CANDIDATE', 'JRAFT'], ['CANDIDATE', 'JRAFT', 'BASELINE'],
         ['JRAFT', 'BASELINE', 'CANDIDATE']]
COLD_ORDER = ['BASELINE', 'CANDIDATE', 'CANDIDATE', 'BASELINE']
ENV_KEYS = ('jdkVersion', 'jdkVendor', 'jvmArguments', 'os', 'architecture', 'cpuModel',
            'cpuCores', 'memoryBytes', 'filesystem', 'disk', 'diskTotalBytes', 'isolation',
            'consistency', 'measurementVersion', 'businessStateMachine', 'clientTransport',
            'warmupPolicy', 'latencyPolicy', 'typedWriteSettings', 'diagnosticRecording',
            'physicalObservation', 'histogramPolicy')


def scenarios():
    base = dict(groups=1, payload=29, inflight=64, requests=4096, preload=0,
                arrivalRate=0, appendEntries=32)
    cells = [('inflight-1', dict(inflight=1)), ('inflight-16', dict(inflight=16)),
             ('inflight-64', {}), ('inflight-128', dict(inflight=128)),
             ('payload-4096', dict(payload=4096)), ('payload-32768', dict(payload=32768)),
             ('append-1', dict(appendEntries=1)), ('groups-4', dict(groups=4)),
             ('history-4096', dict(preload=4096)),
             ('arrival-250', dict(arrivalRate=250, inflight=128)),
             ('arrival-1500', dict(arrivalRate=1500, inflight=128, requests=8192)),
             ('arrival-5000', dict(arrivalRate=5000, inflight=128, requests=8192))]
    return [dict(base, name=name) | changes for name, changes in cells]


def schedule():
    result = []
    for cell in scenarios():
        for repetition, order in enumerate(LATIN, 1):
            for position, variant in enumerate(order, 1):
                result.append(dict(name=f'{cell["name"]}-{repetition}-{position}-{variant}',
                                   kind='NORMAL', scenario=cell, repetition=repetition,
                                   position=position, variant=variant))
    for repetition in range(1, 4):
        for position, variant in enumerate(COLD_ORDER, 1):
            result.append(dict(name=f'cold-{repetition}-{position}-{variant}', kind='STORAGE',
                               repetition=repetition, position=position, variant=variant))
    return result


def manifest(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(root.rglob('*')) if p.is_file()
            and p.name not in ('manifest.json', 'matrix-summary.json')}


def validate_result(result, scenario, engine):
    if result.get('status') not in ('PASS', 'OVERLOADED') or result.get('scenario') != scenario:
        raise ValueError('invalid result/scenario')
    if result.get('engine') != engine or result.get('warmupRequestsPerGroup') != 512:
        raise ValueError('engine or fixed warmup mismatch')
    if any(result.get(key) != 'PASS' for key in ('replicaAgreement', 'acknowledgedHistory', 'calculationPlacement')):
        raise ValueError('correctness not proven')
    driver = result['driver']
    rows = driver['rows']
    total = scenario['groups'] * scenario['requests']
    if len(rows) != total or [r['intent'] for r in rows] != list(range(total)):
        raise ValueError('lost, duplicated or reordered intentions')
    expected = {f'group-{i}': 0 for i in range(1, scenario['groups'] + 1)}
    success, drops = [], 0
    for row in rows:
        group = f'group-{row["intent"] % scenario["groups"] + 1}'
        if (row['group'] != group or row['scheduledNanos'] < 0
                or row['completedNanos'] < row['scheduledNanos']):
            raise ValueError('invalid intent routing/schedule')
        if scenario['arrivalRate'] and row['scheduledNanos'] != row['intent'] * 1_000_000_000 // scenario['arrivalRate']:
            raise ValueError('arrival schedule changed')
        if row['outcome'] == 'DRIVER_DROP':
            if not scenario['arrivalRate'] or row['request'] != 0 or row['issuedNanos'] != -1:
                raise ValueError('invalid driver drop')
            drops += 1
        elif row['outcome'] == 'SUCCESS':
            expected[group] += 1
            if (row['request'] != scenario['preload'] + expected[group]
                    or row['issuedNanos'] < row['scheduledNanos']
                    or row['completedNanos'] < row['issuedNanos'] or row['failure']):
                raise ValueError('invalid success identity/timing')
            if not scenario['arrivalRate'] and row['issuedNanos'] != row['scheduledNanos']:
                raise ValueError('closed-loop origin changed')
            success.append(row)
        else:
            raise ValueError('failed or missing accepted result')
        if row['completedNanos'] > driver['elapsedNanos']:
            raise ValueError('completion outside measured driver interval')
    if (driver['issuedPerGroup'] != expected or driver['elapsedNanos'] <= 0
            or not 1 <= driver['pendingHighWater'] <= scenario['inflight']
            or result['status'] != ('OVERLOADED' if drops else 'PASS')):
        raise ValueError('accounting/bounds/status mismatch')
    for group, count in expected.items():
        if (result['verifiedHistoryPerGroup'][group] != count + scenario['preload']
                or result['committedAfter'][group] - result['committedBefore'][group] != count):
            raise ValueError('commit or history count mismatch')
    if not success:
        raise ValueError('no successful measurement')
    before, after = result['resourcesBefore'], result['resourcesAfter']
    expected_delta = {key: after[key] - value if isinstance(value, int)
                      and isinstance(after.get(key), int) and after[key] >= value else 'UNKNOWN'
                      for key, value in before.items()}
    if result['resourcesDelta'] != expected_delta:
        raise ValueError('resource delta mismatch')
    settings = result['nativeSettings']
    if settings.get('nodes') != 3 or settings.get('groups') != scenario['groups']:
        raise ValueError('native topology mismatch')
    if engine == 'JRAFT':
        if settings.get('rpcListeners') != 3 or settings.get('sync') is not True or settings.get('syncMeta') is not True:
            raise ValueError('JRaft listener/durability mismatch')
    elif (settings.get('appendEntries') != scenario['appendEntries']
          or settings.get('batchWaitNanos') != 0 or settings.get('applyStripesPerNode') != 2):
        raise ValueError('HyperRaft write configuration mismatch')
    return dict(successful=len(success), driverDrops=drops, issuedPerGroup=expected,
                pendingHighWater=driver['pendingHighWater'], elapsedNanos=driver['elapsedNanos'],
                tps=len(success) * 1e9 / driver['elapsedNanos'],
                issueLatency=distribution([r['completedNanos'] - r['issuedNanos'] for r in success]),
                scheduleLatency=distribution([r['completedNanos'] - r['scheduledNanos'] for r in success]),
                issueLag=distribution([r['issuedNanos'] - r['scheduledNanos'] for r in success]),
                resourcesDelta=result['resourcesDelta'], nativeSettings=settings)


def cold_summary(folder, cached):
    result = read_json(folder / 'storage-reads.json')
    meta = read_json(folder / 'reads.jfr.metadata.json')
    if (result.get('status') != 'PASS' or result.get('identityVerification') != 'PASS'
            or result.get('committedIndex') != 128 or len(result.get('reads', [])) != 8320
            or meta.get('exportTruncated') is not False):
        raise ValueError('invalid cold read/recording evidence')
    events = [json.loads(line) for line in (folder / 'reads.jfr.jsonl').read_text().splitlines()]
    reads = [event for event in events if event['type'] == 'io.hyperraft.NormalWriteProbe'
             and event['stage'] == 'SEGMENT_READ']
    expected_calls = 128 if cached else 8320
    if len(reads) != expected_calls or any(row['failed'] for row in reads):
        raise ValueError('cold/warm segment probe count mismatch')
    phases = {}
    for phase, count in [('CACHE_COLD', 128), ('CACHE_WARM', 8192)]:
        rows = [row for row in result['reads'] if row['phase'] == phase]
        if len(rows) != count or [r['index'] for r in rows] != [i % 128 + 1 for i in range(count)]:
            raise ValueError('cold/warm identity order mismatch')
        selected = [event for event in reads if rows[0]['startNanos'] <= event['startNanos']
                    and event['endNanos'] <= rows[-1]['endNanos']]
        if len(selected) != (0 if cached and phase == 'CACHE_WARM' else count):
            raise ValueError('cold/warm probe phase coverage mismatch')
        phases[phase] = dict(latency=distribution([r['endNanos'] - r['startNanos'] for r in rows]),
                             segmentCalls=len(selected), decodedRecordBytes=sum(r['bytes'] for r in selected))
    return phases


def validate_receipt(receipt):
    if (receipt.get('status') != 'COMPLETE' or receipt.get('plan') != schedule()
            or len(receipt.get('cases', [])) != 120
            or receipt.get('sources') != receipt.get('finalSources')
            or receipt.get('binaries') != receipt.get('finalBinaries')):
        raise ValueError('incomplete matrix/provenance drift')
    if set(receipt['sources']) != {'BASELINE', 'CANDIDATE'}:
        raise ValueError('runtime source missing')
    for source in receipt['sources'].values():
        if source.get('dirty') is not False:
            raise ValueError('dirty source')
    if receipt.get('harnessSource') != receipt['sources']['CANDIDATE']:
        raise ValueError('common harness source mismatch')
    for runtime, files in receipt['binaries'].items():
        feature = receipt['runtimeFeatures'][runtime]
        if (files.get(receipt.get('harnessJar')) != receipt.get('harnessSha256')
                or files.get(feature['storageJar']) != feature['storageSha256']
                or feature['recentLogCache'] is not (runtime == 'CANDIDATE')):
            raise ValueError('common harness or original/final cache identity mismatch')
    require_matching_dependencies(receipt['binaries']['BASELINE'], receipt['binaries']['CANDIDATE'])
    for plan, actual in zip(schedule(), receipt['cases']):
        if (any(actual.get(key) != value for key, value in plan.items())
                or actual.get('exitCode') != 0 or actual.get('error')):
            raise ValueError('reordered, missing or failed child')


def summarize(root):
    root = Path(root)
    receipt = read_json(root / 'receipt.json')
    validate_receipt(receipt)
    if manifest(root) != read_json(root / 'manifest.json'):
        raise ValueError('matrix raw checksum mismatch')
    if any(p.is_file() and p.stat().st_size for p in (root / 'native-logs').rglob('*')):
        raise ValueError('native signal diagnostic interference')
    normal, cold, common = [], [], None
    for sample in receipt['cases']:
        filename = 'matrix.json' if sample['kind'] == 'NORMAL' else 'storage-reads.json'
        files = list((root / sample['name']).glob('*/' + filename))
        if len(files) != 1:
            raise ValueError('missing or duplicate matrix result')
        folder = files[0].parent
        env = read_json(folder / 'environment.json')
        runtime = 'BASELINE' if sample['variant'] == 'BASELINE' else 'CANDIDATE'
        engine = 'JRAFT' if sample['variant'] == 'JRAFT' else 'HYPERRAFT'
        if env.get('gitCommit') != receipt['sources'][runtime]['commit'] or env.get('gitDirty') is not False:
            raise ValueError('child source identity mismatch')
        if '[Byte Buddy] ERROR' in (root / (sample['name'] + '.log')).read_text(errors='replace'):
            raise ValueError('probe transformation failure')
        if sample['kind'] == 'STORAGE':
            cold.append(dict(sample, phases=cold_summary(folder, runtime == 'CANDIDATE')))
            continue
        contract = {key: env.get(key) for key in ENV_KEYS}
        if any(value is None or value == 'UNKNOWN' for value in contract.values()):
            raise ValueError('unknown matrix environment')
        if common is not None and common != contract:
            raise ValueError('matrix environment changed')
        common = contract
        expected_sync = ('rocksdb-sync-log-and-sync-meta' if engine == 'JRAFT'
                         else 'segmented-wal-force-and-atomic-durable-metadata-v1')
        if (env.get('engine') != engine.lower() or env.get('diagnosticRecording') is not False
                or env.get('physicalObservation') is not True
                or env.get('storageSyncMode') != expected_sync
                or env.get('measurementVersion') != 'normal-fixed-work-v1'
                or env.get('scenario') != sample['scenario']
                or any(arg.startswith('-javaagent:') for arg in env['jvmArguments'])):
            raise ValueError('canonical probe-free workload contract mismatch')
        result = read_json(files[0])
        summary = validate_result(result, sample['scenario'], engine)
        normal.append(dict(sample, **summary, path=str(folder.relative_to(root)), rows=result['driver']['rows']))
    cells = {}
    for scenario in scenarios():
        samples = [sample for sample in normal if sample['scenario'] == scenario]
        histories = [sample['issuedPerGroup'] for sample in samples]
        comparable = all(history == histories[0] for history in histories) and all(not s['driverDrops'] for s in samples)
        variants = {}
        for variant in LATIN[0]:
            selected = [sample for sample in samples if sample['variant'] == variant]
            rows = [row for sample in selected for row in sample['rows'] if row['outcome'] == 'SUCCESS']
            variants[variant] = dict(
                issueLatency=distribution([r['completedNanos'] - r['issuedNanos'] for r in rows]),
                scheduleLatency=distribution([r['completedNanos'] - r['scheduledNanos'] for r in rows]),
                meanDispersion=dispersion([s['issueLatency']['meanMs'] for s in selected]),
                p99Dispersion=dispersion([s['issueLatency']['p99Ms'] for s in selected]),
                throughputDispersion=dispersion([s['tps'] for s in selected]),
                driverDrops=sum(s['driverDrops'] for s in selected))
        cells[scenario['name']] = dict(scenario=scenario,
                latencyRanking='COMPARABLE_FIXED_WORK' if comparable else 'NOT_COMPARABLE_ACCEPTED_HISTORY',
                variants=variants)
    summary = dict(status='COMPLETE', sources=receipt['sources'], environment=common,
                   cells=cells, storageOnly=cold,
                   samples=[{k: v for k, v in sample.items() if k != 'rows'} for sample in normal])
    write_json(root / 'matrix-summary.json', summary)
    return summary


def execute(baseline, candidate, output, data_root):
    roots = dict(BASELINE=baseline.resolve(), CANDIDATE=candidate.resolve())
    output, data_root = output.resolve(), data_root.resolve()
    output.mkdir(parents=True, exist_ok=False)
    write_json(output / 'preflight.json', preflight(data_root, False))
    sources = {key: source_snapshot(root) for key, root in roots.items()}
    if any(source['dirty'] for source in sources.values()):
        raise ValueError('matrix requires clean checkouts')
    harnesses = list((roots['CANDIDATE'] / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib')
                     .glob('hyperraft-benchmark-*.jar'))
    if len(harnesses) != 1:
        raise ValueError('missing common harness')
    harness = harnesses[0]
    installations = {key: binaries(root, harness) for key, root in roots.items()}
    require_matching_dependencies(installations['BASELINE'][1], installations['CANDIDATE'][1])
    receipt = dict(status='RUNNING', sources=sources, harnessSource=sources['CANDIDATE'],
                   harnessJar=str(harness), harnessSha256=hashlib.sha256(harness.read_bytes()).hexdigest(),
                   binaries={key: value[1] for key, value in installations.items()},
                   runtimeFeatures={key: storage_features(value[1]) for key, value in installations.items()},
                   plan=schedule(), cases=[], budgetSeconds=3600, childBudgetSeconds=120)
    write_json(output / 'receipt.json', receipt)
    native = output / 'native-logs'
    native.mkdir()
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java')
    options = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
               '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED', '-Dbenchmark.observe=true']
    options += [f'-Djraft.signal.{key}.dir={native}' for key in
                ['node.describe', 'node.metrics', 'thread.pool.metrics']]
    started = time.monotonic()
    try:
        for plan in schedule():
            remaining = 3600 - (time.monotonic() - started)
            if remaining <= 0:
                raise TimeoutError('matrix budget exhausted')
            name = plan['name']
            runtime = 'BASELINE' if plan['variant'] == 'BASELINE' else 'CANDIDATE'
            engine = 'JRAFT' if plan['variant'] == 'JRAFT' else 'HYPERRAFT'
            if plan['kind'] == 'NORMAL':
                s = plan['scenario']
                extra = []
                arguments = ['io.hyperraft.benchmark.NormalMatrixCase', engine, str(output / name),
                             str(data_root / name), s['name'], *[str(s[key]) for key in
                             ('groups', 'payload', 'inflight', 'requests', 'preload', 'arrivalRate', 'appendEntries')]]
            else:
                extra = ['-Dhyperraft.diagnostics=true', '-Dbenchmark.normalWriteProbes=true', f'-javaagent:{harness}']
                arguments = ['io.hyperraft.benchmark.StorageReadMatrixCase', str(output / name), str(data_root / name)]
            command = [java, *options, *extra, '-cp', installations[runtime][0], *arguments]
            # GNU time counters cover the entire JVM lifecycle, not just driver timing.
            if Path('/usr/bin/time').exists() and os.uname().sysname == 'Linux':
                command = ['/usr/bin/time', '-v', '-o', str(output / f'{name}-lifecycle.txt'), *command]
            before = time.monotonic()
            code, error = run_process(command, output / f'{name}.log', min(120, remaining), cwd=roots[runtime])
            sample = dict(plan, command=command, exitCode=code, error=error,
                          wallSeconds=time.monotonic() - before)
            receipt['cases'].append(sample)
            write_json(output / 'receipt.json', receipt)
            print(f'{name}: exit={code}, error={error}', flush=True)
            if code != 0 or error:
                raise RuntimeError(f'{name} failed; no automatic timing retry')
            filename = 'matrix.json' if plan['kind'] == 'NORMAL' else 'storage-reads.json'
            files = list((output / name).glob('*/' + filename))
            if len(files) != 1:
                raise ValueError('missing or duplicate result')
            if plan['kind'] == 'NORMAL':
                validate_result(read_json(files[0]), plan['scenario'], engine)
            else:
                cold_summary(files[0].parent, runtime == 'CANDIDATE')
            shutil.rmtree(data_root / name, ignore_errors=True)
        receipt['finalSources'] = {key: source_snapshot(root) for key, root in roots.items()}
        receipt['finalBinaries'] = {key: binaries(root, harness)[1] for key, root in roots.items()}
        if receipt['finalSources'] != sources or receipt['finalBinaries'] != receipt['binaries']:
            raise ValueError('source or binary drift')
        receipt['status'] = 'COMPLETE'
    except BaseException as error:
        receipt.update(status='INCOMPLETE', error=str(error))
        raise
    finally:
        receipt['wallSeconds'] = time.monotonic() - started
        write_json(output / 'receipt.json', receipt)
        write_json(output / 'manifest.json', manifest(output))
    return summarize(output)


def validate_fixtures(root):
    expected = dict(name='correctness-fixture', groups=1, payload=29, inflight=16,
                    requests=24, preload=8, arrivalRate=0, appendEntries=32)
    seen = set()
    for path in (root / 'matrix-case-fixtures').glob('*/*/matrix.json'):
        result = read_json(path)
        validate_result(result, expected, result['engine'])
        seen.add(result['engine'])
    if seen != {'HYPERRAFT', 'JRAFT'}:
        raise ValueError('both native matrix export fixtures are required')
    files = list((root / 'storage-read-fixture').glob('*/storage-reads.json'))
    if not files:
        raise ValueError('explicit cold-read fixture missing')
    for path in files:
        cold_summary(path.parent, True)
    print('Native matrix exports and cold-read probe fixtures: PASS')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['run', 'report', 'fixtures'])
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--candidate', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.action == 'fixtures':
        validate_fixtures(args.output)
    elif args.action == 'report':
        summarize(args.output)
    else:
        if not args.baseline or not args.candidate or not args.data_root:
            parser.error('run requires baseline, candidate and data-root')
        execute(args.baseline, args.candidate, args.output, args.data_root)


if __name__ == '__main__':
    main()
