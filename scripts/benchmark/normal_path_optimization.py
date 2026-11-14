#!/usr/bin/env python3
"""Qualify State-path and turn-batched replication against an unchanged control.

This dated experiment owns only pins, matrix and evidence qualification. Shared
execution/reduction functions retain their existing correctness and timing rules;
no historical experiment globals or reports are altered."""
import argparse
import hashlib
import subprocess
from collections import defaultdict
from pathlib import Path

from execution import source_snapshot
from normal_five_changes import Experiment, compatibility, execute, manifest, reduce_output, schedule
from normal_path_breakdown import analyze as path_analysis
from normal_repeated_analysis import distribution
from normal_send_path_analysis import read, summarize
from normal_single_write import run as single_run, validate as single_validate
from normal_write_compare import require_matching_dependencies
from plan import read_json, write_json

REPOSITORY = Path(__file__).resolve().parents[2]
REQUEST = REPOSITORY / 'docs/benchmark/dispatch/2026-11-13-path-optimization.json'
VARIANTS = (
    ('H_BEFORE', 'before', 'HYPERRAFT', 'SHARED', 1),
    ('H_S1', 's1', 'HYPERRAFT', 'SHARED', 1),
    ('H_AFTER', 'r5', 'HYPERRAFT', 'SHARED', 1),
    ('JRAFT', 'r5', 'JRAFT', 'SHARED', 1),
)
EXPERIMENT = Experiment(VARIANTS, admission=True, align_jraft=True, send_path=True,
                        budget_seconds=3600, explicit_order=(
                            (0, 1, 2, 3),
                            (2, 3, 0, 1),
                            (3, 1, 2, 0)))
ACCEPTANCE = dict(metric='probe-free E2E', concurrency=64,
                  meanRatioAtMost=0.5, p99RatioAtMost=1.0)
ANALYSIS_FILES = ('pipeline-paths.json', 'pipeline-deep-summary.json',
                  'delivery-barriers.json')


def request():
    value = read_json(REQUEST)
    expected = dict(experiment='normal-write-path-optimization',
                    cases=len(schedule(EXPERIMENT)) + 12, budgetSeconds=4200,
                    automaticRetry=False, revision=1, acceptance=ACCEPTANCE)
    if any(value.get(key) != item for key, item in expected.items()):
        raise ValueError('explicit path-optimization request does not match its matrix')
    if set(value.get('checkpoints', {})) != {'before', 's1', 'r5'}:
        raise ValueError('all three complete runtime checkpoints must be pinned')
    if any(not isinstance(sha, str) or len(sha) != 40 or sha == '0' * 40
           or any(c not in '0123456789abcdef' for c in sha)
           for sha in value['checkpoints'].values()):
        raise ValueError('checkpoint must be a non-placeholder full commit SHA')
    return value


def roots(filename):
    values = {key: Path(value).resolve() for key, value in read_json(filename).items()}
    pins = request()['checkpoints']
    if set(values) != set(pins):
        raise ValueError('complete checkpoint roots are required')
    for key, root in values.items():
        if key != 'r5' and source_snapshot(root)['commit'] != pins[key]:
            raise ValueError('unpinned complete runtime: ' + key)
    if values['r5'] != REPOSITORY:
        raise ValueError('the common harness must come from the final qualified checkout')
    qualify_final_source(pins['r5'])
    return values


def qualify_final_source(checkpoint):
    """The final harness can evolve; the final optimized production checkpoint cannot drift."""
    changed = subprocess.check_output(
        ['git', 'diff', '--name-only', checkpoint, 'HEAD'], cwd=REPOSITORY, text=True).splitlines()
    allowed = ('docs/', 'scripts/benchmark/', '.github/workflows/', 'hyperraft-benchmark/')
    # Benchmark Java is deliberately common to every runtime; dependency/build
    # changes could alter their meaning and require a new production checkpoint.
    if any(not name.startswith(allowed) or name.endswith(('.gradle', '.gradle.kts'))
           for name in changed):
        raise ValueError('final production/build source drift from the optimized checkpoint')
    return changed


