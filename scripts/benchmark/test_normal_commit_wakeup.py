import unittest
from normal_commit_wakeup import EXPERIMENT, recipes, BASE, PRE_ACK
from normal_five_changes import schedule

class CommitWakeupPlanTest(unittest.TestCase):
    def test_independent_controls_start_without_ack_priority(self):
        controls = recipes('head')
        self.assertTrue(all(v['ReplicaAgent.java'] == PRE_ACK for v in controls.values()))
        self.assertEqual(BASE, controls['order']['ReplicaStorage.java'])
        self.assertEqual(BASE, controls['wake']['LeaderAppendFlow.java'])
        self.assertEqual('head', controls['wake']['ReplicaStorage.java'])
        self.assertEqual('head', controls['order']['LeaderAppendFlow.java'])

    def test_legacy_configured_windows_have_three_complete_rounds(self):
        plan = schedule(EXPERIMENT)
        self.assertEqual(63,len(plan))
        self.assertTrue(EXPERIMENT.align_jraft)
        for window in (1,2):
            rows = [p for p in plan if p['window']==window and (p['variant'].startswith('CANDIDATE') or p['engine']=='JRAFT')]
            self.assertEqual(18,len(rows))
            self.assertEqual({'HYPERRAFT','JRAFT'},{r['engine'] for r in rows})
