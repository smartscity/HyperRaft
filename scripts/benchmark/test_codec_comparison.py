"""Synthetic report-policy tests; never performance evidence."""
import copy
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import codec_comparison as comparison
from plan import write_json
from test_platform import fixture_plan, receipt


def fixture(root):
    source = {'commit': 'a' * 40, 'dirty': False, 'treeSha256': 'fixture'}
    write_json(root / 'comparison-receipt.json', {'status': 'COMPLETE', 'source': source,
                                               'finalSource': source, 'order': list(comparison.ORDER)})
    for index, encoding in enumerate(comparison.ORDER, 1):
        result = copy.deepcopy(receipt(fixture_plan(1))['result'])
        result['scenario'].update(name='codec-' + encoding.lower(), warmup='PT5S', measure='PT15S')
        env = {k: 'fixture-' + k for k in comparison.OBSERVED_KEYS}
        env.update(gitCommit=source['commit'], gitDirty=False, businessCodec=encoding,
                   measurementVersion='counter-record-sbe-v1', businessPayloadBytes=28,
                   paddingBytes=20, encodedRequestBytes=100 if encoding == 'RECORD' else 40,
                   encodedResultBytes=9 if encoding == 'RECORD' else 16)
        write_json(root / f'{index}-{encoding}' / 'fixture' / 'summary.json',
                   {'environment': env, 'iterations': [result]})
    write_json(root / 'jmh.json', [{'benchmark': 'fixture.' + op, 'params': {'encoding': enc},
                                  'forks': 1, 'measurementIterations': 3,
                                  'primaryMetric': {'score': 100.0, 'scoreUnit': 'ns/op'}}
                                 for op in ('requestRoundTrip', 'resultRoundTrip')
                                 for enc in ('RECORD', 'SBE')])
    write_json(root / 'manifest.json', comparison.manifest(root))


class CodecComparisonPolicyTest(unittest.TestCase):
    def test_complete_synthetic_pair_can_be_reported_idempotently(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); fixture(root)
            self.assertTrue(comparison.summarize(root))
            self.assertTrue(comparison.summarize(root))
            report = (root / 'comparison.md').read_text()
            self.assertIn('Aeron-only latency is NOT_MEASURED', report)
            self.assertIn('formal baseline: **false**', report)

    def test_tampering_never_produces_valid_comparison(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); fixture(root)
            (root / 'jmh.json').write_text('[]')
            self.assertFalse(comparison.summarize(root))
            self.assertIn('checksum mismatch', (root / 'comparison.md').read_text())

    def test_missing_native_case_invalidates_whole_pair(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); fixture(root)
            (root / '4-RECORD/fixture/summary.json').unlink()
            write_json(root / 'manifest.json', comparison.manifest(root))
            self.assertFalse(comparison.summarize(root))

    def test_changed_host_or_ambiguous_write_cannot_be_hidden_by_hash_refresh(self):
        for change in ('cpuModel', 'failed'):
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp); fixture(root)
                file = root / '2-SBE/fixture/summary.json'
                data = comparison.read_json(file)
                if change == 'cpuModel': data['environment']['cpuModel'] = 'other-host'
                else: data['iterations'][0]['failed'] = 1
                write_json(file, data); write_json(root / 'manifest.json', comparison.manifest(root))
                self.assertFalse(comparison.summarize(root))

    def test_source_drift_invalidates_even_complete_receipt(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); fixture(root)
            file = root / 'comparison-receipt.json'; data = comparison.read_json(file)
            data['finalSource']['treeSha256'] = 'drift'
            write_json(file, data); write_json(root / 'manifest.json', comparison.manifest(root))
            self.assertFalse(comparison.summarize(root))

    def test_timeout_keeps_invalid_receipt_without_automatic_retry(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / 'output'
            with patch.object(comparison, 'preflight'), patch.object(comparison, 'source_snapshot',
                    return_value={'commit': 'a' * 40, 'dirty': False}), patch.object(
                    comparison, 'run_process', return_value=(None, 'TIMEOUT')) as process:
                with self.assertRaises(RuntimeError): comparison.execute(root, Path(temp) / 'data', 'fixture-cp')
                self.assertEqual(1, process.call_count)
                self.assertEqual('INVALID', comparison.read_json(root / 'comparison-receipt.json')['status'])
                self.assertTrue((root / 'manifest.json').is_file())


if __name__ == '__main__':
    unittest.main()
