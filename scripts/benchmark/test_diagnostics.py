import copy
from pathlib import Path
import tempfile
import unittest
from diagnostics import analyze, render, LABELS, SPAN, POINT


def fixture():
    events = []
    def span(stage, start, end, request=0, node='n', index=1, thread=7):
        row = dict(type=SPAN, stage=stage, startNanos=start*1_000_000,
                   endNanos=end*1_000_000, requestId=request, node=node, group='g',
                   firstIndex=index, lastIndex=index, originThreadId=thread, cpuNanos=100)
        events.append(row)
        return row
    span('CLIENT_EXECUTE', 0, 18, 1, 'client')
    span('REQUEST_ENCODE', 1, 2, 1, 'client')
    span('SERVER_RECEIVE', 3, 3, 1)
    span('SERVER_RESPONSE', 16, 16, 1)
    span('CLIENT_RESPONSE', 17, 17, 1, 'client')
    span('APPLY_READ', 12, 13, node='')
    span('APPLY_EXECUTE', 14, 15)
    span('FORCE_DATA', 6.2, 6.8, node='follower')
    span('FORCE_DATA', 6.1, 6.9)
    for stage, at in zip(('RESERVED', 'SUBMITTED', 'IO_BEGIN', 'DURABLE',
                          'COMMIT_SUBMITTED', 'COMMIT_IO_BEGIN', 'COMMIT_DURABLE', 'COMMITTED'),
                         range(4, 12)):
        events.append(dict(type=POINT, stage=stage, atNanos=at*1_000_000,
                           node='n', group='g', firstIndex=1, lastIndex=1))
    return events, dict(succeeded=1, valid=True, failed=0, backpressured=0), dict(exportTruncated=False)


class DiagnosticsTest(unittest.TestCase):
    def test_serial_path_accounts_for_request_without_adding_parallel_force(self):
        result = analyze(*fixture())
        self.assertEqual('COMPLETE', result['status'])
        slow = result['slowestRequests'][0]
        self.assertEqual(set(LABELS), set(slow['stagesNanos']))
        self.assertEqual(18_000_000, sum(slow['stagesNanos'].values()))
        self.assertEqual(2, len(slow['overlappingForces']))
        self.assertEqual(18, result['e2e']['maxMs'])
        self.assertFalse(result['atLeast849msObserved'])
        self.assertEqual(dict(commit_durable=10_000_000, leader_applied=15_000_000,
                              client_complete=18_000_000), slow['completionNanos'])
        self.assertEqual(10, result['completionBoundaries']['commit_durable']['p999Ms'])
        self.assertEqual(15, result['completionBoundaries']['leader_applied']['p95Ms'])

    def test_state_can_start_before_commit_completion_dispatch(self):
        events, raw, metadata = fixture()
        next(row for row in events if row['stage'] == 'COMMITTED')['atNanos'] = 20_000_000
        result = analyze(events, raw, metadata)
        self.assertEqual('COMPLETE', result['status'])
        self.assertEqual(18_000_000, sum(result['slowestRequests'][0]['stagesNanos'].values()))
        self.assertEqual(10, result['commitBranchStages']['commit_dispatch']['meanMs'])
        self.assertEqual(3, result['stages']['commit_to_apply']['meanMs'])
        self.assertEqual(10, result['completionBoundaries']['commit_durable']['maxMs'])

    def test_missing_events_are_incomplete_not_zero(self):
        events, raw, metadata = fixture()
        events = [row for row in events if row['stage'] != 'DURABLE']
        result = analyze(events, raw, metadata)
        self.assertEqual('INCOMPLETE', result['status'])
        self.assertEqual(0, result['correlatedCount'])
        self.assertEqual({}, result['stages'])
        self.assertIn('missing/ambiguous DURABLE', result['missingOrAmbiguous'])
        self.assertEqual({'count': 0, 'status': 'UNKNOWN'},
                         result['completionBoundaries']['commit_durable'])

    def test_completion_statistics_use_each_request_start_and_preserve_partial_coverage(self):
        events, raw, metadata = fixture()
        second = copy.deepcopy(events)
        for row in second:
            if row.get('requestId'):
                row['requestId'] = 2
            row['firstIndex'] = row['lastIndex'] = 2
            for key in ('startNanos', 'endNanos', 'atNanos'):
                if key in row:
                    row[key] = 100_000_000 + 2 * row[key]
        raw['succeeded'] = 2
        result = analyze(events + second, raw, metadata)
        self.assertEqual('COMPLETE', result['status'])
        commit = result['completionBoundaries']['commit_durable']
        self.assertEqual(2, commit['count'])
        self.assertEqual(15, commit['meanMs'])
        self.assertEqual(10, commit['p50Ms'])
        self.assertEqual(20, commit['p999Ms'])
        second = [row for row in second if row['stage'] != 'APPLY_EXECUTE']
        partial = analyze(events + second, raw, metadata)
        self.assertEqual('INCOMPLETE', partial['status'])
        self.assertEqual(1, partial['completionBoundaries']['commit_durable']['count'])
        self.assertEqual(2, partial['e2e']['count'])

    def test_completion_render_distinguishes_unknown_from_zero(self):
        events, raw, metadata = fixture()
        for rows in (events, [row for row in events if row['stage'] != 'DURABLE']):
            result = analyze(rows, raw, metadata)
            with tempfile.TemporaryDirectory() as temp:
                render(result, Path(temp))
                report = (Path(temp) / 'diagnostic-analysis.md').read_text()
                self.assertIn('P99.9 ms', report)
                self.assertIn('COMMIT_DURABLE', report)
                self.assertEqual(result['status'] == 'INCOMPLETE', 'UNKNOWN' in report)

    def test_duplicate_or_reordered_markers_are_rejected(self):
        for fault in ('duplicate', 'reorder'):
            events, raw, metadata = fixture()
            row = next(row for row in events if row['stage'] == 'SERVER_RESPONSE')
            if fault == 'duplicate':
                events.append(copy.deepcopy(row))
            else:
                row['startNanos'] = 1
            result = analyze(events, raw, metadata)
            self.assertEqual('INCOMPLETE', result['status'])
            self.assertEqual(0, result['correlatedCount'])

    def test_truncated_or_unaccounted_recording_cannot_pass(self):
        for fault in ('truncated', 'count'):
            events, raw, metadata = fixture()
            if fault == 'truncated':
                metadata['exportTruncated'] = True
            else:
                raw['succeeded'] = 2
            self.assertEqual('INCOMPLETE', analyze(events, raw, metadata)['status'])


if __name__ == '__main__':
    unittest.main()
