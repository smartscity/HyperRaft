import copy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from normal_five_changes import Experiment, schedule
from normal_owner_turn_progress import (
    EXPERIMENT, qualify_final_source, request, require_binary_contract,
    require_qualification, require_steady_terminal, validate_cold, validation_stamp,
    require_native_settings, ACCEPTANCE, ANALYSIS_FILES,
    analysis_digests, require_analysis_digests,
)


class OwnerTurnProgressValidationTest(unittest.TestCase):
    def test_child_views_cannot_be_mixed_with_another_run_or_changed_after_validation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ANALYSIS_FILES:
                (root / name).write_text(json.dumps({'view': name, 'value': 123}) + '\n')
            summary = dict(analysisDigests=analysis_digests(root))
            require_analysis_digests(root, summary)
            with self.assertRaisesRegex(ValueError, 'qualified sidecar digests'):
                require_analysis_digests(root, {})
            for name in ANALYSIS_FILES:
                path = root / name
                original = path.read_bytes()
                path.write_text('{"value": 456}\n')
                with self.assertRaisesRegex(ValueError, 'qualified sidecar digests'):
                    require_analysis_digests(root, summary)
                path.write_bytes(original)
            require_analysis_digests(root, summary)

    def test_each_checkpoint_has_equal_work_and_bounded_order_imbalance(self):
        plan = schedule(EXPERIMENT)
        self.assertEqual(27, len(plan))
        self.assertEqual(27, len({case['name'] for case in plan}))
        for kind in EXPERIMENT.kinds:
            for variant, *_ in EXPERIMENT.variants:
                cases = [case for case in plan if case['kind'] == kind and case['variant'] == variant]
                self.assertEqual([1, 2, 3], [case['repetition'] for case in cases])
                self.assertEqual(6, sum(case['position'] for case in cases))
                self.assertTrue(all(case['history'] == 'SHARED' and case['window'] == 1 for case in cases))

    def test_missing_or_duplicated_order_cannot_silently_drop_a_control(self):
        for order in (((0,),), ((0, 0), (0, 1), (1, 0))):
            with self.assertRaisesRegex(ValueError, 'complete variant permutations'):
                schedule(Experiment((('H', 'r5', 'HYPERRAFT', 'SHARED', 1),
                                     ('J', 'r5', 'JRAFT', 'SHARED', 1)), explicit_order=order))

    def test_request_cannot_expand_timing_or_omit_a_checkpoint(self):
        value = dict(experiment='normal-write-owner-turn-progress', cases=39,
                     budgetSeconds=3300, automaticRetry=False, revision=1,
                     acceptance=dict(ACCEPTANCE),
                     checkpoints={key: 'a' * 40 for key in ('before', 'r5')})
        with patch('normal_owner_turn_progress.read_json', return_value=value):
            self.assertEqual(value, request())
        mutations = [dict(cases=40), dict(budgetSeconds=3301), dict(automaticRetry=True),
                     dict(checkpoints={'before': 'a' * 40}),
                     dict(checkpoints=dict(value['checkpoints'], before='0' * 40)),
                     dict(checkpoints=dict(value['checkpoints'], r5=None)),
                     dict(acceptance=dict(ACCEPTANCE, meanRatioAtMost=1.0)),
                     dict(acceptance=dict(ACCEPTANCE, p99RatioAtMost=2.0))]
        for mutation in mutations:
            with patch('normal_owner_turn_progress.read_json', return_value=dict(value, **mutation)):
                with self.assertRaises(ValueError):
                    request()

    def test_both_engines_reject_unequal_native_limits_or_weakened_durability(self):
        jraft = dict(maxReplicatorInflightMsgs=1, maxEntriesSize=32,
                     maxByteCountPerRpc=49152, applyBatch=32, pipeline=True,
                     sync=True, syncMeta=True, disruptorBufferSize=4096)
        hyperraft = dict(replicationWindowRequested=1, appendEntries=32,
                         appendBytes=49152, batchWaitNanos=0, nodes=3, groups=1,
                         durability='WAL force; metadata replace and directory force; committed Apply success')
        for engine, native, mutations in (
                ('JRAFT', jraft, [dict(sync=False), dict(syncMeta=False),
                                  dict(maxReplicatorInflightMsgs=2), dict(maxEntriesSize=64)]),
                ('HYPERRAFT', hyperraft, [dict(replicationWindowRequested=2),
                                        dict(appendEntries=64), dict(batchWaitNanos=100),
                                        dict(durability='memory admission')])):
            require_native_settings(engine, 'fixed-default', native)
            for mutation in mutations:
                with self.assertRaisesRegex(ValueError, 'native configuration mismatch'):
                    require_native_settings(engine, 'fixed-default', dict(native, **mutation))
        require_native_settings('JRAFT', 'diagnostic', jraft)
        require_native_settings('HYPERRAFT', 'diagnostic', {})

    def test_final_source_allows_shared_observer_but_rejects_production_or_dependencies(self):
        with patch('normal_owner_turn_progress.subprocess.check_output',
                   return_value='hyperraft-benchmark/src/main/java/Probe.java\ndocs/report.md\n'):
            self.assertEqual(2, len(qualify_final_source('a' * 40)))
        for name in ('hyperraft-runtime/src/main/java/Replica.java', 'build.gradle',
                     'hyperraft-benchmark/build.gradle', 'hyperraft-benchmark/build.gradle.kts'):
            with patch('normal_owner_turn_progress.subprocess.check_output', return_value=name + '\n'):
                with self.assertRaisesRegex(ValueError, 'production/build source drift'):
                    qualify_final_source('a' * 40)

    def receipt(self, cold=False):
        field = 'source' if cold else 'sources'
        source = dict(commit='b' * 40, dirty=False)
        value = source if cold else {'r5': source}
        return {field: value, 'runtimeQualification': dict(
            checkpoints={'r5': 'a' * 40}, finalProductionUnchanged=True,
            allowedFinalChanges=['docs/report.md'], **{field: copy.deepcopy(value)})}

    def test_artifact_must_bind_qualification_to_its_actual_final_source(self):
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}):
            for cold in (False, True):
                receipt = self.receipt(cold)
                require_qualification(receipt, cold=cold)
                if cold:
                    receipt['source']['commit'] = 'c' * 40
                else:
                    receipt['sources']['r5']['commit'] = 'c' * 40
                with self.assertRaisesRegex(ValueError, 'qualification proof'):
                    require_qualification(receipt, cold=cold)
            with self.assertRaisesRegex(ValueError, 'qualification proof'):
                require_qualification({'sources': {}})

    def test_cold_cannot_use_different_final_harness_or_workflow(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'cold').mkdir()
            (root / 'measurement').mkdir()
            cold, steady = self.receipt(True), self.receipt()
            for receipt in (cold, steady):
                receipt['workflow'] = dict(runId='123', attempt='1')
            cold['binaries'] = {'harness': 'digest'}
            steady['binaries'] = {'r5': {'harness': 'digest'}}
            (root / 'measurement/receipt.json').write_text(json.dumps(steady))
            with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}), \
                    patch('normal_owner_turn_progress.require_steady_terminal', return_value=steady), \
                    patch('normal_owner_turn_progress.validate_cold_population', return_value={'status': 'COMPLETE'}):
                (root / 'cold/receipt.json').write_text(json.dumps(cold))
                self.assertEqual('COMPLETE', validate_cold(root / 'cold', root / 'report')['status'])
                cold['binaries']['harness'] = 'different'
                (root / 'cold/receipt.json').write_text(json.dumps(cold))
                with self.assertRaisesRegex(ValueError, 'source, harness or workflow mismatch'):
                    validate_cold(root / 'cold', root / 'report')

    def test_cold_validation_rejects_incomplete_steady_before_writing_a_summary(self):
        cold = self.receipt(True)
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}), \
                patch('normal_owner_turn_progress.read_json', return_value=cold), \
                patch('normal_owner_turn_progress.require_steady_terminal',
                      side_effect=ValueError('incomplete steady artifact')), \
                patch('normal_owner_turn_progress.validate_cold_population') as reducer:
            with self.assertRaisesRegex(ValueError, 'incomplete steady'):
                validate_cold(Path('/tmp/cold'), Path('/tmp/report'))
            reducer.assert_not_called()

    def test_terminal_steady_rejects_running_or_drifted_artifacts(self):
        receipt = self.receipt()
        receipt.update(status='RUNNING', plan=schedule(EXPERIMENT), cases=[], wallSeconds=1)
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}), \
                patch('normal_owner_turn_progress.read_json', return_value=receipt):
            with self.assertRaisesRegex(ValueError, 'incomplete steady'):
                require_steady_terminal(Path('/tmp/measurement'))

    def test_successful_children_do_not_qualify_cold_after_deep_validation_failure(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            receipt = self.receipt()
            receipt.update(status='COMPLETE', plan=schedule(EXPERIMENT), wallSeconds=1,
                           cases=[dict(name=case['name'], exitCode=0, error=None)
                                  for case in schedule(EXPERIMENT)],
                           binaries={}, finalBinaries={}, workflow={'runId': '123'})
            receipt['finalSources'] = copy.deepcopy(receipt['sources'])
            (root / 'receipt.json').write_text(json.dumps(receipt))
            (root / 'manifest.json').write_text('{}')
            with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}), \
                    patch('normal_owner_turn_progress.manifest', return_value={}), \
                    patch('normal_owner_turn_progress.require_binary_contract'):
                with self.assertRaisesRegex(ValueError, 'deep validation has not completed'):
                    require_steady_terminal(root)
                summary = dict(sources=receipt['sources'], workflow=receipt['workflow'],
                               structuralQualification=validation_stamp(root))
                (root / 'summary.json').write_text(json.dumps(summary))
                self.assertEqual(receipt, require_steady_terminal(root))
                summary['structuralQualification']['manifestSha256'] = 'c' * 64
                (root / 'summary.json').write_text(json.dumps(summary))
                with self.assertRaisesRegex(ValueError, 'not bound to this artifact'):
                    require_steady_terminal(root)

    def test_qualification_rejects_a_consistently_relabelled_earlier_checkpoint(self):
        receipt = self.receipt()
        receipt['sources']['before'] = dict(commit='c' * 40, dirty=False)
        receipt['runtimeQualification']['sources'] = copy.deepcopy(receipt['sources'])
        pins = {'r5': 'a' * 40, 'before': 'b' * 40}
        receipt['runtimeQualification']['checkpoints'] = pins
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': pins}):
            with self.assertRaisesRegex(ValueError, 'unpinned complete runtime'):
                require_qualification(receipt)

    def test_offline_proof_rejects_dirty_source_and_mixed_dependencies(self):
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'r5': 'a' * 40}}):
            receipt = self.receipt()
            receipt['sources']['r5']['dirty'] = True
            receipt['runtimeQualification']['sources']['r5']['dirty'] = True
            with self.assertRaisesRegex(ValueError, 'must be clean'):
                require_qualification(receipt)
        harness = '/common/hyperraft-benchmark-1.jar'
        files = {harness: 'a' * 64, '/runtime/hyperraft-runtime-1.jar': 'b' * 64,
                 '/runtime/hyperraft-storage-1.jar': 'c' * 64, '/runtime/dependency.jar': 'd' * 64}
        receipt = dict(harness=harness, sources={'before': {}, 'r5': {}},
                       binaries={'before': dict(files), 'r5': dict(files)})
        with patch('normal_owner_turn_progress.request', return_value={'checkpoints': {'before': '', 'r5': ''}}):
            require_binary_contract(receipt)
            receipt['binaries']['before']['/runtime/dependency.jar'] = 'e' * 64
            with self.assertRaisesRegex(ValueError, 'external dependency'):
                require_binary_contract(receipt)
            receipt['binaries']['before'] = dict(files)
            receipt['binaries']['before'][harness] = 'f' * 64
            with self.assertRaisesRegex(ValueError, 'common harness digest'):
                require_binary_contract(receipt)


if __name__ == '__main__':
    unittest.main()
