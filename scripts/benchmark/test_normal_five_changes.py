import unittest
from normal_five_changes import schedule, scenario, VARIANTS, BUDGET_SECONDS


class FiveChangePlanTest(unittest.TestCase):
    def test_every_variant_has_three_equal_work_samples_in_each_cell(self):
        plan = schedule()
        self.assertEqual(99, len(plan))
        self.assertEqual(99, len({sample['name'] for sample in plan}))
        for kind in ['fixed-default', 'fixed-history', 'diagnostic']:
            for variant, runtime, engine, history, window in VARIANTS:
                samples = [s for s in plan if s['kind'] == kind and s['variant'] == variant]
                self.assertEqual([1, 2, 3], [s['repetition'] for s in samples])
                self.assertTrue(all((s['runtime'], s['engine'], s['history'], s['window']) ==
                                    (runtime, engine, history, window) for s in samples))
        self.assertEqual(4096, scenario('fixed-default')['requests'])
        self.assertEqual(4096, scenario('fixed-history')['requests'])
        self.assertEqual(4096, scenario('fixed-history')['preload'])
        self.assertEqual(4200, BUDGET_SECONDS)

    def test_history_change_and_final_runtime_change_have_isolated_controls(self):
        variants = {v[0]: v[1:] for v in VARIANTS}
        self.assertEqual(variants['R1_COPY'][0], variants['R2_SHARED'][0])
        self.assertEqual(variants['J_COPY'][:2], variants['J_SHARED'][:2])
        self.assertEqual(variants['R4_W1'][1:], variants['R5_W1'][1:])
        self.assertEqual({1, 2, 4, 8}, {v[4] for v in VARIANTS if v[0].startswith('R4_')})


if __name__ == '__main__':
    unittest.main()
