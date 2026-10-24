#!/usr/bin/env python3
"""A bounded experiment recipe and diagnostic report over the existing platform."""
from __future__ import annotations

import argparse
import html
import json
import os
import statistics
import uuid
from pathlib import Path

from distributed import execute_processes
from execution import ROOT
from host_telemetry import measurement_host_metrics
from plan import digest, make_plan, read_json, write_json
from reporting import collect_receipts, render, summarize

SUITE = ROOT / 'hyperraft-benchmark/config/process-gradient.json'
CONTRACT_KEYS = ('storageSyncMode', 'consistency', 'businessStateMachine', 'readMode',
                 'typedWriteSettings', 'electionTimeoutPolicy', 'warmupPolicy', 'latencyPolicy')
OBSERVED_ENV_KEYS = ('cpuModel', 'cpuCores', 'memoryBytes', 'os', 'jdkVersion', 'jdkVendor',
                     'jvmArguments', 'filesystem', 'disk', 'aeronVersion', 'measurementVersion')


def gradient_plan(order):
    if order not in ('forward', 'reverse'):
        raise ValueError('unknown gradient block order')
    plan = make_plan(SUITE)
    blocks = []
    for iteration in (1, 2):
        block = [case for case in plan['cases'] if case['properties']['iteration'] == iteration]
        if (iteration == 2) != (order == 'reverse'):
            block.reverse()
        blocks.extend(block)
    plan['cases'] = blocks
    plan['planDigest'] = digest({k: v for k, v in plan.items() if k != 'planDigest'})
    return plan


