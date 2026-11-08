import unittest
from normal_delivery_analysis import exclusive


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


if __name__=='__main__':unittest.main()
