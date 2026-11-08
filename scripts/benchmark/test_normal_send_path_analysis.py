import unittest
from normal_send_path_analysis import Timeline, activity, partition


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


if __name__=='__main__':unittest.main()