def qualification(runtime_roots=None):
    pins = request()['checkpoints']
    proof = dict(checkpoints=pins, finalProductionUnchanged=True,
                 allowedFinalChanges=qualify_final_source(pins['r5']))
    if runtime_roots is None:
        proof['source'] = source_snapshot(REPOSITORY)
    else:
        proof['sources'] = {key: source_snapshot(root) for key, root in runtime_roots.items()}
    return proof


def require_qualification(receipt, cold=False):
    proof = receipt.get('runtimeQualification', {})
    pins = request()['checkpoints']
    field = 'source' if cold else 'sources'
    if (proof.get('checkpoints') != pins or proof.get('finalProductionUnchanged') is not True
            or proof.get(field) != receipt[field]):
        raise ValueError('missing or mismatched runtime qualification proof')
    allowed = ('docs/', 'scripts/benchmark/', '.github/workflows/', 'hyperraft-benchmark/')
    changes = proof.get('allowedFinalChanges')
    if not isinstance(changes, list) or any(
            not name.startswith(allowed) or name.endswith(('.gradle', '.gradle.kts'))
            for name in changes):
        raise ValueError('unqualified final production/build changes')
    sources = [receipt['source']] if cold else list(receipt['sources'].values())
    if any(source.get('dirty') is not False for source in sources):
        raise ValueError('qualified runtime source must be clean')
    if not cold and (set(receipt['sources']) != set(pins) or any(
            receipt['sources'][key].get('commit') != sha
            for key, sha in pins.items() if key != 'r5')):
        raise ValueError('unpinned complete runtime in qualification proof')


def require_binary_contract(receipt):
    """Independently verify the common harness and external jars in archived evidence."""
    pins = request()['checkpoints']
    binaries = receipt.get('binaries', {})
    harness = receipt.get('harness')
    if (set(receipt['sources']) != set(pins) or set(binaries) != set(pins)
            or not isinstance(harness, str)
            or not Path(harness).name.startswith('hyperraft-benchmark-')):
        raise ValueError('incomplete runtime or common harness manifest')
    hashes = {files.get(harness) for files in binaries.values()}
    if len(hashes) != 1 or None in hashes:
        raise ValueError('different or missing common harness digest')
    for files in binaries.values():
        names = [Path(path).name for path in files]
        if (len(set(names)) != len(names)
                or not any(name.startswith('hyperraft-runtime-') for name in names)
                or not any(name.startswith('hyperraft-storage-') for name in names)
                or any(not isinstance(digest, str) or len(digest) != 64
                       or any(character not in '0123456789abcdef' for character in digest)
                       for digest in files.values())):
            raise ValueError('invalid complete runtime binary manifest')
        require_matching_dependencies(binaries['r5'], files)


def require_steady_terminal(output):
    """Check the linked steady artifact before accepting or starting cold work."""
    receipt = read_json(output / 'receipt.json')
    require_qualification(receipt)
    plan = schedule(EXPERIMENT)
    if (receipt.get('status') != 'COMPLETE' or receipt.get('plan') != plan
            or len(receipt.get('cases', [])) != len(plan)
            or receipt.get('sources') != receipt.get('finalSources')
            or receipt.get('binaries') != receipt.get('finalBinaries')
            or receipt.get('wallSeconds', float('inf')) > EXPERIMENT.budget_seconds
            or any(source.get('dirty') is not False for source in receipt['sources'].values())):
        raise ValueError('incomplete steady artifact for cold comparison')
    if any(case.get('name') != cell['name'] or case.get('exitCode') != 0 or case.get('error')
           for case, cell in zip(receipt['cases'], plan)):
        raise ValueError('failed steady case for cold comparison')
    if read_json(output / 'manifest.json') != manifest(output):
        raise ValueError('steady artifact digest mismatch')
    require_binary_contract(receipt)
    qualified = output / 'summary.json'
    if not qualified.is_file():
        raise ValueError('steady deep validation has not completed')
    summary = read_json(qualified)
    if (summary.get('structuralQualification') != validation_stamp(output)
            or summary.get('sources') != receipt['sources']
            or summary.get('workflow') != receipt['workflow']):
        raise ValueError('steady deep validation is not bound to this artifact')
    return receipt


