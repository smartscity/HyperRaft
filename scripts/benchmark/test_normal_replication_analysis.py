import unittest

from normal_replication_analysis import peer_windows, storage_slots


class ReplicationObservationTest(unittest.TestCase):
    def test_completion_entry_precedes_callback_submitted_slot(self):
        events = [dict(stage='STORAGE_SUBMIT', startNanos=10, endNanos=15),
                  dict(stage='STORAGE_COMPLETE', startNanos=30, endNanos=50),
                  dict(stage='STORAGE_SUBMIT', startNanos=40, endNanos=45),
                  dict(stage='STORAGE_COMPLETE', startNanos=60, endNanos=65)]
        slots, coverage = storage_slots(events, 0, 70)
        self.assertEqual([(10, 30), (40, 60)], slots)
        self.assertEqual(0, sum(coverage.values()))

    def test_boundary_censoring_and_interior_loss_are_distinct(self):
        events = [dict(stage='STORAGE_COMPLETE', startNanos=20),
                  dict(stage='STORAGE_SUBMIT', startNanos=30)]
        slots, coverage = storage_slots(events, 10, 50)
        self.assertEqual([(10, 20), (30, 50)], slots)
        self.assertEqual(1, coverage['leftCensoredCompletions'])
        self.assertEqual(1, coverage['rightCensoredSlots'])
        with self.assertRaisesRegex(ValueError, 'unmatched interior'):
            storage_slots(events[:1]*2, 10, 50)

    @staticmethod
    def event(stage, peer, time, request, first=2, last=3):
        return dict(stage=stage, peer=peer, atNanos=time, requestId=request,
                    term=1, firstIndex=first, lastIndex=last, bytes=58, status='ADVANCED')

    def test_stale_ack_and_retry_preserve_window_until_matching_ack(self):
        e = self.event
        events = [e('TRACK', 'a', 10, 1), e('TRACK', 'b', 20, 2),
                  e('ACK', 'a', 25, 99), e('RETRY', 'a', 30, 1),
                  e('ACK', 'a', 50, 1), e('ACK', 'b', 80, 2)]
        result = peer_windows(events, 0, 100)
        self.assertEqual({'a': .4, 'b': .6}, result['dataFlightOccupancy'])
        self.assertEqual(1, result['ignoredOrUntrackedAcks'])
        self.assertEqual(1, result['retries'])
        self.assertEqual(2, result['trackedDataRequests'])
        with self.assertRaisesRegex(ValueError, 'data flight replaced'):
            peer_windows(events[:2]+[e('TRACK', 'a', 30, 3)], 0, 100)

    def test_empty_probe_replacement_does_not_count_as_data_occupancy(self):
        e = self.event
        events = [e('TRACK', 'a', 0, 1, 2, 1), e('TRACK', 'a', 20, 2),
                  e('TRACK', 'b', 30, 3), e('ACK', 'a', 40, 1),
                  e('ACK', 'a', 50, 2), e('ACK', 'b', 60, 3)]
        result = peer_windows(events, 0, 100)
        self.assertEqual({'a': .3, 'b': .3}, result['dataFlightOccupancy'])
        self.assertEqual(2, result['sendBatchEntries']['count'])

    def test_two_flights_later_ack_retires_prefix_and_stale_conflict_cannot_rewind(self):
        e = self.event
        events = [e('TRACK', 'a', 10, 1, 2, 3), e('TRACK', 'a', 20, 2, 4, 5),
                  e('TRACK', 'b', 20, 3, 2, 3), e('ACK', 'a', 40, 2, 4, 5),
                  dict(e('ACK', 'a', 45, 1), status='IGNORED'), e('ACK', 'b', 60, 3)]
        result = peer_windows(events, 0, 100, 2, 96*1024)
        self.assertEqual(2, result['observedPeakFlights'])
        self.assertEqual({'a': .3, 'b': .4}, result['dataFlightOccupancy'])
        self.assertEqual(0, result['rightCensoredFlights'])
        self.assertEqual(1, result['ignoredOrUntrackedAcks'])
        with self.assertRaisesRegex(ValueError, 'byte budget'):
            peer_windows(events, 0, 100, 2, 100)

    def test_ignored_matching_ack_does_not_release_request(self):
        e = self.event
        events = [e('TRACK', 'a', 10, 1), e('TRACK', 'b', 20, 2),
                  dict(e('ACK', 'a', 25, 1), status='IGNORED'),
                  dict(e('ACK', 'a', 50, 1), status='DEFERRED'), e('ACK', 'b', 80, 2)]
        self.assertEqual({'a': .4, 'b': .6}, peer_windows(events, 0, 100)['dataFlightOccupancy'])

    def test_rejection_releases_all_flights_without_crediting_a_successful_roundtrip(self):
        e = self.event
        for status in ('REWOUND', 'PROBING'):
            with self.subTest(status=status):
                events = [e('TRACK', 'a', 10, 1), e('TRACK', 'a', 20, 2, 4, 5),
                          e('TRACK', 'b', 20, 3), dict(e('ACK', 'a', 40, 1), status=status),
                          e('TRACK', 'a', 50, 4, 13, 14), e('ACK', 'a', 60, 2),
                          e('ACK', 'a', 70, 4), e('ACK', 'b', 80, 3)]
                result = peer_windows(events, 0, 100, 2, 96*1024)
                self.assertEqual({'a': .5, 'b': .6}, result['dataFlightOccupancy'])
                self.assertEqual(1, result['ignoredOrUntrackedAcks'])
                self.assertEqual(2, result['trackedToOwnerAck']['count'])
                self.assertEqual(0, result['rightCensoredFlights'])


if __name__ == '__main__':
    unittest.main()
