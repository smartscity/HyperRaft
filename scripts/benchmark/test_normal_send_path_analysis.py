import unittest
import json
from pathlib import Path
import tempfile
from normal_send_path_analysis import Timeline, activity, partition, earlier_flights, pair_publications, peer_capacity_overlaps, read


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


class InitialObservationAnalysisTest(unittest.TestCase):
    def test_historical_default_rejects_a_later_first_window_observation(self):
        with self.assertRaisesRegex(ValueError,'missing window'):
            partition(0,10,10,'p',Timeline([(4,(False,2,False))]),
                      Timeline([(0,True)]),Timeline([]))

    def test_initial_window_unknown_does_not_backfill_future_blocking_or_hide_owner_work(self):
        parts,overlaps=partition(0,10,10,'p',Timeline([(4,(False,2,False))]),
            Timeline([(0,True)]),Timeline([(0,('OWNER_OTHER','',0,0))]),allow_initial_unknown=True)
        self.assertEqual({'UNKNOWN_INITIAL_WINDOW_STATE':4,'EARLIER_FLIGHT':6},parts)
        self.assertEqual(10,sum(parts.values()))
        self.assertEqual(6,overlaps['windowBlocked'])
        self.assertEqual(10,overlaps['ownerActive'])
        self.assertEqual(4,overlaps['initialWindowStateUnknown'])
        self.assertEqual(6,overlaps['windowStateObserved'])

    def test_unknown_initial_queue_is_not_reported_as_not_queued(self):
        parts,overlaps=partition(0,10,10,'p',Timeline([(0,(True,2,False))]),
            Timeline([(4,False)]),Timeline([]),allow_initial_unknown=True)
        self.assertEqual({'UNKNOWN_INITIAL_QUEUE_STATE':4,'OUTSIDE_OWNER_NOT_QUEUED':6},parts)
        self.assertEqual(4,overlaps['initialQueueStateUnknown'])
        self.assertEqual(6,overlaps['queueStateObserved'])

    def test_owner_activity_can_be_observed_while_queue_coverage_remains_unknown(self):
        parts,overlaps=partition(0,10,10,'p',Timeline([(0,(True,2,False))]),
            Timeline([(4,False)]),Timeline([(0,('OWNER_OTHER','',0,0))]),allow_initial_unknown=True)
        self.assertEqual({'OWNER_OTHER':10},parts)
        self.assertEqual(4,overlaps['initialQueueStateUnknown'])
        self.assertNotIn('sendQueued',overlaps)

    def test_missing_alternative_peer_prefix_is_neither_capacity_nor_all_blocked(self):
        states={'p':Timeline([(0,(False,2,False))]),'q':Timeline([(4,(True,2,False))])}
        with self.assertRaisesRegex(ValueError,'alternative-peer'):
            peer_capacity_overlaps(0,10,10,'p',states)
        result=peer_capacity_overlaps(0,10,10,'p',states,allow_initial_unknown=True)
        self.assertEqual({'initialPeerCapacityUnknown':4,'peerCapacityObserved':6,
                          'otherPeerHasCapacity':6},result)

    def test_entirely_missing_or_interior_missing_states_still_fail(self):
        known=Timeline([(0,(True,2,False))]);queue=Timeline([(0,True)])
        for windows,queues in ((Timeline([]),queue),(known,Timeline([])),
                               (Timeline([(0,(True,2,False)),(4,None)]),queue),
                               (known,Timeline([(0,True),(4,None)]))):
            with self.subTest(windows=windows.values,queues=queues.values):
                with self.assertRaisesRegex(ValueError,'missing'):
                    partition(0,10,10,'p',windows,queues,
                              Timeline([(0,('OWNER_OTHER','',0,0))]),allow_initial_unknown=True)
        with self.assertRaisesRegex(ValueError,'alternative-peer'):
            peer_capacity_overlaps(0,10,10,'p',{'p':known,'q':Timeline([])},allow_initial_unknown=True)

    def test_zero_wait_does_not_invent_initial_unknown_time(self):
        parts,overlaps=partition(10,10,10,'p',Timeline([]),Timeline([]),Timeline([]),
                                 allow_initial_unknown=True)
        self.assertEqual(({},{}),(parts,overlaps))

    @staticmethod
    def trace():
        events=[dict(type='io.hyperraft.AccountStage',stage='BIND',node='L',requestId=1,
                     firstIndex=1,lastIndex=1,thread=1,startNanos=0,endNanos=0)]
        for stage,at in [('RESERVED',0),('DURABLE',0),('SENT',10)]:
            events.append(dict(type='io.hyperraft.WriteStage',stage=stage,node='L',thread=1,
                               firstIndex=1,lastIndex=1,atNanos=at))
        def probe(stage,a,b,**extra):
            events.append(dict(type='io.hyperraft.SendPathProbe',stage=stage,node='L',
                               thread=1,startNanos=a,endNanos=b,**extra))
        probe('io.hyperraft.runtime.replica.ReplicaRuntime.step',0,1)
        for peer,at in [('p',4),('q',6)]:
            probe('WINDOW',at,at,peer=peer,allowed=True,nextIndex=1,deferred=False)
            probe('QUEUE_STATE',at+3,at+3,peer=peer,allowed=True)
        probe('GATE_APPEND',4,4,peer='p',allowed=True)
        probe('H_PUBLICATION',9,10,peer='p',firstIndex=1,lastIndex=1)
        return events

    @staticmethod
    def reduce(events,**kwargs):
        with tempfile.TemporaryDirectory() as temporary:
            folder=Path(temporary)
            (folder/'stage-summary.json').write_text(json.dumps(dict(engine='HYPERRAFT',leader='L',correlated=1)))
            (folder/'stages.jfr.metadata.json').write_text(json.dumps(dict(exportTruncated=False)))
            (folder/'stages.jfr.jsonl').write_text(''.join(json.dumps(event)+'\n' for event in events))
            return read(folder,allow_multi_flight=True,**kwargs)

    def test_read_preserves_request_and_exact_observation_coverage_instead_of_filling_gap(self):
        with self.assertRaisesRegex(ValueError,'missing window'):
            self.reduce(self.trace())
        result=self.reduce(self.trace(),allow_initial_unknown=True)
        self.assertEqual(1,result['count'])
        self.assertEqual({'UNKNOWN_INITIAL_WINDOW_STATE':4,'UNKNOWN_INITIAL_QUEUE_STATE':3,
                          'OUTSIDE_OWNER_QUEUED':2,'CURRENT_PUBLICATION':1},result['rows'][0]['parts'])
        coverage=result['observationCoverage']
        self.assertEqual(10,coverage['requestWindowNanos'])
        for observed,unknown,expected in (('windowStateObserved','initialWindowStateUnknown',4),
                                         ('queueStateObserved','initialQueueStateUnknown',7),
                                         ('peerCapacityObserved','initialPeerCapacityUnknown',6)):
            self.assertEqual(expected,coverage[unknown+'Nanos'])
            self.assertEqual(10,coverage[observed+'Nanos']+coverage[unknown+'Nanos'])
        self.assertEqual({'p':4,'q':6},coverage['firstWindowObservationNanos'])
        self.assertEqual({'p':7,'q':9},coverage['firstQueueObservationNanos'])

    def test_read_still_requires_every_peer_queue_window_and_independent_gate(self):
        for stage,peer,error in [('QUEUE_STATE','q','missing send queue observations'),
                                 ('WINDOW','q','missing effective peers'),
                                 ('GATE_APPEND','p','no independent window gate')]:
            events=[e for e in self.trace() if not (e['stage']==stage and e.get('peer')==peer)]
            with self.subTest(stage=stage):
                with self.assertRaisesRegex(ValueError,error):
                    self.reduce(events,allow_initial_unknown=True)


