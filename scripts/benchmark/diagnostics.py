#!/usr/bin/env python3
"""Correlate opt-in JFR facts. Never estimate missing stages or sum parallel branches."""
import argparse
import bisect
import collections
import datetime
import html
import json
import math
from pathlib import Path
import statistics

SPAN = 'io.hyperraft.DiagnosticSpan'
POINT = 'io.hyperraft.WriteStage'
LABELS = {
    'client_submit': 'Client admission + command encode',
    'request_encode': 'RPC request encode',
    'request_transport': 'Request offer / UDP / server polling',
    'leader_queue': 'Leader admission / dispatcher / batching',
    'prepare': 'Prepare replication',
    'append_queue': 'Append worker queue',
    'append_io': 'Leader append + durable force',
    'quorum_remainder': 'After local durability: quorum / dispatcher',
    'commit_queue': 'Commit worker queue',
    'commit_to_apply': 'Commit persistence to State read (completion dispatch is parallel)',
    'apply_read': 'State log read (includes monitor wait)',
    'apply_handoff': 'Read to business apply',
    'apply_execute': 'Business apply + result encode',
    'reply_ready': 'Applied result to server response',
    'response_transport': 'Response encode / UDP / client polling',
    'client_complete': 'Client response handling / completion',
}
GRAPH_LABELS = dict(zip(LABELS, (
    'Client 准入与 Command 编码', 'RPC 请求编码', '请求发送、UDP 与 Server 轮询',
    'Leader 准入、Dispatcher 与批处理排队', '准备副本复制', 'Append 存储线程排队',
    'Leader Append 与持久化', '本地持久化后的 Quorum / Dispatcher 等待',
    'Commit 存储线程排队', 'Commit 持久化至 State 开始读回', 'State 日志读回（含锁等待）', '读回到业务 Apply',
    '业务 Apply 与结果编码', 'Apply 完成到 Server 响应就绪',
    '响应编码、UDP 与 Client 轮询', 'Client 响应处理与 Future 完成')))

COMPLETION_LABELS = {
    'commit_durable': 'Client scope start → Leader COMMIT_DURABLE observation',
    'leader_applied': 'Client scope start → Leader APPLY_EXECUTE end',
    'client_complete': 'Client scope start → CLIENT_EXECUTE end',
}



def stats(values):
    ordered = sorted(values)
    if not ordered:
        return {'count': 0, 'status': 'UNKNOWN'}
    def q(percent):
        return ordered[max(0, math.ceil(len(ordered) * percent) - 1)] / 1e6
    return dict(count=len(ordered), meanMs=statistics.fmean(ordered) / 1e6,
                p50Ms=q(.5), p95Ms=q(.95), p99Ms=q(.99), p999Ms=q(.999), maxMs=q(1))


def epoch_ns(value):
    whole, _, fraction = value.rstrip('Z').partition('.')
    seconds = int(datetime.datetime.fromisoformat(whole).replace(
        tzinfo=datetime.timezone.utc).timestamp())
    return seconds * 10**9 + int((fraction + '000000000')[:9])


