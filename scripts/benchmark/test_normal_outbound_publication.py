import copy
import unittest
from normal_outbound_publication import analyze_events, frame, summarize, TYPE


def event(stage,start,end,attempt=0,**extra):
    return dict(type=TYPE,schemaVersion=1,stage=stage,frameId=1,cluster='cluster',group='group',node='leader',
        target='peer:1',requestId=11,term=1,firstIndex=1,lastIndex=1,attempt=attempt,
        startNanos=start,endNanos=end,threadId=1 if stage=='ADMITTED' else 2,
        position=0,retainedLease=False,failed=False,**extra)


def frame_events():
    return [event('ADMITTED',22,30),event('ATTEMPT',40,80,1),event('ENCODING',45,50,1),
            event('CLAIM_COMMIT',70,71,1),event('FRAME_CLOSED',82,83,1)]


def cohort():
    events=frame_events();events[1]['position']=100
    events += [dict(type='io.hyperraft.SendPathProbe',stage='H_PUBLICATION',requestId=11,term=1,
                    firstIndex=1,lastIndex=1,startNanos=20,endNanos=35,threadId=1,peer='follower'),
               dict(type='io.hyperraft.AccountStage',stage='REQUEST',requestId=1,node='',startNanos=0,endNanos=200),
               dict(type='io.hyperraft.WriteStage',stage='RESERVED',node='leader',firstIndex=1,lastIndex=1,atNanos=10),
               dict(type='io.hyperraft.WriteStage',stage='SENT',node='leader',firstIndex=1,lastIndex=1,atNanos=90)]
    return dict(engine='HYPERRAFT',leader='leader',correlated=1),events,[dict(requestId=1,index=1)]


class OutboundPublicationAnalysisTest(unittest.TestCase):
    def test_actual_publication_before_old_sent_is_valid_and_signed(self):
        result=analyze_events(*cohort())
        row=result['rows'][0]
        self.assertEqual(-20,row['oldSentToActualPublicationSignedNanos'])
        self.assertTrue(row['actualBeforeOldSent'])
        self.assertEqual(dict(requestToOutboundAdmission=30,outboundWaiting=10,encoding=5,attemptOther=25),row['partsNanos'])
        self.assertEqual(70,sum(row['partsNanos'].values()))
        self.assertEqual(1,summarize([result])['actualBeforeOldSentCount'])

    def test_positive_reservation_without_commit_is_not_successful_publication(self):
        metadata,events,requests=cohort()
        events=[event for event in events if event['stage']!='CLAIM_COMMIT']
        with self.assertRaisesRegex(ValueError,'actual publication'):
            analyze_events(metadata,events,requests)

    def test_abort_cannot_be_promoted_to_success(self):
        metadata,events,requests=cohort()
        events.append(event('CLAIM_ABORT',60,61,1))
        with self.assertRaisesRegex(ValueError,'aborted claim'):
            analyze_events(metadata,events,requests)

    def test_encoding_failure_mismatch_identity_missing_attempt_and_wrong_thread_reject(self):
        original=frame_events();original[1]['position']=100
        for index,key,value in ((2,'failed',True),(2,'group','other'),(1,'attempt',2),(2,'threadId',5)):
            events=copy.deepcopy(original);events[index][key]=value
            with self.assertRaises(ValueError):frame(events)

    def test_retained_offer_reuses_encoded_bytes_without_claiming_second_encoding(self):
        events=frame_events();events[1].update(position=-2,endNanos=60)
        events=[event for event in events if event['stage'] not in ('CLAIM_COMMIT','FRAME_CLOSED')]
        attempt=event('ATTEMPT',80,100,2);attempt.update(position=100,retainedLease=True)
        events += [attempt,event('OFFER_ACCEPTED',95,96,2),event('FRAME_CLOSED',102,103,2)]
        result=frame(events)
        self.assertEqual(2,result['attempts'])
        self.assertEqual(1,result['retainedAttempts'])
        self.assertEqual(dict(outboundWaiting=30,encoding=5,attemptOther=30),result['partsNanos'])

    def test_owner_call_is_joined_by_identity_and_interval_not_nearest_time(self):
        metadata,events,requests=cohort()
        events[5]['requestId']=12
        with self.assertRaisesRegex(ValueError,'immutable frame link'):
            analyze_events(metadata,events,requests)

    def test_first_real_publication_can_use_second_peer_and_does_not_drop_old_sent(self):
        metadata,events,requests=cohort()
        second=[event('ADMITTED',38,45),event('ATTEMPT',50,75,1),event('ENCODING',52,55,1),
                event('OFFER_ACCEPTED',65,66,1),event('FRAME_CLOSED',76,77,1)]
        for e in second:e.update(frameId=2,requestId=12,target='peer:2')
        second[1]['position']=200
        events += second+[dict(type='io.hyperraft.SendPathProbe',stage='H_PUBLICATION',requestId=12,term=1,
            firstIndex=1,lastIndex=1,startNanos=36,endNanos=49,threadId=1,peer='other-follower')]
        result=analyze_events(metadata,events,requests)
        self.assertEqual(2,result['rows'][0]['frameId'])
        self.assertEqual(-25,result['rows'][0]['oldSentToActualPublicationSignedNanos'])
        self.assertEqual(2,len(result['frames']))

    def test_jraft_missing_equivalent_stays_na_and_failed_observer_is_fatal(self):
        self.assertEqual('N/A',analyze_events(dict(engine='JRAFT'),[],[])['status'])
        metadata,events,requests=cohort();events.append(dict(type=TYPE,stage='OBSERVATION_FAILED'))
        with self.assertRaisesRegex(ValueError,'failed actual-publication'):
            analyze_events(metadata,events,requests)


if __name__=='__main__':unittest.main()
