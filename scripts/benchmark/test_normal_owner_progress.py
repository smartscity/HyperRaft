import unittest
from normal_owner_progress import EXPERIMENT, recipe, BASE, R4
from normal_five_changes import schedule


class OwnerProgressPlanTest(unittest.TestCase):
    def test_factorial_changes_one_source_axis_and_keeps_storage_identical(self):
        for key, agent, inbox in [('f00', R4, R4), ('f10', BASE, R4),
                                  ('f01', R4, BASE), ('base', BASE, BASE)]:
            refs = recipe(key, 'candidate')
            self.assertEqual(agent, refs['ReplicaAgent.java'])
            self.assertEqual(inbox, refs['ReplicaInbox.java'])
            self.assertEqual(BASE, refs['ReplicaStorage.java'])
            self.assertEqual(BASE, refs['LeaderReplicationFlow.java'])
        self.assertEqual('candidate', recipe('ack', 'candidate')['ReplicaAgent.java'])
        self.assertEqual(BASE, recipe('ack', 'candidate')['ReplicaStorage.java'])
        self.assertEqual(BASE, recipe('commit', 'candidate')['ReplicaAgent.java'])

    def test_complete_bounded_matched_schedule(self):
        plan = schedule(EXPERIMENT)
        self.assertEqual(90, len(plan))
        self.assertEqual(90, len({row['name'] for row in plan}))
        for variant, *_ in EXPERIMENT.variants:
            for kind in ['fixed-default', 'fixed-history', 'diagnostic']:
                cases = [r for r in plan if r['variant'] == variant and r['kind'] == kind]
                self.assertEqual([1, 2, 3], [r['repetition'] for r in cases])
                self.assertTrue(all(r['history'] == 'SHARED' for r in cases))
        self.assertEqual({1, 2, 4}, {r['window'] for r in plan if r['variant'].startswith('CANDIDATE')})
