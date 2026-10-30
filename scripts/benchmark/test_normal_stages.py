import copy
import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET
from normal_stage_analysis import correlate, distribution
from normal_stage_report import render
from normal_stages import manifest, summarize, ORDER
from account_comparison import COMMON_KEYS
from test_account_comparison import fixture as account_fixture
from plan import read_json, write_json


def events(engine):
    rows = []
    def add(stage, start, end=None, request=0, first=1, last=1):
        rows.append(dict(stage=stage, node='' if stage == 'REQUEST' else 'leader',
                         requestId=request, firstIndex=first, lastIndex=last,
                         startNanos=start, endNanos=start if end is None else end))
    add('REQUEST', 1000, 2000, request=1)
    add('BIND', 0, request=1)
    add('COMPUTE', 1800, 1850, request=1)
    add('INSTALL', 1850, 1900, request=1)
    if engine == 'HYPERRAFT':
        add('RESERVED', 1100)
        add('IO_BEGIN', 1200)
        add('DURABLE', 1400)
        add('SENT', 1150)
        add('COMMIT_SUBMITTED', 1500)
        add('COMMIT_IO_BEGIN', 1550)
        add('COMMIT_DURABLE', 1600)
    else:
        add('ACCEPT', 1100, request=1)
        add('IO', 1200, 1400)
        add('SEND', 1150)
        add('COMMIT_READY', 1500)
    add('ACK', 1450)
    return rows