def latency_mean_bounds(result):
    """Raw histogram bins bound the mean; do not invent an exact average."""
    count = result['succeeded']
    if not count:
        return None
    lower, upper = 0, 0
    for bucket in result['latencyBuckets']:
        width = max(1, (1 << (bucket['index'] // 128)) // 128)
        lower += bucket['lowerBoundNanos'] * bucket['count']
        upper += (bucket['lowerBoundNanos'] + width) * bucket['count']
    return [lower / count / 1e6, upper / count / 1e6]


def stats(values):
    if not values or any(type(v) not in (int, float) for v in values):
        return None
    return {'median': statistics.median(values), 'min': min(values), 'max': max(values)}


def receipt_diagnostics(path, receipt):
    result, environment = receipt.get('result', {}), receipt.get('environment', {})
    metrics_path = path.parent / 'process-metrics.json'
    servers = read_json(metrics_path)['servers'] if metrics_path.is_file() else []
    server_cpu = [s['cpuCorePercent'] for s in servers]
    client_cpu = result.get('processCpuPercent')
    total_cpu = None
    if server_cpu and all(type(v) in (int, float) for v in server_cpu) and type(client_cpu) in (int, float) and client_cpu >= 0:
        total_cpu = (sum(server_cpu) + client_cpu * environment['cpuCores']) / 100
    return {'caseId': receipt['case']['id'], 'attemptId': receipt['attemptId'],
            'startedAt': receipt['startedAt'], 'status': receipt['status'],
            'meanLatencyBoundsMs': latency_mean_bounds(result) if result else None,
            'jvmCpuCoresApprox': total_cpu, 'host': measurement_host_metrics(path.parent),
            'maxClientInflight': result.get('maxClientInflight'),
            'maxPendingWrites': result.get('maxPendingWrites'),
            'clientGcMillis': result.get('gcPauseMillis'),
            'serverGcMillis': [s['gcMillis'] for s in servers],
            'windows': result.get('windows', [])}


def allocation_summary(root, output):
    experiment = read_json(root / 'experiment.json')
    if uuid.UUID(experiment['allocationId']).hex != experiment['allocationId']:
        raise ValueError('invalid allocation identity')
    plan = read_json(root / 'plan.json')
    if plan != gradient_plan(experiment['order']) or experiment['planDigest'] != plan['planDigest']:
        raise ValueError('gradient order/configuration differs from the recorded experiment')
    receipts = collect_receipts([root])  # Reconcile all raw checksums and replicas first.
    summary = summarize(plan, receipts)
    render(summary, output / experiment['allocationId'])
    paths = {read_json(p)['attemptId']: p for p in root.rglob('receipt.json')}
    latest = {}
    for receipt in receipts:
        case = receipt['case']['id']
        if case not in latest or (receipt['startedAt'], receipt['attemptId']) > (latest[case]['startedAt'], latest[case]['attemptId']):
            latest[case] = receipt
    selected = list(latest.values())
    contract = {digest({key: r['environment'].get(key) for key in CONTRACT_KEYS}) for r in selected if 'environment' in r}
    if len(contract) > 1:
        raise ValueError('durability/consistency/workload contracts changed within allocation')
    observed = {digest({key: r['environment'].get(key) for key in OBSERVED_ENV_KEYS}) for r in selected if 'environment' in r}
    diagnostics = {r['case']['id']: receipt_diagnostics(paths[r['attemptId']], r) for r in selected}
    rows = []
    for row in summary['scenarios']:
        cases = [c for c in plan['cases'] if c['properties']['name'] == row['name']]
        details = [diagnostics[c['id']] for c in cases if c['id'] in diagnostics]
        valid = row['status'] == 'VALID'
        rows.append(row | {'jvmCpuCoresApprox': stats([d['jvmCpuCoresApprox'] for d in details]) if valid else None,
                          'hostCpuBusyPercent': stats([d['host'].get('cpuBusyPercent') for d in details]) if valid else None,
                          'hostCpuPressureSomePercent': stats([d['host'].get('cpuPressureSomePercent') for d in details]) if valid else None,
                          'details': details})
    return {'experiment': experiment, 'source': summary['source'], 'status': summary['status'],
            'environment': summary['environment'], 'stableObservedEnvironment': len(observed) == 1,
            'contract': {k: summary['environment'].get(k) for k in CONTRACT_KEYS}, 'rows': rows}


def diagnostic_report(inputs, output):
    output.mkdir(parents=True, exist_ok=True)
    roots = sorted(p.parent for root in inputs for p in root.rglob('experiment.json'))
    if not roots:
        raise ValueError('no gradient experiments found')
    allocations = [allocation_summary(root, output) for root in roots]
    ids = [a['experiment']['allocationId'] for a in allocations]
    if len(set(ids)) != len(ids):
        raise ValueError('duplicate allocation evidence')
    if len({digest(a['source']) for a in allocations if a['source']}) > 1 or len({digest(a['contract']) for a in allocations if a['environment']}) > 1:
        raise ValueError('cannot diagnose across changed source or correctness contracts')
    report = {'schemaVersion': 1, 'formalComparison': 'NOT_COMPARABLE', 'allocations': allocations,
              'limits': ['Shared hosted hardware, no dedicated control experiment.',
                         'Two repetitions per point are descriptive, not a capacity or confidence claim.',
                         'CPU affinity/quota facts are observed separately from JVM ActiveProcessorCount.',
                         'Host samples approximate phase edges; JVM clocks and windows differ slightly.',
                         'Warmup retains existing inflight cap 8; 32-inflight points transition at measurement.',
                         'Storage force latency, scheduler attribution and external host contention are not isolated.']}
    write_json(output / 'diagnostic.json', report)
    lines = ['# HyperRaft Concurrency / Inflight diagnostic', '',
             '**Formal comparison: NOT_COMPARABLE.** Separate allocations stay separate; no hardware-pooled TPS.', '',
             'Concurrency = submitter threads inside one Client JVM. Inflight = total asynchronous request chains, not per-thread.', '',
             '10 s warmup + 20 s measurement; 2 reversed-order blocks; 1 Group, 32 B; unchanged durable completion contract.', '']
    def display(metric, scale=1):
        return f"{metric['median'] / scale:.3f} [{metric['min'] / scale:.3f}, {metric['max'] / scale:.3f}]" if isinstance(metric, dict) else 'UNKNOWN'
    for allocation in allocations:
        e, env = allocation['experiment'], allocation['environment']
        lines += [f"## Allocation {e['label']} ({e['allocationId']})", '',
                  f"Order: {e['order']}; status: {allocation['status']}; CPU: {env.get('cpuModel', 'UNKNOWN')}; observed environment stable: {allocation['stableObservedEnvironment']}.", '',
                  '| N | C | I | Status | Success | Failure / BP / UNKNOWN | TPS median [min,max] | P99 ms [min,max] | JVM cores approx | Host CPU busy % | CPU pressure some % |',
                  '|---:|---:|---:|---|---:|---|---|---|---|---|---|']
        for row in allocation['rows']:
            p, c = row['properties'], row['counts']
            lines.append(f"| {p['nodes']} | {p['clients']} | {p['inflight']} | {row['status']} | {c['succeeded']} | {c['failed']} / {c['backpressured']} / {c['unknownOutcomes']} | "
                         + ' | '.join((display(row['metrics']['successfulTps']), display(row['metrics']['p99Nanos'], 1e6),
                                       display(row['jvmCpuCoresApprox']), display(row['hostCpuBusyPercent']),
                                       display(row['hostCpuPressureSomePercent']))) + ' |')
        lines += ['', 'All failures remain in counts; an invalid repetition suppresses the point metrics. Per-case histogram means, observed inflight, GC and host intervals are in diagnostic.json.', '']
    lines += ['## Limits', ''] + ['- ' + item for item in report['limits']]
    markdown = '\n'.join(lines) + '\n'
    (output / 'report.md').write_text(markdown)
    (output / 'report.html').write_text('<!doctype html><meta charset="utf-8"><title>HyperRaft gradient diagnostic</title>'
        '<style>body{font:14px system-ui;margin:32px}pre{white-space:pre-wrap;line-height:1.5}</style><pre>' + html.escape(markdown) + '</pre>')
    return 0 if all(a['status'] == 'COMPLETE' and all(r['status'] == 'VALID' for r in a['rows']) for a in allocations) else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    run = sub.add_parser('run')
    run.add_argument('--output', type=Path, required=True)
    run.add_argument('--data-root', type=Path, required=True)
    run.add_argument('--order', choices=('forward', 'reverse'), required=True)
    run.add_argument('--budget-seconds', type=int, default=3300)
    report = sub.add_parser('report')
    report.add_argument('--inputs', type=Path, nargs='+', required=True)
    report.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.command == 'report':
        return diagnostic_report(args.inputs, args.output)
    if (args.output / 'experiment.json').exists():
        raise ValueError('a gradient allocation must use a fresh output directory')
    plan = gradient_plan(args.order)
    write_json(args.output / 'experiment.json', {'schemaVersion': 1, 'allocationId': uuid.uuid4().hex,
        'order': args.order, 'label': args.order, 'planDigest': plan['planDigest'],
        'githubRunId': os.environ.get('GITHUB_RUN_ID'), 'githubRunAttempt': os.environ.get('GITHUB_RUN_ATTEMPT'),
        'runnerName': os.environ.get('RUNNER_NAME'), 'hostTelemetryPolicy': 'caller-driven-1Hz;max7202;v1'})
    executable = ROOT / 'hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark'
    return execute_processes(plan, args.output, executable, args.data_root,
                             budget_seconds=args.budget_seconds, host_telemetry=True)


if __name__ == '__main__':
    raise SystemExit(main())