def validation_stamp(output):
    """Bind completed correlation/partition validation to the immutable raw manifest."""
    return dict(schema=1, status='PASS',
                manifestSha256=hashlib.sha256((output / 'manifest.json').read_bytes()).hexdigest(),
                cases=len(schedule(EXPERIMENT)), diagnosticRequestsPerVariant=6144,
                variants=[variant for variant, *_ in VARIANTS])


def analysis_digests(report):
    """Bind derived child views to the raw validation that generated them."""
    return {name: hashlib.sha256((report / name).read_bytes()).hexdigest()
            for name in ANALYSIS_FILES}


def require_analysis_digests(report, summary):
    """Reject missing or mixed-run child views before publishing their timings."""
    if summary.get('analysisDigests') != analysis_digests(report):
        raise ValueError('derived analysis differs from qualified sidecar digests')


def require_native_settings(engine, kind, native, durability=None, replication_window=1):
    """Reject unequal native settings; retain compatibility with archived labels.

    The historical durability label described an older implementation and is not
    physical I/O evidence. New experiments can require an exact semantic label
    and independently qualify the implementation at each pinned source commit.
    """
    if engine == 'JRAFT':
        expected = dict(maxReplicatorInflightMsgs=1, maxEntriesSize=32,
                        maxByteCountPerRpc=49152, applyBatch=32, pipeline=True,
                        sync=True, syncMeta=True, disruptorBufferSize=4096)
    elif kind != 'diagnostic':
        labels = ((durability,) if durability is not None else (
            'WAL force; metadata replace and directory force; committed Apply success',
            'Durable log and recovery metadata before committed Apply success'))
        if native.get('durability') not in labels:
            raise ValueError(engine + ' native configuration mismatch: durability contract')
        expected = dict(replicationWindowRequested=replication_window, appendEntries=32,
                        appendBytes=49152, batchWaitNanos=0, nodes=3, groups=1,
                        durability=native['durability'])
    else:
        # The H diagnostic target has no native-settings projection. Its window,
        # mode and successful Apply history are independently checked by the
        # shared case validator; do not invent missing native values here.
        return
    if any(native.get(key) != value for key, value in expected.items()):
        raise ValueError(engine + ' native configuration mismatch')


def validate(output, report):
    receipt = read_json(output / 'receipt.json')
    if receipt['wallSeconds'] > EXPERIMENT.budget_seconds:
        raise ValueError('path-optimization measurement budget exceeded')
    require_qualification(receipt)
    require_binary_contract(receipt)
    summary = reduce_output(output, experiment=EXPERIMENT, write_summary=False)
    for key, sha in request()['checkpoints'].items():
        if key != 'r5' and summary['sources'][key]['commit'] != sha:
            raise ValueError('unpinned measured runtime: ' + key)
    for case in summary['samples']:
        filename = 'account.json' if case['kind'] == 'diagnostic' else 'matrix.json'
        native = read_json(output / case['folder'] / filename)['nativeSettings']
        require_native_settings(case['engine'], case['kind'], native)
    deep, paths = {}, {}
    for variant, _, _, _, _ in VARIANTS:
        cases = [case for case in summary['samples']
                 if case['kind'] == 'diagnostic' and case['variant'] == variant]
        samples = [read(output / case['folder'], require_ack=True, allow_retry_unknown=True)
                   for case in cases]
        if len(samples) != 3 or any(sample['count'] != 2048 for sample in samples):
            raise ValueError('incomplete correlated checkpoint cohort: ' + variant)
        deep[variant] = summarize(samples)
        costs, unknown = defaultdict(list), []
        for case in cases:
            detail = path_analysis(output / case['folder'], allow_retry_unknown=True)
            unknown.extend(dict(folder=case['folder'], requestId=rid)
                           for rid in detail['unknownFirstAckAttemptRequests'])
            for key, values in detail['values'].items():
                costs[key].extend(values)
        paths[variant] = {key: distribution(values) for key, values in costs.items()}
        paths[variant]['coverage'] = dict(totalRequests=6144,
                                          unknownFirstAckAttemptRequests=unknown)
    from normal_delivery_barriers import analyze as delivery_barriers
    barriers = {}
    for variant, *_ in VARIANTS:
        cases = [case for case in summary['samples']
                 if case['kind'] == 'diagnostic' and case['variant'] == variant]
        barriers[variant] = [delivery_barriers(output / case['folder']) for case in cases]
    report.mkdir(parents=True, exist_ok=True)
    write_json(report / 'delivery-barriers.json', barriers)
    write_json(report / 'pipeline-deep-summary.json', deep)
    write_json(report / 'pipeline-paths.json', paths)
    summary['analysisDigests'] = analysis_digests(report)
    summary['structuralQualification'] = validation_stamp(output)
    write_json(report / 'pipeline-summary.json', summary)
    write_json(output / 'summary.json', summary)
    return summary


