#!/usr/bin/env python3
"""Reduce retained process-lifetime and native metric observations with honest scope."""
import argparse
import json
import math
import re
from pathlib import Path

from normal_matrix import manifest, validate_receipt
from plan import read_json, write_json

SERIES = re.compile(r'^([A-Za-z_:][A-Za-z0-9_:]*)(\{.*\})?\s+([^ ]+)\s*$')
LABEL = re.compile(r'([A-Za-z_][A-Za-z0-9_]*)="((?:\\.|[^"\\])*)"')


def parse_prom(text):
    result = {}
    for line in text.splitlines():
        if not line or line.startswith('#'):
            continue
        match = SERIES.fullmatch(line)
        if not match:
            raise ValueError('unrecognized native metric line')
        name, labels, value = match.groups()
        identity = (name, tuple(sorted((key, json.loads('"' + val + '"'))
                                      for key, val in LABEL.findall(labels or ''))))
        if identity in result:
            raise ValueError('duplicate native metric series')
        result[identity] = float(value)
    return result


def observation(before, after):
    if set(before) != {'node-1', 'node-2', 'node-3'} or set(before) != set(after):
        raise ValueError('incomplete three-node physical snapshots')
    pairs = [(parse_prom(before[node]), parse_prom(after[node])) for node in before]

    def delta(name, select=None):
        total, found = 0, False
        for start, end in pairs:
            keys = {key for key in start.keys() | end.keys()
                    if key[0] == name and (select is None or select(dict(key[1])))}
            if not keys:
                return None
            for key in keys:
                if (key not in start or key not in end or not math.isfinite(start[key])
                        or not math.isfinite(end[key]) or end[key] < start[key]):
                    return None
                total += end[key] - start[key]
                found = True
        return total if found else None

    def histogram(name):
        count, total = delta(name + '_count'), delta(name + '_sum')
        bounds = sorted({float(dict(labels)['le']) for _, end in pairs for metric, labels in end
                         if metric == name + '_bucket'})
        buckets = {str(bound): delta(name + '_bucket', lambda labels: float(labels['le']) == bound)
                   for bound in bounds}
        return dict(count=count, sum=total, mean=total / count if count and total is not None else None,
                    cumulativeBuckets=buckets)

    return dict(scope='three node aggregates; sequential non-atomic HTTP brackets; operations may overlap',
                forceCount=delta('hyperraft_storage_force_total'),
                forceByTarget={target: delta('hyperraft_storage_force_by_target_total',
                    lambda labels: labels.get('operation') == target) for target in ['DATA','METADATA','DIRECTORY']},
                bytesWritten=delta('hyperraft_storage_bytes_written_total'),
                forceSeconds=histogram('hyperraft_storage_force_duration_seconds'),
                storageQueueSeconds=histogram('hyperraft_storage_queue_wait_seconds'),
                appendQueueSeconds=histogram('hyperraft_append_queue_wait_seconds'),
                appendBatchEntries=histogram('hyperraft_storage_append_batch_size'),
                backpressure=delta('hyperraft_storage_backpressure_total'))


def lifecycle(path):
    if not path.exists():
        return dict(status='NOT_MEASURED')
    result = dict(scope='whole JVM lifecycle and descendants; includes setup/warmup/verify/export')
    fields = {'User time (seconds)': 'userSeconds', 'System time (seconds)': 'systemSeconds',
              'Maximum resident set size (kbytes)': 'maxRssKiB',
              'Voluntary context switches': 'voluntaryContextSwitches',
              'Involuntary context switches': 'involuntaryContextSwitches',
              'File system inputs': 'fileSystemInputs', 'File system outputs': 'fileSystemOutputs',
              'Exit status': 'exitStatus'}
    for line in path.read_text().splitlines():
        if ': ' not in line:
            continue
        key, value = line.strip().rsplit(': ', 1)
        if key in fields:
            result[fields[key]] = float(value)
        elif key.startswith('Elapsed (wall clock)'):
            result['elapsedDisplay'] = value
    if any(key not in result for key in fields.values()) or result['exitStatus'] != 0:
        raise ValueError('incomplete process-lifetime evidence')
    return result


def reduce(root):
    receipt = read_json(root / 'receipt.json')
    validate_receipt(receipt)
    if manifest(root) != read_json(root / 'manifest.json'):
        raise ValueError('raw checksum mismatch')
    samples = []
    for case in receipt['cases']:
        if case['kind'] != 'NORMAL':
            continue
        files = list((root / case['name']).glob('*/matrix.json'))
        if len(files) != 1:
            raise ValueError('missing sample')
        result = read_json(files[0])
        samples.append(dict(name=case['name'], scenario=case['scenario'], variant=case['variant'],
                successful=sum(row['outcome'] == 'SUCCESS' for row in result['driver']['rows']),
                resourcesDelta=result['resourcesDelta'], lifecycle=lifecycle(root / (case['name'] + '-lifecycle.txt')),
                nativeStorage=observation(result['physicalBefore'],result['physicalAfter'])
                    if case['variant'] != 'JRAFT' else dict(status='N/A: native internal storage observations unavailable')))
    return dict(status='COMPLETE', samples=samples,
                limitations=['Native storage snapshots are non-atomic brackets, not exact request intervals.',
                             'After snapshots precede follower-history verification; follower tail work may finish later.',
                             'Histogram buckets are not exact raw percentiles.',
                             'Force wall time includes scheduling and software; sums overlap across workers.',
                             'JRaft native counters are unavailable, not zero.',
                             'Lifecycle context switches and maximum RSS are not measured-window values.'])


