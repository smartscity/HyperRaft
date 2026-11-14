#!/usr/bin/env python3
"""Bilingual, evidence-bound review of five sequential structural checkpoints.

Read qualified raw request populations; never average percentiles, substitute an
old report's narrative, or treat process resource totals as individual-stage cost.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import re
import shutil

from normal_admission_analysis import correlate as admission_correlate
from normal_five_report import ZH
from normal_pipeline_review import complete_path_mean, fmt, gap, overview, stage_distribution
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES, indexed
from normal_structural_stages import validation_stamp
from normal_commit_observation import observe as commit_observation, summarize as summarize_commit_observations

VARIANTS = ('H_BEFORE', 'H_S1', 'H_S2', 'H_S3', 'H_S4', 'H_AFTER', 'JRAFT')
FOCUS = ('H_BEFORE', 'H_AFTER', 'JRAFT')
KINDS = ('fixed-default', 'fixed-history', 'diagnostic')
CHANGES = (
    ('立即启动空闲提交消费者', 'Start an idle COMMIT consumer promptly'),
    ('磁盘进度与提交回执回收解耦', 'Separate commit disk progress from receipt collection'),
    ('分配每轮推进机会并主动唤醒', 'Fair owner-turn opportunities and active wakeup'),
    ('复用传输编码缓冲', 'Reuse transport encoding buffers'),
    ('合并待提交位置，并复用兼容日志持久化', 'Coalesce pending commit targets and fuse compatible append publication'),
)
SOURCE_OWNERS = (
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java',
    'scripts/benchmark/normal_stage_analysis.py',
    'hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java',
    'hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java',
    'hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java',
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java',
    'hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java',
    'scripts/benchmark/normal_path_breakdown.py',
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java',
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java',
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java',
    'hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java',
)
PARTITIONS_ZH = {
    'J_SEND_PREPARATION': 'J 当前发送调用内的准备',
    'J_BEFORE_PREPARATION': 'J 进入发送准备调用之前',
    'CURRENT_PREPARATION': '为当前批次取日志和组包',
    'OTHER_PREPARATION': '为其他批次取日志和组包',
    'CURRENT_PUBLICATION': '提交当前批次到传输层',
    'OTHER_PUBLICATION': '提交其他批次到传输层',
    'COMMIT_CHECK': '检查本地持久化、多数派和提交条件',
    'STORAGE_COMPLETION': '协议线程 收取存储完成回执',
    'INBOX_ACK': '协议线程 处理 ACK',
    'INBOX_APPEND': '协议线程 接纳追加请求',
    'INBOX_BATCH': '协议线程 处理收件队列',
    'HEARTBEAT': '处理心跳',
    'PUMP_OTHER': '复制调度内其余工作',
    'OWNER_OTHER': '协议线程 内其余工作',
    'OWNER_ENTRY': '进入协议线程',
    'OUTSIDE_OWNER': '协议线程 未执行',
    'OUTSIDE_OWNER_QUEUED': '发送已排队，协议线程 未执行',
    'OUTSIDE_OWNER_NOT_QUEUED': '协议线程 未执行，发送尚未排队',
    'EARLIER_FLIGHT': '窗口仍被上一批占用',
    'DEFERRED_ACK': 'ACK 已到，等待本地持久化条件',
    'WINDOW_TRANSITION': '发送窗口转换',
    'PREVIOUS_OUTBOUND': '上一批占窗口：发送到对端入口',
    'PREVIOUS_FOLLOWER_QUEUE': '上一批占窗口：对端等待开始写',
    'PREVIOUS_FOLLOWER_IO': '上一批占窗口：对端同步存储',
    'PREVIOUS_FOLLOWER_IO_OTHER': '上一批占窗口：对端存储内其余工作',
    'PREVIOUS_FOLLOWER_FORCE_DATA': '上一批占窗口：同步日志数据',
    'PREVIOUS_FOLLOWER_FORCE_METADATA': '上一批占窗口：同步恢复元数据',
    'PREVIOUS_FOLLOWER_FORCE_DIRECTORY': '上一批占窗口：同步目录',
    'PREVIOUS_FOLLOWER_COMPLETION': '上一批占窗口：落盘后准备 ACK',
    'PREVIOUS_ACK_RETURN': '上一批占窗口：ACK 返回及 Leader 消费',
    'PREVIOUS_ACK_BEFORE_RECEIVE': '上一批占窗口：ACK 尚未到 Leader',
    'PREVIOUS_ACK_ADMISSION_WAIT': '上一批占窗口：ACK 等待进入收件队列',
    'PREVIOUS_ACK_ADMISSION_WORK': '上一批占窗口：ACK 入队工作',
    'PREVIOUS_ACK_INBOX_WAIT': '上一批 ACK 已入队，协议线程 未取走',
    'PREVIOUS_ACK_PROCESSING': '上一批占窗口：协议线程 处理 ACK',
    'PREVIOUS_RETRY_UNRESOLVED': '上一批重发占窗口，具体尝试无法识别',
}


def read(path):
    return json.loads(path.read_text())


def choose(zh, chinese, english):
    return chinese if zh else english


def check_matrix(summary, variants=VARIANTS, checkpoints=('before', 's1', 's2', 's3', 's4', 'r5')):
    expected = {(kind, variant, trial) for kind in KINDS for variant in variants
                for trial in (1, 2, 3)}
    actual = [(s['kind'], s['variant'], s['repetition']) for s in summary['samples']]
    if summary['status'] != 'COMPLETE' or len(actual) != len(expected) or set(actual) != expected:
        raise ValueError('complete 63-case structural-stage matrix required')
    if set(summary['sources']) != set(checkpoints):
        raise ValueError('all six source checkpoints required')


def resource_total(cases, key):
    """Unavailable native counters stay UNKNOWN, including only one failed trial."""
    values = [case.get('resourcesDelta', {}).get(key) for case in cases]
    return (sum(values) if all(isinstance(v, (int, float)) and v >= 0 for v in values)
            else None)


def fixed_population(cases):
    if len(cases) != 3:
        raise ValueError('three fixed-work repetitions required')
    drivers = [case['driver'] for case in cases]
    rows = [row for driver in drivers for row in driver['rows']]
    if not rows or any(row['outcome'] != 'SUCCESS' for row in rows):
        raise ValueError('incomplete fixed-work history')
    durations = [row['completedNanos'] - row['issuedNanos'] for row in rows]
    elapsed = sum(driver['elapsedNanos'] for driver in drivers)
    if elapsed <= 0:
        raise ValueError('nonpositive elapsed work time')
    resources = {key: resource_total(cases, key)
                 for key in ('processCpuNanos', 'allocatedBytes', 'gcCount', 'gcMillis')}
    return dict(requests=len(rows), latency=distribution(durations),
                tps=len(rows) * 1e9 / elapsed,
                cpuMsPerRequest=(resources['processCpuNanos'] / 1e6 / len(rows)
                                 if resources['processCpuNanos'] is not None else None),
                allocatedKiBPerRequest=(resources['allocatedBytes'] / 1024 / len(rows)
                                       if resources['allocatedBytes'] is not None else None),
                gcCount=resources['gcCount'], gcMillis=resources['gcMillis'],
                rawResourceTotals=resources)


def commit_queue_io_distribution(rows, variant):
    """Preserve dispatch-to-durable closure across the S3 execute-entry marker fix."""
    if variant == 'JRAFT':
        return None
    return distribution([row['stages']['commit_queue'] + row['stages']['commit_io'] for row in rows])


def trial_increment_summary(summary, before, after, kind):
    """Describe three repetition-matched directions, never infer significance."""
    by_variant = {}
    for variant in (before, after):
        samples = [s for s in summary['samples'] if s['variant'] == variant and s['kind'] == kind]
        indexed_trials = {s['repetition']: s for s in samples}
        if len(samples) != 3 or set(indexed_trials) != {1, 2, 3}:
            raise ValueError('three distinct adjacent-checkpoint repetitions required')
        by_variant[variant] = indexed_trials
    rows = []
    for trial in (1, 2, 3):
        a, b = (by_variant[v][trial]['issueLatency'] for v in (before, after))
        rows.append(dict(repetition=trial, meanDeltaMs=b['meanMs']-a['meanMs'],
                         p99DeltaMs=b['p99Ms']-a['p99Ms']))
    counts = {key: dict(lower=sum(r[key] < 0 for r in rows),
                        higher=sum(r[key] > 0 for r in rows),
                        equal=sum(r[key] == 0 for r in rows))
              for key in ('meanDeltaMs', 'p99DeltaMs')}
    return dict(before=before, after=after, workload=kind, repetitions=rows, directions=counts,
                inference='Descriptive paired-by-repetition directions only; no significance or independent-request inference')


def admission_values(events, requests):
    """Qualify original observations, then retain raw values for pooled quantiles."""
    result = admission_correlate(events, requests)
    if result['schemaVersion'] != 2:
        raise ValueError('all structural checkpoints require common schema-v2 harness')
    points = defaultdict(dict)
    for event in events:
        if event.get('stage') in ('SERVER_SUBMIT', 'MAILBOX_OFFER', 'MAILBOX_DRAIN'):
            points[event['stage']][event['requestId']] = event
    values = defaultdict(list)
    for row in requests:
        rid, start = row['requestId'], row['startNanos']
        submit = points['SERVER_SUBMIT'][rid]['startNanos']
        offered = points['MAILBOX_OFFER'][rid]['startNanos']
        legacy = points['MAILBOX_DRAIN'][rid]['startNanos']
        batch = points['MAILBOX_DRAIN'][rid]['batchDrainedNanos']
        reserved = start + row['stages']['admission']
        for key, value in dict(driverToRuntime=submit-start, serverToOffer=offered-submit,
                               mailboxResidence=legacy-offered, extractedToReserved=reserved-legacy,
                               offerToBatchDrain=batch-offered, batchDrainToReserved=reserved-batch,
                               drainMarkerLag=legacy-batch).items():
            values[key].append(value)
    return values


def durable_batch_sizes(events, requests, leader):
    """Count each real leader append once; a durable batch is not a force count."""
    expected = {row['index'] for row in requests}
    covered, sizes = set(), []
    for event in events:
        if event.get('type') != 'io.hyperraft.WriteStage' or event.get('stage') != 'DURABLE' or event.get('node') != leader:
            continue
        indices = set(range(event['firstIndex'], event['lastIndex'] + 1))
        if not indices & expected:
            continue
        if not indices <= expected or covered & indices or len(indices) != event['requests']:
            raise ValueError('incomplete or duplicated durable append batch')
        covered.update(indices)
        sizes.append(len(indices))
    if covered != expected:
        raise ValueError('durable batches do not cover measured cohort')
    return sizes


def child_values(folder, requests, leader, hyperraft):
    """Keep only needed scalar events while streaming large diagnostic exports."""
    names = {'REQUEST', 'SERVER_SUBMIT', 'MAILBOX_OFFER', 'MAILBOX_DRAIN', 'RESERVED', 'DURABLE',
             'COMPUTE', 'COMMIT_SUBMITTED', 'COMMIT_IO_BEGIN', 'COMMIT_DURABLE', 'COMMITTED',
             'ADMISSION_PROBE_FAILED'}
    events = []
    with (folder / 'stages.jfr.jsonl').open() as source:
        for line in source:
            event = json.loads(line)
            if event.get('stage') in names:
                if event['type'] == 'io.hyperraft.WriteStage':
                    event['startNanos'] = event['endNanos'] = event['atNanos']
                events.append(event)
    starts = {e['requestId']: e['startNanos'] for e in events if e.get('stage') == 'REQUEST'}
    rows = [dict(row, startNanos=starts[row['requestId']]) for row in requests]
    if not hyperraft:
        return {}
    values = {'admission.' + key: value for key, value in admission_values(events, rows).items()}
    values['appendBatchEntries'] = durable_batch_sizes(events, rows, leader)
    names = ('COMMIT_SUBMITTED', 'COMMIT_IO_BEGIN', 'COMMIT_DURABLE', 'COMMITTED')
    clocks = {name: indexed([e for e in events if e.get('stage') == name and e.get('node') == leader],
                            cumulative=True) for name in names}
    compute = {e['requestId']: e['startNanos'] for e in events
               if e.get('stage') == 'COMPUTE' and e.get('node') == leader}
    parts = defaultdict(list)
    for row in rows:
        boundaries = [clocks[name][row['index']]['startNanos'] for name in names]
        observation = commit_observation(boundaries,compute[row['requestId']])
        spans = observation['partsNanos']
        if sum(spans.values()) != row['stages']['apply_dispatch']:
            raise ValueError('position-12 child partition does not close')
        for key, original in zip(('queue','persistence','ownerPickup','stateHandoff'),spans):
            parts['phase12.' + key].append(spans[original])
            parts['phase12.legacy.'+key].append(observation['legacyPartsNanos'][original])
        parts['commitObservations'].append(observation)
    values.update(parts)
    return values


def populations(root, summary, variants=VARIANTS, checkpoints=('before', 's1', 's2', 's3', 's4', 'r5')):
    check_matrix(summary, variants, checkpoints)
    stages, fixed, children = {}, {kind: {} for kind in KINDS[:2]}, {}
    for variant in variants:
        rows, values = [], defaultdict(list)
        for sample in summary['samples']:
            if sample['variant'] != variant or sample['kind'] != 'diagnostic':
                continue
            folder = root / sample['folder']
            requests = [json.loads(line) for line in (folder / 'request-stages.jsonl').read_text().splitlines()]
            if len(requests) != 2048:
                raise ValueError('incomplete per-trial diagnostic cohort')
            rows.extend(requests)
            for key, spans in child_values(folder, requests, sample['stages']['leader'],
                                           variant != 'JRAFT').items():
                values[key].extend(spans)
        if len(rows) != 6144:
            raise ValueError('incomplete pooled diagnostic cohort')
        stages[variant] = {key: stage_distribution(rows, variant, key) for key, _, _ in STAGES}
        stages[variant]['e2e'] = distribution([row['total'] for row in rows])
        stages[variant]['commit_queue_io'] = commit_queue_io_distribution(rows, variant)
        children[variant] = {key: distribution(spans) for key, spans in values.items()
                             if key not in ('appendBatchEntries','commitObservations')}
        if variant != 'JRAFT':
            sizes = values['appendBatchEntries']
            children[variant]['appendBatchEntries'] = dict(batches=len(sizes), entries=sum(sizes),
                meanEntries=sum(sizes)/len(sizes), histogram=dict(sorted(Counter(sizes).items())))
            children[variant]['commitApplyObservation']=summarize_commit_observations(values['commitObservations'])
        for kind in KINDS[:2]:
            cases = [read(root / sample['folder'] / 'matrix.json') for sample in summary['samples']
                     if sample['variant'] == variant and sample['kind'] == kind]
            fixed[kind][variant] = fixed_population(cases)
            if fixed[kind][variant]['requests'] != 12288:
                raise ValueError('incomplete pooled fixed-work population')
    return stages, fixed, children


def pair(value):
    return 'N/A' if value is None else f'{value["meanMs"]:.3f} / {value["p99Ms"]:.3f}'


def unknown(value):
    return 'UNKNOWN' if value is None else f'{value:.3f}'


def direction(current, previous, zh):
    d = current - previous
    return choose(zh, '降低', 'lower') if d < 0 else choose(zh, '增加', 'higher') if d > 0 else choose(zh, '持平', 'unchanged')


def partition_label(key, zh):
    if not zh:
        return key.replace('_', ' ').lower()
    prefix = 'PREVIOUS_ACK_INBOX_WAIT_'
    if key.startswith(prefix):
        return '上一批 ACK 已入队但未处理；此时' + PARTITIONS_ZH.get(key[len(prefix):], key[len(prefix):])
    return PARTITIONS_ZH.get(key, key)


def flow(stages, zh):
    labels = {
        1: ('🧵 接纳与排队', '🧵 Admission / queue'),
        3: ('🧮 业务计算', '🧮 Business computation'),
        4: ('🧠 安装状态', '🧠 Install state'),
        5: ('🧵 返回业务结果', '🧵 Return business result'),
        6: ('🧵 日志存储排队', '🧵 Append storage queue'),
        7: ('💾 日志持久化', '💾 Log persistence'),
        8: ('🌐 对端排队、落盘与 ACK', '🌐 Follower queue, disk and ACK'),
        9: ('🧵 发送与持久化多数派', '🧵 Send and durable quorum'),
        10: ('🧵 提交存储排队', '🧵 Commit storage queue'),
        11: ('💾 提交持久化', '💾 Commit persistence'),
        12: ('🧵 提交派发至业务开始', '🧵 Commit dispatch to business start'),
    }
    lines = ['flowchart LR']
    for prefix, variant, name in [('H', 'H_AFTER', 'HyperRaft'), ('J', 'JRAFT', 'JRaft')]:
        lines += [f'  subgraph {prefix}[{name}]', '    direction TB']
        for index, label in labels.items():
            value = stages[variant][STAGES[index-1][0]]
            timing = 'N/A' if value is None else f'{value["meanMs"]:.3f} ms Mean / {value["p99Ms"]:.3f} ms P99'
            boundary = ('<br/>' + choose(zh, '完整11；晚标记尾部可超出12',
                                        'Full 11; a late marker tail may extend beyond 12')
                        if prefix == 'H' and index == 11 else '')
            lines.append(f'    {prefix}{index}["{index}. {label[0 if zh else 1]}<br/>{timing}{boundary}"]')
        lines += [f'    {prefix}1 --> {prefix}9 --> {prefix}12 --> {prefix}3 --> {prefix}4 --> {prefix}5',
                  f'    {prefix}9 -. "{choose(zh,"包含","includes")}" .-> {prefix}8',
                  f'    {prefix}9 -. "{choose(zh,"重叠","overlaps")}" .-> {prefix}6 --> {prefix}7']
        if prefix == 'H':
            lines += [f'    H12 -. "{choose(zh,"仅请求等待内的部分","request-wait portion only")}" .-> H10 --> H11',
                      f'    H7 -. "{choose(zh,"融合任务可重叠；不可相加","fused work may overlap; do not add")}" .-> H11']
        lines.append('  end')
    lines += ['  H ~~~ J']
    return '\n'.join(lines) + '\n'


def overview_lines(summary, fixed, stages, zh):
    lines = ['# ' + choose(zh, '五阶段写入优化：整体、逐步骤与根因',
                           'Five-stage write optimization: overview, steps and causes'), '',
        choose(zh, '本报告来自同一轮 63 组持续负载和 12 组冷首笔。完整运行状态、源码与原始记录见证据；报告生成本身不是又一次测量。',
                   'This report uses one 63-case sustained matrix and 12 cold first writes. Evidence identifies run status, source and raw records; report generation is not another measurement.'), '',
        choose(zh, '三副本在同一 JVM，使用共享 GitHub Actions 主机。两边从嵌入式入口提交相同账户业务并等待真实 Apply 结果；复制为 Aeron 与 Bolt/TCP。这是实现对比，不能视为专机容量、跨机器 RTT 或生产 SLA。',
                   'Three replicas share one JVM on a hosted GitHub Actions runner. Both submit the same account business through embedded APIs and await actual Apply results; replication uses Aeron versus Bolt/TCP. This compares implementations, not dedicated capacity, multi-host RTT or a production SLA.'), '',
        choose(zh, '文中的“协议线程”指负责推进 Raft 的线程：接纳请求、处理 ACK 和存储完成回执、检查能否提交。“状态机线程”执行提交后的业务计算；“存储线程”执行日志与提交信息的持久化。',
                   'The protocol owner advances Raft: admission, ACKs, storage receipts and commit checks. State-machine workers execute committed business work; storage workers persist logs and commit progress.'), '',
        f"[GitHub Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary['workflow']['runId']}) · [Evidence](evidence.md) · [Raw pooled stages](pooled-stages.json) · [Raw fixed work](pooled-fixed.json)", '',
        '| Checkpoint | Source commit |', '|---|---|']
    for key, value in summary['sources'].items():
        lines.append(f'| {key} | `{value["commit"]}` |')
    lines += ['', choose(zh, '参数：1 Group / 3 副本；W1；32 条/批；49,152 bytes/RPC；JRaft 1.4.1 applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。每个版本、负载重复 3 次，轮换运行次序。',
                            'Settings: 1 Group / 3 replicas; W1; 32 entries/batch; 49,152 bytes/RPC; JRaft 1.4.1 applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. Three rotated repetitions per variant/workload.'), '',
              '## ' + choose(zh, '总：先看无 agent 的全程和资源成本', 'Overview: agent-free end-to-end and resource cost'), '',
              choose(zh, '每个负载合并 3 × 4096 条原始请求，512 条预热；history 另有 4096 条历史数据。P99/P99.9 从合并请求重新计算；TPS = 总请求 / 三轮实际时长。CPU 与分配是整个进程的增量除以请求数，包括驱动、三副本和后台线程，不能分摊成某个步骤。GC 是计数/累计时间；零次不等于零分配，也不证明 zero GC。',
                         'Pool 3 × 4096 raw requests per workload after 512 warmup; history adds 4096 prior operations. Recompute P99/P99.9 from pooled requests. TPS = total requests / summed elapsed time. CPU and allocation are process-wide deltas per request, including driver, three replicas and background threads, not individual-stage costs. GC is a count/time counter; zero collections imply neither zero allocation nor a zero-GC design.'), '',
              choose(zh, '固定负载没有 Java agent 或阶段探针，但 `benchmark.observe=true` 的生产观测计数仍开启，结果包含这部分成本。512 条预热使用同一 JVM 内的独立 fleet，计时 fleet 会重建；history 的 4096 条历史在物理/资源计数基线前写入，不能据此说 JIT、GC 或新 fleet 的初始化影响已被预热完全消除。',
                         'Fixed workloads have no Java agent or stage probes, but production counters remain enabled by benchmark.observe=true and contribute overhead. The 512 warmup requests use a separate fleet in the same JVM; the measured fleet is rebuilt, and the 4096 history operations precede physical/resource counter baselines, so warmup does not establish that JIT, GC or fresh-fleet initialization effects have disappeared.'), '',
              choose(zh, '`allocatedBytes` 来自 JVM ThreadMXBean 的线程累计堆分配计数；不包含保留的 direct buffer、native 内存或 mmap。S4 的堆分配即使下降，也不能据此宣称总内存零分配或 zero GC；应另看直接内存与映射资源生命周期。',
                         '`allocatedBytes` is the JVM ThreadMXBean cumulative thread heap-allocation counter. It excludes retained direct buffers, native memory and mmap. Even a heap-allocation reduction in S4 does not establish zero total allocation or zero GC; direct and mapped resource lifecycles need separate evidence.'), '']
    for kind, values in fixed.items():
        lines += ['| Workload | Variant | TPS | Mean / P99 ms | P99.9 ms | CPU ms/request | Allocated KiB/request | GC count / ms |',
                  '|---|---|---:|---:|---:|---:|---:|---:|']
        for variant in FOCUS:
            r = values[variant]
            lines.append(f'| {kind} | {variant} | {r["tps"]:.1f} | {pair(r["latency"])} | {r["latency"]["p999Ms"]:.3f} | {unknown(r["cpuMsPerRequest"])} | {unknown(r["allocatedKiBPerRequest"])} | {unknown(r["gcCount"])} / {unknown(r["gcMillis"])} |')
        a, b, j = (values[v] for v in FOCUS)
        lines += ['', choose(zh,
            f'**{kind}：** 当前 H 对旧 H：Mean {gap(b["latency"]["meanMs"],a["latency"]["meanMs"])}，P99 {gap(b["latency"]["p99Ms"],a["latency"]["p99Ms"])}；当前 H 对 J：Mean {gap(b["latency"]["meanMs"],j["latency"]["meanMs"])}，P99 {gap(b["latency"]["p99Ms"],j["latency"]["p99Ms"])}。',
            f'**{kind}:** Current H versus old H: mean {gap(b["latency"]["meanMs"],a["latency"]["meanMs"])}, P99 {gap(b["latency"]["p99Ms"],a["latency"]["p99Ms"])}; current H versus J: mean {gap(b["latency"]["meanMs"],j["latency"]["meanMs"])}, P99 {gap(b["latency"]["p99Ms"],j["latency"]["p99Ms"])}.'), '']
    lines += ['### ' + choose(zh, '逐次重复，保留波动', 'Individual repetitions retain dispersion'), '',
              '| Workload | Variant | Trial | TPS | Mean / P99 ms |', '|---|---|---:|---:|---:|']
    for sample in summary['samples']:
        if sample['kind'] != 'diagnostic':
            lines.append(f'| {sample["kind"]} | {sample["variant"]} | {sample["repetition"]} | {sample["tps"]:.1f} | {pair(sample["issueLatency"])} |')
    return lines + ['']


def incremental_lines(summary, stages, fixed, zh):
    lines = ['## ' + choose(zh, '五个阶段：哪一步改善，哪一步退步', 'Five checkpoints: where results improve or regress'), '',
        choose(zh, '这是依次累积的改造：改造前 → S1 → S2 → S3 → S4 → 最终版。每行比较相邻两个版本，负的延迟/CPU/分配差额表示减少，正的 TPS 差额表示增加。它能说明“在已有改造上加这一阶段”的效果；不是各改动单独开关的消融，交互与其他顺序的效果仍 UNKNOWN。三次重复不能证明任意负载都成立。',
                   'These are cumulative checkpoints: baseline → S1 → S2 → S3 → S4 → final. Each row compares adjacent versions; negative latency/CPU/allocation and positive TPS deltas indicate reductions/increases respectively. This estimates adding a stage on top of earlier stages, not an isolated component ablation. Interactions and other orders remain UNKNOWN; three repeats do not generalize to every workload.'), '',
        choose(zh, '“下降次数”按相同负载、相同重复编号比较相邻版本，保留 3 次 JVM 运行的方向，避免只看合并均值就认定稳定受益。它不是显著性检验；6144/12288 条请求共享批次、线程和同一次 JVM，不能当作同样数量的独立实验。逐次差额见 [stage-increments.json](stage-increments.json)。',
                   'Lower-count columns compare adjacent versions at the same workload/repetition number, retaining directions across three JVM runs rather than declaring stable benefit from a pooled mean. This is not a significance test. The 6144/12288 requests share batches, threads and JVM runs, so they are not that many independent experiments. Raw trial deltas are in [stage-increments.json](stage-increments.json).'), '',
        choose(zh, 'S3 同时修正每轮实际上限：旧实现先处理普通收件队列，可接纳 1 批，随后循环再接纳最多 4 批，合计可达 5 批；新预算总上限是 4 批。处理混合队列时，即使只取出对端消息或控制命令，也保守消耗一次写入接纳机会，不回补。这是有限公平调度的结构变化，不能声称所有参数完全没变；请结合下方实际批大小、1/9 及无 agent CPU 判断收益或退步。',
                   'S3 also changes the effective per-turn cap: old ordinary inbox drain could admit one batch plus four in the progress loop, up to five in total. The new total cap is four. A mixed drain conservatively consumes one possible append opportunity even if it only handles peer/control work; unused allowance is not recycled. This bounded-fairness change does not keep every effective parameter identical. Evaluate realized batch sizes, positions 1/9 and agent-free CPU, including regressions.'), '',
        choose(zh, 'S3 另有一个计时分类修正：S2 先在存储线程重新检查任期与本地日志位置，检查完才记录“开始执行提交任务”（`COMMIT_IO_BEGIN`），所以检查耗时被放进第 10 项。S3 把标记前移到任务开始，这段检查耗时从 10 移到 11，工作并没有消失。基线版本没有这次重复检查。比较 S2→S3 时，要同时看每个请求的 10+11 总耗时与无 agent 全程，不能只看 10 下降或 11 上升；下表的合计分位数也从逐请求总耗时重新计算。',
                   'S3 also corrects timing classification: S2 typed COMMIT recorded COMMIT_IO_BEGIN after term/localLast checks; S3 records execute entry, moving those checks from 10 into 11. The old opaque baseline COMMIT did not repeat the worker term check. Do not interpret all S2→S3 position-10 reductions or position-11 increases as speed changes. Below, sum 10+11 for each request before recomputing quantiles, preserving dispatch-to-durability closure alongside agent-free E2E.'), '',
        choose(zh, 'S4 把一部分编码工作交给网络线程。H 的 `SENT` 标记在 `peers.replicate` 返回后记录：旧实现先同步完成外层编码；S4 先准备并入队，由网络线程 poll 执行 `writeTo`。部分成本可能从 9A 移入 8.1；网络线程也可能抢先执行，因此不是全部或固定比例的搬移。比较 S3→S4，要同时看 8.1、第 9 项整体，以及无 agent 的全程、CPU 和堆分配，不能只凭 9A 下降认定收益。',
                   'S4 delegates some encoding work to the network thread. H records SENT after peers.replicate returns: the old path encoded the outer frame synchronously; S4 prepares/enqueues it and network poll executes writeTo. Some cost may move from 9A into 8.1, but poll can run first, so neither all cost nor a fixed proportion necessarily moves. Judge S3→S4 using 8.1, total position 9, and agent-free E2E, CPU and heap allocation—not a 9A reduction alone.'), '',
        choose(zh, 'S5 有两种合并：多个尚未开始执行、同任期且递增的提交目标可一起持久化最高位置；若旁边还有兼容的后续日志写入，可把这批日志与已落盘前缀的提交位置一起发布。开始执行后不再升级目标；没有后续日志也会独立完成提交。每个原请求仍保留独立回执并按原顺序收取。一个较早的回执可能唤醒状态机，让它先处理已经持久化的最高位置，因此“业务先执行，自己的提交回执稍后收取”是合法顺序，新的第12子项会单独标明。',
                   'S5 supports two combinations: compatible increasing same-term commit targets that have not started can force their maximum together; an adjacent compatible append can also publish its data and the already-durable commit prefix together. Executing targets never upgrade, and commits flush without a following append. Original receipts remain separate and FIFO. An earlier receipt may wake State to consume the forced maximum before its own later receipt is collected; the corrected position-12 view identifies that legal ordering.'), '',
        '| Stage | Change | Workload | Δ Mean ms | Δ P99 ms | ' + choose(zh, 'Mean / P99 下降次数', 'Mean / P99 lower trials') + ' | Δ TPS | Δ CPU ms/request | Δ allocated KiB/request |',
        '|---|---|---|---:|---:|---:|---:|---:|---:|']
    for index, (before, after) in enumerate(zip(VARIANTS[:5], VARIANTS[1:6]), 1):
        for kind, values in fixed.items():
            a, b = values[before], values[after]
            counts = trial_increment_summary(summary,before,after,kind)['directions']
            def delta(key):
                return 'UNKNOWN' if a[key] is None or b[key] is None else f'{b[key]-a[key]:+.3f}'
            lines.append(f'| S{index} {before} → {after} | {CHANGES[index-1][0 if zh else 1]} | {kind} | {b["latency"]["meanMs"]-a["latency"]["meanMs"]:+.3f} | {b["latency"]["p99Ms"]-a["latency"]["p99Ms"]:+.3f} | {counts["meanDeltaMs"]["lower"]}/3 · {counts["p99DeltaMs"]["lower"]}/3 | {b["tps"]-a["tps"]:+.1f} | {delta("cpuMsPerRequest")} | {delta("allocatedKiBPerRequest")} |')
    lines += ['', choose(zh, '下面是诊断请求的阶段差额，含 agent 成本；不能用它替代无 agent 全程效果。',
                             'Below are diagnostic stage deltas including agent cost; these do not replace agent-free E2E effects.'), '',
              '| Stage | Δ 1 Mean / P99 ms | Δ 9 Mean / P99 ms | Δ 10 Mean / P99 ms | Δ 10+11 Mean / P99 ms | Δ 12 Mean / P99 ms |',
              '|---|---:|---:|---:|---:|---:|']
    for index, (a, b) in enumerate(zip(VARIANTS[:5], VARIANTS[1:6]), 1):
        entries = [f'{stages[b][key]["meanMs"]-stages[a][key]["meanMs"]:+.3f} / {stages[b][key]["p99Ms"]-stages[a][key]["p99Ms"]:+.3f}'
                   for key in ('admission', 'commit_ready', 'commit_queue', 'commit_queue_io', 'apply_dispatch')]
        lines.append(f'| S{index} | ' + ' | '.join(entries) + ' |')
    return lines + ['']


def resource_lines(stages, language, zh):
    return ['## ' + choose(zh, '总：核心资源位置的左右对照', 'Overview: resource positions side by side'), '',
        f'![{choose(zh,"核心资源位置耗时","Core resource-position latency")}](overview.{language}.svg)', '',
        choose(zh, '上述图来自每个版本 3 × 2048 条诊断请求。每项标出自己的 Mean/P99，不能相加分位数。1～5 是全程的顺序分区，等价路径仍为 1→9→12→3→4→5；2 = 9 + 12；9 包含 8 并与 6/7 重叠。12 只计 10/11 在请求等待内的部分：若 Apply 早于持久化完成标记，完整 11 的尾部会延伸到 12 之后；晚到标记单列，不能算成请求还在等待。完整 10/11 与父 12 的原始计时都保留。最终版融合存储命令时，7 与 11 也可能覆盖同一物理工作，禁止把它们相加当磁盘总耗时。J 的 10/11 是结构性 N/A，不是零。🧵=线程交接/排队，💾=持久化，🌐=传输及对端，🧠=内存，🧮=计算；JVM 尖峰需要具体同线程停顿证据，图标不是归因证明。',
                   'The chart pools 3 × 2048 diagnostic requests per variant. Each position has its own mean/P99; never add percentiles. Positions 1–5 partition E2E, equivalently 1→9→12→3→4→5; 2 = 9 + 12; 9 includes 8 and overlaps 6/7. Position 12 counts only the request-wait portions of 10/11. When Apply precedes the durable marker, full 11 extends beyond 12; the late marker is separate, not additional request waiting. Original full 10/11 and parent 12 timings remain. Final fused storage commands may make 7 and 11 cover the same physical work: do not add them as total disk cost. J 10/11 are structural N/A, not zero. 🧵=handoff/queue, 💾=persistence, 🌐=transport/peer, 🧠=memory, 🧮=computation. JVM spikes require specific same-thread pause evidence; icons do not prove causality.'), '',
        '```mermaid', flow(stages, zh).rstrip(), '```', '',
        f'[Mermaid source](flow.{language}.mmd)', '']


def resource_overview(output, language, stages):
    """Reuse the common scale; annotate the new physical-overlap contract in-chart."""
    overview(output, language, stages)
    path = output / f'overview.{language}.svg'
    note = choose(language == 'zh-CN', 'S5 融合任务可能同时覆盖 7 与 11，二者不能相加当作磁盘总耗时。',
                  'S5 fused work may overlap positions 7 and 11; never add them as total disk time.')
    validation = choose(language == 'zh-CN', '第 11 项还含存储线程的内存校验与运行/暂停，并非纯磁盘服务时间。',
                        'Position 11 also includes memory validation and worker execution/pauses; it is not pure disk service.')
    # Keep the historical report untouched while replacing its now-overbroad
    # containment caption in this report's independently generated SVG.
    previous = choose(language == 'zh-CN',
        '2 = 9 + 12；8 包含对端写盘；12 包含 10、11。JVM 尾部归因仍需独立证据。',
        '2 = 9 + 12; 8 includes follower disk; 12 includes 10/11. JVM tail attribution needs separate evidence.')
    current = choose(language == 'zh-CN',
        '2 = 9 + 12；12 只计 10/11 的请求等待内部分；完整 11 的晚标记尾部另列。JVM 归因需独立证据。',
        '2 = 9 + 12; only the request-wait portion of 10/11 belongs to 12. Full 11 may extend past Apply; late markers stay separate.')
    content = path.read_text()
    if previous not in content:
        raise ValueError('historical resource-caption template changed')
    content = content.replace(previous, current).replace('</g></svg>',
        f'<text x="30" y="1110" font-size="15" fill="#24364b">{note}</text>'
        f'<text x="30" y="1135" font-size="14" fill="#24364b">{validation}</text></g></svg>')
    path.write_text(content)


# These source-level mechanisms never claim an unmeasured share of a latency gap.
WORK = (
    ('请求从调用方进入有界队列，再等协议线程取走这一批、检查请求并预留日志索引。',
     'The caller submits into a bounded queue; the request then waits for the protocol owner to take its batch, validate it and reserve log indices.'),
    ('日志已经接纳，业务还没开始；请求在等复制、持久化以及业务执行线程接手。',
     'The log is admitted but business computation has not started; replication, durability and business-worker handoff remain.'),
    ('状态机线程正在执行这笔账户业务的计算。',
     'The state-machine worker computes this account operation.'),
    ('计算已经完成，状态机正在把结果安装为新的内存业务状态。',
     'Computation is complete; the state machine installs the result as new in-memory business state.'),
    ('业务已经 Apply 完成，但调用方还没收到结果；这里等通知、收条清理和结果派发。',
     'Apply has finished but the caller has not observed its result; notification, receipt retirement and delivery remain.'),
    ('日志已经接纳，但存储线程还没开始这批写入；这里等存储任务准备和队列里的前序工作。',
     'The admitted log batch has not started persistence; task preparation and earlier queued storage work remain.'),
    ('存储线程正在写这一批日志，并把恢复所需的信息强制持久化。',
     'The storage worker writes this log batch and forces the information needed for recovery.'),
    ('Leader 已经首次发送，正在等对端接收、落盘、返回 ACK，并处理这个 ACK。',
     'After its first send, the leader waits for follower reception, durability, ACK return and ACK handling.'),
    ('请求已接纳；先等首次发送，再等持久化多数派，最后等提交任务被派发。',
     'An admitted request waits for first send, durable quorum and commit-task dispatch.'),
    ('H 的提交任务已经派发，正在排队等存储线程开始执行；J 没有同口径的独立任务。',
     'The H commit task is dispatched and waits to begin on storage; J has no equivalent independent task.'),
    ('H 的存储线程正在执行提交任务，把已提交位置变成崩溃后可恢复的信息；J 没有这个独立步骤。',
     'H storage executes commit work to make committed progress recoverable after a crash; J has no independent equivalent.'),
    ('提交已派发，但业务还没开始；H 等提交持久化和状态机线程接手，J 等 FSM 执行到这笔请求。',
     'Commit is dispatched but business work has not started; H waits for commit durability and State handoff, while J waits for its FSM to reach the request.'),
)
CAUSES = [
 ('请求先入有界队列，再由唯一协议线程 检查并预留索引。这个线程 还负责 ACK、存储回执和提交检查，接纳机会要与这些工作共享。J 的 Apply 消费者也攒批，但复制器和磁盘消费者独立推进；它仍有锁、队列容量和调度等待。J 第 1 项结束在日志管理器入口，比 H 的索引预留终点更早，因此不能把全部差额归为协议线程忙。H 已能在前批落盘期间接纳后批，旧的“只能有一个 APPEND”解释不适用。',
  'Requests enter a bounded queue; one protocol owner validates and reserves indices. Admission shares this owner with ACKs, storage receipts and commit checks. J also batches in its Apply consumer, while replicators and disk consumers progress independently; locks, capacity and scheduling still apply. J ends position 1 at log-manager entry, earlier than H index reservation, so owner work cannot explain the entire gap. H already admits batches while earlier disk work runs; the old single-APPEND explanation no longer applies.'),
 ('这不是单独干活的步骤，而是从接纳到 Apply 的总等待；它恰好被第 9 和第 12 项分开。',
  'This is the total admission-to-Apply wait, not separate work. Positions 9 and 12 partition it exactly.'),
 ('两边执行同一账户算法；墙钟差额没有独立区分 CPU、缓存、JIT、分配和暂停。',
  'Both execute the same account algorithm. Wall time alone does not distinguish CPU, caches, JIT, allocation and pauses.'),
 ('两边安装相同业务状态。短方法里出现长尾不等于业务变复杂，需要同线程与具体分配证据。',
  'Both install the same business state. A tail in a short method does not establish extra business work; same-thread and allocation evidence are needed.'),
 ('两边都返回真实计算结果。H 在 Apply 后通知结果分区，再做收条清理与派发；J 在 FSM 回调里完成 Future。H 多了有意隔离业务回调的线程交接，已不轮询提交/Apply。',
  'Both return actual results. H notifies a result stripe after Apply, retires receipts and dispatches; J completes its future from the FSM callback. H isolates callbacks with a handoff and no longer polls commit/Apply.'),
 ('接纳后还可能有旧存储任务在前面；自主消费者按 FIFO 执行，不能越过依赖。J 也有日志落盘队列。',
  'Earlier storage work can precede an admitted append. The autonomous consumer preserves FIFO dependencies; J also has a log-disk queue.'),
 ('H 先同步日志数据，再发布可恢复的元数据；J 同步 RocksDB WriteBatch。零拷贝或换传输不能消除 force。最终兼容融合只共享可共享的元数据发布，不允许业务在持久化前成功。',
  'H forces log data before recovery metadata; J syncs a RocksDB WriteBatch. Zero-copy or transport changes cannot remove force. Compatible fusion shares eligible metadata publication without permitting pre-durability success.'),
 ('这段含网络、对端排队/落盘、ACK 回程和 Leader 消费；不是纯网络 RTT。首 ACK 来自哪个对端必须由身份关联确认，不能拿所有对端均值替代。',
  'This includes network, follower queue/disk, ACK return and leader handling, not pure RTT. First-ACK peer identity requires correlation; all-follower averages cannot substitute for it.'),
 ('H 与 J 都能从已接纳的内存日志发复制。H 提交仍要求 Leader 本地持久化及多数派；J 按各副本持久化投票，三副本中两个 Follower 可构成多数派，不要求每次都含 Leader 本地磁盘票。两边都要执行 Apply 并返回真实结果。慢可以发生在发前、等 ACK 或 ACK 回来后到提交派发三个不同位置；9A/9B/9C 必须分别看。H 的 `SENT` 在复制调用返回后记录，S4 将外层编码交给网络线程，部分成本可能从 9A 转入 8.1；网络线程可抢先执行，转移量并不固定。因此 S3→S4 的 9A 降低要与 8.1、整个 9 及无 agent 全程、CPU、堆分配一起判断。',
  'H and J replicate admitted memory logs. H requires leader-local durability and quorum before committing. J counts durable replica votes: two followers can form a three-node majority without the leader-local disk vote. Both still execute Apply and return actual results. Delay can occur before send, while awaiting ACK, or between ACK and commit dispatch. Inspect 9A/9B/9C separately. H records SENT after the replication call returns; S4 defers outer encoding to network poll, potentially moving some cost from 9A into 8.1. Poll can run first, so the transfer is not fixed. Evaluate S3→S4 changes alongside 8.1, total 9 and agent-free E2E, CPU and heap allocation.'),
 ('H 把提交进度持久化，必须排在所依赖的日志之后；J 普通路径没有对应的独立提交位置写盘任务。H 队列里的等待是真实工作依赖及消费者调度，不是 J 漏测。',
  'H persists commit progress after its prerequisite logs; J has no equivalent independent commit-index write in this path. H queue time reflects actual dependencies and consumer scheduling, not a missing J measurement.'),
 ('H 在已提交位置可恢复后才允许 Apply，J 无此独立任务。这里还包括存储线程的任期与本地位置校验；任期查询查的是内存索引，不是额外读盘，所以 11 并非纯磁盘服务时间。兼容融合可能让提交同步与后续 APPEND 共用元数据发布，11 仍是该提交的服务区间，可与 7 重叠。',
  'H permits Apply after committed progress is recoverable; J has no equivalent standalone task. This also includes worker term/local-position checks. Term lookup uses an in-memory index, not an extra disk read, so 11 is not pure disk service. Compatible fusion may share metadata publication with a following APPEND; 11 remains that commit service span and may overlap 7.'),
 ('H 包括提交排队、持久化、协议线程收取和 State 开始工作；J 是 FSM 通知/取日志及前序请求。已在运行的 State 能先看见持久化发布，因此不能强行说所有请求都等协议线程收取回执。',
  'H includes commit queue, persistence, owner collection and State start; J includes FSM notification/log access and preceding work. Running State may see durable publication before owner receipt collection, so not every request waits for that callback.'),
]
NEXT = [
 ('看新版入队→共同出队与出队→预留两段。若前者仍高，关联已入队 ACK/APPEND、每轮机会和控制屏障；若后者高，拆索引预留与探针循环。增加预算必须同时检查其他 Group 公平性。',
  'Inspect corrected enqueue-to-common-drain and drain-to-reservation. If the first is high, correlate queued ACK/APPEND work, per-turn opportunities and control barriers; if the second is high, inspect reservation and observer loops. Budget increases also require cross-Group fairness checks.'),
 ('优先解决 9 与 12 中最大的独占分区，避免把等待移到另一项后宣称提速。',
  'Optimize the largest exclusive child in 9/12; moving a wait between positions is not removing it.'),
 ('先用完整调用 CPU/分配与 JIT 证据定位，再考虑业务数据结构；普通写入仍在提交后计算。',
  'Locate complete-call CPU/allocation/JIT cost before changing business structures; ordinary writes still compute after commit.'),
 ('只在发现重复复制或分配时更改状态结构；同时验证快照一致性和历史大小。',
  'Change state structures only after identifying repeated copying/allocation; retain snapshot consistency and history semantics.'),
 ('用冷首笔 5.1～5.6 区分通知、等待消费、清理和派发。只优化最大的独占段，保留超时、失败和任期检查。',
  'Use cold 5.1–5.6 to distinguish notification, worker wait, retirement and delivery. Optimize the largest exclusive part while preserving deadline, failure and term checks.'),
 ('对照真实物理批大小、队列深度与 I/O 服务；合批有上限且需检查低负载尾部。',
  'Compare actual physical batches, queue depth and I/O service; bound batching and check low-load tails.'),
 ('对照每批数据/元数据 force 次数与恢复门禁，不能用关闭同步换数字。',
  'Compare data/metadata force counts per batch and recovery gates; do not disable sync to improve numbers.'),
 ('先按首 ACK 路径分解，再改占比最大的对端排队、落盘或 ACK 消费；缺少身份时保留 UNKNOWN。',
  'Split the first-ACK path before changing follower queue/disk or ACK handling; retain UNKNOWN when identity is missing.'),
 ('9A 查窗口与发送准备，9B 查首 ACK 路径，9C 查本地持久化/多数派条件及提交信用。不得把所有未执行时间笼统叫调度。',
  'For 9A inspect window/preparation; for 9B first-ACK path; for 9C local durability/quorum and commit credits. Do not label every non-execution interval simply scheduling.'),
 ('检查提交入队到真正执行，以及前面的 APPEND 服务；单独看 S1 启动、S2 回执、S5 合并的相邻增量，保留空闲独立 flush。',
  'Inspect commit enqueue-to-execution and preceding APPEND service; compare S1 startup, S2 receipts and S5 fusion incremental deltas. Retain standalone idle flush.'),
 ('按实际命令统计共享发布与独立发布，分别验证日志数据先 force、提交再发布，以及失败时所有请求的回执。',
  'Count fused versus standalone publications and verify data-before-metadata force and every completion on failure.'),
 ('分别看 12.1～12.4。减少落盘后协议线程收取回执或 State 等待时，不能让 Apply 读到未强制持久化的提交位置。',
  'Inspect 12.1–12.4 separately. Reducing owner pickup or State wait cannot expose unforced commit progress to Apply.'),
]
TRIED = {
    1: ('S3 实施每类工作保留机会、交替小批与主动唤醒；实际增量见 S2→S3。schema 2 只修正出队观察，不是生产优化。旧版“单独唤醒没有稳定收益”不能排除这次组合；更大轮次预算未独立测试。',
        'S3 reserves work opportunities, alternates small batches and actively wakes the owner; see S2→S3. Schema 2 repairs observation only. An old isolated-wakeup result does not rule out this combination; a larger turn budget was not isolated.'),
    3: ('本轮没有换账户算法或把计算挪到提交前。阶段间这里的变化只能先记为运行上下文变化，不能说算法加速或退步。业务算法专门消融为 NOT_RUN。',
        'This run neither changes the account algorithm nor computes before commit. Stage deltas here reflect execution context until isolated; they do not establish algorithm improvement/regression. Business-algorithm ablation is NOT_RUN.'),
    4: ('本轮没有简化账户历史或跳过状态安装。单独更换业务状态结构为 NOT_RUN；已有结果不能排除缓存、JIT 或暂停。',
        'The workload retains account history and state installation. Isolated business-state restructuring is NOT_RUN; current results do not rule out cache, JIT or pause effects.'),
    5: ('主动 Apply 通知和结果分区已在 基线版本中，不是 S1～S5 的新增收益。此次未删除收条清理、超时或失败回执；更换业务回调线程策略为 NOT_RUN。',
        'Active Apply notification and result stripes already exist in baseline and are not new S1–S5 gains. Receipt retirement, deadlines and failure completion remain. A different callback-thread policy is NOT_RUN.'),
    6: ('S1 让空闲 COMMIT 立即启动，S3 改变协议线程取工作的节奏，S5 合并兼容任务；它们都可能改变后续 APPEND 的队列。按实际批大小和相邻增量评价，不能把移到此处的等待算成消失。',
        'S1 starts idle COMMIT promptly, S3 changes owner work cadence and S5 fuses compatible tasks. Each can affect later APPEND queueing. Use realized batches and adjacent deltas; displaced waiting has not disappeared.'),
    7: ('活跃句柄和元数据 journal 已在 基线版本中。此次 S5 才新增兼容发布合并；它的增量是 S4→最终版。关闭 force、放松恢复约定都未实施，也不是可接受的提速方案。',
        'Retained handles and the metadata journal already exist in baseline. S5 adds compatible publication fusion, measured as S4→final. Force disabling or weaker recovery is neither implemented nor an acceptable optimization.'),
    8: ('S4 改编码/发送缓冲，S3 也影响对端与 ACK 处理，S5 影响存储。相邻版本可观察增量，但不能从整个 8 的变化独占归因给网络；单独换网络协议为 NOT_RUN。',
        'S4 changes encoding/send buffers, S3 affects follower/ACK handling and S5 storage. Adjacent checkpoints expose increments, but position 8 cannot exclusively attribute them to network. An isolated transport-protocol replacement is NOT_RUN.'),
    9: ('内存前缀复制已在 基线版本中。S2 去掉“旧提交回执未收取就不能继续提交”的耦合，S3 分配协议线程的处理机会，S4 改发送准备；分别检查 9C、9A/9C 和 9A。没有提前多数派或放宽持久化条件。',
        'Accepted-memory replication already exists in baseline. S2 removes dependence on collecting an old commit receipt, S3 changes owner opportunities and S4 send preparation. Inspect 9C, 9A/9C and 9A respectively. Quorum and durability conditions remain.'),
    10: ('S1 单独移除空闲 COMMIT 对协议线程结束合批的等待；S2 再把磁盘进度与回执回收分开；S5 再合并兼容发布。按三个相邻版本的 10 与全程变化判断，不把少排队等同于省掉持久化。',
         'S1 removes idle COMMIT waiting for owner batching to end; S2 separates disk progress from receipt reclamation; S5 fuses compatible publication. Judge their adjacent position-10 and E2E changes; less queueing does not remove durability work.'),
    11: ('S5 既合并多个尚未执行的提交目标，也允许与兼容日志写入共享元数据发布；无后续日志时仍独立提交。原回执数不等于实际强制持久化次数。与 7 的重叠不能算两次收益；实际减少多少次强制持久化，要看物理记录，不能由源码能力直接推断。',
         'S5 coalesces pending commit targets and can share metadata publication with a compatible append; standalone commit flush remains. Original receipt count is not physical force count. Overlap with 7 is not double savings; measured physical evidence must confirm realized force reductions, not source capability alone.'),
    12: ('主动唤醒 State 已在 基线版本中。此次 S2/S3 改进完成回执推进，S5 改持久化服务；应分别反映在 12 的对应子段。让 Apply 越过未落盘提交从未实施。',
         'Active State wakeup already exists in baseline. S2/S3 change receipt progress and S5 persistence service; inspect their corresponding position-12 children. Apply never bypasses unforced commit progress.'),
}


def position_lines(summary, stages, zh):
    lines = ['## ' + choose(zh, '分：1～12 每个位置', 'Details: all twelve positions'), '']
    for number, (key, title, _) in enumerate(STAGES, 1):
        a, b, j = (stages[v][key] for v in FOCUS)
        lines += [f'### {number}. {ZH[number-1] if zh else title}', '',
                  choose(zh, '**请求在做什么、等谁。** ', '**What the request does or waits for.** ') + WORK[number-1][0 if zh else 1], '',
                  '| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |',
                  '|---:|---:|---:|---:|---:|',
                  f'| {pair(a)} | {pair(b)} | {pair(j)} | {gap(b["meanMs"],j["meanMs"] if j else None)} | {gap(b["meanMs"],a["meanMs"])} |', '',
                  choose(zh, '**哪里好、哪里不好。** ', '**Gains and gaps.** ') + choose(zh,
                      f'当前均值比旧版{direction(b["meanMs"],a["meanMs"],True)}，P99 比旧版{direction(b["p99Ms"],a["p99Ms"],True)}。' + (f'与 J 相比，均值{direction(b["meanMs"],j["meanMs"],True)}；差额包含下述口径限制。' if j else 'J 没有等价步骤，不能直接计算快慢差额。'),
                      f'Mean is {direction(b["meanMs"],a["meanMs"],False)} and P99 is {direction(b["p99Ms"],a["p99Ms"],False)} versus old H. ' + (f'Mean is {direction(b["meanMs"],j["meanMs"],False)} than J, subject to the boundaries below.' if j else 'J has no equivalent stage; a direct latency gap is unavailable.')), '',
                  choose(zh, '**为什么。** ', '**Why.** ') + CAUSES[number-1][0 if zh else 1], '',
                  choose(zh, '**证据状态。** ', '**Evidence status.** ') + choose(zh,
                      '计时关系已确认。' if number == 2 else '额外持久化约定已确认；具体排队来源仍需逐任务关联。' if number in (10,11) else '差额根因 UNKNOWN；不能从墙钟直接认定 CPU 或 GC。' if number in (3,4) else '上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。',
                      'Timing containment is confirmed.' if number == 2 else 'The extra durability contract is confirmed; exact queue causes still require per-command correlation.' if number in (10,11) else 'Gap cause UNKNOWN; wall time does not establish CPU or GC attribution.' if number in (3,4) else 'The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.'), '',
                  choose(zh, '**下一步怎么改。** ', '**Concrete next step.** ') + NEXT[number-1][0 if zh else 1], '',
                  choose(zh, '**已尝试与排除范围。** ', '**Tried / ruled-out scope.** ') +
                  TRIED.get(number, ('本轮通过 9 和 12 的五阶段顺序改造改变该总区间；没有单独“优化第 2 项”的操作。相邻增量可测，交互仍 UNKNOWN。',
                                     'The five ordered changes affect this container through 9 and 12; there is no separate position-2 operation. Adjacent increments are measured; interactions remain UNKNOWN.'))[0 if zh else 1], '',
                  f'[{choose(zh,"源码或计时归属","Source / timing owner")}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{SOURCE_OWNERS[number-1]}) · [raw](pooled-stages.json) · `{key}`', '']
        if number in (10,11):
            lines += [choose(zh, '**跨版本边界提醒。** S3 把 存储线程的任期与本地日志位置校验从 10 移到 11，未减少这项工作的真实耗时；S2→S3 必须结合逐请求 10+11 和全程判断。7 与 11 的融合重叠是另一种关系，不能把 7+11 当作总耗时。',
                                 '**Cross-version boundary note.** S3 moves worker term/localLast checks from 10 into 11 without removing their cost. Evaluate S2→S3 with per-request 10+11 and E2E. Fused overlap of 7/11 is a different relationship: 7+11 is not total latency.'), '']
    return lines


def child_table(title, keys, cohorts, zh):
    lines = [title, '', '| ' + choose(zh, '子区间', 'Child span') + ' | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |', '|---|---:|---:|---:|']
    for key, chinese, english in keys:
        values = [cohorts[v].get(key) for v in FOCUS]
        lines.append('| ' + choose(zh, chinese, english) + ' | ' + ' | '.join(pair(v) if v else 'UNKNOWN' for v in values) + ' |')
    return lines + ['']


def children_lines(children, paths, deep, zh, variants=VARIANTS, partition_namer=partition_label):
    keys = [('admission.driverToRuntime', '1.1 驱动→运行时入口 🧵', '1.1 Driver → runtime 🧵'),
            ('admission.serverToOffer', '1.2 入口→入队观察 🧠', '1.2 Entry → offer marker 🧠'),
            ('admission.offerToBatchDrain', '1.3v2 入队→整批共同出队 🧵', '1.3v2 Offer → common batch drain 🧵'),
            ('admission.batchDrainToReserved', '1.4v2 整批出队→预留索引 🧠', '1.4v2 Common drain → reservation 🧠'),
            ('admission.mailboxResidence', '1.3旧 入队→逐条出队标记（另一视图）', '1.3 legacy Offer → per-request drain (alternative view)'),
            ('admission.extractedToReserved', '1.4旧 逐条出队标记→预留（另一视图）', '1.4 legacy Per-request drain → reservation (alternative view)'),
            ('admission.drainMarkerLag', '观察偏移：共同出队→逐条标记（不可重复相加）', 'Observer boundary lag: common drain → per-request marker (not additive)')]
    lines = ['## ' + choose(zh, '子步骤：把等待拆到可判断的位置', 'Children: identify specific waits'), '',
        choose(zh, '准入 schema 2 在一整批已取出时先记共同时间，再逐条发原有标记。原 1～12 和旧 1.3/1.4 均保留。新版 1.1+1.2+1.3v2+1.4v2 与旧版四段各自等于第 1 项；不要把两种视图相加。观察偏移是记时边界差异，不能直接当成生产可节省时间。入队标记在 offer 方法开始时记录，共同出队在 drain 返回之后，因此 1.3v2 也包含入队/取出操作、观察成本和线程停顿，不是纯排队。J 无这组 H 专用标记，细项为 UNKNOWN。',
                   'Admission schema 2 captures one timestamp after a batch drains, before emitting original per-request markers. Parent 1–12 and legacy 1.3/1.4 remain. New 1.1+1.2+1.3v2+1.4v2 and the legacy four spans each equal position 1; do not add the views. Observer lag is a boundary difference, not directly removable production time. Offer is marked at method entry and common drain after method return: 1.3v2 includes offer/drain work, observer cost and pauses, not pure queue residence. J lacks these H-specific markers: UNKNOWN.'), '']
    lines += child_table('### ' + choose(zh, '第 1 项：修正后与旧边界并列', 'Position 1: corrected and legacy boundaries'), keys, children, zh)
    lines += ['### ' + choose(zh, '实际日志批大小：检查是不是小批次增加了工作', 'Realized log batches: detect extra work from smaller batches'), '',
        choose(zh, '下面按 Leader DURABLE 的真实批次计数，覆盖每个版本全部 6144 条诊断请求。批次数不等于 fsync 次数，不能把这个表和无 agent 物理指标混算；J 没有同口径批次标记，保留 UNKNOWN。',
                   'Count actual leader DURABLE batches covering all 6144 diagnostic entries per variant. Batch count is not fsync count and is separate from agent-free physical counters. J lacks the same batch marker: UNKNOWN.'), '',
        '| Variant | Entries | Durable append batches | Mean entries/batch |', '|---|---:|---:|---:|']
    for variant in variants:
        batch = children[variant].get('appendBatchEntries')
        lines.append(f'| {variant} | {batch["entries"]} | {batch["batches"]} | {batch["meanEntries"]:.3f} |' if batch
                     else f'| {variant} | UNKNOWN | UNKNOWN | UNKNOWN |')
    lines.append('')
    lines += child_table('### ' + choose(zh, '第 12 项：等提交、等落盘、等收取、等 State', 'Position 12: queue, durability, collection and State'),
        [('phase12.queue', '12.1 等提交记录开始执行 🧵', '12.1 Wait to execute commit 🧵'),
         ('phase12.persistence', '12.2 执行/发布观察窗口 💾🧵', '12.2 Execution/publication observation window 💾🧵'),
         ('phase12.ownerPickup', '12.3 Apply 之前出现的回执分界 🧵', '12.3 Callback boundary observed before Apply 🧵'),
         ('phase12.stateHandoff', '12.4 已发布进度→状态机开始计算 🧵', '12.4 Published progress → State computation 🧵')], children, zh)
    lines += [choose(zh, 'schema 2 明确保留三种实际顺序。回执在 Apply 前：沿用原四段。持久化标记≤Apply<回执：12.3 为 0，12.4 是持久化标记到 Apply，晚到回执单独记录，不能说请求还在等它。若 Apply 甚至早于持久化完成标记：12.2 只表示执行开始到 Apply 的观察窗口，真实 force/发布分界 UNKNOWN。标记在持久化发布之后记录，晚标记不代表提前 Apply。原始时刻、带正负号的偏移与旧交集视图均保留；父 10/11 的完整服务区间不变，父 12 精确闭合。',
                        'Schema 2 preserves three observed orders. Callback before Apply retains the original four parts. Durable marker ≤ Apply < callback assigns zero to 12.3 and marker-to-Apply to 12.4; the late callback is separate, not a prerequisite wait. Apply before the durable marker makes 12.2 an execution-start-to-Apply observation window with the actual force/publication split UNKNOWN. The marker follows durable publication: late observation does not imply premature Apply. Raw clocks, signed offsets and legacy intersections remain; full parent 10/11 service spans remain unchanged and parent 12 closes exactly.'), '',
              '| Variant | Apply before owner callback / requests | Apply before durable marker / requests |', '|---|---:|---:|']
    for variant in variants:
        observation=children[variant].get('commitApplyObservation')
        if observation:
            lines.append(f'| {variant} | {observation["ownerCallbackAfterApplyCount"]} / {observation["requests"]} | {observation["durableMarkerAfterApplyCount"]} / {observation["requests"]} |')
        else:
            lines.append(f'| {variant} | N/A | N/A |')
    lines.append('')
    path_keys = [('phase9.beforeSend', '9A 接纳→首次发送 🧵', '9A Admission → first send 🧵'),
                 ('phase9.replication', '9B 首次发送→ACK（第 8 项）🌐💾', '9B First send → ACK (position 8) 🌐💾'),
                 ('phase9.ackToDispatch', '9C ACK→提交派发 🧵', '9C ACK → commit dispatch 🧵'),
                 ('phase8.outboundAndReceive', '8.1 发出→对端入口 🌐', '8.1 Send → follower entry 🌐'),
                 ('phase8.followerQueue', '8.2 首 ACK 对端排队 🧵', '8.2 First-ACK follower queue 🧵'),
                 ('phase8.followerPersistence', '8.3 首 ACK 对端落盘 💾', '8.3 First-ACK follower persistence 💾'),
                 ('phase8.followerCompletion', '8.4 对端落盘→回 ACK 🧵', '8.4 Follower durable → ACK 🧵'),
                 ('phase8.returnAndLeaderConsumption', '8.5 ACK 回程→Leader 消费 🌐🧵', '8.5 ACK return → leader handling 🌐🧵'),
                 ('winnerPersistence.FORCE_DATA', '8.3.1 首 ACK 对端强制持久化日志数据 💾', '8.3.1 First-ACK follower data force 💾'),
                 ('winnerPersistence.FORCE_METADATA', '8.3.2 首 ACK 对端强制持久化元数据 💾', '8.3.2 First-ACK follower metadata force 💾'),
                 ('winnerPersistence.FORCE_DIRECTORY', '8.3.3 首 ACK 对端强制持久化目录 💾', '8.3.3 First-ACK follower directory force 💾'),
                 ('winnerPersistence.other', '8.3.4 对端持久化内未单列工作 🧵🧠', '8.3.4 Remaining follower persistence work 🧵🧠'),
                 ('allFollowers.queue', '所有对端排队（独立样本组）', 'All-follower queue (separate cohort)'),
                 ('allFollowers.persistence', '所有对端持久化（独立样本组）', 'All-follower persistence (separate cohort)'),
                 ('phase12.previousBusiness', '12 等待内的前序业务重叠', '12 Previous-business overlap'),
                 ('phase12.other', '12 其余等待', '12 Remaining wait')]
    qualified = {variant: {key: value for key, value in paths[variant].items()
                          if key != 'coverage' and complete_path_mean(paths, variant, key) is not None}
                 for variant in variants}
    lines += child_table('### ' + choose(zh, '第 8/9 项：发前、对端与回执', 'Positions 8/9: before send, peer and acknowledgement'), path_keys, qualified, zh)
    lines += [choose(zh, '9A+9B+9C 按同一请求等于 9；9C 仍可能包含等待本地持久化，不全是提交派发调度。所有对端样本不能加入首 ACK 路径。重发后若不能识别具体尝试，相关全量子项为 UNKNOWN，保留父项和已知子集，不能删掉慢请求。',
                        '9A+9B+9C equal 9 per request. 9C can still include local durability, not solely dispatch scheduling. All-follower samples cannot be added to the first-ACK path. If retries prevent attempt identity, affected full-cohort children remain UNKNOWN while parents/known subsets remain; slow requests are not dropped.'), '',
              '| Variant | Unknown first-ACK attempt / requests |', '|---|---:|']
    for variant in variants:
        c = paths[variant]['coverage']
        lines.append(f'| {variant} | {len(c["unknownFirstAckAttemptRequests"])} / {c["totalRequests"]} |')
    lines += ['', '### ' + choose(zh, '9A：本地持久化标记之后，还在做什么', '9A: what remains after the local durability marker'), '',
        choose(zh, '这里只分解 max(首次发送−本地持久化标记, 0)，不是整个 9A；提前发送的请求贡献 0，全部保留。窗口占用与协议线程工作可能同时发生，按既定优先级分配成互斥区间；分类是观察到的工作，不是独占根因。标记晚于持久化发布，所以“早于标记发送”不能直接证明早于物理 force。',
                   'This partitions max(first send − local durability marker, 0), not all of 9A. Early sends contribute zero; all requests remain. Window blocking and owner work can coincide; declared priority makes an exclusive accounting view, not exclusive causation. Markers follow durability publication, so pre-marker sends do not directly prove pre-force sends.'), '',
        '| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |', '|---|---:|---:|']
    for variant in variants:
        value = deep[variant]
        lines.append(f'| {variant} | {value["sentBeforeDurable"]} / {value["count"]} | {pair(value["postDurable"])} |')
    lines += ['', '| Variant | Observed partition | Mean / P99 ms |', '|---|---|---:|']
    for variant in FOCUS:
        for key, value in sorted(deep[variant]['parts'].items(), key=lambda p: -p[1]['meanMs']):
            if value['meanMs']:
                lines.append(f'| {variant} | {partition_namer(key, zh)} (`{key}`) | {pair(value)} |')
    return lines + ['', '[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)', '']


def cold_region_label(identifier, engine, zh, has_publication=True):
    """Name known interval endpoints; resource scope is not exclusive causation."""
    shared={
        '3.1':('🧮🧠 业务计算开始→计算结束','🧮🧠 Business computation begin → end'),
        '4.1':('🧠 计算完成→状态安装完成','🧠 Computation done → state installed'),
        '6.1':('🧵 接纳→日志存储开始','🧵 Admission → append storage start'),
        '7.1':('💾🧵 日志存储开始→持久化标记','💾🧵 Append start → durable marker'),
        '9.1':('🧵🧠 接纳→首次发送','🧵🧠 Admission → first send'),
        '9.2':('🌐💾 首次发送→首 ACK（同第8项）','🌐💾 First send → first ACK (same as 8)'),
        '9.3':('🧵💾 首 ACK→提交派发','🧵💾 First ACK → commit dispatch'),
    }
    h={
        '1.1':('🧵🧠 驱动开始→运行时入口','🧵🧠 Driver start → runtime entry'),
        '1.2':('🧵🧠 运行时入口→调用入队方法','🧵🧠 Runtime entry → offer call'),
        '1.3':('🧵 调用入队→逐请求出队标记（旧边界）','🧵 Offer call → per-request drain marker (legacy)'),
        '1.4':('🧵🧠 逐请求出队标记→索引预留','🧵🧠 Per-request drain marker → index reservation'),
        '5.1':('🧠 状态安装完成→Apply完成标记','🧠 State installed → Apply marker'),
        '5.2':('🧵🧠 Apply完成→结果发布','🧵🧠 Apply marker → result publication'),
        '5.3':('🧵 结果发布→结果线程消费','🧵 Result published → result worker consumes'),
        '5.4':('🧵🧠 结果线程消费→响应决定','🧵🧠 Result consumed → response decision'),
        '5.5':('🧵🧠 响应决定→派发开始（含收条清理）','🧵🧠 Response decision → delivery start (receipt retirement)'),
        '5.6':('🧵🧠 派发开始→调用方观察结果','🧵🧠 Delivery start → caller observes result'),
        '8.1':('🌐 首次发送标记→对端处理入口','🌐 First-send marker → follower handling'),
        '8.2':('🧵 对端处理入口→存储开始','🧵 Follower handling → storage start'),
        '8.3':('💾🧵 对端存储开始→持久化标记','💾🧵 Follower storage start → durable marker'),
        '8.4':('🧵 对端持久化标记→ACK发送','🧵 Follower durable marker → ACK send'),
        '8.5':('🌐🧵 ACK发送→Leader处理ACK','🌐🧵 ACK send → leader handles ACK'),
        '10.1':('🧵 提交派发→提交任务执行开始','🧵 Commit dispatch → execution start'),
        '11.1':('💾🧠 提交任务执行开始→持久化标记（完整11）','💾🧠 Commit execution → durable marker (full 11)'),
        '12.2':('💾🧵 执行开始→先发生的Apply；force分界UNKNOWN','💾🧵 Execution start → earlier Apply; force split UNKNOWN'),
        '12.3':('🧵 持久化标记→Apply之前的回执分界','🧵 Durable marker → callback boundary before Apply'),
        '12.4':('🧵 最后相关标记→业务开始（可能未等本次回执）','🧵 Last relevant marker → business start (own callback may be later)'),
    }
    j={
        '1.1':('🧵🧠 调用开始→apply返回或提前接纳','🧵 Submit → apply return or earlier admission'),
        '1.2':('🧵 apply调用后→日志管理器接纳','🧵 After apply call → log-manager admission'),
        '5.1':('🧵🧠 安装完成→调用方观察结果（完整5）','🧵🧠 Installed → caller observes result (full 5)'),
        '8.1':('🌐💾 首次发送→首ACK（完整8）','🌐💾 First send → first ACK (full 8)'),
        '12.1':('🧵 提交派发→FSM业务计算（完整12）','🧵 Commit dispatch → FSM computation (full 12)'),
    }
    if identifier.startswith('8.F'):
        return choose(zh,'💾🧵 对端独立存储视图；与第8项重叠，不相加',
                      '💾🧵 Independent follower storage view; overlaps 8, not additive')
    if engine=='HYPERRAFT' and identifier=='5.2' and not has_publication:
        return choose(zh,'🧵🧠 Apply完成→调用方观察结果（旧完整视图）',
                      '🧵🧠 Apply → caller result (legacy complete view)')
    label=(h if engine=='HYPERRAFT' else j).get(identifier,shared.get(identifier))
    return label[0 if zh else 1] if label else choose(zh,'❓ UNKNOWN：见原子记录的明确边界','❓ UNKNOWN: inspect the recorded interval boundaries')


def cold_lines(cold, zh):
    expected={(profile,engine,trial) for profile in ('probe-free','diagnostic')
              for engine in ('HYPERRAFT','JRAFT') for trial in (1,2,3)}
    actual=[(s['profile'],s['engine'],s['trial']) for s in cold['samples']]
    if len(actual)!=12 or set(actual)!=expected or any(
            s['diagnostic']!=(s['profile']=='diagnostic') for s in cold['samples']):
        raise ValueError('complete cold engine/profile/trial matrix required')
    lines = ['## ' + choose(zh, '冷首笔与更细子步骤', 'Cold first writes and deeper children'), '',
        choose(zh, '每个引擎、每个探针配置 3 次新 JVM 首笔；没有前一笔业务，但有选主和 NO_OP。仅 3 次，P99/TPS 为 N/A，不与持续负载混算。表中方法 self 排除了已观测子调用，仍包含未打点调用、observer 和线程停顿，不是 CPU 指令级“原子”。',
                   'Three fresh-JVM first writes per engine/probe profile. There is no previous business write, but startup includes election/NO_OP. With only three samples, P99/TPS are N/A and are not pooled with sustained load. Method self excludes observed children but includes unobserved calls, observer work and pauses; it is not CPU-instruction atomic cost.'), '',
        choose(zh, '旧/新内部类只在存在并实际被调用时记录。例如旧 PeerProtocolCodec.encode 与新 Encoding.writeTo 是不同实现路径；缺少某个方法不等于零耗时，不能用方法行的消失作为提速证据。共有的父区间与无 agent 全程仍是比较依据。',
                   'Old/new internal classes are recorded only when present and invoked. Legacy PeerProtocolCodec.encode and new Encoding.writeTo are different implementation paths; a missing method is not zero time or evidence of acceleration. Compare common parent spans and agent-free E2E.'), '',
        '| Profile | Engine | Trial | E2E ms |', '|---|---|---:|---:|']
    for sample in cold['samples']:
        lines.append(f'| {sample["profile"]} | {sample["engine"]} | {sample["trial"]} | {sample["e2eNanos"]/1e6:.3f} |')
    for sample in cold['samples']:
        if not sample['diagnostic']:
            continue
        lines += ['', f'### {sample["engine"]} / {sample["trial"]}', '',
                  choose(zh,'每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。',
                             'Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.'),'',
                  '| Child / '+choose(zh,'起止与资源','endpoints and resource')+' | '+choose(zh,'开始→结束（相对请求 ms）','Begin → end (request-relative ms)')+' | Wall ms | Exclusive observed methods (ms) |', '|---|---:|---:|---|']
        has_publication=any(r['id']=='5.3' for r in sample['atomic']['regions'])
        for region in sample['atomic']['regions']:
            entries = sorted(region['selfByMethod'].items(), key=lambda p: -p[1])
            content = '; '.join(f'`{name}` {value/1e6:.3f}' for name, value in entries if value)
            label=region['id']+' '+cold_region_label(region['id'],sample['engine'],zh,has_publication)
            lines.append(f'| {label} | {region["begin"]/1e6:.3f} → {region["end"]/1e6:.3f} | {region["durationNanos"]/1e6:.3f} | {content} |')
        commit=sample['atomic'].get('commitApplyObservation')
        if commit:
            lines += ['',choose(zh, f'提交观察顺序：`{commit["order"]}`；回执−Apply = {commit["signedCallbackMinusApplyNanos"]/1e6:+.3f} ms，持久化标记−Apply = {commit["signedDurableMarkerMinusApplyNanos"]/1e6:+.3f} ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `{commit["atomicParent12Regions"]}` 分区，完整11.1仍单列。',
                f'Commit order: `{commit["order"]}`; callback − Apply = {commit["signedCallbackMinusApplyNanos"]/1e6:+.3f} ms, durable marker − Apply = {commit["signedDurableMarkerMinusApplyNanos"]/1e6:+.3f} ms. Positive means observation after business start, outside this request wait. Position 12 uses `{commit["atomicParent12Regions"]}`; full 11.1 remains separate.'),'']
        boundaries = sample['atomic'].get('admissionBoundaries')
        if sample['engine'] == 'HYPERRAFT':
            if not boundaries or boundaries['schemaVersion'] != 2:
                raise ValueError('cold HyperRaft needs corrected schema-v2 admission')
            lines += ['', '| Admission alternative view | Mean ms |', '|---|---:|']
            for key, value in boundaries['correctedSpans'].items():
                lines.append(f'| {key} | {value["meanMs"]:.3f} |')
            lines.append(f'| Observer marker lag (not additive) | {boundaries["drainMarkerLag"]["meanMs"]:.3f} |')
        if sample.get('deliveryDetail'):
            lines += ['', choose(zh, '5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。',
                                     'The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.'), '',
                      '| Child | Operation | ms |', '|---|---|---:|']
            for region in sample['deliveryDetail']['regions']:
                for key, value in region['operations']['totals'].items():
                    lines.append(f'| {region["id"]} | `{key}` | {value/1e6:.3f} |')
    return lines + ['', choose(zh, '所有原始调用、CPU 与 JVM 重叠保留在 single-summary.json。JVM 同时发生是相关证据，不可加到总耗时，也不能自动当作根因。',
                                 'Complete calls, CPU values and JVM overlaps remain in single-summary.json. Temporal JVM overlap is correlation, not additive time or automatic causation.'), '']


def evidence_bundle(root, cold_file, output, summary, cold, stamp=validation_stamp):
    """Copy every linked analysis/provenance sidecar into a portable report folder."""
    receipt=read(root/'receipt.json')
    if (summary.get('structuralQualification') != stamp(root)
            or receipt.get('status') != 'COMPLETE' or receipt.get('sources') != summary['sources']
            or receipt.get('workflow') != summary['workflow']
            or cold.get('status') != 'COMPLETE' or cold.get('source') != summary['sources']['r5']
            or cold.get('workflow') != summary['workflow']):
        raise ValueError('report inputs lack matching qualified source/manifest/terminal evidence')
    inputs=[(root/'summary.json','pipeline-summary.json'),
            (cold_file,'single-summary.json'),
            (cold_file.parent/'pipeline-paths.json','pipeline-paths.json'),
            (cold_file.parent/'pipeline-deep-summary.json','pipeline-deep-summary.json'),
            (root/'receipt.json','measurement-receipt.json'),
            (root/'manifest.json','measurement-manifest.json')]
    for name in ('receipt.json','manifest.json'):
        source=root.parent/'cold'/name
        if source.is_file():inputs.append((source,'cold-'+name))
    digests={}
    for source,name in inputs:
        target=output/name
        if source.resolve()!=target.resolve():shutil.copyfile(source,target)
        digests[name]=hashlib.sha256(target.read_bytes()).hexdigest()
    (output/'report-inputs.json').write_text(json.dumps(dict(status='PASS',files=digests,
        structuralQualification=summary['structuralQualification']),indent=2)+'\n')
    run=summary['workflow']['runId']
    lines=['# Evidence / 证据与复现','',
        f'[GitHub Actions run / 原始运行](https://github.com/smartscity/HyperRaft/actions/runs/{run})','',
        '## Qualification / 资格','',
        '63 sustained cases and 12 cold first writes are COMPLETE in their qualified input summaries. '
        'The steady qualification stamp binds completed correlation to the raw manifest. '
        'Report generation is offline; it does not rerun tests or timed work.','',
        '63 组持续负载与 12 组冷首笔来自已完成的资格记录。持续负载资格标记绑定原始清单及完整关联校验。'
        '本文件是离线报告证据，不声称另跑了一轮测试或计时。','',
        'The workflow conclusion is not asserted here while this report is generated inside that workflow. '
        'Use the linked run and retained JUnit/build logs to determine final CI status. '
        'Passing tests is not a proof of every Raft failure schedule.','',
        '报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。最终 CI 状态与实际 Java 测试数量以运行链接、JUnit 和构建日志为准。','',
        '| Runtime | Measured source commit |','|---|---|']
    for key,value in summary['sources'].items():lines.append(f'| {key} | `{value["commit"]}` |')
    lines+=['','## Environment / 环境','',
            '| Property | Value |','|---|---|']
    for key,value in summary.get('environment',{}).items():
        lines.append(f'| {key} | {str(value).replace("|","/")} |')
    lines+=['','## Retained inputs / 已保留输入','',
            '| File | SHA-256 |','|---|---|']
    for name,digest in digests.items():lines.append(f'| [{name}]({name}) | `{digest}` |')
    lines+=['','[Input qualification and hashes](report-inputs.json) · [All stage statistics](pooled-stages.json) · '
            '[E2E/resources](pooled-fixed.json) · [Child views](pooled-children.json) · [Trial directions](stage-increments.json)','',
            '## Measurement limits / 测量边界','',
            'Three hosted repetitions, each using a fresh JVM with all three Raft nodes in that JVM, '
            'are descriptive evidence, not independent-request significance, '
            'multi-host capacity or production SLA. Agent-free fixed-work resources are process totals. '
            'Heap allocation excludes retained direct/native/mapped storage. Diagnostics include observer cost. '
            'JRaft 10/11 are N/A; uncorrelated first-ACK details remain UNKNOWN.','',
            '三次共享主机重复各自启动新 JVM，每次的三个 Raft 节点在同一个 JVM 内。这是描述性证据；'
            '不能把批次内请求当独立实验，也不是多机容量或生产 SLA。'
            '无 agent 的 CPU/堆分配是进程总量；堆分配不含保留的直接内存、native 或映射资源。诊断包含探针成本，'
            'JRaft 的 10/11 为 N/A，不能关联的首 ACK 子项为 UNKNOWN。','',
            '## Reproduce report only / 只重建报告','',
            '```sh','python3 -B scripts/benchmark/normal_structural_review.py \\\n  --measurement /path/to/artifact/measurement \\\n  --cold-summary /path/to/qualified-analysis/single-summary.json \\\n  --output /path/to/new-report','```','',
            'The qualified analysis folder must also contain pipeline-paths.json and pipeline-deep-summary.json. '
            'The generator copies all referenced JSON files and writes both languages and Mermaid sources. '
            'A later local browser rendering must serialize the real SVG DOM before publishing SVG exports; '
            'fresh Actions reports therefore link to existing Mermaid sources rather than nonexistent SVG files.','',
            '[中文报告](README.zh-CN.md) · [English report](README.en.md)','']
    (output/'evidence.md').write_text('\n'.join(lines))


def check_local_links(output):
    """A standalone report directory must not depend on unbundled relative files."""
    for path in output.glob('*.md'):
        for target in re.findall(r'!?\[[^\]]*\]\(([^)]+)\)',path.read_text()):
            if target.startswith(('https://','http://','#')):continue
            filename=target.split('#',1)[0]
            if not (path.parent/filename).is_file():
                raise ValueError('missing report link: '+path.name+' -> '+target)


def report(root, cold_file, output):
    summary = read(root / 'summary.json')
    cold = read(cold_file)
    paths = read(cold_file.parent / 'pipeline-paths.json')
    deep = read(cold_file.parent / 'pipeline-deep-summary.json')
    if set(paths) != set(VARIANTS) or set(deep) != set(VARIANTS):
        raise ValueError('all seven checkpoint path cohorts required')
    stages, fixed, children = populations(root, summary)
    output.mkdir(parents=True, exist_ok=True)
    evidence_bundle(root,cold_file,output,summary,cold)
    for name, value in [('pooled-stages', stages), ('pooled-fixed', fixed), ('pooled-children', children)]:
        (output / (name + '.json')).write_text(json.dumps(value, indent=2) + '\n')
    increments = [trial_increment_summary(summary,a,b,kind)
                  for a,b in zip(VARIANTS[:5],VARIANTS[1:6]) for kind in KINDS[:2]]
    (output / 'stage-increments.json').write_text(json.dumps(increments,indent=2)+'\n')
    for language, zh in [('zh-CN', True), ('en', False)]:
        resource_overview(output, language, stages)
        lines = overview_lines(summary, fixed, stages, zh)
        lines += incremental_lines(summary, stages, fixed, zh)
        lines += resource_lines(stages, language, zh)
        lines += position_lines(summary, stages, zh)
        lines += children_lines(children, paths, deep, zh)
        lines += cold_lines(cold, zh)
        lines += ['## ' + choose(zh, '验收边界与已尝试方案', 'Acceptance limits and experiment ledger'), '',
            choose(zh, 'S1～S5 的实际增量只按本轮相邻版本报告；对没有观察到稳定收益的阶段，不能说已根治。未测试的顺序、单独消融、大窗口、大批次、多机与长时间负载均为 NOT_RUN。旧报告继续保留，不覆盖，不把本轮 schema 修正当成生产加速。',
                       'S1–S5 effects are reported only as measured adjacent-version deltas. A stage without stable benefit is not a solved bottleneck. Other orders, isolated ablations, larger windows/batches, multi-host and long-running loads are NOT_RUN. Historical reports remain unchanged; schema correction is not production acceleration.'), '',
            choose(zh, '下一项改造同时验收目标等待、无 agent E2E、P99、CPU/分配、低负载和跨 Group 公平性；提交、Apply、任期、失败及恢复语义不变。具体源码门禁与 Actions 状态见 evidence.md，绿色流程不能代替原始数据资格检查。',
                       'Next changes must check the targeted wait, agent-free E2E, P99, CPU/allocation, low-load and cross-Group fairness while retaining commit, Apply, term, failure and recovery semantics. Source gates and Actions status are in evidence.md; a green workflow does not substitute for raw-data qualification.'), '',
            f'[Previous pipeline report](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/docs/benchmark/analysis/2026-11-12-write-pipeline/README.{language}.md) · '
            f'[Historical autonomous storage](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/docs/benchmark/analysis/2026-11-07-autonomous-storage/final-report.{language}.md) · '
            f'[Historical delivery detail](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/docs/benchmark/analysis/2026-11-08-delivery-detail/README.{language}.md)', '']
        (output / f'flow.{language}.mmd').write_text(flow(stages, zh))
        (output / f'README.{language}.md').write_text('\n'.join(lines))
    check_local_links(output)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--measurement', type=Path, required=True)
    parser.add_argument('--cold-summary', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    report(args.measurement, args.cold_summary, args.output)
