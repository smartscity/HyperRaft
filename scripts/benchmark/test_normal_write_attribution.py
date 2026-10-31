import unittest

from normal_write_attribution import Intervals, commit_window


class NormalWriteAttributionTest(unittest.TestCase):
    def test_half_open_intersections_do_not_charge_gaps_or_adjacent_boundaries(self):
        spans = Intervals([(10, 20), (30, 40)])
        self.assertEqual(10, spans.overlap(15, 35))
        self.assertEqual(0, spans.overlap(20, 30))
        self.assertEqual(20, spans.overlap(0, 50))
        self.assertEqual(0, Intervals([]).overlap(0, 50))

    def test_overlapping_serial_owner_spans_are_invalid_evidence(self):
        with self.assertRaises(AssertionError):
            Intervals([(10, 20), (19, 25)])
        with self.assertRaises(AssertionError):
            Intervals([(20, 10)])

    def test_running_apply_need_not_wait_for_later_owner_callback(self):
        self.assertEqual([10, 10, 5, 0], commit_window([0, 10, 20, 40], 25))
        self.assertEqual([10, 10, 20, 10], commit_window([0, 10, 20, 40], 50))
        self.assertEqual([10, 5, 0, 0], commit_window([0, 10, 20, 40], 15))
        with self.assertRaises(ValueError):
            commit_window([0, 20, 10, 40], 50)


if __name__ == '__main__':
    unittest.main()
