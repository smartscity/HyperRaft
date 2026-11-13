import unittest
from normal_delivery_wait_analysis import exclusive


class DeliveryWaitAnalysisTest(unittest.TestCase):
    def test_nested_callback_retirement_is_not_double_counted(self):
        self.assertEqual(dict(first=3, second=5, remainder=2),
                         exclusive(0, 10, [(3, 6)], [(1, 9)]))

    def test_intervals_clip_to_parent_and_keep_unknown_gaps(self):
        self.assertEqual(dict(first=2, second=1, remainder=3),
                         exclusive(4, 10, [(1, 6)], [(9, 14)]))

    def test_empty_coverage_is_remainder_not_zero_wait(self):
        self.assertEqual(dict(first=0, second=0, remainder=7), exclusive(3, 10, []))
        with self.assertRaises(ValueError):
            exclusive(10, 3, [])
