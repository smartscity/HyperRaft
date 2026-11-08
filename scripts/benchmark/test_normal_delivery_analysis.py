import unittest
from normal_delivery_analysis import exclusive, qualify_startup, STARTUP_TYPES, OPTIONAL_STARTUP_TYPES


class DeliveryPartitionTest(unittest.TestCase):
    def test_nested_calls_remove_children_and_clip_later_steps(self):
        calls=[dict(begin=0,end=100,label='admit',depth=0),
               dict(begin=20,end=80,label='reserve',depth=1),
               dict(begin=40,end=50,label='observed-child',depth=2)]
        view=exclusive(calls,0,60)
        self.assertEqual({'admit':20,'reserve':30,'observed-child':10},view['totals'])
        self.assertEqual(60,sum(s['durationNanos'] for s in view['segments']))
        self.assertTrue(all(0<=s['begin']<=s['end']<=60 for s in view['segments']))
        self.assertFalse(view['additiveWithOtherViews'])

    def test_gaps_and_partial_calls_remain_visible(self):
        view=exclusive([dict(begin=10,end=30,label='close',depth=0)],20,50)
        self.assertEqual({'close':10,'UNOBSERVED':20},view['totals'])
        self.assertEqual(30,view['totalNanos'])
        with self.assertRaises(ValueError):exclusive([],10,0)

    def test_jdk_type_may_precede_recording_but_owned_types_must_be_observed(self):
        loads=[dict(name=name,marginBeforeReady=100) for name in STARTUP_TYPES]
        qualify_startup(loads,10)
        for missing in STARTUP_TYPES:
            with self.assertRaises(ValueError):
                qualify_startup([e for e in loads if e['name']!=missing],10)

    def test_observed_owned_or_jdk_load_cannot_cross_ready_uncertainty(self):
        loads=[dict(name=name,marginBeforeReady=100) for name in STARTUP_TYPES]
        for name in STARTUP_TYPES+OPTIONAL_STARTUP_TYPES:
            with self.assertRaises(ValueError):
                qualify_startup(loads+[dict(name=name,marginBeforeReady=10)],10)


if __name__=='__main__':unittest.main()
