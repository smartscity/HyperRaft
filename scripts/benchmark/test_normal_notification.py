import unittest
from normal_notification import schedule, preparation, CONTROL_SOURCE


class NotificationQualificationTest(unittest.TestCase):
    def test_matched_matrix_has_both_engines_and_observer_controls(self):
        plan = schedule()
        self.assertEqual(24, len(plan))
        self.assertEqual(24, len({(p['variant'], p['profile'], p['trial'], p['engine']) for p in plan}))
        self.assertEqual('cfad698a1f57e05f27eb2c8f49eeee770a3a52ad', CONTROL_SOURCE)
        for profile in ('probe-free', 'diagnostic'):
            first = [next(p['variant'] for p in plan if p['profile'] == profile and p['trial'] == t)
                     for t in (1, 2, 3)]
            self.assertEqual(['polling-baseline', 'apply-notification', 'polling-baseline'], first)

    def test_both_versions_require_default_startup_without_hidden_preload(self):
        receipt = dict(startupStartedNanos=10, startupNanos=90,
                       baseline=dict(stableStartNanos=80, readyNanos=100),
                       classPreparation=dict(enabled=False, startNanos=20, endNanos=30,
                                             classes=[], businessRequests=0))
        for variant in ('polling-baseline', 'apply-notification'):
            self.assertEqual(90, preparation(receipt, variant)['startupNanos'])
            with self.assertRaises(ValueError):
                preparation({**receipt, 'classPreparation': {**receipt['classPreparation'], 'enabled': True}}, variant)
