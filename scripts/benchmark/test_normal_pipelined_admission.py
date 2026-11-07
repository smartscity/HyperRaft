import unittest
from normal_pipelined_admission import BASE, EXPERIMENT, RESTORED, recipes
from normal_five_changes import schedule


class PipelinedAdmissionExperimentTest(unittest.TestCase):
    def test_three_engines_controls_have_equal_rounds_workloads_and_windows(self):
        cases = schedule(EXPERIMENT)
        self.assertEqual(54, len(cases))
        for kind in ['fixed-default', 'fixed-history', 'diagnostic']:
            for round_number in [1, 2, 3]:
                group = [x for x in cases if x['kind'] == kind and x['repetition'] == round_number]
                self.assertEqual(6, len(group))
                self.assertEqual({1, 2}, {x['window'] for x in group})
                self.assertEqual(2, sum(x['runtime'] == 'base' for x in group))
        self.assertTrue(EXPERIMENT.align_jraft)
        self.assertTrue(EXPERIMENT.admission)

    def test_control_restores_all_pipeline_collaborators_from_measured_parent(self):
        control = recipes('candidate')['base']
        self.assertEqual(set(RESTORED), set(control))
        self.assertEqual({BASE}, set(control.values()))
