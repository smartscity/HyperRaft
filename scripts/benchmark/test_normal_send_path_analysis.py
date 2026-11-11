import unittest
from normal_send_path_analysis import Timeline, activity, partition, earlier_flights, pair_publications, peer_capacity_overlaps


class SendPathAnalysisTest(unittest.TestCase):
    def test_boundary_lookup_never_backfills_future_state(self):
        t=Timeline([(10,True),(20,False)])
        self.assertIsNone(t.at(9))
        self.assertTrue(t.at(10))
        self.assertFalse(t.at(20))

    def test_own_flight_is_not_reported_as_blocking_its_first_send(self):
        w=Timeline([(0,(False,11,False))]);q=Timeline([(0,True)])
        parts,_=partition(0,10,10,'p',w,q,Timeline([]))
        self.assertEqual({'OUTSIDE_OWNER_QUEUED':10},parts)

    def test_prior_flight_and_deferred_claim_have_distinct_causes(self):
        w=Timeline([(0,(False,2,False)),(5,(False,2,True)),(8,(True,2,False))])
        q=Timeline([(0,False)])
        parts,_=partition(0,10,10,'p',w,q,Timeline([]))
        self.assertEqual({'EARLIER_FLIGHT':5,'DEFERRED_ACK':3,'OUTSIDE_OWNER_NOT_QUEUED':2},parts)

    def test_window_and_owner_overlap_is_not_added_twice(self):
        w=Timeline([(0,(False,2,False))]);q=Timeline([(0,True)])
        work=Timeline([(0,('OWNER_OTHER','',0,0))])
        parts,overlap=partition(0,10,10,'p',w,q,work)
        self.assertEqual(10,sum(parts.values()))
        self.assertEqual(10,overlap['windowBlocked'])
        self.assertEqual(10,overlap['ownerActive'])

    def test_nested_activity_and_peer_identity_are_preserved(self):
        events=[dict(stage='x.ReplicaAgent.step',startNanos=0,endNanos=20),
                dict(stage='H_MEMORY',startNanos=5,endNanos=15,peer='p',firstIndex=2,lastIndex=3)]
        parts,_=partition(0,20,3,'p',Timeline([(0,(True,2,False))]),Timeline([(0,True)]),activity(events))
        self.assertEqual({'OWNER_OTHER':10,'CURRENT_PREPARATION':10},parts)
        parts,_=partition(0,20,3,'q',Timeline([(0,(True,2,False))]),Timeline([(0,True)]),activity(events))
        self.assertEqual(10,parts['OTHER_PREPARATION'])

    def test_missing_queue_or_window_cannot_be_fabricated_as_zero(self):
        with self.assertRaises(ValueError):
            partition(0,10,3,'p',Timeline([]),Timeline([(0,True)]),Timeline([]))
        with self.assertRaises(ValueError):
            partition(0,10,3,'p',Timeline([(0,(True,2,False))]),Timeline([]),Timeline([]))

    def test_before_durability_send_retains_zero_window(self):
        parts,_=partition(10,10,3,'p',Timeline([]),Timeline([]),Timeline([]))
        self.assertEqual({},parts)

    def test_bad_interval_cannot_be_sorted_into_validity(self):
        with self.assertRaises(ValueError):
            activity([dict(stage='x.ReplicaAgent.step',startNanos=10,endNanos=5)])

    def test_prior_rpc_substeps_partition_only_the_blocked_window(self):
        w=Timeline([(0,(False,2,False)),(9,(True,2,False))])
        blockers=Timeline([(0,'PREVIOUS_FOLLOWER_IO'),(5,'PREVIOUS_ACK_RETURN'),(8,None)])
        parts,_=partition(2,10,10,'p',w,Timeline([(0,True)]),Timeline([]),blockers)
        self.assertEqual({'PREVIOUS_FOLLOWER_IO':3,'PREVIOUS_ACK_RETURN':3,
                          'WINDOW_TRANSITION':1,'OUTSIDE_OWNER_QUEUED':1},parts)

    def test_deferred_claim_takes_priority_over_retired_flight(self):
        parts,_=partition(0,10,10,'p',Timeline([(0,(False,2,True))]),
            Timeline([(0,True)]),Timeline([]),Timeline([(0,'PREVIOUS_FOLLOWER_IO')]))
        self.assertEqual({'DEFERRED_ACK':10},parts)

    @staticmethod
    def prior_rpc_events():
        events=[dict(type='io.hyperraft.PeerReplicationProbe',stage='TRACK',
            thread=1,peer='p',requestId=8,atNanos=0,firstIndex=2,lastIndex=3),
            dict(type='io.hyperraft.PeerReplicationProbe',stage='ACK',status='ADVANCED',
            thread=1,peer='p',requestId=8,atNanos=90)]
        for stage,t in [('FOLLOWER_RECEIVED',10),('IO_BEGIN',20),('DURABLE',60),('ACK_SENT',70)]:
            events.append(dict(type='io.hyperraft.WriteStage',stage=stage,node='p',
                thread=2,firstIndex=2,lastIndex=3,startNanos=t,endNanos=t))
        for stage,a,b in [('FORCE_DATA',25,35),('FORCE_METADATA',40,50)]:
            events.append(dict(type='io.hyperraft.DiagnosticSpan',stage=stage,node='p',
                thread=2,startNanos=a,endNanos=b))
        return events

    def test_prior_rpc_force_calls_replace_enclosing_io_without_double_counting(self):
        t=earlier_flights(self.prior_rpc_events(),1,{'p'})['p']
        self.assertEqual('PREVIOUS_OUTBOUND',t.at(5))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',t.at(20))
        self.assertEqual('PREVIOUS_FOLLOWER_FORCE_DATA',t.at(25))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',t.at(35))
        self.assertEqual('PREVIOUS_FOLLOWER_FORCE_METADATA',t.at(40))
        self.assertEqual('PREVIOUS_FOLLOWER_COMPLETION',t.at(60))
        self.assertEqual('PREVIOUS_ACK_RETURN',t.at(70))
        self.assertIsNone(t.at(90))

    def test_prior_rpc_retry_is_not_matched_to_an_arbitrary_follower_attempt(self):
        events=self.prior_rpc_events()+[dict(type='io.hyperraft.PeerReplicationProbe',
            stage='RETRY',thread=1,peer='p',requestId=8,atNanos=5)]
        with self.assertRaisesRegex(ValueError,'per-attempt'):
            earlier_flights(events,1,{'p'})

    def test_retry_window_remains_unknown_without_losing_its_elapsed_time(self):
        events=self.prior_rpc_events()+[dict(type='io.hyperraft.PeerReplicationProbe',
            stage='RETRY',thread=1,peer='p',requestId=8,atNanos=5)]
        blockers=earlier_flights(events,1,{'p'},require_ack=True,
            required_windows={'p':[(10,80)]},allow_retry_unknown=True)['p']
        parts,_=partition(10,80,5,'p',Timeline([(0,(False,2,False))]),
                          Timeline([(0,True)]),Timeline([]),blockers)
        self.assertEqual({'PREVIOUS_RETRY_UNRESOLVED':70},parts)
        self.assertIsNone(blockers.at(90))

    def test_retry_after_all_relevant_first_send_windows_does_not_invalidate_them(self):
        events=self.prior_rpc_events()+[dict(type='io.hyperraft.PeerReplicationProbe',
            stage='RETRY',thread=1,peer='p',requestId=8,atNanos=5)]
        timeline=earlier_flights(events,1,{'p'},required_windows={'p':[(-10,0)]})['p']
        self.assertIsNone(timeline.at(30))

    def test_late_track_intersects_already_running_force_without_negative_time(self):
        events=self.prior_rpc_events()
        events[0]['atNanos']=30
        timeline=earlier_flights(events,1,{'p'})['p']
        self.assertEqual('PREVIOUS_FOLLOWER_FORCE_DATA',timeline.at(30))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',timeline.at(35))
        self.assertIsNone(timeline.at(90))
        events[0]['atNanos']=80
        timeline=earlier_flights(events,1,{'p'})['p']
        self.assertEqual('PREVIOUS_ACK_RETURN',timeline.at(80))

    def test_follower_range_must_cover_the_rpc(self):
        events=self.prior_rpc_events()
        events[2]['firstIndex']=3
        with self.assertRaisesRegex(ValueError,'RPC range'):
            earlier_flights(events,1,{'p'})

    def test_peer_identity_uses_call_occurrence_not_nearest_timestamp(self):
        common=dict(thread=1,firstIndex=2,lastIndex=3)
        markers=[dict(**common,startNanos=19),dict(**common,startNanos=22)]
        calls=[dict(**common,startNanos=10,endNanos=20,peer='p'),
               dict(**common,startNanos=21,endNanos=30,peer='q')]
        paired=pair_publications(markers,calls)
        self.assertEqual('p',paired[id(markers[0])]['peer'])
        self.assertEqual('q',paired[id(markers[1])]['peer'])
        with self.assertRaisesRegex(ValueError,'occurrence mismatch'):
            pair_publications(markers,calls[:1])

    def test_blocked_first_peer_does_not_imply_both_peers_are_blocked(self):
        states={'p':Timeline([(0,(False,2,False))]),
                'q':Timeline([(0,(True,2,False)),(6,(False,2,False))])}
        self.assertEqual({'otherPeerHasCapacity':6,'allPeerWindowsBlocked':4},
            peer_capacity_overlaps(0,10,10,'p',states))

    def test_ack_return_splits_arrival_admission_queue_and_owner_processing(self):
        events=self.prior_rpc_events()
        for stage,a,b,thread in [('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage',72,80,3),
                ('io.hyperraft.runtime.replica.ReplicaInbox.receive',74,78,3),
                ('H_ACK_HANDLE',85,95,1)]:
            events.append(dict(type='io.hyperraft.SendPathProbe',stage=stage,peer='p',
                requestId=8,startNanos=a,endNanos=b,thread=thread,allowed=True))
        t=earlier_flights(events,1,{'p'},require_ack=True)['p']
        for at,label in [(70,'PREVIOUS_ACK_BEFORE_RECEIVE'),(72,'PREVIOUS_ACK_ADMISSION_WAIT'),
                         (74,'PREVIOUS_ACK_ADMISSION_WORK'),(78,'PREVIOUS_ACK_INBOX_WAIT'),
                         (85,'PREVIOUS_ACK_PROCESSING')]:
            self.assertEqual(label,t.at(at))
        with self.assertRaisesRegex(ValueError,'ACK delivery'):
            earlier_flights(events[:-1],1,{'p'},require_ack=True)

    def test_queued_ack_reports_owner_activity_without_double_counting(self):
        parts,_=partition(0,10,10,'p',Timeline([(0,(False,2,False))]),
            Timeline([(0,True)]),Timeline([(0,('INBOX_APPEND','',0,0)),(6,None)]),
            Timeline([(0,'PREVIOUS_ACK_INBOX_WAIT')]))
        self.assertEqual({'PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND':6,
                          'PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER':4},parts)

    def test_ack_arrival_before_post_publication_marker_is_clipped_not_reordered(self):
        events=self.prior_rpc_events()
        for stage,a,b,thread in [('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage',66,80,3),
                ('io.hyperraft.runtime.replica.ReplicaInbox.receive',68,75,3),
                ('H_ACK_HANDLE',85,95,1)]:
            events.append(dict(type='io.hyperraft.SendPathProbe',stage=stage,peer='p',
                requestId=8,startNanos=a,endNanos=b,thread=thread,allowed=True))
        t=earlier_flights(events,1,{'p'},require_ack=True)['p']
        self.assertEqual('PREVIOUS_FOLLOWER_COMPLETION',t.at(69))
        self.assertEqual('PREVIOUS_ACK_ADMISSION_WORK',t.at(70))
        self.assertEqual('PREVIOUS_ACK_INBOX_WAIT',t.at(75))

    def test_ack_supplement_has_only_six_diagnostic_cases(self):
        from normal_send_path import ACK_EXPERIMENT, EXPERIMENT
        from normal_five_changes import schedule
        plan=schedule(ACK_EXPERIMENT)
        self.assertEqual(6,len(plan))
        self.assertEqual({'diagnostic'},{case['kind'] for case in plan})
        self.assertEqual(18,len(schedule(EXPERIMENT)))


if __name__=='__main__':unittest.main()