def render(summary, output):
    """Keep physical brackets and whole-process lifetime statistics separate."""
    output.mkdir(parents=True, exist_ok=True)
    def fmt(value, digits=3):
        return 'UNKNOWN' if value is None else f'{value:.{digits}f}'
    for language in ['zh-CN', 'en']:
        zh = language == 'zh-CN'
        lines = ['# '+('Phase F：资源与持久化观测' if zh else 'Phase F: resource and durability observations'), '',
            ('以下是三副本合计、非原子抓取的前后差；不是 Leader 单节点计数，也不是每请求独占磁盘耗时。结束抓取在副本历史验证之前，Follower 尾部工作可能稍后完成。force 的墙钟含调度和软件，多个 worker 可能重叠。' if zh else
             'These are three-replica totals from non-atomic before/after scrapes, not Leader-only counters or exclusive per-request disk cost. After scrapes precede replica-history verification, so follower tail work may finish later. Force wall time includes software and scheduling; workers can overlap.'), '',
            '| Cell | Runtime | Force / success | DATA / META / DIR per success | Append entries / operation | Force mean ms | Storage queue mean ms | Append queue mean ms | Written bytes / success | Backpressure |',
            '|---|---|---:|---|---:|---:|---:|---:|---:|---:|']
        cells = list(dict.fromkeys(s['scenario']['name'] for s in summary['samples']))
        for cell in cells:
            for variant in ['BASELINE', 'CANDIDATE', 'JRAFT']:
                samples = [s for s in summary['samples'] if s['scenario']['name'] == cell and s['variant'] == variant]
                if variant == 'JRAFT':
                    lines.append(f'| {cell} | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |')
                    continue
                n = sum(s['successful'] for s in samples)
                native = [s['nativeStorage'] for s in samples]
                def total(key):
                    values = [s[key] for s in native]
                    return sum(values) if all(v is not None for v in values) else None
                def per(key):
                    value = total(key)
                    return value / n if value is not None and n else None
                def histogram_mean(key, scale=1):
                    values = [s[key] for s in native]
                    if any(v['count'] is None or v['sum'] is None for v in values):
                        return None
                    count = sum(v['count'] for v in values)
                    return scale * sum(v['sum'] for v in values) / count if count else None
                targets = []
                for target in ['DATA', 'METADATA', 'DIRECTORY']:
                    values = [s['forceByTarget'][target] for s in native]
                    targets.append(fmt(sum(values)/n if n and all(v is not None for v in values) else None))
                lines.append('| '+' | '.join([cell, variant, fmt(per('forceCount')), ' / '.join(targets),
                    fmt(histogram_mean('appendBatchEntries')), fmt(histogram_mean('forceSeconds',1000)),
                    fmt(histogram_mean('storageQueueSeconds',1000)), fmt(histogram_mean('appendQueueSeconds',1000)),
                    fmt(per('bytesWritten')), fmt(total('backpressure'),0)])+' |')
        lines += ['', ('GC、CPU 与 Java 分配的测量窗口数据见主矩阵。下面的 RSS、切换和 CPU 时间覆盖整个 JVM 生命周期，包括启动、独立预热、验证与退出；只展示三轮范围，不能归因给计时窗口某个阶段。JRaft 内部 force/批量未知，不填零。' if zh else
            'Measured-window GC, CPU and Java allocation are in the main matrix report. RSS, switches and CPU below cover the entire JVM lifecycle, including startup, separate warmup, verification and exit. Three-sample ranges cannot be attributed to a measured stage. JRaft internal force/batch counters are unavailable, not zero.'), '',
            '| Cell | Runtime | Max RSS MiB range | User CPU seconds range | System CPU seconds range | Voluntary switches range | Involuntary switches range |',
            '|---|---|---:|---:|---:|---:|---:|']
        for cell in cells:
            for variant in ['BASELINE', 'CANDIDATE', 'JRAFT']:
                samples = [s['lifecycle'] for s in summary['samples'] if s['scenario']['name'] == cell and s['variant'] == variant]
                def span(key, scale=1):
                    values = [s.get(key) for s in samples]
                    if any(v is None for v in values):
                        return 'NOT_MEASURED'
                    return f'{min(values)/scale:.2f}–{max(values)/scale:.2f}'
                lines.append('| '+' | '.join([cell, variant, span('maxRssKiB',1024), span('userSeconds'),
                    span('systemSeconds'), span('voluntaryContextSwitches'),span('involuntaryContextSwitches')])+' |')
        lines += ['', ('完整逐样本值与直方图桶在 resource-details.json；桶只能支持区间估计，本文不把它们伪造成原始 P99。接纳请求数不同的过载场景每成功请求资源比值只是描述性指标，不能单独证明引擎效率。' if zh else
            'resource-details.json retains every sample and histogram bucket. Buckets support bounds, not fabricated raw P99 values. In overload cells with unequal accepted work, per-success resource ratios are descriptive and do not by themselves establish engine efficiency.'), '']
        (output / f'phase-f-resources.{language}.md').write_text('\n'.join(lines))


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--report-dir',type=Path)
    args=parser.parse_args()
    summary = reduce(args.input)
    write_json(args.output, summary)
    if args.report_dir:
        render(summary, args.report_dir)
