import unittest

from normal_five_changes import (
    EFFECTIVE_PAIR, effective_targets, replication_options, schedule, validate_effective,
)
from normal_commit_wakeup import EXPERIMENT as LEGACY


class EffectiveWindowTest(unittest.TestCase):
    def test_new_pair_keeps_the_historical_plan_separate(self):
        plan = schedule(EFFECTIVE_PAIR)
        self.assertEqual(18, len(plan))
        for row in plan:
            self.assertEqual(2, row['window'])
            self.assertEqual('EFFECTIVE_V1', row['windowAlignment'])
            self.assertEqual('r5', row['runtime'])
            self.assertEqual('SHARED', row['history'])
        options = replication_options(EFFECTIVE_PAIR, 2)
        self.assertIn('-Dbenchmark.replication.requests=2', options)
        self.assertIn('-Dbenchmark.alignJraft=true', options)
        self.assertIn('-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1', options)
        with self.assertRaises(ValueError):
            replication_options(EFFECTIVE_PAIR, 1)
        self.assertTrue(all('windowAlignment' not in row for row in schedule(LEGACY)))
        self.assertFalse(any('windowAlignment' in arg for arg in replication_options(LEGACY, 1)))

    def test_native_windows_are_validated_per_replica_and_not_claimed_as_observed(self):
        policy = dict(mode='EFFECTIVE_V1', requestedEffectiveWindow=2, nativeConfiguredWindow=2,
                      sourceDerivedDataWindow=2, nativeInflightByteBudget=98304,
                      observedDataWindow='NOT_MEASURED_IN_CASE')
        native = dict(replicationWindowRequested=2, appendEntries=32, appendBytes=49152,
                      replicationPolicy=[policy.copy() for _ in range(3)])
        validate_effective('HYPERRAFT', native)
        native['replicationPolicy'][1]['nativeConfiguredWindow'] = 1
        with self.assertRaises(ValueError):
            validate_effective('HYPERRAFT', native)
        native['replicationPolicy'].pop(1)
        with self.assertRaises(ValueError):
            validate_effective('HYPERRAFT', native)

    def test_snapshot_limit_cannot_replace_append_body_setting(self):
        policy = dict(mode='EFFECTIVE_V1', requestedEffectiveWindow=2, nativeConfiguredWindow=1,
                      sourceDerivedDataWindow=2, appendBodyThreshold=49152,
                      observedDataWindow='NOT_MEASURED_IN_CASE')
        native = dict(maxReplicatorInflightMsgs=1, pipeline=True, maxBodySize=49152,
                      maxEntriesSize=32, applyBatch=32, sync=True, syncMeta=True,
                      maxByteCountPerRpc=49152, replicationPolicy=policy)
        validate_effective('JRAFT', native)
        for patch in (dict(maxBodySize=16384), dict(maxReplicatorInflightMsgs=2),
                      dict(sync=False), dict(replicationPolicy=None),
                      dict(replicationPolicy=dict(policy, mode='LEGACY_CONFIGURED'))):
            with self.assertRaises(ValueError):
                validate_effective('JRAFT', dict(native, **patch))

    def test_one_slow_tail_or_missing_pair_prevents_global_pass(self):
        rows = schedule(EFFECTIVE_PAIR)
        for row in rows:
            row['issueLatency'] = dict(meanMs=1 if row['engine'] == 'HYPERRAFT' else 2, p99Ms=3)
        self.assertTrue(effective_targets(rows)['doubleAll'])
        rows[0]['issueLatency']['meanMs'] = 1.1
        self.assertFalse(effective_targets(rows)['doubleAll'])
        self.assertTrue(effective_targets(rows)['parityAll'])
        rows[0]['issueLatency']['p99Ms'] = 3.1
        self.assertFalse(effective_targets(rows)['parityAll'])
        with self.assertRaises(ValueError):
            effective_targets(rows[1:])
