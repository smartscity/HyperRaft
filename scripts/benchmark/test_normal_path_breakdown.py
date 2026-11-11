import unittest

from normal_path_breakdown import ack_peers, observed_window, partition


class PathBreakdownTest(unittest.TestCase):
    def test_late_send_marker_clips_without_negative_or_dropping_request(self):
        self.assertEqual([0, 5, 10, 10, 15], observed_window(15, [10, 20, 30, 40], 55))
        self.assertEqual(40, sum(observed_window(15, [10, 20, 30, 40], 55)))

    def test_already_finished_io_is_not_added_to_send_window(self):
        self.assertEqual([0, 0, 0, 10, 15], observed_window(30, [10, 20, 25, 40], 55))

    def test_corrupt_order_is_rejected_not_sorted(self):
        with self.assertRaisesRegex(ValueError, 'unordered'):
            observed_window(5, [10, 30, 20], 40)
        with self.assertRaisesRegex(ValueError, 'beyond'):
            observed_window(5, [10, 50], 40)
        with self.assertRaisesRegex(ValueError, 'unordered'):
            partition([10, 9])

    @staticmethod
    def probe(time, peer='f1', match=8, thread='owner', status='ADVANCED'):
        return dict(stage='ACK', atNanos=time, peer=peer, ackMatch=match,
                    thread=thread, status=status)

    def test_owner_identity_and_actual_peer_not_fastest_disk_choose_ack(self):
        write = dict(startNanos=20, lastIndex=8)
        probes = [self.probe(15, 'f2'), self.probe(19, 'f1', thread='another-owner')]
        self.assertEqual({20: 'f2'}, ack_peers([write], probes, 'owner'))

    def test_ack_identity_retains_rpc_for_retry_qualification(self):
        probe=dict(self.probe(15,'f2'),requestId=42)
        self.assertEqual({20:('f2',42)},ack_peers(
            [dict(startNanos=20,lastIndex=8)],[probe],'owner',identities=True))

    def test_unrelated_latest_match_cannot_be_skipped_to_find_convenient_peer(self):
        with self.assertRaisesRegex(ValueError, 'ambiguous'):
            ack_peers([dict(startNanos=20, lastIndex=8)],
                      [self.probe(15), self.probe(19, match=9)], 'owner')

    def test_missing_or_reused_peer_is_rejected(self):
        with self.assertRaises(ValueError):
            ack_peers([dict(startNanos=20, lastIndex=8)], [], 'owner')
        with self.assertRaises(ValueError):
            ack_peers([dict(startNanos=20, lastIndex=8), dict(startNanos=21, lastIndex=8)],
                      [self.probe(15)], 'owner')

    def test_ignored_ack_is_not_a_successful_identity(self):
        with self.assertRaises(ValueError):
            ack_peers([dict(startNanos=20, lastIndex=8)],
                      [self.probe(15, status='IGNORED')], 'owner')


if __name__ == '__main__':
    unittest.main()
