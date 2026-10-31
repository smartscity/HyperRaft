#!/usr/bin/env python3
"""Validate repeated normal-stage evidence and retain sample-level dispersion.

No percentile averaging: pooled quantiles are recomputed from individual requests.
Descriptive sample dispersion is not an independence-adjusted confidence interval.
"""
import argparse
import json
import math
from pathlib import Path
import statistics

from account_comparison import COMMON_KEYS
from normal_stages import summarize
from normal_stage_analysis import STAGES


def distribution(values):
    values = sorted(values)
    if not values or any(not math.isfinite(x) or x < 0 for x in values):
        raise ValueError('missing, non-finite or negative measurement')
    result = dict(count=len(values), meanMs=statistics.mean(values) / 1e6,
                  maxMs=values[-1] / 1e6)
    for name, fraction in [('p50Ms', .5), ('p95Ms', .95), ('p99Ms', .99), ('p999Ms', .999)]:
        result[name] = values[math.ceil(len(values) * fraction) - 1] / 1e6
    return result


def dispersion(values):
    if len(values) < 2 or any(not math.isfinite(v) or v < 0 for v in values):
        raise ValueError('dispersion requires at least two finite non-negative samples')
    mean = statistics.mean(values)
    std = statistics.stdev(values)
    return dict(samples=len(values), mean=mean, minimum=min(values), maximum=max(values),
                sampleStddev=std, coefficientOfVariation=std / mean if mean else None)


def comparison_contract(environment, repetition):
    contract = {key: environment[key] for key in COMMON_KEYS}
    if 'jvmArguments' in contract:
        arguments = []
        outputs = ('-Djraft.signal.node.describe.dir=', '-Djraft.signal.node.metrics.dir=',
                   '-Djraft.signal.thread.pool.metrics.dir=')
        for argument in contract['jvmArguments']:
            if argument.startswith(outputs):
                suffix = f'/repetition-{repetition}/native-logs'
                if not argument.endswith(suffix):
                    raise ValueError('unexpected native diagnostic output directory')
                argument = argument[:-len(suffix)] + '/repetition-N/native-logs'
            arguments.append(argument)
        contract['jvmArguments'] = arguments
    return contract


def analyze(root):
    root = Path(root)
    directories = [root / f'repetition-{i}' for i in range(1, 4)]
    cases, source, environment = [], None, None
    for repetition, directory in enumerate(directories, 1):
        if not summarize(directory):
            raise ValueError(f'invalid repetition {repetition}; inspect comparison.json')
        summary = json.loads((directory / 'comparison.json').read_text())
        if source is not None and source != summary['source']:
            raise ValueError('source mismatch between repetitions')
        source = summary['source']
        for case in summary['cases']:
            contract = comparison_contract(case['environment'], repetition)
            if environment is not None and environment != contract:
                raise ValueError('environment mismatch between repetitions')
            environment = contract
            folder = directory / case['path']
            requests = [json.loads(line) for line in (folder / 'request-stages.jsonl').read_text().splitlines()]
            if len(requests) != case['result']['successful']:
                raise ValueError('request accounting mismatch')
            stages = {key: distribution([r['stages'][key] for r in requests])
                      if all(key in r['stages'] for r in requests) else None
                      for key, _, _ in STAGES}
            cases.append(dict(repetition=repetition, order=case['order'], engine=case['engine'],
                              successful=len(requests), tps=case['result']['requestsPerSecond'],
                              total=distribution([r['total'] for r in requests]), stages=stages,
                              requests=requests, path=str(folder)))
    engines = {}
    for engine in ['HYPERRAFT', 'JRAFT']:
        samples = [c for c in cases if c['engine'] == engine]
        requests = [r for c in samples for r in c['requests']]
        engines[engine] = dict(
            total=distribution([r['total'] for r in requests]),
            stages={key: distribution([r['stages'][key] for r in requests])
                    if all(key in r['stages'] for r in requests) else None for key, _, _ in STAGES},
            sampleDispersion={key: dispersion([c['total'][key] for c in samples])
                              for key in ['meanMs', 'p50Ms', 'p99Ms']},
            throughputDispersion=dispersion([c['tps'] for c in samples]))
    return dict(status='COMPLETE', source=source, environment=environment,
                formalComparison='NOT_COMPARABLE',
                interpretation='Same-host repeated diagnostic; fixed inflight, growing history; no formal capacity or causal gain claim',
                engines=engines, cases=[{k:v for k,v in c.items() if k != 'requests'} for c in cases])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        result = analyze(args.root)
    except (ValueError, KeyError, OSError) as error:
        args.output.write_text(json.dumps(dict(status='INCOMPLETE', error=str(error)), indent=2)+'\n')
        raise
    args.output.write_text(json.dumps(result, indent=2)+'\n')
    print(json.dumps({engine: values['total'] for engine, values in result['engines'].items()}, indent=2))


if __name__ == '__main__':
    main()
