import unittest
import json
import tempfile
from pathlib import Path
from normal_delivery_barriers import partition, PARTS, analyze, union


class DeliveryBarriersTest(unittest.TestCase):
    def test_exclusive_intervals_close_with_zero_wait_and_overlapping_call_ends(self):
        # Milestones use notification start, not the async call's eventual return.
        parts = partition([10, 12, 12, 18, 21, 29, 31])
        self.assertEqual(21, sum(parts.values()))
        self.assertEqual(0, parts['visibleToNotification'])
        self.assertEqual(8, parts['retiredToDelivery'])
        self.assertEqual(tuple(parts), PARTS)

    def test_bad_order_and_missing_boundary_fail_closed(self):
        for points in ([0, 2, 1, 3, 4, 5, 6], [0, 1, 2, 3, 4, 5]):
            with self.assertRaises(ValueError):
                partition(points)

    def test_identity_correlated_request_partition_and_ambiguous_marker_rejection(self):
        with tempfile.TemporaryDirectory() as temporary:
            folder = Path(temporary)
            (folder / 'stage-summary.json').write_text(json.dumps(dict(engine='HYPERRAFT', leader='n1', correlated=1)))
            (folder / 'request-stages.jsonl').write_text(json.dumps(dict(requestId=7, index=2, stages=dict(delivery=21)))+'\n')
            installed = dict(type='io.hyperraft.AccountStage', stage='INSTALL', node='n1', requestId=7, threadId=1, startNanos=9, endNanos=10)
            events = [installed]
            for stage, rid, index, start, end, thread in [
                ('WRITE_APPLY_ENTRY_VISIBLE',0,2,12,13,1),
                ('WRITE_RESULT_PUBLISHED',0,2,14,20,1),
                ('SERVER_RESPONSE',7,2,18,19,2),
                ('WRITE_RETIRE_DELIVERY_ENQUEUE',7,0,20,21,2),
                ('WRITE_RESULT_DELIVER',7,2,29,33,2)]:
                events.append(dict(type='io.hyperraft.DiagnosticSpan', stage=stage, node='', group='g', requestId=rid, firstIndex=index, threadId=thread, startNanos=start, endNanos=end))
            path = folder / 'stages.jfr.jsonl'
            path.write_text(''.join(json.dumps(event)+'\n' for event in events))
            result = analyze(folder)
            self.assertEqual(21, sum(result['rows'][0]['partsNanos'].values()))
            self.assertEqual(8, result['rows'][0]['partsNanos']['retiredToDelivery'])
            events.append(events[1])
            path.write_text(''.join(json.dumps(event)+'\n' for event in events))
            with self.assertRaisesRegex(ValueError, 'ambiguous'):
                analyze(folder)

    def test_overlay_union_does_not_double_count_nested_or_adjacent_work(self):
        observed = union([(4, 9), (5, 7), (9, 11), (14, 18)])
        self.assertEqual(9, observed.overlap(6, 18))
        self.assertEqual(0, observed.overlap(11, 14))
        self.assertEqual(2, observed.overlap(15, 17))
