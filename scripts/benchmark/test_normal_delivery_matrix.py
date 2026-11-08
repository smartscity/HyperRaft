import unittest
from normal_delivery_matrix import schedule, preparation, PINNED


class DeliveryMatrixTest(unittest.TestCase):
    def test_three_revisions_rotate_and_match_profiles_and_engines(self):
        plan = schedule()
        self.assertEqual(36, len(plan))
        self.assertEqual(36, len({p['name'] for p in plan}))
        for profile in ('probe-free', 'diagnostic'):
            first = [next(p['variant'] for p in plan if p['profile'] == profile and p['trial'] == trial)
                     for trial in (1, 2, 3)]
            self.assertEqual(['previous-notification', 'detail-only', 'startup-initialized'], first)
        self.assertEqual({'previous', 'detail'}, set(PINNED))
        self.assertTrue(all(len(value) == 40 for value in PINNED.values()))

    def test_all_revisions_reject_hidden_preload(self):
        receipt = dict(startupStartedNanos=10, startupNanos=90,
                       baseline=dict(stableStartNanos=80, readyNanos=100),
                       classPreparation=dict(enabled=False, startNanos=20, endNanos=30,
                                             classes=[], businessRequests=0))
        for variant in ('previous-notification', 'detail-only', 'startup-initialized'):
            self.assertEqual(90, preparation(receipt, variant)['startupNanos'])
            with self.assertRaises(ValueError):
                preparation({**receipt, 'classPreparation': {**receipt['classPreparation'], 'enabled': True}}, variant)
