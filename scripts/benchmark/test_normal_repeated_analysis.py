import json
import math
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from normal_repeated_analysis import analyze, comparison_contract, dispersion, distribution


class RepeatedAnalysisTest(unittest.TestCase):
    def test_pooled_percentiles_use_requests_not_average_sample_percentiles(self):
        pooled = distribution([1_000_000] * 99 + [100_000_000])
        self.assertEqual(1, pooled['p99Ms'])
        self.assertEqual(100, pooled['p999Ms'])
        self.assertAlmostEqual(1.99, pooled['meanMs'])
        self.assertEqual(100, pooled['count'])

    def test_invalid_values_are_rejected_instead_of_dropped(self):
        for values in [[], [math.nan], [math.inf], [-1]]:
            with self.assertRaises(ValueError):
                distribution(values)

    def test_dispersion_keeps_sample_count_and_range(self):
        result = dispersion([1, 2, 3])
        self.assertEqual(3, result['samples'])
        self.assertEqual((1, 3), (result['minimum'], result['maximum']))
        self.assertEqual(1, result['sampleStddev'])
        self.assertEqual(.5, result['coefficientOfVariation'])
        with self.assertRaises(ValueError):
            dispersion([1])

    def test_only_native_output_paths_are_normalized(self):
        with patch('normal_repeated_analysis.COMMON_KEYS', ['jvmArguments']):
            a = {'jvmArguments': ['-Xmx1g', '-Djraft.signal.node.describe.dir=/run/repetition-1/native-logs']}
            b = {'jvmArguments': ['-Xmx1g', '-Djraft.signal.node.describe.dir=/run/repetition-2/native-logs']}
            self.assertEqual(comparison_contract(a, 1), comparison_contract(b, 2))
            b['jvmArguments'][0] = '-Xmx2g'
            self.assertNotEqual(comparison_contract(a, 1), comparison_contract(b, 2))
            with self.assertRaises(ValueError):
                comparison_contract(a, 2)

    def test_missing_repetition_is_not_a_partial_success(self):
        with tempfile.TemporaryDirectory() as temporary:
            with self.assertRaises(FileNotFoundError):
                analyze(Path(temporary))

    def test_repetitions_pool_raw_values_and_reject_source_drift(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for repetition in range(1, 4):
                folder = root / f'repetition-{repetition}'
                folder.mkdir()
                cases = []
                for order, engine in enumerate(['HYPERRAFT', 'JRAFT', 'JRAFT', 'HYPERRAFT'], 1):
                    case = folder / str(order)
                    case.mkdir()
                    case.joinpath('request-stages.jsonl').write_text(
                        json.dumps(dict(total=repetition * 1_000_000,
                                        stages={'admission': repetition * 1_000_000})) + '\n')
                    cases.append(dict(engine=engine, order=order, path=str(order),
                                      environment={'env': 'same-host'},
                                      result={'successful': 1, 'requestsPerSecond': 100}))
                folder.joinpath('comparison.json').write_text(
                    json.dumps(dict(source={'commit': 'same'}, cases=cases)))
            with patch('normal_repeated_analysis.summarize', return_value=True), \
                    patch('normal_repeated_analysis.COMMON_KEYS', ['env']):
                result = analyze(root)
                self.assertEqual(6, result['engines']['HYPERRAFT']['total']['count'])
                self.assertEqual(2, result['engines']['HYPERRAFT']['total']['meanMs'])
                self.assertIsNone(result['engines']['JRAFT']['stages']['commit_io'])
                report = root / 'repetition-3/comparison.json'
                changed = json.loads(report.read_text())
                changed['source'] = {'commit': 'drift'}
                report.write_text(json.dumps(changed))
                with self.assertRaisesRegex(ValueError, 'source mismatch'):
                    analyze(root)


if __name__ == '__main__':
    unittest.main()
