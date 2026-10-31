"""Reject incomplete/mutated matrix samples instead of silently losing tails."""
import copy
import unittest

from normal_matrix import scenarios, schedule, validate_result, validate_receipt


def fixture():
    scenario = scenarios()[0] | dict(requests=3, inflight=1)
    rows = [dict(intent=i, group='group-1', request=i + 1, scheduledNanos=i * 100,
                 issuedNanos=i * 100, completedNanos=i * 100 + 50, outcome='SUCCESS', failure='')
            for i in range(3)]
    result = dict(status='PASS', scenario=scenario, engine='HYPERRAFT', warmupRequestsPerGroup=512,
                  replicaAgreement='PASS', acknowledgedHistory='PASS', calculationPlacement='PASS',
                  driver=dict(rows=rows, elapsedNanos=300, issuedPerGroup={'group-1': 3}, pendingHighWater=1),
                  verifiedHistoryPerGroup={'group-1': 3}, committedBefore={'group-1': 1},
                  committedAfter={'group-1': 4}, resourcesBefore={}, resourcesAfter={}, resourcesDelta={},
                  nativeSettings=dict(nodes=3, groups=1, appendEntries=32, batchWaitNanos=0, applyStripesPerNode=2))
    return scenario, result


class NormalMatrixValidationTest(unittest.TestCase):
    def test_balanced_bounded_schedule(self):
        plan = schedule()
        self.assertEqual(120, len(plan))
        self.assertEqual(120, len({p['name'] for p in plan}))
        for scenario in scenarios():
            selected = [p for p in plan if p.get('scenario') == scenario]
            self.assertEqual(9, len(selected))
            for variant in ['BASELINE', 'CANDIDATE', 'JRAFT']:
                self.assertEqual([1, 2, 3], sorted(p['position'] for p in selected if p['variant'] == variant))

    def test_raw_quantiles_and_history(self):
        scenario, result = fixture()
        validated = validate_result(result, scenario, 'HYPERRAFT')
        self.assertEqual(3, validated['successful'])
        self.assertEqual(.00005, validated['issueLatency']['p999Ms'])

    def test_lost_duplicate_and_failed_tail_rejected(self):
        scenario, original = fixture()
        for mutation in ['missing', 'duplicate', 'failed', 'unknown', 'wrong-id', 'early-success']:
            with self.subTest(mutation=mutation):
                result = copy.deepcopy(original)
                rows = result['driver']['rows']
                if mutation == 'missing':
                    rows.pop()
                elif mutation == 'duplicate':
                    rows[-1] = rows[0]
                elif mutation == 'failed':
                    rows[-1]['outcome'] = 'FAILED'
                elif mutation == 'unknown':
                    rows[-1]['outcome'] = 'TIMEOUT'
                elif mutation == 'wrong-id':
                    rows[-1]['request'] = 99
                else:
                    rows[-1]['completedNanos'] = 0
                with self.assertRaises(ValueError):
                    validate_result(result, scenario, 'HYPERRAFT')

    def test_dropped_intention_is_not_an_accepted_business_request(self):
        scenario, result = fixture()
        scenario['arrivalRate'] = 1000
        for i, row in enumerate(result['driver']['rows']):
            row.update(scheduledNanos=i * 1_000_000, issuedNanos=i * 1_000_000,
                       completedNanos=i * 1_000_000 + 100)
        result['driver']['elapsedNanos'] = 3_000_000
        result['driver']['rows'][1].update(request=0, issuedNanos=-1, outcome='DRIVER_DROP', failure='full')
        result['driver']['rows'][2]['request'] = 2
        result['driver']['issuedPerGroup']['group-1'] = 2
        result['verifiedHistoryPerGroup']['group-1'] = 2
        result['committedAfter']['group-1'] = 3
        result['status'] = 'OVERLOADED'
        valid = validate_result(result, scenario, 'HYPERRAFT')
        self.assertEqual(1, valid['driverDrops'])
        self.assertEqual(2, valid['successful'])
        result['driver']['rows'][2]['request'] = 3
        with self.assertRaises(ValueError):
            validate_result(result, scenario, 'HYPERRAFT')

    def test_false_history_and_weakened_durability_rejected(self):
        scenario, result = fixture()
        result['verifiedHistoryPerGroup']['group-1'] = 2
        with self.assertRaises(ValueError):
            validate_result(result, scenario, 'HYPERRAFT')
        scenario, result = fixture()
        result['engine'] = 'JRAFT'
        result['nativeSettings'].update(rpcListeners=3, sync=True, syncMeta=False)
        with self.assertRaises(ValueError):
            validate_result(result, scenario, 'JRAFT')

    def test_incomplete_receipt_cannot_be_promoted(self):
        with self.assertRaises(ValueError):
            validate_receipt(dict(status='INCOMPLETE', plan=schedule(), cases=[]))


if __name__ == '__main__':
    unittest.main()