def validate_cold_population(output, report, replication_window=1):
    from normal_delivery_analysis import analyze as delivery_analysis
    summary = single_validate(output, report, write_summary=False, replication_window=replication_window)
    for sample in summary['samples']:
        if sample['diagnostic']:
            sample['deliveryDetail'] = delivery_analysis(
                output / sample['folder'], sample, require_startup=True)
    report.mkdir(parents=True, exist_ok=True)
    write_json(report / 'single-summary.json', summary)
    return summary


def validate_cold(output, report):
    cold = read_json(output / 'receipt.json')
    require_qualification(cold, cold=True)
    steady = require_steady_terminal(output.parent / 'measurement')
    if (cold['source'] != steady['sources']['r5']
            or cold['binaries'] != steady['binaries']['r5']
            or cold['workflow'] != steady['workflow']):
        raise ValueError('cold/steady final source, harness or workflow mismatch')
    return validate_cold_population(output, report)


def qualify(runtime_roots, output, data):
    compatibility(runtime_roots, output, data, EXPERIMENT)
    for key in (*runtime_roots, 'jraft-aligned'):
        files = list((output / key).glob('*/account.json'))
        if len(files) != 1:
            raise ValueError('missing checkpoint compatibility fixture: ' + key)
        folder = files[0].parent
        if read(folder, require_ack=True, allow_retry_unknown=True)['count'] != 128:
            raise ValueError('send/ACK compatibility failed: ' + key)
        if path_analysis(folder, allow_retry_unknown=True)['count'] != 128:
            raise ValueError('path partition compatibility failed: ' + key)
        from normal_delivery_barriers import analyze as delivery_barriers
        barrier = delivery_barriers(folder)
        if key != 'jraft-aligned' and (barrier.get('status') != 'PASS' or barrier.get('count') != 128):
            raise ValueError('delivery barrier compatibility failed: ' + key)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['request', 'compatibility', 'run', 'validate',
                                           'cold', 'validate-cold'])
    for name in ('roots', 'output', 'data-root', 'report'):
        parser.add_argument('--' + name, type=Path)
    args = parser.parse_args()
    if args.action == 'request':
        print(request())
    elif args.action == 'compatibility':
        qualify(roots(args.roots), args.output.resolve(), args.data_root.resolve())
    elif args.action == 'run':
        runtime_roots = roots(args.roots)
        execute(runtime_roots, args.output.resolve(), args.data_root.resolve(), EXPERIMENT,
                qualification=qualification(runtime_roots), reduce_results=False)
        validate(args.output.resolve(), args.report.resolve())
    elif args.action == 'validate':
        validate(args.output.resolve(), args.report.resolve())
    elif args.action == 'cold':
        require_steady_terminal(args.output.parent / 'measurement')
        single_run(args.output, args.data_root, args.report, atomic=True,
                   qualification=qualification(), reduce_results=False)
        validate_cold(args.output, args.report)
    else:
        validate_cold(args.output, args.report)
