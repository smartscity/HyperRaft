#!/usr/bin/env python3
"""Independent standard-library audit of the three-variant owner-turn experiment.

Adapted from the preceding qualified audit; only the exact matrix cardinalities
and variant set change. Historical four-variant evidence must not qualify.

Usage: script measurement_dir report_dir output.json --run-id ACTIONS_ID
       script old_measurement old_report output.json --fixture

Exit 0: input/report verification PASS (performance target is reported separately).
Exit 1: data/hash/report verification FAIL. Exit 2: fatal schema or input error.
Exit 3: --require-target supplied and verified candidate misses target.
No repository reducers are imported; no Java, benchmark or subprocess is run.
"""
import argparse
import collections
import hashlib
import json
import math
from pathlib import Path
import sys

VARIANTS = ('H_BEFORE', 'H_AFTER', 'JRAFT')
PROFILES = ('fixed-default', 'fixed-history')
STAGES = {
    'admission': 1, 'consensus_apply': 2, 'compute': 3, 'install': 4,
    'delivery': 5, 'storage_queue': 6, 'storage_io': 7, 'replication': 8,
    'commit_ready': 9, 'commit_queue': 10, 'commit_io': 11, 'apply_dispatch': 12,
}
PARTITION = ('admission', 'commit_ready', 'apply_dispatch', 'compute', 'install', 'delivery')
FOCUS = ('admission', 'replication', 'commit_ready', 'apply_dispatch', 'e2e')
ABS_TOL = 1e-9  # ms (one millionth of a ns), or displayed scalar unit
REL_TOL = 1e-11  # tolerates IEEE-754 calculation order, not report rounding


def read_json(path):
    with path.open(encoding='utf-8') as source:
        return json.load(source)


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def integer(value):
    return isinstance(value, int) and not isinstance(value, bool)


def stats(values):
    if not values:
        return {'status': 'UNKNOWN', 'reason': 'no valid raw samples', 'count': 0}
    ordered = sorted(values)
    result = {'count': len(ordered), 'meanMs': sum(ordered) / len(ordered) / 1_000_000,
              'maxMs': ordered[-1] / 1_000_000}
    for name, numerator, denominator in [('p50Ms', 1, 2), ('p95Ms', 95, 100),
                                         ('p99Ms', 99, 100), ('p999Ms', 999, 1000)]:
        rank = (len(ordered) * numerator + denominator - 1) // denominator
        result[name] = ordered[rank - 1] / 1_000_000
    return result


class Audit:
    def __init__(self):
        self.passed = 0
        self.failures = []
        self.unknown = []
        self.hashes = []
        self.comparisons = 0

    def check(self, condition, location, actual=None, expected=None):
        if condition:
            self.passed += 1
        else:
            self.failures.append({'location': location, 'actual': actual, 'expected': expected})
        return condition

    def compare(self, actual, expected, location):
        self.comparisons += 1
        if actual is None or expected is None:
            self.unknown.append({'location': location, 'actual': actual, 'expected': expected})
            return self.check(False, location, actual, expected)
        if isinstance(actual, (int, float)) and isinstance(expected, (int, float)):
            good = (math.isfinite(actual) and math.isfinite(expected)
                    and math.isclose(actual, expected, rel_tol=REL_TOL, abs_tol=ABS_TOL))
        else:
            good = actual == expected
        return self.check(good, location, actual, expected)

    def compare_stats(self, actual, expected, location, keys=None):
        if not isinstance(expected, dict):
            self.unknown.append({'location': location, 'reason': 'missing reported distribution'})
            self.check(False, location, actual, expected)
            return
        keys = keys or ('count', 'meanMs', 'p99Ms')
        for key in keys:
            self.compare(actual.get(key), expected.get(key), location + '/' + key)

    def hashed(self, root, manifest, relative):
        path = root / relative
        if not self.check(path.is_file(), 'file/' + relative, path.is_file(), True):
            return False
        expected = manifest.get(relative)
        actual = sha(path)
        good = self.check(isinstance(expected, str) and actual == expected,
                          'sha256/' + relative, actual, expected)
        self.hashes.append({'path': relative, 'sha256': actual,
                            'manifestSha256': expected, 'status': 'PASS' if good else 'FAIL'})
        return good


