import unittest
from normal_delivery_analysis import (exclusive, qualify_startup, qualify_startup_profile, qualify_startup_coverage,
                                      STARTUP_TYPES, OPTIONAL_STARTUP_TYPES)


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

    def test_missing_and_late_evidence_have_distinct_actionable_failures(self):
        loads=[dict(name=name,marginBeforeReady=100) for name in STARTUP_TYPES]
        with self.assertRaisesRegex(ValueError, 'MISSING.*'+STARTUP_TYPES[0]):
            qualify_startup(loads[1:],10)
        loads[0]['marginBeforeReady']=10
        with self.assertRaisesRegex(ValueError, 'LATE.*marginToStableStartNanos=10.*DeviationNanos=10'):
            qualify_startup(loads,10)
        loads[0]['marginBeforeReady']=11
        qualify_startup(loads,10)
        for tolerance in (-1, float('nan'), True):
            with self.assertRaisesRegex(ValueError, 'invalid startup clock'):
                qualify_startup(loads,tolerance)

    def test_strict_startup_requires_actual_unfiltered_complete_recording(self):
        metadata=dict(exportTruncated=False,processId=123,
            observedSettings={'jdk.ClassLoad#enabled':'true','jdk.ClassLoad#threshold':'0 ns'},
            startupClassLoadObservation=dict(schema=1,enabled=True,threshold='0 ns'))
        qualify_startup_profile(metadata)
        import copy
        for path,value in [(('exportTruncated',),True),(('processId',),0),
                           (('startupClassLoadObservation','schema'),2),
                           (('startupClassLoadObservation','enabled'),False),
                           (('startupClassLoadObservation','threshold'),'100000 ns'),
                           (('observedSettings','jdk.ClassLoad#enabled'),'false'),
                           (('observedSettings','jdk.ClassLoad#threshold'),'100000 ns')]:
            changed=copy.deepcopy(metadata)
            owner=changed if len(path)==1 else changed[path[0]]
            owner[path[-1]]=value
            with self.assertRaisesRegex(ValueError, 'INCOMPLETE startup observation profile'):
                qualify_startup_profile(changed)
        with self.assertRaisesRegex(ValueError, 'INCOMPLETE'):
            qualify_startup_profile(dict(exportTruncated=False))

    def test_export_must_retain_short_loads_and_match_the_raw_class_load_count(self):
        events=[dict(type='jdk.ClassLoad',durationNanos=17),
                dict(type='jdk.ClassLoad',durationNanos=200000),
                dict(type='io.hyperraft.AccountStage')]
        metadata=dict(eventTypes={'jdk.ClassLoad':2})
        qualify_startup_coverage(metadata,events)
        with self.assertRaisesRegex(ValueError, 'recorded=2; exported=1'):
            qualify_startup_coverage(metadata,events[1:])
        with self.assertRaisesRegex(ValueError, 'INCOMPLETE'):
            qualify_startup_coverage({},events)


if __name__=='__main__':unittest.main()