def analyze(events, raw, metadata):
    spans = [row for row in events if row['type'] == SPAN]
    points = [row for row in events if row['type'] == POINT]
    attempts = [row for row in spans if row['stage'] == 'CLIENT_EXECUTE']
    by_request = collections.defaultdict(lambda: collections.defaultdict(list))
    indexed = collections.defaultdict(list)
    for row in spans:
        if row.get('requestId', 0):
            by_request[row['requestId']][row['stage']].append(row)
        if row['stage'] in ('APPLY_READ', 'APPLY_EXECUTE'):
            indexed[(row['stage'], row['group'], row['firstIndex'])].append(row)
    batches = {}
    commits = collections.defaultdict(list)
    for row in points:
        key = (row['node'], row['group'], row['stage'])
        if row['stage'].startswith('COMMIT') or row['stage'] == 'ACK':
            commits[key].append(row)
        elif row['stage'] in ('RESERVED', 'SUBMITTED', 'IO_BEGIN', 'DURABLE', 'SENT',
                              'FOLLOWER_RECEIVED', 'ACK_SENT'):
            if row['lastIndex'] - row['firstIndex'] > 4096:
                raise ValueError('unsupported batch range')
            for index in range(row['firstIndex'], row['lastIndex'] + 1):
                batches.setdefault((*key, index), []).append(row)
    for rows in commits.values():
        rows.sort(key=lambda row: (row['lastIndex'], row['atNanos']))
    commit_indices = {key: [row['lastIndex'] for row in rows] for key, rows in commits.items()}
    for rows in batches.values():
        rows.sort(key=lambda row: row['atNanos'])
    distributions = collections.defaultdict(list)
    paths = []
    commit_cost = collections.defaultdict(list)
    completion_cost = collections.defaultdict(list)
    failures = collections.Counter()

    for attempt in attempts:
        try:
            request = by_request[attempt['requestId']]
            def single(stage):
                rows = request.get(stage, [])
                if len(rows) != 1:
                    raise ValueError('missing/ambiguous ' + stage)
                return rows[0]
            response = single('SERVER_RESPONSE')
            receive = single('SERVER_RECEIVE')
            encode = single('REQUEST_ENCODE')
            client_response = single('CLIENT_RESPONSE')
            node, group, index = response['node'], response['group'], response['firstIndex']
            def point(stage):
                key = (node, group, stage)
                if stage.startswith('COMMIT'):
                    rows = commits[key]
                    pos = bisect.bisect_left(commit_indices.get(key, []), index)
                    rows = rows[pos:pos + 1]
                else:
                    rows = batches.get((*key, index), [])
                rows = [row for row in rows if attempt['startNanos'] <= row['atNanos']
                        and (stage.startswith('COMMIT') or row['atNanos'] <= attempt['endNanos'])]
                if len(rows) != 1:
                    raise ValueError('missing/ambiguous ' + stage)
                return rows[0]['atNanos']
            apply = [row for row in indexed[('APPLY_EXECUTE', group, index)] if row['node'] == node]
            if len(apply) != 1:
                raise ValueError('missing/ambiguous APPLY_EXECUTE')
            apply = apply[0]
            reads = [row for row in indexed[('APPLY_READ', group, index)]
                     if row['originThreadId'] == apply['originThreadId']
                     and row['endNanos'] <= apply['startNanos']]
            if len(reads) != 1:
                raise ValueError('missing/ambiguous APPLY_READ')
            read = reads[0]
            commit_begin = point('COMMIT_IO_BEGIN')
            commit_durable = point('COMMIT_DURABLE')
            commit_dispatched = point('COMMITTED')
            if not commit_begin <= commit_durable <= commit_dispatched:
                raise ValueError('out-of-order commit branch')
            marks = [attempt['startNanos'], encode['startNanos'], encode['endNanos'],
                     receive['startNanos'], point('RESERVED'), point('SUBMITTED'),
                     point('IO_BEGIN'), point('DURABLE'), point('COMMIT_SUBMITTED'),
                     commit_begin,
                     read['startNanos'], read['endNanos'], apply['startNanos'], apply['endNanos'],
                     response['startNanos'], client_response['startNanos'], attempt['endNanos']]
            if any(end < start for start, end in zip(marks, marks[1:])):
                raise ValueError('overlapping/out-of-order serial markers')
            stages = {name: end - start for name, start, end in zip(LABELS, marks, marks[1:])}
            completion = dict(commit_durable=commit_durable - marks[0],
                              leader_applied=apply['endNanos'] - marks[0],
                              client_complete=marks[-1] - marks[0])
            # State polls the durable commit index independently of dispatcher completion.
            # Keep full observed worker/dispatch intervals, never add them to this path.
            commit_cost['commit_io'].append(commit_durable - commit_begin)
            commit_cost['commit_dispatch'].append(commit_dispatched - commit_durable)
            for name, duration in stages.items():
                distributions[name].append(duration)
            for name, duration in completion.items():
                completion_cost[name].append(duration)
            paths.append(dict(requestId=attempt['requestId'], node=node, group=group, index=index,
                              startNanos=marks[0], endNanos=marks[-1], durationNanos=marks[-1]-marks[0],
                              stagesNanos=stages, boundariesNanos=marks,
                              completionNanos=completion,
                              commitBranchNanos=dict(begin=commit_begin, durable=commit_durable,
                                                     dispatched=commit_dispatched),
                              applyCpuNanos=apply['cpuNanos'], readCpuNanos=read['cpuNanos']))
        except (ValueError, KeyError) as error:
            failures[str(error)] += 1

    paths.sort(key=lambda row: row['durationNanos'], reverse=True)
    # Physical force operations can overlap across nodes and are not additive E2E costs.
    force = collections.defaultdict(list)
    span_cost = collections.defaultdict(list)
    for row in spans:
        span_cost[row['stage']].append(row['endNanos'] - row['startNanos'])
        if row['stage'].startswith('FORCE_'):
            force[row['node'] + '/' + row['stage']].append(row['endNanos'] - row['startNanos'])
    follower_cost = collections.defaultdict(list)
    for key, rows in batches.items():
        node, group, stage, index = key
        if stage != 'FOLLOWER_RECEIVED':
            continue
        # One sample per received batch; repeated/retried batches stay explicitly unpaired.
        for received in rows:
            if index != received['firstIndex']:
                continue
            marks = [received['atNanos']]
            for name in ('IO_BEGIN', 'DURABLE', 'ACK_SENT'):
                candidates = batches.get((node, group, name, index), [])
                candidates = [row for row in candidates if row['firstIndex'] == index]
                if len(candidates) != 1:
                    break
                marks.append(candidates[0]['atNanos'])
            if len(marks) == 4 and marks == sorted(marks):
                for name, start, end in zip(('follower_queue', 'follower_io', 'follower_ack_dispatch'), marks, marks[1:]):
                    follower_cost[name].append(end - start)
    offsets = [epoch_ns(row['time']) - row['atNanos'] for row in points if 'time' in row]
    offset = int(statistics.median(offsets)) if offsets else None
    slowest = paths[:12]
    for path in slowest:
        start, end = path['startNanos'], path['endNanos']
        path['overlappingForces'] = [dict(node=row['node'], stage=row['stage'],
                startOffsetMs=(row['startNanos']-start)/1e6,
                durationMs=(row['endNanos']-row['startNanos'])/1e6)
                for row in spans if row['stage'].startswith('FORCE_')
                and row['group'] == path['group'] and row['startNanos'] < end and row['endNanos'] > start]
        path['jvmEvents'] = []
        if offset is not None:
            for row in events:
                if not row['type'].startswith('jdk.'):
                    continue
                begin = epoch_ns(row['time']) - offset
                duration = row.get('durationNanos', 0)
                if begin < end and begin + duration > start and duration >= 1_000_000:
                    path['jvmEvents'].append(dict(type=row['type'], thread=row['thread'],
                            startOffsetMs=(begin-start)/1e6, durationMs=duration/1e6, stack=row.get('stack', [])))
        path['jvmEvents'].sort(key=lambda row: row['durationMs'], reverse=True)
        path['jvmEvents'] = path['jvmEvents'][:40]
    expected = raw['succeeded']
    complete = (raw['valid'] and raw['failed'] == 0 and raw['backpressured'] == 0
                and len(attempts) == expected and len(paths) == expected
                and len({row['requestId'] for row in attempts}) == expected
                and not metadata['exportTruncated'])
    return dict(status='COMPLETE' if complete else 'INCOMPLETE',
                evidenceKind='FIXED_OPERATION_CORRECTNESS' if raw.get('testOnly') else 'TIMED_DIAGNOSTIC',
                benchmarkSucceeded=expected, attemptCount=len(attempts), correlatedCount=len(paths),
                missingOrAmbiguous=dict(failures), exportTruncated=metadata['exportTruncated'],
                boundary='CLIENT_EXECUTE scope; benchmark timer begins slightly earlier and ends later',
                parallelism='Follower and leader append overlap; force distributions and stage percentiles must not be added',
                historical849ms='NOT_ATTRIBUTABLE: old run had no per-request trace',
                atLeast849msObserved=any(row['endNanos']-row['startNanos'] >= 849_000_000 for row in attempts),
                e2e=stats([row['endNanos']-row['startNanos'] for row in attempts]),
                completionBoundaries={name: stats(completion_cost[name]) for name in COMPLETION_LABELS},
                stages={name: stats(values) for name, values in distributions.items()},
                commitBranchStages={name: stats(values) for name, values in commit_cost.items()},
                followerStages={name: stats(values) for name, values in follower_cost.items()},
                physicalForces={name: stats(values) for name, values in force.items()},
                operationSpans={name: stats(values) for name, values in span_cost.items()},
                clockOffsetNanos=offset, slowestRequests=slowest)


