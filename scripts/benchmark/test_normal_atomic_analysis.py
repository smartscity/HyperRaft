import unittest
from normal_atomic_analysis import trees,partition,epoch_nanos


class AtomicAnalysisTest(unittest.TestCase):
    def call(self,name,a,b,thread='owner'):
        return dict(method=name,startNanos=a,endNanos=b,thread=thread,failed=False,cpuNanos=0)

    def test_nested_costs_close_without_double_counting_or_cross_thread_leak(self):
        tree=trees([self.call('parent',10,90),self.call('child',20,60),self.call('leaf',30,40),
                    self.call('other-thread',0,100,'disk')])
        self.assertEqual({'UNOBSERVED':20,'parent':40,'child':30,'leaf':10},partition(tree['owner'],0,100))
        self.assertEqual({'child':10,'leaf':10},partition(tree['owner'],25,45))

    def test_crossed_or_failed_calls_reject(self):
        with self.assertRaises(ValueError):trees([self.call('a',0,50),self.call('b',20,60)])
        e=self.call('failed',0,10);e['failed']=True
        with self.assertRaises(ValueError):trees([e])

    def test_epoch_keeps_nanosecond_fraction(self):
        self.assertEqual(123456789,epoch_nanos('1970-01-01T00:00:00.123456789Z'))
        self.assertEqual(1_000_000_000,epoch_nanos('1970-01-01T00:00:01Z'))


if __name__=='__main__':unittest.main()
