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
        self.assertEqual(1, result['schemaVersion'])
        self.assertNotIn('correctedSpans', result)

    def batch_fixture(self):
        rows = [dict(requestId=1, index=2, startNanos=10, stages=dict(admission=90)),
                dict(requestId=2, index=3, startNanos=12, stages=dict(admission=88))]
        events = []
        for rid, times in [(1, [20, 30, 90]), (2, [22, 32, 95])]:
            for stage, at in zip(['SERVER_SUBMIT', 'MAILBOX_OFFER', 'MAILBOX_DRAIN'], times):
                events.append(dict(stage=stage, requestId=rid, startNanos=at,
                                   threadId=7 if stage == 'MAILBOX_DRAIN' else 1,
                                   admissionSchema=2, batchDrainedNanos=80 if stage == 'MAILBOX_DRAIN' else 0))
        events.append(dict(type='io.hyperraft.WriteStage', stage='RESERVED',
                           firstIndex=2, lastIndex=3, threadId=7))
        return events, rows

    def test_common_batch_boundary_preserves_legacy_and_parent_partitions(self):
        events, rows = self.batch_fixture()
        result = correlate(events, rows)
        self.assertEqual(2, result['schemaVersion'])
        self.assertAlmostEqual(.0000615, result['spans']['mailboxResidence']['meanMs'])
        self.assertAlmostEqual(.000049, result['correctedSpans']['offerToBatchDrain']['meanMs'])
        self.assertAlmostEqual(.0000125, result['drainMarkerLag']['meanMs'])
        for name in ('spans', 'correctedSpans'):
            self.assertAlmostEqual(.000089, sum(v['meanMs'] for v in result[name].values()))

    def test_v2_missing_mixed_or_corrupt_boundaries_fail_instead_of_legacy_fallback(self):
        import copy
        events, rows = self.batch_fixture()
        invalid = []
        for field, value in [('admissionSchema', 1), ('admissionSchema', 3),
                             ('batchDrainedNanos', 0), ('batchDrainedNanos', 96),
                             ('batchDrainedNanos', 81), ('threadId', 8)]:
            candidate = copy.deepcopy(events)
            candidate[2][field] = value
            invalid.append(candidate)
        invalid.append(events[:-1])
        invalid.append(events + [events[-1]])
        for candidate in invalid:
            with self.subTest(candidate=candidate):
                with self.assertRaises(ValueError):
                    correlate(candidate, rows)

    def test_missing_duplicate_and_reordered_are_invalid(self):
        events, rows = self.fixture()
        for invalid in [events[:-1], events + [events[0]],
                        [dict(events[0], startNanos=31), *events[1:]],
                        events + [dict(stage='ADMISSION_PROBE_FAILED')]]:
            with self.assertRaises(ValueError):
                correlate(invalid, rows)
