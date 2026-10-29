"""Policy tests use synthetic measurements; these are never benchmark evidence."""
import copy
import hashlib
import json
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

from execution import execute, invalidate_source, resume_candidate, run_process
from plan import digest, make_plan, read_json, selected_cases, write_json
from reporting import (ENVIRONMENT_KEYS, METRICS, collect_receipts, compare, environment_key,
                       render, result_problems, summarize, verify_receipt)

ROOT = Path(__file__).resolve().parents[2]


def fixture_plan(iterations=3):
    plan = make_plan(ROOT / 'hyperraft-benchmark/config/quick.json')
    case = plan['cases'][0]
    cases = []
    for iteration in range(1, iterations + 1):
        c = copy.deepcopy(case)
        c['id'] = f'quick-r{iteration}'
        c['properties'] |= {'iteration': iteration, 'iterations': iterations}
        cases.append(c)
    identity = {k: v for k, v in plan.items() if k != 'planDigest'} | {'cases': cases}
    return identity | {'planDigest': digest(identity)}


def environment():
    result = {key: 'test-' + key for key in ENVIRONMENT_KEYS}
    return result | {'runnerClass': 'self-hosted-dedicated', 'gitCommit': 'a' * 40, 'gitDirty': False}


def receipt(plan, index=0, tps=10, latency=1024):
    case = plan['cases'][index]
    properties = case['properties']
    scenario = {k: v for k, v in properties.items() if k not in ('iteration', 'warmupSeconds', 'measureSeconds')}
    scenario |= {'warmup': 'PT10S', 'measure': 'PT20S'}
    count = tps * 20
    result = {'scenario': scenario, 'iteration': index + 1, 'valid': True,
              'invalidReason': None, 'elapsedNanos': 20_000_000_000, 'submitted': count,
              'succeeded': count, 'failed': 0, 'unknownOutcomes': 0, 'otherFailures': 0,
              'backpressured': 0, 'submittedTps': tps, 'successfulTps': tps,
              'failedTps': 0, 'backpressuredTps': 0, 'scheduledRequests': count,
              'scheduleMisses': 0, 'latencyBuckets': [{'index': (latency.bit_length() - 1) * 128,
                                                     'lowerBoundNanos': latency, 'count': count}]}
    result |= {key: latency for key in ('p50Nanos','p90Nanos','p95Nanos','p99Nanos','p999Nanos','maxNanos')}
    result |= {key: 1 for key in METRICS if key not in result}
    return {'schemaVersion': 1, 'attemptId': f'attempt-{index}', 'startedAt': f'2026-10-24T00:00:0{index}Z',
            'status': 'COMPLETE', 'case': case, 'planDigest': plan['planDigest'],
            'source': {'commit': 'a' * 40, 'dirty': False, 'treeSha256': 'source'},
            'environment': environment(), 'result': result, 'files': {}}


def summary(iterations=3):
    plan = fixture_plan(iterations)
    return summarize(plan, [receipt(plan, n) for n in range(iterations)])


class PlanTest(unittest.TestCase):
    def test_partition_is_exhaustive_and_repetitions_stay_together(self):
        plan = make_plan(ROOT / 'hyperraft-benchmark/config/release.json', 4)
        shards = [selected_cases(plan, n) for n in range(4)]
        self.assertEqual(len(plan['cases']), sum(map(len, shards)))
        self.assertEqual(len(plan['cases']), len({c['id'] for shard in shards for c in shard}))
        for a in range(4):
            for b in range(a):
                self.assertFalse({c['properties']['name'] for c in shards[a]} &
                                 {c['properties']['name'] for c in shards[b]})

    def test_five_hundred_group_plan_is_explicit_and_bounded(self):
        suite = read_json(ROOT / 'hyperraft-benchmark/config/quick.json')
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'suite.json'
            suite['defaults']['groups'] = 500
            write_json(path, suite)
            planned = make_plan(path)
            self.assertTrue(all(c['properties']['groups'] == 500 for c in planned['cases']))
        self.assertEqual(1, make_plan(ROOT / 'hyperraft-benchmark/config/quick.json')
                         ['cases'][0]['properties']['groups'])

    def test_unimplemented_scale_and_unknown_settings_fail_closed(self):
        suite = read_json(ROOT / 'hyperraft-benchmark/config/quick.json')
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'suite.json'
            suite['defaults']['groups'] = 501
            write_json(path, suite)
            with self.assertRaises(ValueError): make_plan(path)
            suite['defaults']['groups'] = 1
            suite['defaults']['sync'] = False
            write_json(path, suite)
            with self.assertRaises(ValueError): make_plan(path)


