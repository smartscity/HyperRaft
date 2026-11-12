import unittest

from normal_commit_observation import observe, summarize
from normal_stage_analysis import indexed


class CommitObservationTest(unittest.TestCase):
    def test_original_callback_before_apply_partition_and_clocks_are_unchanged(self):
        result=observe([10,20,40,60],90)
        self.assertEqual('CALLBACK_BEFORE_APPLY',result['order'])
        self.assertEqual(dict(storageQueue=10,persistence=20,ownerPickup=20,applyHandoff=30),result['partsNanos'])
        self.assertEqual(result['legacyPartsNanos'],result['partsNanos'])
        self.assertEqual(-30,result['signedCallbackMinusApplyNanos'])
        self.assertEqual(60,result['milestonesNanos']['ownerCallback'])
        self.assertFalse(result['ownerCallbackAfterApply'])

    def test_state_progress_after_shared_maximum_force_does_not_wait_for_its_own_receipt(self):
        # Two typed targets share a physical force to 65. Callback 33 can wake
        # State, which reads durable commit 65 before callback 65 is collected.
        markers={name:indexed([dict(firstIndex=index,lastIndex=index,startNanos=time)
                              for index,time in values],cumulative=True)
                 for name,values in dict(dispatch=[(33,10),(65,20)],
                     begin=[(33,30),(65,31)],durable=[(33,50),(65,51)],
                     callback=[(33,60),(65,90)]).items()}
        result=observe([markers[name][65]['startNanos'] for name in markers],70)
        self.assertEqual('DURABLE_MARKER_THEN_APPLY_THEN_CALLBACK',result['order'])
        self.assertEqual(dict(storageQueue=11,persistence=20,ownerPickup=0,applyHandoff=19),result['partsNanos'])
        self.assertEqual(19,result['legacyPartsNanos']['ownerPickup'])
        self.assertEqual(20,result['signedCallbackMinusApplyNanos'])
        self.assertEqual(90,result['milestonesNanos']['ownerCallback'])
        self.assertEqual(50,sum(result['partsNanos'].values()))

    def test_post_publication_marker_after_apply_is_an_explicit_observation_window(self):
        result=observe([10,20,60,90],50)
        self.assertEqual('APPLY_BEFORE_DURABLE_MARKER',result['order'])
        self.assertEqual('EXECUTION_PUBLICATION_OBSERVATION_WINDOW',result['persistenceMeaning'])
        self.assertEqual(dict(storageQueue=10,persistence=30,ownerPickup=0,applyHandoff=0),result['partsNanos'])
        self.assertEqual(10,result['signedDurableMarkerMinusApplyNanos'])
        self.assertEqual(40,result['lateOwnerCallbackNanos'])
        self.assertEqual(60,result['milestonesNanos']['durableMarker'])
        self.assertTrue(result['forceAndPublicationPoint'].startswith('UNKNOWN'))

    def test_invalid_execution_order_is_rejected_instead_of_repaired(self):
        for boundaries,apply in [([10,20,40,60],19),([10,40,20,60],90),
                                  ([10,20,60,40],90),([10,20,30],40)]:
            with self.assertRaises(ValueError):observe(boundaries,apply)

    def test_summary_counts_both_late_orders_and_preserves_negative_offsets(self):
        rows=[observe([10,20,40,60],90),observe([10,20,40,90],60),observe([10,20,60,90],50)]
        result=summarize(rows)
        self.assertEqual(2,result['ownerCallbackAfterApplyCount'])
        self.assertEqual(1,result['durableMarkerAfterApplyCount'])
        self.assertEqual(-30,result['signedOffsets']['signedCallbackMinusApplyNanos']['minimumNanos'])
        self.assertEqual(3,sum(result['orders'].values()))


if __name__=='__main__':unittest.main()
