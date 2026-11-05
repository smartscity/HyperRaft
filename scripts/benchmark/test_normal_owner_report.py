import unittest
from normal_owner_report import interaction, percent, PAIRS


class OwnerReportTest(unittest.TestCase):
    def test_interaction_distinguishes_independent_from_combined_gain(self):
        self.assertEqual(0, interaction(dict(F00=10, F10=8, F01=7, R5_W1=5)))
        self.assertEqual(-2, interaction(dict(F00=10, F10=8, F01=7, R5_W1=3)))
        self.assertEqual(3, interaction(dict(F00=10, F10=8, F01=7, R5_W1=8)))
        self.assertEqual(-50, percent(10, 5))

    def test_control_denominators_do_not_mix_windows_or_historical_runs(self):
        pairs = {name: (before, after) for name, before, after in PAIRS}
        self.assertEqual(('R5_W1', 'ACK_ONLY'), pairs['head ACK'])
        self.assertEqual(('R5_W1', 'COMMIT_ONLY'), pairs['commit overlap'])
        self.assertEqual(('CANDIDATE_W1', 'CANDIDATE_W4'), pairs['window 4'])
        self.assertEqual(('J_SHARED', 'CANDIDATE_W1'), pairs['JRaft'])
