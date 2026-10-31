import copy
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from normal_write_compare import ORDER, require_matching_dependencies, validate_receipt, storage_features
from normal_write_probes import retrieval


class NormalWriteComparisonTest(unittest.TestCase):
    def receipt(self):
        sources = {k: {'commit': k, 'dirty': False} for k in ['BASELINE', 'CANDIDATE']}
        binaries = {key: {'/common/hyperraft-benchmark.jar': 'h', f'/{key}/jraft.jar': 'j'}
                    for key in ['BASELINE', 'CANDIDATE']}
        return dict(status='COMPLETE', sources=sources, finalSources=copy.deepcopy(sources),
                    harnessSource=sources['CANDIDATE'], harnessJar='/common/hyperraft-benchmark.jar', harnessSha256='h',
                    binaries=binaries, finalBinaries=copy.deepcopy(binaries), order=ORDER,
                    repetitions=3, cases=[dict(repetition=n//6+1, position=n%6+1,
                    variant=ORDER[n%6], name=f'{n//6+1}-{n%6+1}-{ORDER[n%6]}',
                    engine='JRAFT' if ORDER[n%6] == 'JRAFT' else 'HYPERRAFT',
                    runtime='BASELINE' if ORDER[n%6] == 'BASELINE' else 'CANDIDATE', exitCode=0, error=None) for n in range(18)])

    def test_failed_missing_reordered_and_drifted_evidence_is_rejected(self):
        validate_receipt(self.receipt())
        mutations = [lambda r:r['cases'].pop(), lambda r:r['cases'][0].update(exitCode=1),
                     lambda r:r['cases'][0].update(variant='CANDIDATE'),
                     lambda r:r['finalSources']['BASELINE'].update(commit='drift'),
                     lambda r:r['finalBinaries']['BASELINE'].update({'baseline.jar': 'drift'}),
                     lambda r:r['cases'][0].update(engine='JRAFT'),
                     lambda r:r.update(harnessSha256='wrong')]
        for change in mutations:
            receipt = self.receipt()
            change(receipt)
            with self.assertRaises(ValueError):
                validate_receipt(receipt)

    def test_external_jars_must_match_while_runtime_change_is_allowed(self):
        a = {'/a/hyperraft-storage.jar': 'old', '/a/jraft.jar': 'same'}
        b = {'/b/hyperraft-storage.jar': 'new', '/b/jraft.jar': 'same'}
        require_matching_dependencies(a, b)
        b['/b/jraft.jar'] = 'changed'
        with self.assertRaises(ValueError):
            require_matching_dependencies(a, b)

    def test_cache_hits_require_full_logical_read_and_baseline_probe_coverage(self):
        thread = 'hyperraft-n1-state-0'
        def probe(stage, start, end, **fields):
            return dict(type='io.hyperraft.NormalWriteProbe', stage=stage, thread=thread,
                        startNanos=start, endNanos=end, failed=False, **fields)
        events = [dict(type='io.hyperraft.DiagnosticSpan', stage='APPLY_READ', thread=thread,
                       firstIndex=i, lastIndex=i, startNanos=10*i, endNanos=10*i+8)
                  for i in [1, 2]]
        events += [dict(type='jdk.GCPhasePause', thread=None, durationNanos=300),
                   probe('SEGMENT_READ', 11, 17, firstIndex=1, lastIndex=1, count=1, bytes=35),
                   probe('APPLY_BATCH', 9, 30, firstIndex=1, lastIndex=2, count=2),
                   probe('APPLY_QUEUE', 9, 9, queueWaitNanos=2, count=1)]
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'stages.jfr.jsonl'
            path.write_text('\n'.join(map(json.dumps, events))+'\n')
            result = retrieval(temporary, 'CANDIDATE', 'n1', [1, 2])
            self.assertEqual(.5, result['inferredLeaderApplyCacheHitRate'])
            self.assertEqual(35, result['segmentRecordBytes'])
            with self.assertRaisesRegex(ValueError, 'baseline cold-read'):
                retrieval(temporary, 'BASELINE', 'n1', [1, 2])
            cached_baseline = retrieval(temporary, 'BASELINE', 'n1', [1, 2], True)
            self.assertEqual(.5, cached_baseline['inferredLeaderApplyCacheHitRate'])
            with self.assertRaisesRegex(ValueError, 'baseline cold-read'):
                retrieval(temporary, 'CANDIDATE', 'n1', [1, 2], False)
            self.assertIsNone(retrieval(temporary, 'JRAFT', 'n1', [1, 2]))

    def test_cache_feature_is_bound_to_the_runtime_storage_binary(self):
        with tempfile.TemporaryDirectory() as temporary:
            jar = Path(temporary) / 'hyperraft-storage-test.jar'
            with zipfile.ZipFile(jar, 'w') as archive:
                archive.writestr('io/hyperraft/storage/log/RecentLogEntries.class', b'fixture')
            feature = storage_features({str(jar): 'storage-sha'})
            self.assertTrue(feature['recentLogCache'])
            receipt = self.receipt()
            for files in receipt['binaries'].values():
                files[str(jar)] = 'storage-sha'
            receipt['finalBinaries'] = copy.deepcopy(receipt['binaries'])
            receipt['runtimeFeatures'] = {key: copy.deepcopy(feature) for key in receipt['sources']}
            validate_receipt(receipt)
            receipt['runtimeFeatures']['BASELINE']['storageSha256'] = 'different-binary'
            with self.assertRaisesRegex(ValueError, 'cache provenance'):
                validate_receipt(receipt)


if __name__ == '__main__':
    unittest.main()