class EvidenceTest(unittest.TestCase):
    def test_source_drift_invalidates_persisted_success_and_resume(self):
        plan = fixture_plan(1)
        original = receipt(plan)
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            root = output / 'attempts' / original['attemptId']
            write_json(root / 'run/raw/result.json', original['result'])
            write_json(root / 'run/environment.json', original['environment'])
            original['files'] = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
                                 for p in root.rglob('*.json')}
            write_json(root / 'receipt.json', original)
            with patch('execution.source_snapshot', return_value=original['source']):
                self.assertFalse(invalidate_source(output, original['source']))
            self.assertEqual('COMPLETE', summarize(plan, collect_receipts([output]))['status'])
            changed = original['source'] | {'treeSha256': 'changed-without-changing-HEAD'}
            with patch('execution.source_snapshot', return_value=changed):
                self.assertTrue(invalidate_source(output, original['source']))
            samples = collect_receipts([output])
            result = summarize(plan, samples)
            self.assertEqual('INCOMPLETE', result['status'])
            self.assertEqual('UNKNOWN', result['scenarios'][0]['metrics']['successfulTps'])
            self.assertIsNone(resume_candidate(original['case'], plan, original['source'],
                                               environment(), samples))
            self.assertEqual(original['result'], read_json(root / 'run/raw/result.json'))
            self.assertEqual(original['files'], samples[0]['files'])

    def test_accounting_and_histogram_are_recomputed(self):
        r = receipt(fixture_plan())
        self.assertEqual([], result_problems(r['result'], r['case']['properties']))
        for key in ('succeeded', 'p99Nanos', 'scheduledRequests', 'unknownOutcomes'):
            changed = copy.deepcopy(r)
            changed['result'][key] += 1
            self.assertTrue(result_problems(changed['result'], changed['case']['properties']), key)

    def test_missing_repetitions_prevent_a_median(self):
        plan = fixture_plan()
        result = summarize(plan, [receipt(plan)])
        self.assertEqual('INCOMPLETE', result['status'])
        self.assertEqual('UNKNOWN', result['scenarios'][0]['metrics']['successfulTps'])

    def test_medians_are_per_metric(self):
        plan = fixture_plan()
        result = summarize(plan, [receipt(plan, 0, 10, 4096), receipt(plan, 1, 20, 1024),
                                  receipt(plan, 2, 30, 2048)])
        self.assertEqual(2048, result['scenarios'][0]['metrics']['p99Nanos']['median'])
        self.assertEqual(20, result['scenarios'][0]['metrics']['successfulTps']['median'])

    def test_mixed_environments_never_produce_valid_medians(self):
        plan = fixture_plan()
        samples = [receipt(plan, n) for n in range(3)]
        samples[1]['environment']['hardwareId'] = 'another-machine'
        result = summarize(plan, samples)
        self.assertFalse(result['homogeneousEnvironment'])
        self.assertEqual('HAS_INVALID_SAMPLES', result['performanceStatus'])
        self.assertEqual('INVALID_OR_INCOMPLETE', result['scenarios'][0]['status'])
        self.assertEqual('UNKNOWN', result['scenarios'][0]['metrics']['successfulTps'])
        self.assertEqual('UNKNOWN', result['scenarios'][0]['metrics']['p99Nanos'])
        self.assertEqual('NOT_COMPARABLE', compare(result, summary())['status'])

    def test_failure_never_appears_as_improvement(self):
        plan = fixture_plan()
        samples = [receipt(plan, n, 10000) for n in range(3)]
        samples[0]['result']['failed'] = 1
        changed = summarize(plan, samples)
        self.assertEqual('UNKNOWN', changed['scenarios'][0]['metrics']['successfulTps'])
        self.assertEqual('NOT_COMPARABLE', compare(changed, summary())['status'])

    def test_latest_failed_attempt_wins_not_best_success(self):
        plan = fixture_plan(1)
        good = receipt(plan)
        failure = copy.deepcopy(good) | {'attemptId': 'new', 'startedAt': '2026-10-25', 'status': 'FAILED'}
        result = summarize(plan, [good, failure])
        self.assertEqual('INCOMPLETE', result['status'])
        self.assertEqual(2, len(result['attempts']))

    def test_merge_rejects_mixed_source_and_conflicting_duplicate(self):
        plan = fixture_plan()
        a, b = receipt(plan), receipt(plan, 1)
        b['source']['commit'] = 'b' * 40
        with self.assertRaises(ValueError): summarize(plan, [a, b])
        b = copy.deepcopy(a)
        b['status'] = 'FAILED'
        with self.assertRaises(ValueError): summarize(plan, [a, b])

    def test_raw_checksum_and_embedded_copy_are_verified(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            r = receipt(fixture_plan())
            write_json(root / 'run/raw/result.json', r['result'])
            write_json(root / 'run/environment.json', r['environment'])
            r['files'] = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
                          for p in root.rglob('*.json')}
            write_json(root / 'receipt.json', r)
            self.assertEqual(r, verify_receipt(root / 'receipt.json'))
            (root / 'run/raw/result.json').write_text('{}')
            with self.assertRaises(ValueError): collect_receipts([root])

    def test_traversal_in_artifact_manifest_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'receipt.json'
            write_json(path, {'files': {'../../etc/passwd': 'x'}})
            with self.assertRaises(ValueError): verify_receipt(path)


