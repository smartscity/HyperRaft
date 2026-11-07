import unittest
from normal_pipeline_analysis import correlate


class StorageHandoffPartitionTest(unittest.TestCase):
    def events(self):
        return [dict(type='io.hyperraft.WriteStage', node='leader', stage=stage,
                     firstIndex=first, lastIndex=last, atNanos=at)
                for stage, first, last, at in [('RESERVED', 2, 2, 10), ('RESERVED', 3, 3, 20),
                                              ('SUBMITTED', 2, 3, 30), ('IO_BEGIN', 2, 3, 50)]]

    def requests(self):
        return [dict(index=2, stages=dict(storage_queue=40)),
                dict(index=3, stages=dict(storage_queue=30))]

    def test_independent_reservations_can_share_one_storage_batch(self):
        result = correlate(self.events(), self.requests(), 'leader')
        self.assertEqual(2, result['requests'])
        self.assertAlmostEqual(15/1e6, result['spans']['reservedToSubmitted']['meanMs'])
        self.assertAlmostEqual(20/1e6, result['spans']['submittedToIo']['meanMs'])

    def test_rejects_incomplete_duplicated_unordered_or_nonpartitioning_markers(self):
        scenarios = [self.events()[:-1], self.events()+[self.events()[2]],
                     [dict(e, atNanos=5) if e['stage']=='SUBMITTED' else e for e in self.events()]]
        for events in scenarios:
            with self.subTest(events=events), self.assertRaises(ValueError):
                correlate(events, self.requests(), 'leader')
        rows = self.requests()
        rows[0]['stages']['storage_queue'] = 41
        with self.assertRaises(ValueError):
            correlate(self.events(), rows, 'leader')