class MultiFlightAnalysisTest(unittest.TestCase):
    @staticmethod
    def rpc(identity, first, last, start, end, phases, term=1, status='ADVANCED', ack=None):
        events=[dict(type='io.hyperraft.PeerReplicationProbe',stage='TRACK',thread=1,
                     peer='p',term=term,requestId=identity,firstIndex=first,lastIndex=last,atNanos=start),
                dict(type='io.hyperraft.PeerReplicationProbe',stage='ACK',thread=1,
                     peer='p',term=term,requestId=identity,status=status,
                     ackMatch=last if ack is None else ack,atNanos=end)]
        for stage,at in zip(('FOLLOWER_RECEIVED','IO_BEGIN','DURABLE','ACK_SENT'),phases):
            events.append(dict(type='io.hyperraft.WriteStage',stage=stage,node='p',thread=2,
                               firstIndex=first,lastIndex=last,startNanos=at,endNanos=at))
        for stage,a,b,thread in [
                ('io.hyperraft.runtime.replica.ReplicaRuntime.onPeerMessage',end-5,end-2,3),
                ('io.hyperraft.runtime.replica.ReplicaInbox.receive',end-4,end-3,3),
                ('H_ACK_HANDLE',end-1,end+1,1)]:
            events.append(dict(type='io.hyperraft.SendPathProbe',stage=stage,peer='p',
                               requestId=identity,startNanos=a,endNanos=b,thread=thread,allowed=True))
        return events

    @classmethod
    def two(cls):
        return (cls.rpc(8,2,3,0,40,(5,10,30,35))
                + cls.rpc(9,4,5,2,90,(8,15,60,70)))

    def analyse(self, events, **kwargs):
        audit=[]
        path=earlier_flights(events,1,{'p'},audit=audit,allow_multi_flight=True,**kwargs)['p']
        return path,audit

    def test_historical_default_still_rejects_multiple_data_flights(self):
        with self.assertRaisesRegex(ValueError,'W1'):
            earlier_flights(self.two(),1,{'p'})

    def test_two_different_phases_are_overlap_not_two_additive_causes(self):
        path,audit=self.analyse(self.two())
        self.assertEqual('PREVIOUS_OUTBOUND',path.at(1))
        self.assertEqual('MULTIPLE_EARLIER_FLIGHTS',path.at(12))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(40))
        self.assertEqual('PREVIOUS_FOLLOWER_COMPLETION',path.at(60))
        self.assertEqual('PREVIOUS_ACK_RETURN',path.at(70))
        self.assertIsNone(path.at(90))
        overlaps=[row for row in audit if row['status']=='MULTIPLE_EARLIER_FLIGHTS']
        self.assertTrue(any({flight['phase'] for flight in row['active']} == {
            'PREVIOUS_FOLLOWER_IO_OTHER','PREVIOUS_FOLLOWER_QUEUE'} for row in overlaps))
        parts,_=partition(0,90,10,'p',Timeline([(0,(False,6,False))]),
                          Timeline([(0,True)]),Timeline([]),path)
        self.assertEqual(90,sum(parts.values()))
        self.assertEqual(38,parts['MULTIPLE_EARLIER_FLIGHTS'])

    def test_later_ack_cumulatively_retires_older_then_late_ignored_ack_leaves_no_ghost(self):
        events=(self.rpc(8,2,3,0,100,(5,10,30,35),status='IGNORED')
                + self.rpc(9,4,5,2,90,(8,15,60,70)))
        path,audit=self.analyse(events,require_ack=True)
        self.assertEqual('UNKNOWN_CUMULATIVE_ACK',path.at(1))
        self.assertEqual('MULTIPLE_EARLIER_FLIGHTS',path.at(80))
        self.assertIsNone(path.at(90))
        self.assertIsNone(path.at(110))
        retired=[row for row in audit if row.get('terminal')]
        self.assertEqual({8,9},{row['requestId'] for row in retired})
        old=next(row for row in retired if row['requestId']==8)
        self.assertEqual((90,9,'UNKNOWN_CUMULATIVE_ACK'),
                         (old['end'],old['retiredByRequestId'],old['status']))

    def test_raw_ack_match_is_capped_by_its_own_request_before_retiring_prefix(self):
        events=self.two()
        next(e for e in events if e['stage']=='ACK' and e['requestId']==8)['ackMatch']=5
        path,audit=self.analyse(events)
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(50))
        self.assertEqual(90,next(row['end'] for row in audit if row.get('requestId')==9))

    def test_partial_success_clears_all_peer_flights_without_claiming_full_ack_path(self):
        events=(self.rpc(8,2,3,0,100,(5,10,30,35),status='IGNORED')
                + self.rpc(9,4,5,2,90,(8,15,60,70),ack=4))
        path,audit=self.analyse(events,require_ack=True)
        self.assertIsNone(path.at(90))
        self.assertEqual({'UNKNOWN_PARTIAL_ACK_RESET'},
                         {row['status'] for row in audit if row.get('terminal')})
        self.assertEqual({8,9},{row['requestId'] for row in audit if row.get('terminal')})

    def test_rewind_clears_all_and_reused_indexes_do_not_reuse_old_follower_markers(self):
        events=(self.rpc(8,2,3,0,40,(5,10,30,35),status='REWOUND',ack=0)
                + self.rpc(9,4,5,2,90,(8,15,60,70),status='IGNORED')
                + self.rpc(10,2,3,50,120,(55,60,90,100)))
        path,audit=self.analyse(events)
        self.assertIsNone(path.at(45))
        self.assertEqual('UNKNOWN_REUSED_LOG_RANGE',path.at(75))
        self.assertIsNone(path.at(120))
        self.assertEqual(2,len([row for row in audit if row.get('retirementReason')=='UNKNOWN_REWOUND']))

    def test_ignored_ack_does_not_retire_a_still_live_identity(self):
        events=self.rpc(8,2,3,0,90,(5,10,60,70))
        events.append(dict(type='io.hyperraft.PeerReplicationProbe',stage='ACK',thread=1,
                           peer='p',term=1,requestId=8,atNanos=20,status='IGNORED',ackMatch=0))
        path,audit=self.analyse(events)
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(50))
        self.assertEqual(1,len([row for row in audit if row.get('terminal')]))
        self.assertIsNone(path.at(90))

    def test_retry_is_one_identity_and_unknown_stops_when_that_flight_retires(self):
        events=self.two()+[dict(type='io.hyperraft.PeerReplicationProbe',stage='RETRY',thread=1,
            peer='p',term=1,requestId=8,atNanos=5,firstIndex=2,lastIndex=3)]
        with self.assertRaisesRegex(ValueError,'per-attempt'):
            self.analyse(events)
        path,audit=self.analyse(events,allow_retry_unknown=True)
        self.assertEqual('PREVIOUS_RETRY_UNRESOLVED',path.at(1))
        self.assertEqual('MULTIPLE_EARLIER_FLIGHTS',path.at(10))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(50))
        self.assertEqual(2,len([row for row in audit if row.get('terminal')]))

    def test_required_windows_are_half_open_and_irrelevant_retry_does_not_poison_them(self):
        events=self.two()+[dict(type='io.hyperraft.PeerReplicationProbe',stage='RETRY',thread=1,
            peer='p',term=1,requestId=8,atNanos=5,firstIndex=2,lastIndex=3)]
        path,audit=self.analyse(events,required_windows={'p':[(40,90)]})
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(50))
        self.assertEqual({9},{row['requestId'] for row in audit if row.get('terminal')})
        empty,_=self.analyse(events,required_windows={'p':[(90,100)]})
        self.assertIsNone(empty.at(95))

    def test_epoch_reuse_cannot_match_old_ack_to_the_new_request(self):
        old=[e for e in self.rpc(8,2,3,0,40,(5,10,30,35)) if e['stage']!='ACK']
        events=old+self.rpc(8,2,3,50,120,(55,60,90,100),term=2)
        # The probe stores the current owner term, even for an old incoming ACK.
        events.append(dict(type='io.hyperraft.PeerReplicationProbe',stage='ACK',thread=1,
            peer='p',term=2,requestId=8,atNanos=60,status='IGNORED',ackMatch=3))
        path,audit=self.analyse(events)
        self.assertEqual('UNKNOWN_EPOCH_RESET',path.at(20))
        self.assertEqual('UNKNOWN_REUSED_LOG_RANGE',path.at(75))
        self.assertIsNone(path.at(120))
        retired=[row for row in audit if row.get('terminal')]
        self.assertEqual([(1,50),(2,120)],[(row['term'],row['end']) for row in retired])

    def test_unobserved_reset_is_bounded_by_next_noncontiguous_track(self):
        events=[e for e in self.rpc(8,2,3,0,40,(5,10,30,35)) if e['stage']!='ACK']
        events+=self.rpc(9,8,9,50,120,(55,60,90,100))
        path,audit=self.analyse(events)
        self.assertEqual('UNKNOWN_UNOBSERVED_WINDOW_RESET',path.at(20))
        self.assertEqual('PREVIOUS_FOLLOWER_IO_OTHER',path.at(75))
        self.assertIsNone(path.at(120))

    def test_unfinished_flight_keeps_unknown_coverage_but_is_not_reported_retired(self):
        events=[e for e in self.rpc(8,2,3,0,40,(5,10,30,35)) if e['stage']!='ACK']
        path,audit=self.analyse(events,required_windows={'p':[(10,80)]})
        self.assertEqual('UNKNOWN_UNOBSERVED_RETIREMENT',path.at(70))
        self.assertIsNone(path.at(80))
        self.assertFalse(audit[0]['terminal'])
        self.assertIsNone(audit[0]['retiredByRequestId'])

    def test_multi_flight_mode_rejects_missing_term_and_invented_stale_status(self):
        events=self.rpc(8,2,3,0,90,(5,10,60,70))
        events[0].pop('term')
        with self.assertRaisesRegex(ValueError,'explicit nonnegative term'):
            self.analyse(events)
        events[0]['term']=1
        events[1]['status']='STALE'
        with self.assertRaisesRegex(ValueError,'unsupported native acknowledgement'):
            self.analyse(events)

    def test_multi_flight_mode_does_not_relax_exact_ack_observations_for_single_active_flight(self):
        events=self.rpc(8,2,3,0,90,(5,10,60,70))
        path,_=self.analyse(events,require_ack=True)
        self.assertEqual('PREVIOUS_ACK_PROCESSING',path.at(89))
        with self.assertRaisesRegex(ValueError,'ACK delivery'):
            self.analyse(events[:-1],require_ack=True)

    def test_failed_probe_is_invalid_evidence_not_a_long_unknown_flight(self):
        events=self.two()+[dict(type='io.hyperraft.PeerReplicationProbe',stage='PROBE_FAILED',
                               thread=1,atNanos=5,status='TRACK:reflection failed')]
        with self.assertRaisesRegex(ValueError,'probe failed'):
            self.analyse(events)


if __name__=='__main__':unittest.main()
