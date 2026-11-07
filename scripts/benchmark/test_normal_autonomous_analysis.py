import unittest
from normal_autonomous_analysis import receipts, union
from normal_write_attribution import commit_dispatch_observation


class AutonomousQueueAnalysisTest(unittest.TestCase):
    def test_overlapping_retained_receipts_are_fifo_and_union_is_not_their_sum(self):
        events = [dict(stage='STORAGE_ENQUEUE_APPEND', startNanos=10),
                  dict(stage='STORAGE_ENQUEUE_APPEND', startNanos=20),
                  dict(stage='STORAGE_COMPLETE', startNanos=50),
                  dict(stage='STORAGE_COMPLETE', startNanos=60)]
        pairs, boundaries = receipts(events, 0, 100)
        self.assertEqual([(10,50),(20,60)], [(e['startNanos'],end) for e,end in pairs])
        self.assertEqual(0, boundaries['rightCensoredReceipts'])
        self.assertEqual(50, union([(10,50),(20,60)]).overlap(0,100))
        with self.assertRaises(ValueError):
            receipts(events + [dict(stage='STORAGE_COMPLETE',startNanos=70)],0,100)

    def test_publication_marker_race_does_not_permit_early_commit_io_or_ack(self):
        self.assertEqual(-2, commit_dispatch_observation(20,22,18,25,True))
        self.assertEqual(3, commit_dispatch_observation(25,22,18,26))
        with self.assertRaises(ValueError):
            commit_dispatch_observation(20,22,18,25)
        with self.assertRaises(ValueError):
            commit_dispatch_observation(20,22,18,21,True)
        with self.assertRaises(ValueError):
            commit_dispatch_observation(20,19,21,25,True)
