#!/usr/bin/env python3
"""Same-runner normal-write baseline/candidate/JRaft comparison with one harness.

Three B/C/J/J/C/B repetitions, fresh fleets, native durability and complete traces.
Runtime checkouts and the common benchmark JAR are separately identified. This
script reuses the existing process, provenance and correlation mechanisms.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import time
import zipfile

from account_comparison import COMMON_KEYS, result_problems
from execution import preflight, run_process, source_snapshot
from normal_stage_analysis import analyze, STAGES
from normal_repeated_analysis import distribution, dispersion
from normal_stages import manifest
from normal_write_probes import retrieval
from normal_write_attribution import attribution
from normal_replication_analysis import analyze as replication_analysis
from plan import read_json, write_json

ORDER = ['BASELINE', 'CANDIDATE', 'JRAFT', 'JRAFT', 'CANDIDATE', 'BASELINE']


def storage_features(files):
    """Bind cache capability to the actual hashed runtime storage JAR."""
    jars = [path for path in files if Path(path).name.startswith('hyperraft-storage-')]
    if len(jars) != 1:
        raise ValueError('missing or ambiguous storage feature provenance')
    jar = jars[0]
    with zipfile.ZipFile(jar) as archive:
        present = 'io/hyperraft/storage/log/RecentLogEntries.class' in archive.namelist()
    return dict(storageJar=jar, storageSha256=files[jar], recentLogCache=present)


def binaries(root, harness):
    libraries = sorted((root / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib').glob('*.jar'))
    runtime = [path for path in libraries if not path.name.startswith('hyperraft-benchmark-')]
    if not any(path.name.startswith('hyperraft-storage-') for path in runtime):
        raise ValueError('missing runtime distribution')
    paths = [harness, *runtime]
    return os.pathsep.join(map(str, paths)), {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}


def require_matching_dependencies(baseline, candidate):
    def external(files):
        return {Path(p).name: sha for p, sha in files.items() if not Path(p).name.startswith('hyperraft-')}
    if not external(baseline) or external(baseline) != external(candidate):
        raise ValueError('external dependency binary mismatch')


def execute(baseline, candidate, output, data_root):
    roots = {'BASELINE': baseline.resolve(), 'CANDIDATE': candidate.resolve()}
    output, data_root = output.resolve(), data_root.resolve()
    output.mkdir(parents=True, exist_ok=False)
    write_json(output / 'preflight.json', preflight(data_root, False))
    sources = {key: source_snapshot(root) for key, root in roots.items()}
    if any(source['dirty'] for source in sources.values()):
        raise ValueError('comparison requires two clean runtime checkouts')
    harnesses = list((roots['CANDIDATE'] / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib')
                     .glob('hyperraft-benchmark-*.jar'))
    if len(harnesses) != 1:
        raise ValueError('missing or ambiguous common harness')
    harness = harnesses[0]
    installations = {key: binaries(root, harness) for key, root in roots.items()}
    require_matching_dependencies(installations['BASELINE'][1], installations['CANDIDATE'][1])
    receipt = dict(status='RUNNING', sources=sources, order=ORDER, repetitions=3,
                   replicationProbes=True,
                   runtimeFeatures={key: storage_features(value[1]) for key, value in installations.items()},
                   harnessSource=sources['CANDIDATE'], harnessJar=str(harness),
                   harnessSha256=hashlib.sha256(harness.read_bytes()).hexdigest(),
                   binaries={key: value[1] for key, value in installations.items()}, cases=[],
                   budgetSeconds=900, configuredWarmupAndMeasureSeconds=270)
    write_json(output / 'receipt.json', receipt)
    native = output / 'native-logs'
    native.mkdir()
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java')
    options = ['-Xms1g', '-Xmx1g', '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
               '--add-opens=java.base/sun.nio.ch=ALL-UNNAMED', '-Dhyperraft.diagnostics=true',
               '-Dbenchmark.observe=true', '-Dbenchmark.normalWriteProbes=true',
               '-Dbenchmark.replicationProbes=true', f'-javaagent:{harness}']
    options += [f'-Djraft.signal.{key}.dir={native}'
                for key in ['node.describe', 'node.metrics', 'thread.pool.metrics']]
    started = time.monotonic()
    try:
        for repetition in range(1, 4):
            for position, variant in enumerate(ORDER, 1):
                runtime = 'BASELINE' if variant == 'BASELINE' else 'CANDIDATE'
                engine = 'JRAFT' if variant == 'JRAFT' else 'HYPERRAFT'
                name = f'{repetition}-{position}-{variant}'
                remaining = 900 - (time.monotonic() - started)
                if remaining <= 0:
                    raise TimeoutError('comparison budget exhausted')
                command = [java, *options, '-cp', installations[runtime][0],
                           'io.hyperraft.benchmark.NormalStageCase', engine,
                           str(output / name), str(data_root / name)]
                before = time.monotonic()
                code, error = run_process(command, output / f'{name}.log', min(90, remaining), cwd=roots[runtime])
                sample = dict(name=name, repetition=repetition, position=position, variant=variant,
                              runtime=runtime, engine=engine, command=command, exitCode=code,
                              error=error, wallSeconds=time.monotonic() - before)
                receipt['cases'].append(sample)
                write_json(output / 'receipt.json', receipt)
                print(f'{name}: exit={code}, error={error}', flush=True)
                if code != 0 or error:
                    raise RuntimeError(f'{name} failed; no automatic retry')
                folders = list((output / name).glob('*/account.json'))
                if len(folders) != 1:
                    raise ValueError('missing or duplicate case result')
                result = read_json(folders[0])
                if result_problems(result, engine, 'NORMAL'):
                    raise ValueError(f'{name} failed correctness/accounting')
                analyze(folders[0].parent, engine, result['successful'])
                replication_analysis(folders[0].parent)
        receipt['finalSources'] = {key: source_snapshot(root) for key, root in roots.items()}
        if receipt['finalSources'] != sources:
            raise ValueError('source drift')
        receipt['finalBinaries'] = {key: binaries(root, harness)[1] for key, root in roots.items()}
        if receipt['finalBinaries'] != receipt['binaries']:
            raise ValueError('binary drift')
        receipt['status'] = 'COMPLETE'
    except BaseException as error:
        receipt.update(status='INCOMPLETE', error=str(error))
        raise
    finally:
        receipt['wallSeconds'] = time.monotonic() - started
        write_json(output / 'receipt.json', receipt)
        write_json(output / 'manifest.json', manifest(output))
    return summarize(output)


def validate_receipt(receipt):
    if (receipt.get('status') != 'COMPLETE' or receipt.get('order') != ORDER
            or receipt.get('repetitions') != 3 or len(receipt.get('cases', [])) != 18
            or receipt.get('sources') != receipt.get('finalSources')
            or receipt.get('binaries') != receipt.get('finalBinaries')):
        raise ValueError('incomplete comparison, source drift or binary drift')
    if set(receipt['sources']) != {'BASELINE', 'CANDIDATE'}:
        raise ValueError('missing runtime source')
    if receipt.get('harnessSource') != receipt['sources']['CANDIDATE']:
        raise ValueError('common harness source mismatch')
    for files in receipt['binaries'].values():
        if files.get(receipt.get('harnessJar')) != receipt.get('harnessSha256'):
            raise ValueError('common harness binary mismatch')
    require_matching_dependencies(receipt['binaries']['BASELINE'], receipt['binaries']['CANDIDATE'])
    if 'runtimeFeatures' in receipt:
        if set(receipt['runtimeFeatures']) != {'BASELINE', 'CANDIDATE'}:
            raise ValueError('missing runtime cache provenance')
        for runtime, feature in receipt['runtimeFeatures'].items():
            if (type(feature.get('recentLogCache')) is not bool
                    or not Path(feature.get('storageJar', '')).name.startswith('hyperraft-storage-')
                    or receipt['binaries'][runtime].get(feature.get('storageJar')) != feature.get('storageSha256')
                    or not feature.get('storageSha256')):
                raise ValueError('invalid runtime cache provenance')
    if any(s.get('dirty') is not False for s in receipt['sources'].values()):
        raise ValueError('dirty runtime source')
    for n, sample in enumerate(receipt['cases']):
        expected = (n // 6 + 1, n % 6 + 1, ORDER[n % 6])
        if ((sample['repetition'], sample['position'], sample['variant']) != expected
                or sample['exitCode'] != 0 or sample['error']
                or sample['engine'] != ('JRAFT' if sample['variant'] == 'JRAFT' else 'HYPERRAFT')
                or sample['runtime'] != ('BASELINE' if sample['variant'] == 'BASELINE' else 'CANDIDATE')
                or sample['name'] != f'{expected[0]}-{expected[1]}-{expected[2]}'):
            raise ValueError('missing, reordered or failed sample')


def summarize(root):
    root = Path(root)
    receipt = read_json(root / 'receipt.json')
    validate_receipt(receipt)
    if manifest(root) != read_json(root / 'manifest.json'):
        raise ValueError('raw checksum mismatch')
    if any(p.is_file() and p.stat().st_size for p in (root / 'native-logs').rglob('*')):
        raise ValueError('native diagnostic dump interference')
    common, cases = None, []
    for sample in receipt['cases']:
        log = (root / f'{sample["name"]}.log').read_text(errors='replace')
        if '[Byte Buddy] ERROR' in log:
            raise ValueError('probe transformation failed')
        folders = list((root / sample['name']).glob('*/account.json'))
        if len(folders) != 1:
            raise ValueError('missing or duplicate result')
        folder = folders[0].parent
        result, environment = read_json(folders[0]), read_json(folder / 'environment.json')
        problems = result_problems(result, sample['engine'], 'NORMAL')
        runtime = sample['runtime']
        if (environment.get('gitCommit') != receipt['sources'][runtime]['commit']
                or environment.get('gitDirty') is not False
                or environment.get('normalWriteProbes') is not True
                or environment.get('replicationProbes', False) != receipt.get('replicationProbes', False)
                or environment.get('measurementVersion') != 'normal-account-stages-v2'
                or environment.get('executionMode') != 'NORMAL'
                or environment.get('engine') != sample['engine'].lower()
                or environment.get('diagnosticRecording') is not True
                or environment.get('physicalObservation') is not True
                or environment.get('clientTransport') != 'embedded-server-ingress-no-client-rpc'
                or environment.get('recordingProfile') != 'explicit-stage-events-no-async-sampling'):
            problems.append('invalid source or recording contract')
        durability = ('rocksdb-sync-log-and-sync-meta' if sample['engine'] == 'JRAFT'
                      else 'segmented-wal-force-and-atomic-durable-metadata-v1')
        if environment.get('storageSyncMode') != durability:
            problems.append('durability contract mismatch')
        contract = {key: environment.get(key) for key in COMMON_KEYS if key != 'gitCommit'}
        if any(value is None or value == 'UNKNOWN' for value in contract.values()):
            problems.append('unknown comparison environment')
        if common is not None and contract != common:
            problems.append('comparison environment mismatch')
        if problems:
            raise ValueError(f'{sample["name"]}: {problems}')
        common = contract
        stages = analyze(folder, sample['engine'], result['successful'])
        requests = [json.loads(line) for line in (folder / 'request-stages.jsonl').read_text().splitlines()]
        cases.append(dict(variant=sample['variant'], repetition=sample['repetition'], position=sample['position'],
                          path=str(folder.relative_to(root)), successful=result['successful'],
                          total=distribution([r['total'] for r in requests]),
                          tps=result['requestsPerSecond'], stages=stages['stages'], requests=requests,
                          leader=stages['leader'], retrieval=retrieval(folder, sample['variant'],
                              stages['leader'], [r['index'] for r in requests],
                              receipt.get('runtimeFeatures', {}).get(runtime, {}).get('recentLogCache')),
                          attribution=attribution(folder),
                          replicationGates=(replication_analysis(folder)
                                            if receipt.get('replicationProbes') else None)))
    variants = {}
    for variant in ['BASELINE', 'CANDIDATE', 'JRAFT']:
        samples = [c for c in cases if c['variant'] == variant]
        requests = [r for c in samples for r in c['requests']]
        variants[variant] = dict(total=distribution([r['total'] for r in requests]),
            stages={key: distribution([r['stages'][key] for r in requests])
                    if all(key in r['stages'] for r in requests) else None for key, _, _ in STAGES},
            sampleDispersion={key: dispersion([c['total'][key] for c in samples])
                              for key in ['meanMs', 'p50Ms', 'p99Ms']},
            throughputDispersion=dispersion([c['tps'] for c in samples]),
            attributionMeanMs={key: None if samples[0]['attribution']['meansMs'][key] is None else
                sum(c['attribution']['meansMs'][key] * c['successful'] for c in samples) / len(requests)
                for key in samples[0]['attribution']['meansMs']})
    summary = dict(status='COMPLETE', sources=receipt['sources'], harnessSource=receipt['harnessSource'],
                   formalComparison='NOT_COMPARABLE',
                   interpretation='Same-runner fixed-inflight diagnostic with growing history; no fixed-arrival or formal capacity inference',
                   environment=common, variants=variants,
                   cases=[{k: v for k, v in case.items() if k != 'requests'} for case in cases])
    write_json(root / 'comparison.json', summary)
    print(json.dumps({key: value['total'] for key, value in variants.items()}, indent=2))
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['run', 'report'])
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--candidate', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.mode == 'run':
        if not all((args.baseline, args.candidate, args.data_root)):
            parser.error('run requires baseline, candidate and data-root')
        execute(args.baseline, args.candidate, args.output, args.data_root)
    else:
        summarize(args.output)


if __name__ == '__main__':
    main()
