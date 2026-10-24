"""Synthetic diagnostic-policy tests; these are not measured performance results."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from gradient import CONTRACT_KEYS, diagnostic_report, gradient_plan, latency_mean_bounds, stats
from host_telemetry import HostTelemetry, host_snapshot, interval_metrics, measurement_host_metrics
from plan import digest, write_json


def sample(nanos, ticks, pressure=0):
    return {'monotonicNanos': nanos, 'stat': 'cpu ' + ' '.join(map(str, ticks)),
            'cpuPressure': f'some avg10=0.00 total={pressure}', 'ioPressure': None,
            'cgroupCpuStat': 'usage_usec 10\nthrottled_usec 20\n'}


class GradientTest(unittest.TestCase):
    def test_failed_and_missing_cases_still_produce_an_incomplete_report(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / 'raw'
            plan = gradient_plan('forward')
            write_json(root / 'plan.json', plan)
            write_json(root / 'experiment.json', {'allocationId': 'a' * 32, 'order': 'forward',
                       'planDigest': plan['planDigest'], 'label': 'synthetic-failure-fixture'})
            write_json(root / 'attempts/failed/receipt.json', {'planDigest': plan['planDigest'],
                       'case': plan['cases'][0], 'source': {}, 'attemptId': 'failed',
                       'startedAt': '2026-10-24T00:00:00Z', 'status': 'FAILED',
                       'error': 'synthetic startup failure', 'files': {}})
            output = Path(temp) / 'report'
            self.assertEqual(1, diagnostic_report([root], output))
            report = json.loads((output / 'diagnostic.json').read_text())
            self.assertEqual('NOT_COMPARABLE', report['formalComparison'])
            allocation = report['allocations'][0]
            self.assertEqual('INCOMPLETE', allocation['status'])
            self.assertTrue(all(row['metrics']['successfulTps'] == 'UNKNOWN' for row in allocation['rows']))
            self.assertIn('synthetic startup failure', allocation['rows'][0]['invalidReasons'])
            self.assertTrue((output / 'report.html').is_file())

    def test_balanced_blocks_and_same_matrix_on_each_allocation(self):
        forward, reverse = gradient_plan('forward'), gradient_plan('reverse')
        self.assertEqual(24, len(forward['cases']))
        self.assertEqual(forward['cases'][:12], list(reversed(reverse['cases'][:12])))
        self.assertEqual({c['id'] for c in forward['cases']}, {c['id'] for c in reverse['cases']})
        for plan in (forward, reverse):
            self.assertEqual(plan['planDigest'], digest({k: v for k, v in plan.items() if k != 'planDigest'}))
            a, b = plan['cases'][:12], plan['cases'][12:]
            self.assertEqual([c['properties']['name'] for c in a], [c['properties']['name'] for c in reversed(b)])
            self.assertEqual({1}, {c['properties']['iteration'] for c in a})
            self.assertEqual({2}, {c['properties']['iteration'] for c in b})

    def test_only_replica_concurrency_and_inflight_vary(self):
        cases = gradient_plan('forward')['cases']
        fixed = [{k: v for k, v in c['properties'].items() if k not in ('name', 'nodes', 'clients', 'inflight', 'iteration')} for c in cases]
        self.assertTrue(all(value == fixed[0] for value in fixed))
        self.assertEqual({(1, 1), (1, 8), (1, 32), (2, 8), (4, 8), (4, 32)},
                         {(c['properties']['clients'], c['properties']['inflight']) for c in cases})
        self.assertIn('consistency', CONTRACT_KEYS)
        self.assertIn('storageSyncMode', CONTRACT_KEYS)

    def test_mean_bounds_and_unknown_values_are_not_zero(self):
        result = {'succeeded': 2, 'latencyBuckets': [{'index': 10 * 128, 'lowerBoundNanos': 1024, 'count': 2}]}
        self.assertEqual([0.001024, 0.001032], latency_mean_bounds(result))
        self.assertIsNone(stats([10, None]))
        self.assertIsNone(latency_mean_bounds({'succeeded': 0}))

    def test_host_ticks_and_pressure_have_distinct_denominators(self):
        a = sample(1_000_000_000, [10] * 8, 0)
        b = sample(3_000_000_000, [30, 10, 20, 50, 20, 10, 20, 20], 500_000)
        value = interval_metrics(a, b)
        self.assertEqual(40, value['cpuBusyPercent'])
        self.assertEqual(10, value['iowaitPercent'])
        self.assertEqual(10, value['stealPercent'])
        self.assertEqual(25, value['cpuPressureSomePercent'])
        self.assertIsNone(value['ioPressureSomePercent'])
        self.assertEqual(0, value['visibleCgroupThrottledUsec'])

    def test_missing_counters_or_clock_reset_remain_unknown(self):
        a = sample(1_000_000_000, [10] * 8)
        self.assertEqual('UNKNOWN', interval_metrics(a, a)['status'])
        self.assertEqual('UNKNOWN', interval_metrics(a, sample(2_000_000_000, [9] * 8))['status'])
        with tempfile.TemporaryDirectory() as temp:
            value = host_snapshot(Path(temp), Path(temp))
            self.assertIsNone(value['stat'])
            self.assertIsNone(value['cpuPressure'])

    def test_sampler_is_caller_driven_and_bounded(self):
        with tempfile.TemporaryDirectory() as temp:
            sampler = HostTelemetry(temp)
            with patch('host_telemetry.time.monotonic', return_value=10):
                sampler.sample('measurement')
                sampler.sample('measurement')
            self.assertEqual(1, len(sampler.path.read_text().splitlines()))
            sampler.count = 7202
            sampler.sample('cleanup', force=True)
            self.assertEqual(1, len(sampler.path.read_text().splitlines()))

    def test_host_report_excludes_startup_and_cleanup_samples(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            journal = root / 'processes/client/report/run/observations.jsonl'
            journal.parent.mkdir(parents=True)
            journal.write_text('\n'.join(json.dumps({'phase': phase, 'timestamp': timestamp}) for phase, timestamp in
                [('before-measure', '2026-10-24T00:00:01Z'), ('after-measure', '2026-10-24T00:00:04Z')]))
            rows = [sample(i * 1_000_000_000, [i * 10] * 8) | {'timestamp': f'2026-10-24T00:00:0{i}+00:00'} for i in (0, 2, 3, 5)]
            (root / 'host-samples.jsonl').write_text('\n'.join(json.dumps(r) for r in rows))
            metrics = measurement_host_metrics(root)
            self.assertEqual(2, metrics['samples'])
            self.assertEqual(1, metrics['observedSeconds'])
            self.assertEqual(3, metrics['phaseMarkerSeconds'])


if __name__ == '__main__':
    unittest.main()