class ComparisonTest(unittest.TestCase):
    def test_budget_exhaustion_does_not_mark_completed_cases_failed(self):
        plan = fixture_plan(3)
        source = {'commit': 'a' * 40, 'dirty': False, 'treeSha256': 'source'}

        def child(command, log, timeout):
            Path(log).write_text('synthetic child; no Benchmark executed\n')
            if command[1] == 'environment':
                write_json(Path(command[2]) / 'probe/environment.json', environment())
            else:
                run = Path(command[3]) / 'synthetic'
                write_json(run / 'environment.json', environment())
                write_json(run / 'raw/result.json', receipt(plan)['result'])
            return 0, None

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            executable = root / 'fake-executable'
            executable.touch()
            data = root / 'data'
            data.mkdir()
            output = root / 'output'
            with patch('execution.preflight', return_value={}), \
                    patch('execution.source_snapshot', return_value=source), \
                    patch('execution.run_process', side_effect=child), \
                    patch('execution.time.monotonic', side_effect=[0, 0, 2000, 2000]):
                self.assertEqual(1, execute(plan, output, executable, data, budget_seconds=2000))
            result = read_json(output / 'execution.json')
            self.assertEqual([c['id'] for c in plan['cases'][1:]], result['failed'])
            self.assertEqual('COMPLETE', collect_receipts([output])[0]['status'])
            self.assertEqual([], list(data.iterdir()))

    def test_matching_repeated_runs_yield_only_advisory(self):
        self.assertEqual('ADVISORY_ONLY', compare(summary(), summary())['status'])

    def test_hardware_contract_and_unknowns_invalidate_comparison(self):
        for key in ('hardwareId', 'storageSyncMode', 'consistency', 'jvmArguments', 'measurementVersion',
                    'appendBatchEntries', 'appendBatchWaitNanos', 'physicalObservation', 'diagnosticRecording'):
            changed = summary()
            changed['environment'][key] = 'different'
            self.assertEqual('NOT_COMPARABLE', compare(changed, summary())['status'], key)
        same = summary()
        same['environment']['cpuModel'] = 'UNKNOWN'
        self.assertEqual('NOT_COMPARABLE', compare(same, same)['status'])

    def test_batch_and_observation_changes_prevent_merge_and_resume(self):
        plan = fixture_plan()
        for key in ('appendBatchEntries', 'appendBatchWaitNanos', 'physicalObservation', 'diagnosticRecording'):
            samples = [receipt(plan, n) for n in range(3)]
            samples[1]['environment'][key] = 'changed'
            result = summarize(plan, samples)
            self.assertFalse(result['homogeneousEnvironment'])
            self.assertEqual('UNKNOWN', result['scenarios'][0]['metrics']['p99Nanos'])
            self.assertIsNone(resume_candidate(samples[1]['case'], plan, samples[1]['source'],
                                               environment(), samples))
        old = summary()
        old['environment'].pop('appendBatchEntries')
        self.assertEqual('NOT_COMPARABLE', compare(old, old)['status'])

    def test_zero_wait_and_disabled_observation_are_known_settings(self):
        a = summary()
        a['environment'] |= {'appendBatchEntries': 32, 'appendBatchWaitNanos': 0,
                             'physicalObservation': False}
        self.assertEqual('ADVISORY_ONLY', compare(a, a)['status'])

    def test_dirty_or_different_load_cannot_compare(self):
        changed = summary()
        changed['source']['dirty'] = True
        self.assertEqual('NOT_COMPARABLE', compare(changed, summary())['status'])
        changed = summary()
        changed['scenarios'][0]['properties']['targetTps'] = 100
        self.assertEqual('NOT_COMPARABLE', compare(changed, summary())['status'])

    def test_single_iteration_is_only_a_hosted_hint(self):
        a = summary(1)
        self.assertEqual('NOT_COMPARABLE', compare(a, a)['status'])
        a['environment']['runnerClass'] = 'github-hosted'
        a['environment']['hardwareId'] = 'UNKNOWN'
        self.assertEqual('SMOKE_HINT_ONLY', compare(a, a, smoke=True)['status'])
        self.assertEqual('NOT_COMPARABLE', compare(a, a)['status'])

    def test_resume_requires_matching_source_and_known_environment(self):
        plan = fixture_plan()
        r = receipt(plan)
        self.assertIsNotNone(resume_candidate(r['case'], plan, r['source'], environment(), [r]))
        self.assertIsNone(resume_candidate(r['case'], plan, r['source'] | {'treeSha256': 'changed'}, environment(), [r]))
        unknown_env = environment() | {'hardwareId': 'UNKNOWN'}
        r['environment'] = unknown_env
        self.assertIsNone(resume_candidate(r['case'], plan, r['source'], unknown_env, [r]))

    def test_reports_escape_untrusted_values(self):
        data = summary()
        data['source']['commit'] = '<script>alert(1)</script>'
        with tempfile.TemporaryDirectory() as temporary:
            render(data, temporary)
            page = (Path(temporary) / 'report.html').read_text()
            self.assertNotIn('<script>', page)
            self.assertIn('&lt;script&gt;', page)
            self.assertIn('P50 µs', page)
            self.assertIn('P95 µs', page)

    def test_timeout_retains_log_and_terminates_owned_child(self):
        with tempfile.TemporaryDirectory() as temporary:
            log = Path(temporary) / 'process.log'
            spawn = subprocess.Popen
            children = []

            def ready_child(*args, **kwargs):
                child = spawn(*args, **kwargs)
                children.append(child)
                deadline = time.monotonic() + 10
                while child.poll() is None and time.monotonic() < deadline:
                    if 'started' in log.read_text():
                        return child
                    time.sleep(.01)
                child.kill()
                child.wait(timeout=5)
                self.fail('test child did not reach its startup handshake')

            # Test timeout/cleanup after actual startup, not interpreter startup
            # speed on a contended host. The production deadline is unchanged.
            with patch('execution.subprocess.Popen', side_effect=ready_child):
                code, error = run_process([sys.executable, '-c',
                    'import time; print("started", flush=True); time.sleep(30)'], log, .2)
            self.assertIsNone(code)
            self.assertEqual('TIMEOUT', error)
            self.assertIn('started', log.read_text())
            self.assertTrue(all(child.poll() is not None for child in children))


if __name__ == '__main__':
    unittest.main()
