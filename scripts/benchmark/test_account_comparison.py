"""Synthetic evidence policy checks; these fixtures are not benchmark results."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import account_comparison as comparison
from plan import read_json, write_json


def fixture(root):
    source = dict(commit='a' * 40, dirty=False, treeSha256='fixture')
    write_json(root / 'comparison-receipt.json', dict(status='COMPLETE', source=source,
               finalSource=source, order=comparison.ORDER,
               cases=[dict(case=comparison.case_name(i, *case), exitCode=0, error=None)
                      for i, case in enumerate(comparison.ORDER, 1)]))
    for index, (engine, mode) in enumerate(comparison.ORDER, 1):
        case = root / comparison.case_name(index, engine, mode) / 'fixture'
        env = {key: 'fixture-' + key for key in comparison.COMMON_KEYS}
        env.update(engine=engine.lower(), executionMode=mode, gitCommit=source['commit'], gitDirty=False,
                   measurementVersion='account-four-way-v1', clientTransport='embedded-server-ingress-no-client-rpc',
                   storageSyncMode='segmented-wal-force-and-atomic-durable-metadata-v1' if engine == 'HYPERRAFT'
                   else 'rocksdb-sync-log-and-sync-meta')
        normal = mode == 'NORMAL'
        result = comparison.CONTRACT | dict(engine=engine, mode=mode, status='PASS', errors=0,
                  batchLimit=1 if normal else 32, replicaAgreement='PASS', acknowledgedHistory='PASS',
                  calculationPlacement='PASS', successful=100, submitted=100, raftEntries=100 if normal else 4,
                  actualRequestsPerEntry=1 if normal else 25, requestsPerSecond=10.0, elapsedNanos=10_000_000_000,
                  p50Nanos=1_000_000, p95Nanos=2_000_000, p99Nanos=3_000_000, p999Nanos=4_000_000,
                  histogram=[dict(index=1, lowerBoundNanos=1, count=100)],
                  calculations=[dict(preparedRequests=0 if normal or i else 100,
                                     applyCalculations=100 if normal else 0) for i in range(3)])
        write_json(case / 'account.json', result)
        write_json(case / 'environment.json', env)
    write_json(root / 'manifest.json', comparison.manifest(root))


class AccountComparisonPolicyTest(unittest.TestCase):
    def test_complete_matrix_is_idempotent_and_never_formal(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); fixture(root)
            self.assertTrue(comparison.summarize(root))
            self.assertTrue(comparison.summarize(root))
            result = read_json(root / 'comparison.json')
            self.assertEqual(4, len(result['medians']))
            self.assertFalse(result['baselineEstablished'])
            self.assertEqual('NOT_COMPARABLE', result['formalComparison'])

    def test_wrong_computation_accounting_host_or_failure_invalidates(self):
        for kind in ('mode', 'calculation', 'errors', 'histogram', 'tps', 'host', 'durability', 'missing'):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as temp:
                root = Path(temp); fixture(root)
                directory = root / '2-HYPERRAFT-PRECOMPUTED/fixture'
                path = directory / ('environment.json' if kind in ('host', 'durability') else 'account.json')
                data = read_json(path)
                if kind == 'mode': data['mode'] = 'NORMAL'
                elif kind == 'calculation': data['calculations'][1]['applyCalculations'] = 1
                elif kind == 'errors': data['errors'] = 1
                elif kind == 'histogram': data['histogram'][0]['count'] = 99
                elif kind == 'tps': data['requestsPerSecond'] = 1000
                elif kind == 'host': data['cpuModel'] = 'different'
                elif kind == 'durability': data['storageSyncMode'] = 'async'
                if kind == 'missing': path.unlink()
                else: write_json(path, data)
                write_json(root / 'manifest.json', comparison.manifest(root))
                self.assertFalse(comparison.summarize(root))

    def test_tampering_or_source_drift_or_bad_exit_cannot_pass(self):
        for kind in ('tamper', 'drift', 'exit'):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as temp:
                root = Path(temp); fixture(root)
                path = root / 'comparison-receipt.json'
                data = read_json(path)
                if kind == 'drift': data['finalSource']['commit'] = 'other'
                elif kind == 'exit': data['cases'][0]['exitCode'] = 1
                else: data['extra'] = 'changed'
                write_json(path, data)
                if kind != 'tamper': write_json(root / 'manifest.json', comparison.manifest(root))
                self.assertFalse(comparison.summarize(root))

    def test_timeout_preserves_partial_evidence_without_retry(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'result'
            with patch.object(comparison, 'preflight'), patch.object(comparison, 'source_snapshot',
                    return_value=dict(commit='a' * 40, dirty=False)), patch.object(
                    comparison, 'run_process', return_value=(None, 'TIMEOUT')) as process:
                with self.assertRaises(RuntimeError):
                    comparison.execute(output, Path(temp) / 'data', 'fixture')
                self.assertEqual(1, process.call_count)
                self.assertEqual('INVALID', read_json(output / 'comparison-receipt.json')['status'])
                self.assertTrue((output / 'manifest.json').exists())


if __name__ == '__main__':
    unittest.main()