def main(args):
    measurement, report = Path(args.measurement).resolve(), Path(args.report).resolve()
    audit = Audit()
    output = {
        'schemaVersion': 1,
        'evidenceClass': 'FIXTURE_OLD_DATA_NOT_NEW_EVIDENCE' if args.fixture else 'ACTIONS_RAW_RECOMPUTATION',
        'measurementDirectory': str(measurement), 'reportDirectory': str(report),
        'method': {'source': 'raw request timestamps and raw before/after counters',
                   'quantiles': 'nearest-rank ceil(N*p), computed independently with integer ranks',
                   'means': 'integer-nanosecond sum / raw request count / 1e6',
                   'throughput': 'sum(successful requests) * 1e9 / sum(driver.elapsedNanos)',
                   'cpu': 'sum(process CPU after-before) / requests / 1e6; whole measured JVM',
                   'allocation': 'sum(allocated bytes after-before) / requests / 1024; heap allocation, not RSS',
                   'closure': 'per-request exact integer equality: 1+9+12+3+4+5=E2E and 2=9+12',
                   'overlap': 'positions 6-11 and percentiles are never added to derive E2E',
                   'absoluteTolerance': ABS_TOL, 'relativeTolerance': REL_TOL},
        'fixedCases': [], 'diagnosticCases': [], 'fixedCohorts': {}, 'diagnosticCohorts': {},
        'performanceTarget': {},
    }
    try:
        if not args.fixture and not args.run_id:
            raise ValueError('--run-id is required unless --fixture is supplied')
        receipt = read_json(measurement / 'receipt.json')
        manifest = read_json(measurement / 'manifest.json')
        output['workflow'] = receipt.get('workflow')
        output['sources'] = receipt.get('sources')
        output['manifestSha256'] = sha(measurement / 'manifest.json')
        audit.hashed(measurement, manifest, 'receipt.json')
        audit.compare(receipt.get('status'), 'COMPLETE', 'receipt/status')
        if args.run_id:
            audit.compare(str(receipt.get('workflow', {}).get('runId')), args.run_id, 'receipt/runId')
        for field, final in [('sources', 'finalSources'), ('binaries', 'finalBinaries')]:
            audit.compare(receipt.get(field), receipt.get(final), 'receipt/' + field + '-unchanged')
        report_receipt = report / 'measurement-receipt.json'
        if report_receipt.is_file():
            audit.compare(read_json(report_receipt), receipt, 'report/measurement-receipt')
        else:
            audit.unknown.append({'location': 'report/measurement-receipt', 'reason': 'not provided'})
        summary_path = report / 'pipeline-summary.json'
        if not summary_path.is_file():
            summary_path = report / 'summary.json'
        summary = read_json(summary_path)
        pooled_fixed = read_json(report / 'pooled-fixed.json')
        pooled_stages = read_json(report / 'pooled-stages.json')
        samples = {item['name']: item for item in summary['samples']}
        cases = {item['name']: item for item in receipt['cases']}
        plans = receipt['plan']
        audit.check(len(cases) == len(receipt['cases']), 'receipt/duplicate-case-names')
        audit.check(len(samples) == len(summary['samples']), 'summary/duplicate-case-names')
        audit.compare(set(cases), {item['name'] for item in plans}, 'receipt/case-plan-set')
        audit.compare(set(samples), set(cases), 'summary/case-set')
        audit.compare(len(plans), 27, 'receipt/planned-cases')
        planned_raw = {cases[item['name']]['folder'] + ('/matrix.json' if item['kind'] in PROFILES else '/request-stages.jsonl') for item in plans}
        physical_raw = {str(path.relative_to(measurement)) for filename in ('matrix.json', 'request-stages.jsonl') for path in measurement.rglob(filename)}
        manifest_raw = {key for key in manifest if key.endswith(('/matrix.json', '/request-stages.jsonl'))}
        audit.compare(physical_raw, planned_raw, 'raw-files/plan-covers-every-file')
        audit.compare(manifest_raw, planned_raw, 'raw-files/manifest-covers-every-file')
        fixed_values = collections.defaultdict(list)
        diag_values = collections.defaultdict(lambda: collections.defaultdict(list))
        resource_totals = collections.defaultdict(collections.Counter)
        elapsed_totals = collections.Counter()
        case_values = {}
        diag_counts = collections.Counter()
        fixed_counts = collections.Counter()
        fixed_repetitions = collections.defaultdict(set)
        diag_repetitions = collections.defaultdict(set)
        diagnostic_missing = collections.defaultdict(collections.Counter)

        for plan in plans:
            name, kind, variant = plan['name'], plan['kind'], plan['variant']
            try:
                case = cases[name]
                audit.compare(case.get('exitCode'), 0, name + '/exitCode')
                audit.compare(case.get('error'), None, name + '/error') if case.get('error') is not None else audit.check(True, name + '/error')
                audit.check(variant in VARIANTS, name + '/variant', variant, VARIANTS)
                folder = case['folder']
                audit.check((measurement / folder).resolve().is_relative_to(measurement), name + '/safe-folder')
                expected_sample = samples.get(name, {})
                for field in ('kind', 'variant', 'repetition', 'folder'):
                    audit.compare((plan | {'folder': folder}).get(field), expected_sample.get(field), name + '/summary-' + field)
                if kind in PROFILES:
                    relative = folder + '/matrix.json'
                    audit.hashed(measurement, manifest, relative)
                    raw = read_json(measurement / relative)
                    audit.compare(raw.get('status'), 'PASS', name + '/status')
                    for field in ('replicaAgreement', 'acknowledgedHistory', 'calculationPlacement'):
                        audit.compare(raw.get(field), 'PASS', name + '/' + field)
                    audit.compare(raw.get('engine'), plan.get('engine'), name + '/engine')
                    driver = raw['driver']
                    rows = driver['rows']
                    audit.compare(len(rows), 4096, name + '/request-count')
                    audit.compare(len({(row['group'], row['request']) for row in rows}), len(rows), name + '/unique-requests')
                    outcomes = dict(collections.Counter(row['outcome'] for row in rows))
                    audit.compare(outcomes, {'SUCCESS': 4096}, name + '/outcomes')
                    latency, schedule, issue_lag = [], [], []
                    for row in rows:
                        clocks = [row.get(key) for key in ('scheduledNanos', 'issuedNanos', 'completedNanos')]
                        audit.check(all(integer(value) for value in clocks) and 0 <= clocks[0] <= clocks[1] <= clocks[2],
                                    name + '/clock/' + str(row['request']), clocks, '0 <= scheduled <= issued <= complete')
                        if not all(integer(value) for value in clocks):
                            raise ValueError('noninteger fixed clock')
                        schedule.append(clocks[2] - clocks[0])
                        latency.append(clocks[2] - clocks[1])
                        issue_lag.append(clocks[1] - clocks[0])
                    count = len(latency)
                    elapsed = driver['elapsedNanos']
                    audit.check(integer(elapsed) and elapsed > 0 and elapsed >= max(row['completedNanos'] for row in rows),
                                name + '/elapsed-encloses-requests', elapsed)
                    numbers = {}
                    for resource in ('processCpuNanos', 'allocatedBytes', 'gcCount', 'gcMillis'):
                        before, after = raw['resourcesBefore'].get(resource), raw['resourcesAfter'].get(resource)
                        if integer(before) and integer(after) and 0 <= before <= after:
                            numbers[resource] = after - before
                        else:
                            numbers[resource] = None
                            audit.unknown.append({'location': name + '/' + resource, 'before': before, 'after': after})
                        audit.compare(numbers[resource], raw['resourcesDelta'].get(resource), name + '/raw-delta/' + resource)
                        audit.compare(numbers[resource], expected_sample.get('resourcesDelta', {}).get(resource), name + '/summary-delta/' + resource)
                    result = {'name': name, 'kind': kind, 'variant': variant, 'repetition': plan['repetition'],
                              'requests': count, 'outcomes': outcomes, 'latency': stats(latency),
                              'elapsedNanos': elapsed, 'tps': count * 1e9 / elapsed,
                              'rawResourceTotals': numbers,
                              'cpuMsPerRequest': None if numbers['processCpuNanos'] is None else numbers['processCpuNanos'] / count / 1e6,
                              'allocatedKiBPerRequest': None if numbers['allocatedBytes'] is None else numbers['allocatedBytes'] / count / 1024}
                    for actual, field in [(stats(latency), 'issueLatency'), (stats(schedule), 'scheduleLatency'), (stats(issue_lag), 'issueLag')]:
                        audit.compare_stats(actual, expected_sample.get(field), name + '/summary/' + field, tuple(actual))
                    for field, value in [('successful', count), ('elapsedNanos', elapsed), ('tps', result['tps'])]:
                        audit.compare(value, expected_sample.get(field), name + '/summary/' + field)
                    output['fixedCases'].append(result)
                    case_values[(kind, variant, plan['repetition'])] = result
                    key = (kind, variant)
                    fixed_values[key].extend(latency)
                    elapsed_totals[key] += elapsed
                    fixed_counts[key] += 1
                    fixed_repetitions[key].add(plan['repetition'])
                    for resource, value in numbers.items():
                        if value is not None:
                            resource_totals[key][resource] += value
                        else:
                            resource_totals[key][resource] = float('nan')
                elif kind == 'diagnostic':
                    relative = folder + '/request-stages.jsonl'
                    audit.hashed(measurement, manifest, relative)
                    with (measurement / relative).open(encoding='utf-8') as source:
                        rows = [json.loads(line) for line in source if line.strip()]
                    audit.compare(len(rows), 2048, name + '/request-count')
                    audit.compare(len({row['requestId'] for row in rows}), len(rows), name + '/unique-requests')
                    distributions = collections.defaultdict(list)
                    missing = collections.Counter()
                    closures = {'partitionChecked': 0, 'partitionFailures': 0,
                                'consensusChecked': 0, 'consensusFailures': 0, 'nonnegativeFailures': 0}
                    for row in rows:
                        stages, request = row['stages'], row['requestId']
                        needed = (*PARTITION, 'consensus_apply', 'replication')
                        valid = all(integer(stages.get(key)) and stages[key] >= 0 for key in needed)
                        valid = valid and integer(row.get('total')) and row['total'] >= 0
                        if not audit.check(valid, name + '/known-nonnegative/' + str(request), stages, 'all required integer ns >= 0'):
                            closures['nonnegativeFailures'] += 1
                            audit.unknown.append({'location': name + '/request/' + str(request), 'reason': 'invalid or missing required stage'})
                            continue
                        closures['partitionChecked'] += 1
                        closures['consensusChecked'] += 1
                        if not audit.check(sum(stages[key] for key in PARTITION) == row['total'], name + '/partition/' + str(request), sum(stages[key] for key in PARTITION), row['total']):
                            closures['partitionFailures'] += 1
                        if not audit.check(stages['commit_ready'] + stages['apply_dispatch'] == stages['consensus_apply'], name + '/2=9+12/' + str(request), stages['commit_ready'] + stages['apply_dispatch'], stages['consensus_apply']):
                            closures['consensusFailures'] += 1
                        distributions['e2e'].append(row['total'])
                        for key in STAGES:
                            value = stages.get(key)
                            if integer(value) and value >= 0:
                                distributions[key].append(value)
                            elif key not in needed:
                                missing[key] += 1
                    result = {'name': name, 'variant': variant, 'repetition': plan['repetition'],
                              'requests': len(rows), 'closure': closures,
                              'stages': {key: stats(values) for key, values in distributions.items()}}
                    audit.hashed(measurement, manifest, folder + '/stage-summary.json')
                    raw_summary = read_json(measurement / folder / 'stage-summary.json')
                    for stage in STAGES:
                        if stage not in result['stages']:
                            status = raw_summary.get('stages', {}).get(stage, {}).get('status', 'UNKNOWN')
                            result['stages'][stage] = {'status': status, 'count': 0, 'missingRequests': missing[stage]}
                        if missing[stage]:
                            diagnostic_missing[variant][stage] += missing[stage]
                            audit.unknown.append({'location': name + '/' + stage, 'status': result['stages'][stage].get('status', 'PARTIAL'), 'missingRequests': missing[stage]})
                    result['focus'] = {stage: result['stages'][stage] for stage in FOCUS}
                    for reference, label in [(raw_summary, 'raw-stage-summary'), (expected_sample.get('stages', {}), 'report-case-summary')]:
                        audit.compare(reference.get('correlated'), len(rows), name + '/' + label + '/correlated')
                        audit.compare_stats(result['stages']['e2e'], reference.get('total'), name + '/' + label + '/e2e', ('count', 'meanMs', 'p50Ms', 'p99Ms', 'maxMs'))
                        for stage in STAGES:
                            if variant == 'JRAFT' and stage in ('commit_queue', 'commit_io'):
                                audit.compare(reference.get('stages', {}).get(stage, {}).get('status'), 'NOT_APPLICABLE', name + '/' + label + '/' + stage + '/status')
                                audit.compare(len(distributions[stage]), 0, name + '/' + label + '/' + stage + '/observed-count')
                                continue
                            audit.compare(len(distributions[stage]), 2048, name + '/' + label + '/' + stage + '/observed-count')
                            audit.compare_stats(result['stages'].get(stage, {}), reference.get('stages', {}).get(stage),
                                                name + '/' + label + '/' + stage, ('count', 'meanMs', 'p50Ms', 'p99Ms', 'maxMs'))
                    output['diagnosticCases'].append(result)
                    diag_counts[variant] += 1
                    diag_repetitions[variant].add(plan['repetition'])
                    for stage, values in distributions.items():
                        diag_values[variant][stage].extend(values)
                else:
                    audit.check(False, name + '/unexpected-kind', kind, (*PROFILES, 'diagnostic'))
            except (KeyError, TypeError, ValueError, OSError) as error:
                audit.failures.append({'location': name, 'error': str(error), 'status': 'SCHEMA_OR_INPUT_FAILURE'})

        for profile in PROFILES:
            output['fixedCohorts'][profile] = {}
            for variant in VARIANTS:
                key = (profile, variant)
                values = fixed_values[key]
                audit.compare(fixed_counts[key], 3, '/'.join(key) + '/cases')
                audit.compare(fixed_repetitions[key], {1, 2, 3}, '/'.join(key) + '/repetitions')
                audit.compare(len(values), 12288, '/'.join(key) + '/requests')
                resources = dict(resource_totals[key])
                count = len(values)
                elapsed = elapsed_totals[key]
                def resource_per(unit, scale):
                    value = resources.get(unit)
                    return value / count / scale if count and value is not None and math.isfinite(value) else None
                aggregate = {'requests': count, 'latency': stats(values),
                             'tps': count * 1e9 / elapsed if elapsed else None,
                             'cpuMsPerRequest': resource_per('processCpuNanos', 1e6),
                             'allocatedKiBPerRequest': resource_per('allocatedBytes', 1024),
                             'rawResourceTotals': {key: (value if math.isfinite(value) else None) for key, value in resources.items()}}
                output['fixedCohorts'][profile][variant] = aggregate
                expected = pooled_fixed.get(profile, {}).get(variant, {})
                audit.compare_stats(aggregate['latency'], expected.get('latency'), profile + '/' + variant + '/pooled-latency', tuple(aggregate['latency']))
                for field in ('requests', 'tps', 'cpuMsPerRequest', 'allocatedKiBPerRequest'):
                    audit.compare(aggregate.get(field), expected.get(field), profile + '/' + variant + '/pooled/' + field)
                for resource in ('processCpuNanos', 'allocatedBytes', 'gcCount', 'gcMillis'):
                    audit.compare(aggregate['rawResourceTotals'].get(resource), expected.get('rawResourceTotals', {}).get(resource),
                                  profile + '/' + variant + '/pooled-resources/' + resource)
            candidate = output['fixedCohorts'][profile].get(args.candidate, {}).get('latency', {})
            jraft = output['fixedCohorts'][profile]['JRAFT']['latency']
            known = all(isinstance(item.get(metric), (int, float)) for item in (candidate, jraft) for metric in ('meanMs', 'p99Ms'))
            output['performanceTarget'][profile] = {
                'candidate': args.candidate, 'definition': 'candidate Mean <= JRaft Mean / 2 AND candidate P99 <= JRaft P99',
                'status': 'UNKNOWN' if not known else ('PASS' if candidate['meanMs'] <= jraft['meanMs'] / 2 and candidate['p99Ms'] <= jraft['p99Ms'] else 'FAIL'),
                'candidateMeanMs': candidate.get('meanMs'), 'jraftMeanMs': jraft.get('meanMs'),
                'meanLimitMs': jraft.get('meanMs', 0) / 2 if known else None,
                'candidateP99Ms': candidate.get('p99Ms'), 'jraftP99Ms': jraft.get('p99Ms'),
                'meanCriterion': candidate['meanMs'] <= jraft['meanMs'] / 2 if known else None,
                'p99Criterion': candidate['p99Ms'] <= jraft['p99Ms'] if known else None,
            }
        for variant in VARIANTS:
            audit.compare(diag_counts[variant], 3, variant + '/diagnostic-cases')
            audit.compare(diag_repetitions[variant], {1, 2, 3}, variant + '/diagnostic-repetitions')
            aggregate = {stage: stats(values) for stage, values in diag_values[variant].items()}
            output['diagnosticCohorts'][variant] = aggregate
            for stage in (*STAGES, 'e2e'):
                if variant == 'JRAFT' and stage in ('commit_queue', 'commit_io'):
                    aggregate[stage] = {'status': 'NOT_APPLICABLE', 'count': 0, 'missingRequests': diagnostic_missing[variant][stage]}
                    audit.check(pooled_stages.get(variant, {}).get(stage) is None, variant + '/pooled-stage/' + stage + '/NA', pooled_stages.get(variant, {}).get(stage), None)
                    continue
                actual = aggregate.get(stage, {})
                audit.compare(actual.get('count'), 6144, variant + '/diagnostic/' + stage + '/count')
                audit.compare_stats(actual, pooled_stages.get(variant, {}).get(stage), variant + '/pooled-stage/' + stage, tuple(actual))
        output['diagnosticFocus'] = {variant: {stage: output['diagnosticCohorts'][variant].get(stage) for stage in FOCUS} for variant in VARIANTS}
        audit.compare(sum(item['requests'] for item in output['fixedCases']), 73728, 'fixed-total-requests')
        audit.compare(sum(item['requests'] for item in output['diagnosticCases']), 18432, 'diagnostic-total-requests')
        increments_path = report / 'stage-increments.json'
        if increments_path.is_file():
            for increment in read_json(increments_path):
                before, after, profile = increment['before'], increment['after'], increment['workload']
                directions = {metric: collections.Counter({'lower': 0, 'higher': 0, 'equal': 0}) for metric in ('meanDeltaMs', 'p99DeltaMs')}
                audit.compare(len(increment['repetitions']), 3, profile + '/' + before + '-' + after + '/increment-count')
                for row in increment['repetitions']:
                    repetition = row['repetition']
                    left = case_values[(profile, before, repetition)]['latency']
                    right = case_values[(profile, after, repetition)]['latency']
                    for metric, field in [('meanDeltaMs', 'meanMs'), ('p99DeltaMs', 'p99Ms')]:
                        delta = right[field] - left[field]
                        audit.compare(delta, row.get(metric), profile + '/' + before + '-' + after + '/' + str(repetition) + '/' + metric)
                        directions[metric]['lower' if delta < 0 else 'higher' if delta > 0 else 'equal'] += 1
                audit.compare({key: dict(value) for key, value in directions.items()}, increment.get('directions'), profile + '/' + before + '-' + after + '/directions')
        else:
            audit.unknown.append({'location': 'stage-increments.json', 'reason': 'not provided; per-case summary comparisons still required'})
        output['status'] = 'PASS' if not audit.failures else 'FAIL'
        exit_code = 0 if output['status'] == 'PASS' else 1
        if not exit_code and args.require_target and any(value['status'] != 'PASS' for value in output['performanceTarget'].values()):
            exit_code = 3
    except (KeyError, TypeError, ValueError, OSError) as error:
        output['status'] = 'ERROR'
        output['fatalError'] = str(error)
        exit_code = 2
    output['checksPassed'] = audit.passed
    output['numericalAndSchemaComparisons'] = audit.comparisons
    output['hashChecks'] = audit.hashes
    output['failures'] = audit.failures
    output['unknowns'] = audit.unknown
    output['exitCode'] = exit_code
    # Sets only occur in failure diagnostics. They are not silently discarded.
    def serializable(value):
        if isinstance(value, set):
            return sorted(value)
        raise TypeError(type(value).__name__)
    destination = Path(args.output)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(output, indent=2, ensure_ascii=False, allow_nan=False, default=serializable) + '\n', encoding='utf-8')
    print(json.dumps({'status': output['status'], 'evidenceClass': output['evidenceClass'],
                      'runId': output.get('workflow', {}).get('runId'), 'checksPassed': audit.passed,
                      'hashes': len(audit.hashes), 'failures': len(audit.failures), 'unknowns': len(audit.unknown),
                      'performanceTarget': {key: value['status'] for key, value in output['performanceTarget'].items()},
                      'output': str(destination), 'exitCode': exit_code}, ensure_ascii=False))
    return exit_code


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('measurement')
    parser.add_argument('report')
    parser.add_argument('output')
    parser.add_argument('--fixture', action='store_true', help='mark development output as old-data fixture, never new evidence')
    parser.add_argument('--run-id', help='expected GitHub Actions run ID, required for actual evidence')
    parser.add_argument('--candidate', default='H_AFTER', choices=VARIANTS[:-1])
    parser.add_argument('--require-target', action='store_true', help='exit 3 when integrity passes but performance target is unmet')
    sys.exit(main(parser.parse_args()))
