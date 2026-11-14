#!/usr/bin/env python3
"""Pinned full-runtime pipeline comparison, with a common current benchmark harness."""
import argparse
from pathlib import Path
from execution import source_snapshot
from normal_five_changes import Experiment, compatibility, execute, reduce_output
from normal_single_write import fixtures as single_fixtures, run as single_run, validate as single_validate
from normal_send_path_analysis import read, summarize
from normal_path_breakdown import analyze as path_analysis
from normal_repeated_analysis import distribution
from collections import defaultdict
from plan import read_json, write_json

BASELINE = '1764471abffad1e983a3ccec899b92bae6cafdc3'
EXPERIMENT = Experiment((('H_BEFORE', 'before', 'HYPERRAFT', 'SHARED', 1),
                         ('H_AFTER', 'r5', 'HYPERRAFT', 'SHARED', 1),
                         ('JRAFT', 'r5', 'JRAFT', 'SHARED', 1)),
                        admission=True, align_jraft=True, send_path=True, budget_seconds=1800, balanced_order=True)


def roots(previous):
    result = {'before': previous.resolve(), 'r5': Path(__file__).resolve().parents[2]}
    if source_snapshot(result['before'])['commit'] != BASELINE:
        raise ValueError('pipeline baseline must be pinned to 1764471')
    return result


def validate(output, report):
    receipt = read_json(output / 'receipt.json')
    if receipt['wallSeconds'] > EXPERIMENT.budget_seconds:
        raise ValueError('pipeline time budget exceeded')
    summary = reduce_output(output, experiment=EXPERIMENT)
    if summary['sources']['before']['commit'] != BASELINE:
        raise ValueError('unpinned baseline')
    for case in summary['samples']:
        filename = 'account.json' if case['kind'] == 'diagnostic' else 'matrix.json'
        native = read_json(output / case['folder'] / filename)['nativeSettings']
        if case['engine'] == 'JRAFT':
            expected = dict(maxReplicatorInflightMsgs=1, maxEntriesSize=32,
                            maxByteCountPerRpc=49152, applyBatch=32,
                            pipeline=True, sync=True, syncMeta=True, disruptorBufferSize=4096)
            if any(native.get(k) != v for k, v in expected.items()):
                raise ValueError('JRaft native configuration mismatch')
    deep = {}
    paths = {}
    for variant in ('H_BEFORE', 'H_AFTER', 'JRAFT'):
        cases = [s for s in summary['samples'] if s['kind'] == 'diagnostic' and s['variant'] == variant]
        samples = [read(output / c['folder'], require_ack=True, allow_retry_unknown=True) for c in cases]
        if len(samples) != 3 or any(s['count'] != 2048 for s in samples):
            raise ValueError('incomplete correlated send/ACK cohort')
        deep[variant] = summarize(samples)
        costs = defaultdict(list)
        unknown=[]
        for case in cases:
            detail=path_analysis(output / case['folder'],allow_retry_unknown=True)
            unknown.extend(dict(folder=case['folder'],requestId=rid)
                           for rid in detail['unknownFirstAckAttemptRequests'])
            for key, values in detail['values'].items():
                costs[key].extend(values)
        paths[variant] = {key: distribution(values) for key, values in costs.items()}
        paths[variant]['coverage'] = dict(totalRequests=6144,unknownFirstAckAttemptRequests=unknown)
    report.mkdir(parents=True, exist_ok=True)
    write_json(report / 'pipeline-summary.json', summary)
    write_json(report / 'pipeline-deep-summary.json', deep)
    write_json(report / 'pipeline-paths.json', paths)
    return summary


def validate_cold(output, report):
    from normal_delivery_analysis import analyze as delivery_analysis
    summary = single_validate(output, report)
    for sample in summary['samples']:
        if sample['diagnostic']:
            sample['deliveryDetail'] = delivery_analysis(
                output / sample['folder'], sample, require_startup=True)
    write_json(report / 'single-summary.json', summary)
    print('PASS: focused completion partitions and class-load evidence before stableStart', flush=True)
    return summary


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('action', choices=['compatibility', 'fixtures', 'run', 'validate', 'cold', 'validate-cold'])
    for name in ('previous', 'output', 'data-root', 'report'):
        p.add_argument('--' + name, type=Path, required=name == 'output')
    a = p.parse_args()
    if a.action == 'compatibility':
        compatibility(roots(a.previous), a.output.resolve(), a.data_root.resolve(), EXPERIMENT)
        for key in ('before', 'r5', 'jraft-aligned'):
            files = list((a.output / key).glob('*/account.json'))
            if len(files) != 1 or read(files[0].parent, require_ack=True,allow_retry_unknown=True)['count'] != 128:
                raise ValueError('deep probe compatibility failed: ' + key)
            if path_analysis(files[0].parent,allow_retry_unknown=True)['count'] != 128:
                raise ValueError('path partition fixture failed: ' + key)
    elif a.action == 'fixtures':
        single_fixtures(a.output)
        from normal_single_analysis import analyze
        from normal_atomic_analysis import analyze as atomic_analysis
        from normal_delivery_analysis import analyze as delivery_analysis
        for engine in ('HYPERRAFT', 'JRAFT'):
            folder = max((a.output / engine).glob('*/single.json'), key=lambda p:p.stat().st_mtime).parent
            sample = analyze(folder)
            sample['atomic'] = atomic_analysis(folder, sample)
            delivery_analysis(folder, sample, require_startup=True)
            print(engine + ': focused completion partitions and class-load qualification PASS', flush=True)
    elif a.action == 'run':
        execute(roots(a.previous), a.output.resolve(), a.data_root.resolve(), EXPERIMENT)
        validate(a.output.resolve(), a.report.resolve())
    elif a.action == 'validate':
        validate(a.output.resolve(), a.report.resolve())
    elif a.action == 'cold':
        single_run(a.output, a.data_root, a.report, atomic=True)
        validate_cold(a.output, a.report)
    else:
        validate_cold(a.output, a.report)
