"""Qualification rejects previous business, incomplete replicas and drifted setup."""
import copy
import unittest
from normal_single_analysis import request_rows, validate_receipt
from normal_single_write import schedule


class SingleWriteTest(unittest.TestCase):
    def receipt(self):
        replicas=[dict(node=n,leader='a',isLeader=n=='a',lastIndex=1,
                       committedIndex=1,appliedIndex=1,healthy=True) for n in 'abc']
        after=[dict(r,lastIndex=2,committedIndex=2,appliedIndex=2) for r in replicas]
        return dict(status='PASS',engine='HYPERRAFT',successful=1,raftEntries=1,warmupRequests=0,
                    preloadRequests=0,inflight=1,emptyBusinessBefore=True,replicationWindowRequested=1,
                    accountHistory='SHARED',e2eNanos=10,
                    baseline=dict(stableStartNanos=100,readyNanos=500000100,observations=51,
                                  snapshot=dict(leaderTerm=1,replicas=replicas)),
                    after=dict(leaderTerm=1,replicas=after),
                    calculations=[dict(applyCalculations=1,preparedRequests=0) for _ in range(3)],
                    driver=dict(pendingHighWater=1,issuedPerGroup={'group':1},rows=[dict(request=1,
                        outcome='SUCCESS',failure='',issuedNanos=1,completedNanos=11)]),
                    replicaAgreement='PASS',acknowledgedHistory='PASS',calculationPlacement='PASS')

    def test_empty_converged_case(self):
        self.assertEqual(('a',1),validate_receipt(self.receipt()))

    def test_effective_two_is_explicit_without_weakening_historical_one(self):
        value=self.receipt();value['replicationWindowRequested']=2
        with self.assertRaises(ValueError):validate_receipt(value)
        self.assertEqual(('a',1),validate_receipt(value,expected_window=2))
        with self.assertRaises(ValueError):validate_receipt(self.receipt(),expected_window=2)

    def test_previous_or_multiple_requests_rejected(self):
        for key,value in [('warmupRequests',1),('preloadRequests',1),('successful',2),
                          ('raftEntries',2),('inflight',2),('emptyBusinessBefore',False)]:
            r=self.receipt();r[key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):validate_receipt(r)

    def test_incomplete_or_changed_baseline_rejected(self):
        for when in ('baseline','after'):
            r=self.receipt();s=r['baseline']['snapshot'] if when=='baseline' else r['after']
            s['replicas'][1]['appliedIndex']=0
            with self.assertRaises(ValueError):validate_receipt(r)
        r=self.receipt();r['after']['leaderTerm']=2
        with self.assertRaises(ValueError):validate_receipt(r)

    def test_exact_bounded_schedule(self):
        cases=schedule()
        self.assertEqual(12,len(cases));self.assertEqual(12,len({c['name'] for c in cases}))
        for profile in ('diagnostic','probe-free'):
            for trial in range(1,4):
                pair=[c['engine'] for c in cases if c['profile']==profile and c['trial']==trial]
                self.assertEqual(['HYPERRAFT','JRAFT'] if trial%2 else ['JRAFT','HYPERRAFT'],pair)

    def test_only_later_unbound_higher_index_sends_are_separated(self):
        for name in ('SEND', 'SENT'):
            send=dict(stage=name,node='other',startNanos=201,endNanos=201,
                      requestId=0,firstIndex=3,lastIndex=3)
            rows,later=request_rows([send],100,200,2)
            self.assertEqual([],rows);self.assertEqual([send],later)

    def test_in_request_foreign_sends_and_target_replays_remain_rejectable(self):
        base=dict(stage='SEND',node='other',startNanos=201,endNanos=201,
                  requestId=0,firstIndex=3,lastIndex=3)
        for change in [dict(startNanos=199),dict(startNanos=200),dict(firstIndex=2),
                       dict(firstIndex=1,lastIndex=3),dict(firstIndex=0),dict(requestId=1),
                       dict(stage='IO_FAILED')]:
            event=dict(base,**change)
            rows,later=request_rows([event],100,200,2)
            self.assertEqual([event],rows);self.assertEqual([],later)


if __name__=='__main__':unittest.main()
