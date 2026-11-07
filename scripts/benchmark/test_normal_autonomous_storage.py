import subprocess
import unittest
from normal_autonomous_storage import BASE, EXPERIMENT, RESTORED, recipes, widen
from normal_five_changes import schedule


class AutonomousStorageExperimentTest(unittest.TestCase):
    def test_capacity_only_control_and_all_engines_share_workloads_rounds_windows(self):
        cases = schedule(EXPERIMENT)
        self.assertEqual(72, len(cases))
        for kind in ['fixed-default', 'fixed-history', 'diagnostic']:
            for repetition in [1, 2, 3]:
                rows = [x for x in cases if x['kind'] == kind and x['repetition'] == repetition]
                self.assertEqual(8, len(rows))
                self.assertEqual({'base', 'wide', 'r5'}, {x['runtime'] for x in rows})
                self.assertEqual({1, 2}, {x['window'] for x in rows})
                self.assertEqual(2, sum(x['engine'] == 'JRAFT' for x in rows))
        self.assertTrue(EXPERIMENT.align_jraft)
        self.assertTrue(EXPERIMENT.admission)

    def test_capacity_transform_changes_only_exact_pinned_bounds(self):
        source = subprocess.check_output(['git', 'show', BASE +
            ':hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PendingLeaderAppends.java'], text=True)
        wide = widen(source)
        self.assertNotEqual(source, wide)
        restored = wide.replace('settings.capacity()', '2 * settings.maxEntries()').replace(
            'settings.queuedBytes()', '2L * settings.maxBytes()').replace(
            'Configured entry and byte credits bound work waiting here', 'At most two configured\n * batches wait here')
        self.assertEqual(source, restored)
        with self.assertRaises(ValueError):
            widen(source.replace('2 * settings.maxEntries()', 'different', 1))
        for refs in recipes('candidate').values():
            self.assertEqual(set(RESTORED), set(refs))
            self.assertEqual({BASE}, set(refs.values()))
