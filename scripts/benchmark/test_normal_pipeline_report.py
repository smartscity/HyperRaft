import json
from pathlib import Path
import tempfile
import unittest

from normal_pipeline_report import batch_evidence


class DurableBatchEvidenceTest(unittest.TestCase):
    def evidence(self, events, expected):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            (folder/'stages.jfr.jsonl').write_text('\n'.join(json.dumps(e) for e in events))
            return batch_evidence(folder, 'leader', expected)

    def event(self, first, last, node='leader'):
        return dict(type='io.hyperraft.WriteStage', stage='DURABLE', node=node,
                    firstIndex=first, lastIndex=last, requests=last-first+1)

    def test_counts_actual_leader_batches_without_follower_or_setup_events(self):
        result = self.evidence([self.event(1, 1), self.event(2, 3), self.event(4, 4),
                                self.event(2, 4, 'follower')], {2, 3, 4})
        self.assertEqual(2, result['batches'])
        self.assertEqual(3, result['entries'])
        self.assertEqual(1.5, result['meanEntries'])
        self.assertEqual({1: 1, 2: 1}, result['entryHistogram'])

    def test_rejects_missing_duplicate_and_partial_measurement_batches(self):
        for events in [[self.event(2, 2)], [self.event(2, 3), self.event(3, 3)],
                       [self.event(1, 3)]]:
            with self.subTest(events=events), self.assertRaises(ValueError):
                self.evidence(events, {2, 3})