def render(result, folder):
    lines = ['# Measured request diagnostics', '',
             f"Evidence: {result['evidenceKind']}. Coverage: **{result['status']}**; correlated {result['correlatedCount']} / {result['benchmarkSucceeded']} successes.", '',
             result['boundary'], '', result['parallelism'], '',
             '| Stage | Count | Mean ms | P50 ms | P99 ms | Max ms |', '|---|---:|---:|---:|---:|---:|']
    for name, summary in result['stages'].items():
        lines.append(f"| {LABELS[name]} | {summary['count']} | {summary['meanMs']:.6f} | {summary['p50Ms']:.6f} | {summary['p99Ms']:.6f} | {summary['maxMs']:.6f} |")
    lines += ['', '## Same-request completion boundaries', '',
              'Only fully correlated requests are included. Observed server milestones are not separate client acknowledgements or intended-send latency. COMMIT_DURABLE follows log.commit; COMMITTED is a later, parallel Dispatcher callback.', '',
              '| Boundary | Count | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Max ms |',
              '|---|---:|---:|---:|---:|---:|---:|---:|---:|']
    for name, summary in result['completionBoundaries'].items():
        values = ('meanMs', 'p50Ms', 'p95Ms', 'p99Ms', 'p999Ms', 'maxMs')
        cells = [f'{summary[key]:.6f}' if key in summary else 'UNKNOWN' for key in values]
        lines.append(f"| {COMPLETION_LABELS[name]} | {summary['count']} | " + ' | '.join(cells) + ' |')
    lines += ['', 'Missing / ambiguous: `' + json.dumps(result['missingOrAmbiguous']) + '`', '',
              'Old 849.582162 ms request: NOT_ATTRIBUTABLE from its original aggregate-only evidence.',
              'A new request >=849 ms is not proof of the historical cause.', '']
    if result['slowestRequests']:
        slow = result['slowestRequests'][0]
        lines += [f"Slowest correlated request: ID {slow['requestId']}, {slow['node']}/{slow['group']}, index {slow['index']}, {slow['durationNanos']/1e6:.6f} ms.", '',
                  '| Stage | This request ms |', '|---|---:|']
        lines += [f'| {LABELS[name]} | {value/1e6:.6f} |' for name, value in slow['stagesNanos'].items()]
        draw(result, folder / 'diagnostic-path.svg')
    (folder / 'diagnostic-analysis.md').write_text('\n'.join(lines) + '\n')


