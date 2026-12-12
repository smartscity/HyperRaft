#!/usr/bin/env python3
"""Bounded, same-runner attribution across five independent normal-write changes."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import time
from dataclasses import dataclass

from execution import preflight, run_process, source_snapshot
from normal_matrix import validate_result
from normal_repeated_analysis import distribution
from normal_stage_analysis import analyze
from normal_write_compare import binaries, require_matching_dependencies
from normal_replication_analysis import analyze as replication_analysis
from normal_write_probes import retrieval
from normal_write_attribution import attribution
from plan import read_json, write_json

VARIANTS = [
    ('R0_COPY', 'r0', 'HYPERRAFT', 'COPY', 1),
    ('R1_COPY', 'r1', 'HYPERRAFT', 'COPY', 1),
    ('R2_SHARED', 'r1', 'HYPERRAFT', 'SHARED', 1),
    ('R3_SHARED', 'r3', 'HYPERRAFT', 'SHARED', 1),
    ('R4_W1', 'r4', 'HYPERRAFT', 'SHARED', 1),
    ('R4_W2', 'r4', 'HYPERRAFT', 'SHARED', 2),
    ('R4_W4', 'r4', 'HYPERRAFT', 'SHARED', 4),
    ('R4_W8', 'r4', 'HYPERRAFT', 'SHARED', 8),
    ('R5_W1', 'r5', 'HYPERRAFT', 'SHARED', 1),
    ('J_COPY', 'r5', 'JRAFT', 'COPY', 1),
    ('J_SHARED', 'r5', 'JRAFT', 'SHARED', 1),
]
BUDGET_SECONDS = 4200
CHILD_SECONDS = 120


@dataclass(frozen=True)
class Experiment:
    """An immutable bounded variant matrix; execution and validation share it."""
    variants: tuple
    admission: bool = False
    align_jraft: bool = False
    effective: bool = False


EFFECTIVE_PAIR = Experiment((
    ('H_EFFECTIVE_2', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('J_EFFECTIVE_2', 'r5', 'JRAFT', 'SHARED', 2),
), align_jraft=True, effective=True)


def replication_options(experiment, window):
    options = [f'-Dbenchmark.replication.requests={window}']
    if experiment and experiment.align_jraft:
        options += ['-Dbenchmark.alignJraft=true', '-Dbenchmark.append.entries=32']
    if experiment and experiment.effective:
        if window != 2 or not experiment.align_jraft:
            raise ValueError('effective comparison requires two slots and the aligned adapter')
        options.append('-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1')
    return options


def validate_effective(engine, settings):
    """Check both native limits and the interpretation recorded by the live adapters."""
    common = dict(mode='EFFECTIVE_V1', requestedEffectiveWindow=2,
                  sourceDerivedDataWindow=2, observedDataWindow='NOT_MEASURED_IN_CASE')
    policies = settings.get('replicationPolicy')
    if engine == 'JRAFT':
        native = dict(maxReplicatorInflightMsgs=1, pipeline=True, maxBodySize=49152,
                      maxEntriesSize=32, applyBatch=32, sync=True, syncMeta=True)
        expected = dict(common, nativeConfiguredWindow=1, appendBodyThreshold=49152)
        policies = [policies]
    elif engine == 'HYPERRAFT':
        native = dict(replicationWindowRequested=2, appendEntries=32, appendBytes=49152)
        expected = dict(common, nativeConfiguredWindow=2, nativeInflightByteBudget=98304)
        if not isinstance(policies, list) or len(policies) != 3:
            raise ValueError('require all three HyperRaft replication configurations')
    else:
        raise ValueError('unexpected engine')
    if any(settings.get(k) != v for k, v in native.items()):
        raise ValueError('effective comparison native settings differ')
    if any(not isinstance(policy, dict) or any(policy.get(k) != v for k, v in expected.items())
           for policy in policies):
        raise ValueError('missing or mismatched effective replication policy')


def effective_targets(samples):
    """Compare each same-history pair independently. Never average percentiles."""
    rows = []
    for kind in ('fixed-default', 'fixed-history'):
        for repetition in (1, 2, 3):
            pair = [s for s in samples if s['kind'] == kind and s['repetition'] == repetition]
            metrics = {s['engine']: s['issueLatency'] for s in pair}
            if len(pair) != 2 or set(metrics) != {'HYPERRAFT', 'JRAFT'}:
                raise ValueError('missing or duplicate fixed-work engine')
            h, j = metrics['HYPERRAFT'], metrics['JRAFT']
            if any(not (0 < row[key] < float('inf')) for row in (h, j) for key in ('meanMs', 'p99Ms')):
                raise ValueError('invalid fixed-work latency')
            mean = h['meanMs'] / j['meanMs']
            tail = h['p99Ms'] / j['p99Ms']
            rows.append(dict(kind=kind, repetition=repetition, meanRatio=mean, p99Ratio=tail,
                             parity=mean <= 1 and tail <= 1, double=mean <= 0.5 and tail <= 1))
    return dict(scope='embedded fixed work by repetition', pairs=rows,
                parityAll=all(row['parity'] for row in rows),
                doubleAll=all(row['double'] for row in rows))


def schedule(experiment=None):
    variants = list(experiment.variants) if experiment else VARIANTS
    orders = [variants, list(reversed(variants)), variants[5:] + variants[:5]]
    result = []
    for kind in ['fixed-default', 'fixed-history', 'diagnostic']:
        for repetition, order in enumerate(orders, 1):
            for position, (variant, runtime, engine, history, window) in enumerate(order, 1):
                result.append(dict(name=f'{kind}-{repetition}-{position}-{variant}', kind=kind,
                    repetition=repetition, position=position, variant=variant, runtime=runtime,
                    engine=engine, history=history, window=window))
    if experiment and experiment.effective:
        for sample in result:
            sample['windowAlignment'] = 'EFFECTIVE_V1'
    return result


def scenario(kind):
    return dict(name=kind, groups=1, payload=29, inflight=64, requests=4096,
                preload=4096 if kind == 'fixed-history' else 0, arrivalRate=0, appendEntries=32)


def manifest(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(root.rglob('*')) if p.is_file()
            and p.name not in ('manifest.json', 'summary.json')}


def validate_case(folder, sample, source, expected=2048, fixture=False, admission=False):
    env = read_json(folder / 'environment.json')
    if (env.get('gitCommit') != source['commit'] or (not fixture and env.get('gitDirty') is not False)
            or env.get('engine') != sample['engine'].lower()):
        raise ValueError('source identity or engine mismatch')
    for key in ['jdkVersion', 'cpuModel', 'cpuCores', 'filesystem', 'isolation']:
        if env.get(key) in (None, 'UNKNOWN'):
            raise ValueError('unknown environment: ' + key)
    diagnostic = sample['kind'] == 'diagnostic'
    if env.get('diagnosticRecording') is not diagnostic or env.get('physicalObservation') is not True:
        raise ValueError('observation mode mismatch')
    result = read_json(folder / ('account.json' if diagnostic else 'matrix.json'))
    if sample.get('windowAlignment') == 'EFFECTIVE_V1':
        validate_effective(sample['engine'], result.get('nativeSettings', {}))
    if result.get('accountHistory') != sample['history']:
        raise ValueError('business model mismatch')
    if not diagnostic:
        summary = validate_result(result, scenario(sample['kind']), sample['engine'])
        if summary['driverDrops']:
            raise ValueError('fixed-work comparison cannot discard intentions')
        if sample['engine'] == 'HYPERRAFT' and result['nativeSettings']['replicationWindowRequested'] != sample['window']:
            raise ValueError('window mismatch')
        return summary, env
    if (result.get('status') != 'PASS' or result.get('fixedRequests') != expected
            or result.get('successful') != expected or result.get('warmupRequests') != 512
            or result.get('replicationWindowRequested') != sample['window']
            or any(result.get(key) != 'PASS' for key in ['replicaAgreement', 'acknowledgedHistory', 'calculationPlacement'])):
        raise ValueError('incomplete fixed-work diagnostic')
    stages = analyze(folder, sample['engine'], expected)
    requests = [json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
    summary = dict(stages=stages, sameRequestCoreWait=distribution([
        r['stages']['admission'] + r['stages']['commit_ready'] + r['stages']['apply_dispatch']
        for r in requests]))
    summary['attribution'] = attribution(folder)
    if sample['engine'] == 'HYPERRAFT':
        if admission:
            from normal_admission_analysis import analyze as admission_analysis
            summary['admission'] = admission_analysis(folder)
        summary['replication'] = replication_analysis(folder)
        summary['retrieval'] = retrieval(folder, 'CANDIDATE', stages['leader'],
                                         [r['index'] for r in requests], cache_present=True)
    return summary, env


def reduce_output(output, verify_manifest=True, experiment=None):
    receipt = read_json(output/'receipt.json')
    plan = schedule(experiment)
    if receipt['status'] != 'COMPLETE' or receipt['plan'] != plan or len(receipt['cases']) != len(plan):
        raise ValueError('incomplete plan')
    if verify_manifest and read_json(output/'manifest.json') != manifest(output):
        raise ValueError('artifact digest mismatch')
    if receipt['sources'] != receipt['finalSources'] or receipt['binaries'] != receipt['finalBinaries']:
        raise ValueError('source/binary drift')
    common = None
    samples = []
    for plan, case in zip(receipt['plan'], receipt['cases']):
        if case['name'] != plan['name'] or case['exitCode'] != 0 or case['error']:
            raise ValueError('case order or exit mismatch')
        if experiment and experiment.effective:
            required = replication_options(experiment, plan['window'])
            if not all(option in case['command'] for option in required):
                raise ValueError('missing effective window launch options')
        folder = output/case['folder']
        summary, env = validate_case(folder, plan, receipt['sources'][plan['runtime']],
                                    admission=bool(experiment and experiment.admission))
        contract = {key: env.get(key) for key in ['jdkVersion', 'jdkVendor', 'os', 'architecture',
                    'cpuModel', 'cpuCores', 'memoryBytes', 'filesystem', 'disk', 'isolation', 'consistency']}
        if common is not None and common != contract:
            raise ValueError('same-runner contract drift')
        common = contract
        log = (output/(case['name']+'.log')).read_text(errors='replace')
        if '[Byte Buddy] ERROR' in log:
            raise ValueError('probe transform failure')
        samples.append(dict(plan, folder=case['folder'], **summary))
    if any(p.is_file() and p.stat().st_size for p in (output/'native-logs').rglob('*')):
        raise ValueError('native signal diagnostic interference')
    summary = dict(status='COMPLETE', sources=receipt['sources'], environment=common,
                   workflow=receipt.get('workflow', {}),
                   samples=samples, scope='Hosted same-JVM three-replica experiment; not dedicated capacity')
    if experiment and experiment.effective:
        summary['performanceTargets'] = effective_targets(samples)
    write_json(output/'summary.json', summary)
    return summary


def validate_fixtures(root):
    for engine in ['HYPERRAFT', 'JRAFT']:
        files = list((root/engine).glob('*/account.json'))
        if not files:
            raise ValueError('missing fixed-work native fixture: '+engine)
        folder = max(files, key=lambda p: p.stat().st_mtime).parent
        env, result = read_json(folder/'environment.json'), read_json(folder/'account.json')
        sample = dict(kind='diagnostic', engine=engine, history=result['accountHistory'],
                      window=result['replicationWindowRequested'])
        validate_case(folder, sample, {'commit': env['gitCommit']}, expected=128, fixture=True)
        print(engine+': complete 128-request diagnostic/probe fixture', flush=True)


def compatibility(roots, output, data, experiment=None):
    """Small fixed-operation correctness fixtures; no performance ranking."""
    output.mkdir(parents=True, exist_ok=False)
    harnesses = list((roots['r5']/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib').glob('hyperraft-benchmark-*.jar'))
    if len(harnesses) != 1:
        raise ValueError('one final harness required')
    harness = harnesses[0]
    java = str(Path(os.environ['JAVA_HOME'])/'bin/java')
    native = output/'native-logs'
    native.mkdir()
    for key in (sorted(roots) if experiment else ['r0', 'r1', 'r3', 'r4']):
        history = 'COPY' if key == 'r0' else 'SHARED'
        window = 2 if experiment and experiment.effective else (8 if key == 'r4' else 1)
        cp, _ = binaries(roots[key], harness)
        options = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
            '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED', '-Dbenchmark.observe=true',
            '-Dhyperraft.diagnostics=true', '-Dbenchmark.normalWriteProbes=true',
            '-Dbenchmark.replicationProbes=true', '-Dbenchmark.stage.requests=128',
            *replication_options(experiment, window), f'-Dhyperraft.benchmark.accountHistory={history}',
            f'-javaagent:{harness}']
        options += [f'-Djraft.signal.{kind}.dir={native}' for kind in
                    ['node.describe', 'node.metrics', 'thread.pool.metrics']]
        if experiment and experiment.admission:
            options += ['-Dbenchmark.admissionProbes=true']
        command = [java, *options, '-cp', cp, 'io.hyperraft.benchmark.NormalStageCase', 'HYPERRAFT',
                   str(output/key), str(data/key)]
        code, error = run_process(command, output/(key+'.log'), 120, cwd=roots[key])
        if code != 0 or error:
            raise ValueError('common harness compatibility failed: '+key)
        files = list((output/key).glob('*/account.json'))
        if len(files) != 1:
            raise ValueError('missing compatibility result: '+key)
        validate_case(files[0].parent, dict(kind='diagnostic', engine='HYPERRAFT', history=history,
            window=window), source_snapshot(roots[key]), expected=128,
            admission=bool(experiment and experiment.admission))
        if experiment and experiment.effective:
            validate_effective('HYPERRAFT', read_json(files[0])['nativeSettings'])
        print(key+': common harness and all 128 timelines PASS', flush=True)
        shutil.rmtree(data/key)
    if experiment and experiment.align_jraft:
        # Verify the aligned native JRaft options before any timed sample.
        key = 'r5'
        cp, _ = binaries(roots[key], harness)
        folder = output/'jraft-aligned'
        jraft_window = 2 if experiment.effective else 1
        options = [item for item in options if not item.startswith('-Dbenchmark.replication.requests=')]
        options.append(f'-Dbenchmark.replication.requests={jraft_window}')
        command = [java, *options, '-cp', cp, 'io.hyperraft.benchmark.NormalStageCase',
                   'JRAFT', str(folder), str(data/'jraft-aligned')]
        code, error = run_process(command, output/'jraft-aligned.log', 120, cwd=roots[key])
        if code != 0 or error:
            raise ValueError('aligned JRaft compatibility failed')
        files = list(folder.glob('*/account.json'))
        if len(files) != 1:
            raise ValueError('missing aligned JRaft fixture')
        validate_case(files[0].parent, dict(kind='diagnostic',engine='JRAFT',history='SHARED',window=jraft_window),
                      source_snapshot(roots[key]),expected=128)
        native = read_json(files[0])['nativeSettings']
        if experiment.effective:
            validate_effective('JRAFT', native)
        expected = dict(maxReplicatorInflightMsgs=1,maxEntriesSize=32,maxByteCountPerRpc=49152,
                        applyBatch=32,pipeline=True,sync=True,syncMeta=True)
        if any(native.get(k) != v for k,v in expected.items()):
            raise ValueError('aligned JRaft fixture options differ')
        shutil.rmtree(data/'jraft-aligned')
        print('JRaft: aligned options and all 128 timelines PASS',flush=True)


def execute(roots, output, data, experiment=None):
    output.mkdir(parents=True, exist_ok=False)
    write_json(output/'preflight.json', preflight(data, False))
    sources = {key: source_snapshot(root) for key, root in roots.items()}
    if any(source['dirty'] for source in sources.values()):
        raise ValueError('clean runtime checkouts required')
    jars = list((roots['r5']/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib').glob('hyperraft-benchmark-*.jar'))
    if len(jars) != 1:
        raise ValueError('one common harness required')
    harness = jars[0]
    installs = {key: binaries(root, harness) for key, root in roots.items()}
    for install in installs.values():
        require_matching_dependencies(installs['r5'][1], install[1])
    receipt = dict(status='RUNNING', sources=sources, harness=str(harness),
        workflow=dict(runId=os.environ.get('GITHUB_RUN_ID'), attempt=os.environ.get('GITHUB_RUN_ATTEMPT')),
        binaries={key: value[1] for key, value in installs.items()}, plan=schedule(experiment), cases=[],
        budgetSeconds=BUDGET_SECONDS, childBudgetSeconds=CHILD_SECONDS)
    write_json(output/'receipt.json', receipt)
    native = output/'native-logs'
    native.mkdir()
    java = str(Path(os.environ['JAVA_HOME'])/'bin/java')
    common = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
              '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED', '-Dbenchmark.observe=true']
    common += [f'-Djraft.signal.{key}.dir={native}' for key in
               ['node.describe', 'node.metrics', 'thread.pool.metrics']]
    started = time.monotonic()
    try:
        for sample in schedule(experiment):
            remaining = BUDGET_SECONDS - (time.monotonic() - started)
            if remaining <= 0:
                raise TimeoutError('five-change budget exhausted')
            name = sample['name']
            options = [f'-Dhyperraft.benchmark.accountHistory={sample["history"]}',
                       *replication_options(experiment, sample['window'])]
            if sample['kind'] == 'diagnostic':
                if experiment and experiment.admission:
                    options += ['-Dbenchmark.admissionProbes=true']
                options += ['-Dhyperraft.diagnostics=true', '-Dbenchmark.normalWriteProbes=true',
                            '-Dbenchmark.replicationProbes=true', '-Dbenchmark.stage.requests=2048',
                            f'-javaagent:{harness}']
                arguments = ['io.hyperraft.benchmark.NormalStageCase', sample['engine'], str(output/name), str(data/name)]
                filename = 'account.json'
            else:
                cell = scenario(sample['kind'])
                arguments = ['io.hyperraft.benchmark.NormalMatrixCase', sample['engine'], str(output/name),
                    str(data/name), cell['name'], *[str(cell[key]) for key in
                    ['groups', 'payload', 'inflight', 'requests', 'preload', 'arrivalRate', 'appendEntries']]]
                filename = 'matrix.json'
            command = [java, *common, *options, '-cp', installs[sample['runtime']][0], *arguments]
            if os.uname().sysname == 'Linux':
                command = ['/usr/bin/time', '-v', '-o', str(output/(name+'-lifecycle.txt')), *command]
            before = time.monotonic()
            code, error = run_process(command, output/(name+'.log'), min(CHILD_SECONDS, remaining),
                                      cwd=roots[sample['runtime']])
            case = dict(name=name, command=command, exitCode=code, error=error, wallSeconds=time.monotonic()-before)
            receipt['cases'].append(case)
            write_json(output/'receipt.json', receipt)
            print(f'{name}: exit={code}, error={error}', flush=True)
            if code != 0 or error:
                raise RuntimeError('invalid child; no automatic timing retry: '+name)
            files = list((output/name).glob('*/'+filename))
            if len(files) != 1:
                raise ValueError('missing or duplicate result')
            case['folder'] = str(files[0].parent.relative_to(output))
            validate_case(files[0].parent, sample, sources[sample['runtime']],
                          admission=bool(experiment and experiment.admission))
            write_json(output/'receipt.json', receipt)
            shutil.rmtree(data/name)
        receipt['finalSources'] = {key: source_snapshot(root) for key, root in roots.items()}
        receipt['finalBinaries'] = {key: binaries(root, harness)[1] for key, root in roots.items()}
        receipt['status'] = 'COMPLETE'
    except BaseException as error:
        receipt.update(status='INCOMPLETE', error=str(error))
        raise
    finally:
        receipt['wallSeconds'] = time.monotonic()-started
        write_json(output/'receipt.json', receipt)
        write_json(output/'manifest.json', manifest(output))
    return reduce_output(output, experiment=experiment)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['run', 'validate', 'fixtures', 'compatibility'])
    parser.add_argument('--roots', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--data-root', type=Path)
    parser.add_argument('--effective-pair', action='store_true',
                        help='use the current distribution with two effective data slots per peer')
    args = parser.parse_args()
    experiment = EFFECTIVE_PAIR if args.effective_pair else None
    if args.effective_pair and args.command == 'fixtures':
        parser.error('use compatibility for effective-window fixtures')
    if args.command == 'fixtures':
        validate_fixtures(args.output.resolve())
    elif args.command == 'validate':
        reduce_output(args.output.resolve(), experiment=experiment)
    else:
        runner = compatibility if args.command == 'compatibility' else execute
        roots = ({'r5': Path.cwd()} if args.effective_pair else
                 {key: Path(value).resolve() for key, value in read_json(args.roots).items()})
        runner(roots, args.output.resolve(), args.data_root.resolve(), experiment=experiment)
