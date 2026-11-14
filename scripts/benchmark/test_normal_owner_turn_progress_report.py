import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ElementTree

import normal_owner_turn_progress_report as report
import normal_structural_review as shared


def metric(mean, tail=None):
    return dict(meanMs=mean, p99Ms=mean if tail is None else tail, p999Ms=mean * 2)


def population(h=5, j=10, h99=20, j99=20):
    return {kind: {variant: dict(latency=metric(mean, tail), tps=100,
        cpuMsPerRequest=None, allocatedKiBPerRequest=4, gcCount=0, gcMillis=0)
        for variant, mean, tail in [('H_BEFORE', 9, 25), ('H_AFTER', h, h99), ('JRAFT', j, j99)]}
        for kind in shared.KINDS[:2]}


class OwnerTurnProgressReportTest(unittest.TestCase):
    def test_sidecars_from_another_run_cannot_replace_qualified_children(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            hashes = {}
            for name in ('pipeline-paths.json', 'pipeline-deep-summary.json', 'delivery-barriers.json'):
                (root/name).write_text('{"fixture":"qualified"}\n')
                hashes[name] = hashlib.sha256((root/name).read_bytes()).hexdigest()
            report.require_analysis_inputs(dict(analysisDigests=hashes), root)
            (root/'pipeline-paths.json').write_text('{"fixture":"old-run"}\n')
            with self.assertRaises(ValueError):
                report.require_analysis_inputs(dict(analysisDigests=hashes), root)
            with self.assertRaises(ValueError):
                report.require_analysis_inputs({}, root)

    def test_wrong_experiment_is_rejected_before_reading_or_publishing_a_report(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch('normal_owner_turn_progress.require_steady_terminal',
                       side_effect=ValueError('wrong experiment pins')) as gate:
                with self.assertRaisesRegex(ValueError, 'wrong experiment pins'):
                    report.report(root/'measurement', root/'cold-summary.json', root/'report')
                gate.assert_called_once_with(root/'measurement')
            self.assertFalse((root/'report').exists())

    def test_exact_thresholds_pass_only_when_both_workloads_meet_both_conditions(self):
        fixed = population()
        self.assertEqual('PASS', report.acceptance(fixed)['status'])
        fixed['fixed-history']['H_AFTER']['latency']['p99Ms'] = 20.001
        result = report.acceptance(fixed)
        self.assertEqual('NOT_MET', result['status'])
        self.assertEqual('PASS', result['populations']['fixed-default']['status'])
        self.assertTrue(result['populations']['fixed-history']['meanPass'])
        self.assertFalse(result['populations']['fixed-history']['p99Pass'])
        self.assertEqual('NOT_MET', report.acceptance(population(h=5.001))['status'])

    def test_unknown_zero_and_nonfinite_evidence_cannot_pass(self):
        for value in [None, float('nan'), float('inf'), -1, 0]:
            fixed = population()
            fixed['fixed-default']['JRAFT']['latency']['meanMs'] = value
            with self.assertRaises(ValueError):
                report.acceptance(fixed)
        with self.assertRaises(KeyError):
            report.acceptance({'diagnostic': population()['fixed-default']})

    def test_p99_is_pooled_from_requests_before_acceptance_not_averaged(self):
        def case(durations):
            return dict(driver=dict(elapsedNanos=1_000_000_000, rows=[dict(
                outcome='SUCCESS', issuedNanos=0, completedNanos=v * 1_000_000)
                for v in durations]), resourcesDelta=dict(processCpuNanos=10,
                    allocatedBytes=10, gcCount=0, gcMillis=0))
        pooled = shared.fixed_population([case([1]*100), case([2]*100), case([100])])
        self.assertEqual(2, pooled['latency']['p99Ms'])
        fixed = population(h=1, j=10, h99=1, j99=3)
        fixed['fixed-default']['H_AFTER'] = pooled
        self.assertEqual('PASS', report.acceptance(fixed)['populations']['fixed-default']['status'])

    def test_regression_render_retains_all_twelve_positions_and_na(self):
        stages = {v: {key: metric(10 if v != 'JRAFT' else 1)
                      for key, *_ in shared.STAGES} for v in report.VARIANTS}
        for key in ('commit_queue', 'commit_io'):
            stages['JRAFT'][key] = None
        summary = dict(sources={'r5': dict(commit='a'*40)})
        for zh in (True, False):
            text = '\n'.join(report.position_lines(summary, stages, {v: {} for v in report.VARIANTS}, {v: {} for v in report.VARIANTS}, zh))
            for n in range(1, 13):
                self.assertIn(f'### {n}. ', text)
            self.assertIn('N/A', text)
            self.assertIn('UNKNOWN', text)
            self.assertIn('900.00%', text)
            self.assertNotIn('S3→S4', text)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for language in ('zh-CN', 'en'):
                shared.resource_overview(root, language, stages)
                svg = root/f'overview.{language}.svg'
                ElementTree.parse(svg)
                self.assertIn('12', svg.read_text())

    def test_overview_describes_failed_goal_without_claiming_speedup(self):
        fixed = population(h=12, j=10, h99=25, j99=20)
        summary = dict(sources={k: dict(commit='a'*40) for k in report.CHECKPOINTS},
                       workflow=dict(runId='fixture'))
        identity = dict(reportHead='b'*40, currentProductionMatches=False)
        for zh in (True, False):
            text = '\n'.join(report.overview(summary, fixed, report.acceptance(fixed), identity, zh))
            self.assertIn('NOT_MET', text)
            self.assertIn('1.200×', text)
            self.assertIn('5.000 ms', text)
            self.assertIn('UNKNOWN', text)
            self.assertIn('False', text)
            self.assertNotIn('H_S1', text)
            self.assertIn('H_BEFORE', text)
            self.assertIn('H_AFTER', text)

    def test_source_identity_discloses_uncommitted_production_drift(self):
        replies = ['a'*40+'\n', 'docs/report.md\n',
                   'hyperraft-runtime/src/main/java/Owner.java\n',
                   'scripts/benchmark/new_analysis.py\n']
        with patch('subprocess.check_output', side_effect=replies):
            identity = report.provenance('b'*40)
        self.assertFalse(identity['currentProductionMatches'])
        self.assertEqual(['hyperraft-runtime/src/main/java/Owner.java'], identity['productionDrift'])
        self.assertIn('scripts/benchmark/new_analysis.py', identity['harnessOrAnalysisDrift'])

    def test_overview_binds_technology_claims_to_the_actual_account_path(self):
        fixed = population()
        summary = dict(sources={k: dict(commit='a'*40) for k in report.CHECKPOINTS},
                       workflow=dict(runId='fixture'))
        identity = dict(reportHead='b'*40, currentProductionMatches=True)
        for zh in (True, False):
            text = '\n'.join(report.overview(summary, fixed, report.acceptance(fixed), identity, zh))
            for required in ('RocksDBLogStorage', 'sync=true', 'syncMeta=true',
                             'AccountCodec', 'AccountPayloadCodec', 'tryClaim',
                             'direct frame pool', 'RaftPeerCodec', 'byte[]',
                             '../../../engineering/Write-Path-Systemic-Review-2026-11-14.md'):
                self.assertIn(required, text)
            self.assertIn('不是 SBE' if zh else 'rather than SBE', text)
            self.assertIn('不能证明某笔请求因 GC 变慢' if zh else
                          'cannot establish that GC delayed a particular request', text)

    def test_source_mechanism_diagrams_localize_both_sides_without_invented_timings(self):
        for zh in (True, False):
            text = report.mechanism(zh)
            self.assertIn('flowchart LR', text)
            self.assertIn('HyperRaft', text)
            self.assertIn('JRaft 1.4.1', text)
            self.assertNotIn(' ms', text)
            self.assertIn('H ~~~ J', text)


if __name__ == '__main__':
    unittest.main()
