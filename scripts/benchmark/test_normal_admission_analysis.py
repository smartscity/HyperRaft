import unittest
from normal_admission_analysis import correlate


class AdmissionTest(unittest.TestCase):
    def fixture(self):
        rows = [dict(requestId=1, startNanos=10, stages=dict(admission=90))]
        events = [dict(stage=name, requestId=1, startNanos=t) for name, t in
                  zip(['SERVER_SUBMIT', 'MAILBOX_OFFER', 'MAILBOX_DRAIN'], [20, 30, 90])]
        return events, rows

    def test_exact_partition(self):
        events, rows = self.fixture()
        result = correlate(events, rows)
        self.assertEqual('COMPLETE', result['status'])
        self.assertAlmostEqual(.00009, sum(v['meanMs'] for v in result['spans'].values()))

    def test_missing_duplicate_and_reordered_are_invalid(self):
        events, rows = self.fixture()
        for invalid in [events[:-1], events + [events[0]],
                        [dict(events[0], startNanos=31), *events[1:]],
                        events + [dict(stage='ADMISSION_PROBE_FAILED')]]:
            with self.assertRaises(ValueError):
                correlate(invalid, rows)