def draw(result, target):
    slow = result['slowestRequests'][0]
    svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1440" height="1440" viewBox="0 0 1440 1440">',
           '<rect width="1440" height="1440" fill="#f3f5f8"/>',
           '<style>text{font-family:Arial,sans-serif;fill:#17243b}.small{font-size:15px}.label{font-size:18px}.title{font-size:28px;font-weight:bold}</style>',
           '<text x="50" y="55" class="title">HyperRaft 写入链路｜实测分段耗时</text>',
           f'<text x="50" y="90" class="label">关联覆盖 {result["status"]}: {result["correlatedCount"]}/{result["benchmarkSucceeded"]} | 最慢完整请求: {slow["durationNanos"]/1e6:.3f} ms</text>',
           '<text x="50" y="120" class="small">中列：各段平均 / P99。右列：同一个最慢请求的实测耗时。橙色突出该请求最慢的一段。</text>']
    max_cost = max(slow['stagesNanos'].values())
    for i, (name, value) in enumerate(slow['stagesNanos'].items()):
        y = 145 + i * 54
        summary = result['stages'][name]
        color = '#ffe0d8' if value == max_cost else '#ffffff'
        svg += [f'<path d="M35 {y+10} v40 l-4 -6 m4 6 l4 -6" stroke="#526e91" fill="none"/>',
                f'<rect x="50" y="{y}" width="1340" height="46" rx="7" fill="{color}"/>',
                f'<text x="65" y="{y+29}" class="label">{i+1:02d}  {html.escape(GRAPH_LABELS[name])}</text>',
                f'<text x="610" y="{y+29}" class="small">平均 {summary["meanMs"]:.4f} / P99 {summary["p99Ms"]:.4f} ms</text>',
                f'<rect x="960" y="{y+9}" width="{max(1, value/max_cost*250):.1f}" height="28" fill="#f29d77"/>',
                f'<text x="1230" y="{y+29}" class="label">{value/1e6:.4f} ms</text>']
    y = 1040
    svg.append(f'<text x="50" y="{y}" class="label">Commit 工作线程与完成分发（与 State 并行，不叠加到串行链路）</text>')
    for name, summary in result['commitBranchStages'].items():
        y += 30
        svg.append(f'<text x="65" y="{y}" class="small">{name}: mean {summary["meanMs"]:.4f} ms / P99 {summary["p99Ms"]:.4f} ms / max {summary["maxMs"]:.4f} ms</text>')
    y = 1160
    svg.append(f'<text x="50" y="{y}" class="label">并行 Follower 分支（按批次采样，不与 Leader 链路直接相加）</text>')
    for name, summary in result['followerStages'].items():
        y += 30
        svg.append(f'<text x="65" y="{y}" class="small">{name}: mean {summary["meanMs"]:.4f} ms / P99 {summary["p99Ms"]:.4f} ms / max {summary["maxMs"]:.4f} ms</text>')
    svg += ['<text x="50" y="1310" class="small">Force、锁竞争、JVM 暂停与请求 ID 均保留在 diagnostic-analysis.json 和原始 JFR。</text>',
            f'<text x="50" y="1340" class="small">证据类型：{result["evidenceKind"]}。单 JVM 采集；非正式基线，历史 849.582162 ms 原因仍未获证实。</text>',
            '<text x="50" y="1370" class="small">只有同一个请求的串行耗时可以相加；各段 P99 不能相加得到端到端 P99。</text>', '</svg>']
    target.write_text('\n'.join(svg))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--inputs', type=Path, required=True)
    args = parser.parse_args()
    files = list(args.inputs.rglob('*.jfr.jsonl'))
    if not files:
        raise SystemExit('No diagnostic recording found')
    valid = True
    for file in files:
        stem = file.name.removesuffix('.jfr.jsonl')
        raw = json.loads((file.parent / 'raw' / (stem + '.json')).read_text())
        metadata = json.loads(file.with_name(stem + '.jfr.metadata.json').read_text())
        events = [json.loads(line) for line in file.open()]
        result = analyze(events, raw, metadata)
        (file.parent / 'diagnostic-analysis.json').write_text(json.dumps(result, indent=2) + '\n')
        render(result, file.parent)
        print(f'{file.parent}: {result["status"]} {result["correlatedCount"]}/{result["benchmarkSucceeded"]}')
        valid &= result['status'] == 'COMPLETE'
    raise SystemExit(0 if valid else 1)


if __name__ == '__main__':
    main()