class NormalStageAnalysisTest(unittest.TestCase):
    def test_exact_additive_partition_and_overlapping_intervals(self):
        for engine in ['HYPERRAFT', 'JRAFT']:
            summary, samples = correlate(events(engine), engine, 1)
            self.assertEqual('COMPLETE', summary['status'])
            self.assertEqual(1000, samples[0]['total'])
            self.assertEqual(300, samples[0]['stages']['replication'])
            self.assertEqual(200, samples[0]['stages']['storage_io'])
            self.assertEqual('MEASURED' if engine == 'HYPERRAFT' else 'NOT_APPLICABLE',
                             summary['stages']['commit_io']['status'])

    def test_missing_duplicate_negative_and_noncontiguous_evidence_rejected(self):
        for kind in ['missing', 'duplicate', 'negative', 'noncontiguous', 'leader', 'count']:
            with self.subTest(kind=kind):
                rows = events('JRAFT')
                if kind == 'missing': rows = [r for r in rows if r['stage'] != 'IO']
                if kind == 'duplicate': rows.append(copy.deepcopy(rows[1]))
                if kind == 'negative': rows[-1]['startNanos'] = 1100
                if kind == 'noncontiguous': rows[3]['startNanos'] += 1
                if kind == 'leader': rows.append(dict(rows[-3], stage='SEND', node='new-leader'))
                with self.assertRaises(ValueError):
                    correlate(rows, 'JRAFT', 2 if kind == 'count' else 1)

    def test_follower_events_do_not_pollute_leader_compute(self):
        rows = events('JRAFT')
        follower = [dict(r, node='follower') for r in rows if r['stage'] in ('BIND', 'COMPUTE', 'INSTALL', 'IO')]
        summary, _ = correlate(rows + follower, 'JRAFT', 1)
        self.assertEqual(1, summary['correlated'])

    def test_cumulative_commit_and_ack_cover_earlier_indices(self):
        rows = events('HYPERRAFT')
        for row in rows:
            if row['stage'] in ('COMMIT_SUBMITTED', 'COMMIT_IO_BEGIN', 'COMMIT_DURABLE', 'ACK'):
                row['firstIndex'] = row['lastIndex'] = 2
        self.assertEqual('COMPLETE', correlate(rows, 'HYPERRAFT', 1)[0]['status'])

    def test_distribution_and_svg_are_real_values_not_estimates(self):
        self.assertEqual(2, distribution([1, 3])['count'])
        cases = []
        for i, engine in enumerate(['HYPERRAFT', 'JRAFT', 'JRAFT', 'HYPERRAFT'], 1):
            stages, samples = correlate(events(engine), engine, 1)
            cases.append(dict(order=i, engine=engine, stages=stages, requests=samples,
                              result=dict(successful=1, requestsPerSecond=1)))
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            render(root, dict(source=dict(commit='abc')), cases)
            ET.parse(root / 'stage-comparison.svg')
            ET.parse(root / 'resource-flow.svg')
            report = (root / 'comparison.md').read_text()
            self.assertIn('N/A', report)
            self.assertIn('WHOLE REQUEST', report)
            self.assertIn('2/2', report)

    def test_report_rejects_failed_drifted_truncated_or_tampered_evidence(self):
        for kind in ['valid', 'exit', 'drift', 'truncated', 'tamper', 'host', 'signal', 'sampling', 'native-dump']:
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                old = root / 'old'
                old.mkdir()
                account_fixture(old)
                source = read_json(old / 'comparison-receipt.json')['source']
                receipt = dict(status='COMPLETE', order=ORDER, source=source,
                               finalSource=source, cases=[dict(case=f'{i}-{e}', exitCode=0, error=None)
                                                        for i, e in enumerate(ORDER, 1)])
                for i, engine in enumerate(ORDER, 1):
                    original = old / ('1-HYPERRAFT-NORMAL' if engine == 'HYPERRAFT' else '3-JRAFT-NORMAL') / 'fixture'
                    folder = root / f'{i}-{engine}' / 'fixture'
                    folder.mkdir(parents=True)
                    result = read_json(original / 'account.json')
                    result.update(successful=1, submitted=1, raftEntries=1, requestsPerSecond=.1,
                                  histogram=[dict(index=1, lowerBoundNanos=1, count=1)],
                                  calculations=[dict(preparedRequests=0, applyCalculations=1)] * 3)
                    env = read_json(original / 'environment.json')
                    env.update(measurementVersion='normal-account-stages-v2', diagnosticRecording=True,
                               recordingProfile='explicit-stage-events-no-async-sampling')
                    if kind == 'host' and i == 2: env['cpuModel'] = 'foreign'
                    write_json(folder / 'account.json', result)
                    write_json(folder / 'environment.json', env)
                    write_json(folder / 'stages.jfr.metadata.json', dict(exportTruncated=kind == 'truncated',
                               eventTypes={'jdk.ExecutionSample': 1} if kind == 'sampling' else {}))
                    rows = events(engine)
                    for row in rows: row['type'] = 'io.hyperraft.AccountStage'
                    if kind == 'signal':
                        rows.append(dict(type='jdk.FileWrite', thread='SIGUSR2 handler'))
                    (folder / 'stages.jfr.jsonl').write_text(''.join(json.dumps(r) + '\n' for r in rows))
                    (folder / 'stages.jfr').write_bytes(b'fixture-only')
                import shutil
                shutil.rmtree(old)
                if kind == 'exit': receipt['cases'][0]['exitCode'] = 1
                if kind == 'drift': receipt['finalSource'] = dict(commit='foreign', dirty=False)
                if kind == 'native-dump':
                    (root / 'native-logs').mkdir()
                    (root / 'native-logs' / 'node_describe.log').write_text('diagnostic output')
                write_json(root / 'receipt.json', receipt)
                write_json(root / 'manifest.json', manifest(root))
                if kind == 'tamper': (root / '1-HYPERRAFT/fixture/stages.jfr').write_bytes(b'altered')
                self.assertEqual(kind == 'valid', summarize(root))

    def test_manifest_ignores_rebuilt_reports_but_detects_raw_tampering(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'account.json').write_text('{}')
            before = manifest(root)
            (root / 'stage-summary.json').write_text('{}')
            self.assertEqual(before, manifest(root))
            (root / 'account.json').write_text('{"successful":999}')
            self.assertNotEqual(before, manifest(root))


if __name__ == '__main__':
    unittest.main()
