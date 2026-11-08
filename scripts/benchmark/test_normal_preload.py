import copy
import unittest
from normal_preload import schedule,preparation


class PreloadQualificationTest(unittest.TestCase):
    def test_schedule_preserves_all_controls_and_rotates_order(self):
        plan=schedule()
        self.assertEqual(36,len(plan))
        self.assertEqual(36,len({(x['variant'],x['profile'],x['trial'],x['engine']) for x in plan}))
        for profile in ('probe-free','diagnostic'):
            first=[next(x['variant'] for x in plan if x['profile']==profile and x['trial']==t) for t in (1,2,3)]
            self.assertEqual(['cold-control','startup-default','explicit-preload'],first)

    def test_preparation_cannot_hide_business_or_cross_readiness(self):
        receipt=dict(engine='HYPERRAFT',startupStartedNanos=10,startupNanos=90,
            baseline=dict(stableStartNanos=80,readyNanos=100),classPreparation=dict(
                enabled=False,startNanos=20,endNanos=30,classes=[],businessRequests=0))
        self.assertEqual(90,preparation(receipt,'startup-default')['startupNanos'])
        for key,value in [('enabled',True),('businessRequests',1),('endNanos',90)]:
            bad=copy.deepcopy(receipt);bad['classPreparation'][key]=value
            with self.assertRaises(ValueError):preparation(bad,'startup-default')
        with self.assertRaises(ValueError):preparation(receipt,'cold-control')
        with self.assertRaises(ValueError):preparation(receipt,'explicit-preload')
        self.assertIsNone(preparation({},'cold-control'))


if __name__=='__main__':unittest.main()
