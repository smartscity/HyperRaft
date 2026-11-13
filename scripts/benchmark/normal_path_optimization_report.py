#!/usr/bin/env python3
"""Read qualified path-optimization evidence and publish bilingual comparisons.

The report is a read-side adapter. Existing reducers own correlation and timing
partitions; this module owns experiment labels, measured acceptance and prose.
It never executes timed work or imports a prior experiment's conclusions.
"""
import argparse
from datetime import datetime, timezone
import json
import math
from pathlib import Path
import subprocess
import tempfile

import normal_structural_review as shared
from normal_delivery_barriers import PARTS
from normal_delivery_physical import extract as physical_extract
from normal_delivery_wait_analysis import analyze as wait_analysis

VARIANTS = ('H_BEFORE', 'H_S1', 'H_AFTER', 'JRAFT')
CHECKPOINTS = ('before', 's1', 'r5')
LABELS = (
    ('旧版', 'Previous'),
    ('减少逐条 State 成本', 'Lower per-entry State cost'),
    ('再加同轮复制合批', 'Plus same-turn replication batching'),
    ('JRaft 1.4.1', 'JRaft 1.4.1'),
)
BARRIER_LABELS = (
    ('5.N1 状态安装→索引可见 🧠', '5.N1 State installation → visible index 🧠'),
    ('5.N2 索引可见→通知开始 🧵', '5.N2 Visible index → notification 🧵'),
    ('5.N3 通知开始→响应决定 🧵', '5.N3 Notification → response decision 🧵'),
    ('5.N4 响应决定→本收条清理入队完成 🧠', '5.N4 Decision → this receipt retired/enqueued 🧠'),
    ('5.N5 清理入队完成→实际派发 🧵', '5.N5 Retired/enqueued → delivery 🧵'),
    ('5.N6 派发→调用方收到结果 🌐🧵', '5.N6 Delivery → caller completion 🌐🧵'),
)

# These describe dependencies, not a claim that the current candidate is faster.
CAUSES = dict(enumerate(shared.CAUSES, 1))
CAUSES[7] = tuple(text.replace('最终兼容融合', '已有兼容融合') for text in CAUSES[7])
CAUSES.update({
    1: (
        '已确认的机制：请求已经入队，但必须等负责 Raft 的线程轮到接纳它。这个线程还要收存储回执、处理 ACK、检查提交和准备复制。H 已经能在上一批落盘时接纳下一批，不能再用“只准一个 APPEND”解释现在的慢。J 的接纳消费者、磁盘消费者和复制器分别推进；它也有排队和锁。J 在进入日志管理器时结束计时，H 在预留索引后结束，所以全部差额不能归给这一个线程。本轮没有改准入队列或扩大预算；复制合批能否减少后续 ACK/存储回执，从而让接纳更及时，是需要数据验证的间接作用。',
        'Confirmed mechanism: an enqueued request waits for the Raft owner to take its admission opportunity. That owner also collects storage receipts, handles ACKs, checks commits and prepares replication. H already admits later batches while earlier disk work runs; a single-APPEND restriction is no longer the explanation. J progresses admission, disk consumption and replication separately, with its own queues and locks. J ends this span at log-manager entry while H ends after index reservation, so the entire gap cannot be assigned to owner work. This change does not replace admission or enlarge its budget. Fewer replication batches might reduce later ACK/receipt work; that indirect effect needs measurement.'),
    5: (
        '已确认的机制：两边都返回真实账户结果。H 每条 Apply 后通知结果线程，再清理收条和派发；J 的本次适配器在 FSM 回调中完成 Future。H 原先每条进度发布都把时间转成字符串，再由管理 DTO 解析回来；本轮只保存原始时间，把展示转换放到读取管理状态时。发布仍发生在逐条通知之前。精确结果查找也不再对整段 payload 反复计算哈希，但仍核对完整条目。减少了哪些代码工作可以确认；它们在各段墙钟差额中的独占占比仍 UNKNOWN。',
        'Confirmed mechanism: both return real account results. H notifies a result worker after each Apply, then retires receipts and dispatches; this J adapter completes its Future from the FSM callback. H previously formatted a timestamp for each progress publication and parsed it again in its administrative DTO. The change retains raw time and projects display values when management state is read, still publishing before each notification. Exact result lookup also avoids repeatedly hashing the entire payload while preserving full-entry equality. Removed code work is confirmed; its exclusive share of wall-time gaps is UNKNOWN.'),
    8: (
        '已确认的机制：这段先经过传输，再等 Follower 写盘，最后等 ACK 回来并被 Leader 处理。J 也要等对端持久化回复；两边都不是“发出即成功”。窗口为 1 时，前一批 ACK 没回来，后一批不能占这个窗口。旧 H 在同一轮接纳的第一小批后立即发送，后来接纳的请求只能等下一次窗口。本轮把这一轮已接纳的请求一起准备发送，仍不超过 32 条/49,152 字节；若实际批次变大，每条请求分摊的落盘和 ACK 次数才可能下降。首次 ACK 对端及其 8.1～8.5 分解见子表；J 没有同口径全部子探针，缺项为 UNKNOWN，不能归结为网络协议本身慢。',
        'Confirmed mechanism: transport is followed by follower disk persistence, then ACK return and leader handling. J also waits for durable follower replies; neither succeeds merely on send. At W1, a prior unacknowledged batch occupies the only slot. Old H sent the first small admission immediately, forcing later admissions from the same turn to wait for another slot. This change prepares a send from all entries already admitted in that bounded turn, still limited to 32 entries/49,152 bytes. Only if realized batches grow can disk/ACK operations per request fall. First-ACK identity and 8.1–8.5 details are below. J lacks equivalent fine markers, so absent children remain UNKNOWN rather than proof of a slower transport protocol.'),
    9: (
        '先分清三件事：9A 是接纳后还没发出；9B 是已发出、等持久化 ACK；9C 是收到 ACK 后还没派发提交。本轮复制合批可能先让首批多等本轮剩余时间，再让后批少等一个网络/写盘往返，必须看整个 9 和全程。轮末真实发送会返回“有进展”，防止调度器误以为没工作而休眠；窗口满时仍返回没进展，避免空转。H 和 J 都可以用已接纳内存日志复制，但 H 保留 Leader 本地持久化加多数派的条件；J 三副本中可由两个持久化 Follower 组成多数派。本轮不放松这个差异。各条件占多少差额，只凭父项无法唯一确认。',
        'Separate three waits: 9A is admitted but not sent; 9B is sent and awaiting durable ACK; 9C is ACK received but commit not dispatched. Same-turn batching may make the first entry wait for the remainder of this bounded turn while saving a later entry another network/disk round trip; evaluate all of 9 and E2E. A final-turn send now reports actual progress so the dispatcher does not park after productive work; a full window still reports no work to avoid spinning. H and J replicate accepted memory logs, but H preserves leader-local durability plus quorum; J can form a three-node majority from two durable followers. This experiment does not weaken that difference. The parent interval cannot uniquely identify each condition’s causal share.'),
    12: (
        '这里是已决定派发提交、但状态机还没开始这笔业务。H 要等提交持久化，再等 State 线程处理到这条；J 等 FSM 被通知并处理到这条，没有 H 的独立提交位置落盘任务。State 是顺序执行的：前一条做完业务，还要发布进度、查找并通知结果，后一条才能继续。本轮减少这些每条都做的附带工作，意图缩短排在后面请求的 12.4。正在运行的 State 可以先于协议线程收取回执看见已持久化进度，因此不能说每条都在等那个回执。12.1～12.4 才能区分是磁盘前等待、持久化、回执分界还是 State 前序工作。',
        'Commit is dispatched but this business operation has not started. H waits for durable commit progress and for the State worker to reach the entry; J waits for its FSM notification and preceding entries, without H’s separate commit-index persistence task. State execution is sequential: after an earlier operation it still publishes progress, finds its result and notifies it before moving on. Removing repeated ancillary work targets later entries’ 12.4. A running State worker may observe durable progress before the owner collects its receipt, so that callback is not every request’s prerequisite. Children 12.1–12.4 distinguish pre-disk waiting, persistence, callback boundary and preceding State work.'),
})
NEXT = dict(enumerate(shared.NEXT, 1))
NEXT.update({
    5: ('对照 5.N2 和 12.4、无探针 CPU/分配；若没改善，继续对发布、结果查找、通知调用分别取完整调用 CPU/分配证据。不能将业务回调塞回 State 线程或提前到 Apply 前。',
        'Compare 5.N2, 12.4 and agent-free CPU/allocation. If they do not improve, measure full-call CPU/allocation for publication, lookup and notification separately. Keep callbacks off State and never notify success before Apply.'),
    10: ('关联队列里的 APPEND/COMMIT 实际批次，检查同轮复制是否使提交更早到达、却堆在旧存储任务后面。只合并相邻兼容任务，不越过任期、快照或独占屏障；同时验证全程，不能只转移等待。',
         'Correlate realized APPEND/COMMIT batches to see whether same-turn replication submits commits sooner only to queue behind old work. Merge only adjacent compatible tasks, retain term/snapshot/exclusive barriers and judge E2E rather than shifted waits.'),
})


def choose(zh, pair):
    return pair[0 if zh else 1]


def acceptance(fixed):
    """Apply the user's two inequalities to each complete probe-free population."""
    result = {}
    for kind in shared.KINDS[:2]:
        h, j = (fixed[kind][v]['latency'] for v in ('H_AFTER', 'JRAFT'))
        values = [h['meanMs'], h['p99Ms'], j['meanMs'], j['p99Ms']]
        if any(not isinstance(v, (int, float)) or not math.isfinite(v) or v <= 0 for v in values):
            raise ValueError('acceptance requires positive finite observed latencies')
        mean_pass, tail_pass = h['meanMs'] <= j['meanMs'] / 2, h['p99Ms'] <= j['p99Ms']
        result[kind] = dict(status='PASS' if mean_pass and tail_pass else 'NOT_MET',
            meanPass=mean_pass, p99Pass=tail_pass, meanRatio=h['meanMs']/j['meanMs'],
            p99Ratio=h['p99Ms']/j['p99Ms'], targetMeanMs=j['meanMs']/2,
            targetP99Ms=j['p99Ms'])
    return dict(status='PASS' if all(v['status'] == 'PASS' for v in result.values()) else 'NOT_MET',
                criterion='H Mean <= J Mean / 2 and H P99 <= J P99 at matched concurrency',
                populations=result, scope='Hosted measured workloads only; not a production SLA')


def provenance(measured):
    repository = Path(__file__).resolve().parents[2]
    try:
        head = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=repository, text=True).strip()
        committed = subprocess.check_output(['git', 'diff', '--name-only', measured, 'HEAD'], cwd=repository, text=True).splitlines()
        working = subprocess.check_output(['git', 'diff', '--name-only', 'HEAD'], cwd=repository, text=True).splitlines()
        untracked = subprocess.check_output(['git', 'ls-files', '--others', '--exclude-standard'], cwd=repository, text=True).splitlines()
        changed = sorted(set(committed + working + untracked))
        production = [n for n in changed if n.startswith('hyperraft-') and '/src/main/' in n]
        build = [n for n in changed if n.endswith(('.gradle', '.gradle.kts')) or n.startswith('gradle/')]
        harness = [n for n in changed if n.startswith(('hyperraft-benchmark/', 'scripts/benchmark/', '.github/workflows/'))]
        return dict(generatedUtc=datetime.now(timezone.utc).isoformat(), reportHead=head,
                    measuredSource=measured, productionDrift=production, buildDrift=build,
                    harnessOrAnalysisDrift=harness, workingChanges=sorted(set(working + untracked)),
                    currentProductionMatches=not production and not build)
    except subprocess.CalledProcessError:
        return dict(generatedUtc=datetime.now(timezone.utc).isoformat(), reportHead='UNKNOWN',
                    measuredSource=measured, currentProductionMatches='UNKNOWN')


def overview(summary, fixed, result, identity, zh):
    lines = [choose(zh, ('# 写入路径优化：整体与逐步骤对照', '# Write-path optimization: overview and detailed comparison')), '',
        choose(zh, ('**2 倍目标：' + result['status'] + '。** 同并发下 H 全程 Mean ≤ J 的一半，且 P99 ≤ J。下面逐个负载判定，不用诊断探针成绩代替无阶段探针对照。',
                    '**2× target: ' + result['status'] + '.** At matched concurrency, H E2E Mean must be at most half of J and P99 no higher. Each workload is evaluated separately using agent-free controls, not diagnostic timings.')), '',
        choose(zh, ('旧版 → A 减少逐条 State 成本 → B 再加同轮复制合批；J 为同轮 JRaft 1.4.1。旧报告保留，本报告结论只来自本次矩阵。',
                    'Previous → A lowers per-entry State cost → B adds same-turn replication batching; J is matched JRaft 1.4.1. Prior reports are preserved; current conclusions use this matrix alone.')), '',
        f'[Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]}) · [Evidence](evidence.md) · [Source identity](report-source.json) · [Acceptance](acceptance.json)', '',
        f'Report HEAD: `{identity["reportHead"]}`; measured final source: `{summary["sources"]["r5"]["commit"]}`; current production/build match: `{identity["currentProductionMatches"]}`.', '',
        '| Checkpoint | Source |', '|---|---|']
    for key, value in summary['sources'].items():
        lines.append(f'| {key} | `{value["commit"]}` |')
    lines += ['', choose(zh, ('1 Group、3 副本同 JVM；共享 GitHub Actions 主机；相同账户业务和真实 Apply 结果；并发 64、窗口 1、32 条/批、49,152 bytes/RPC，J 的 applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。每格重复 3 次并轮换顺序。复制传输为 H Aeron 与 J Bolt/TCP，不能把本机结果当跨机 RTT 或生产容量。',
        'One Group, three replicas in one JVM on a shared GitHub Actions runner; identical account business and actual Apply results; concurrency 64, W1, batch32, 49,152 bytes/RPC; J applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. Three rotated repetitions per cell. H uses Aeron and J Bolt/TCP; same-host results are not multi-host RTT or production capacity.')), '',
        '## ' + choose(zh, ('总：无阶段探针的全程和资源', 'Overview: agent-free E2E and resources')), '',
        choose(zh, ('每负载合并 3×4096 条原始请求后重新计算分位数；不是平均三个 P99。512 条预热在同 JVM 的独立 fleet，计时 fleet 重建；history 在计时前追加 4096 条历史。没有 Java agent/阶段探针，但生产物理计数开启。CPU/堆分配来自整个 JVM，含驱动、三副本和后台线程；不含直接/native/mmap 分配。它们不是步骤 CPU，也不能证明 zero GC。',
            'Quantiles are recomputed from 3×4096 raw requests per workload, not averaged P99 values. A separate fleet in the same JVM performs 512 warmup requests; the measured fleet is rebuilt, with 4096 prior operations for history. No Java agent or stage probes, but production physical counters remain enabled. CPU/heap allocation cover the whole JVM, including driver, three replicas and background threads; direct/native/mmap allocation is excluded. These are not per-stage CPU or zero-GC proof.')), '',
        '| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |',
        '|---|---|---:|---:|---:|---:|---:|']
    for kind, cohort in fixed.items():
        for variant, labels in zip(VARIANTS, LABELS):
            v = cohort[variant]
            lines.append(f'| {kind} | {variant}: {choose(zh, labels)} | {shared.pair(v["latency"])} / {v["latency"]["p999Ms"]:.3f} | {v["tps"]:.1f} | {shared.unknown(v["cpuMsPerRequest"])} | {shared.unknown(v["allocatedKiBPerRequest"])} | {shared.unknown(v["gcCount"])} / {shared.unknown(v["gcMillis"])} |')
        h, old, j = (cohort[v]['latency'] for v in ('H_AFTER', 'H_BEFORE', 'JRAFT'))
        gate = result['populations'][kind]
        lines += ['', f'**{kind}: {gate["status"]}** — H/J Mean {gate["meanRatio"]:.3f}×; P99 {gate["p99Ratio"]:.3f}×. '+choose(zh, ('Mean 目标', 'Mean target'))+f' ≤ {gate["targetMeanMs"]:.3f} ms; P99 ≤ {gate["targetP99Ms"]:.3f} ms.', '',
            choose(zh, ('B 对旧版', 'B versus previous'))+f': Mean {shared.gap(h["meanMs"], old["meanMs"])}; P99 {shared.gap(h["p99Ms"], old["p99Ms"])}. '+choose(zh, ('B 对 J', 'B versus J'))+f': Mean {shared.gap(h["meanMs"], j["meanMs"])}; P99 {shared.gap(h["p99Ms"], j["p99Ms"])}.', '']
    return lines


def experiment_lines(summary, increments, zh):
    lines = ['## '+choose(zh, ('分阶段收益与退步', 'Incremental gains and regressions')), '',
        '| Workload | Change | Trial | Mean delta ms | P99 delta ms |', '|---|---|---:|---:|---:|']
    for change in increments:
        for row in change['repetitions']:
            lines.append(f'| {change["workload"]} | {change["before"]} → {change["after"]} | {row["repetition"]} | {row["meanDeltaMs"]:+.3f} | {row["p99DeltaMs"]:+.3f} |')
        counts = change['directions']
        lines += ['', choose(zh, (f'{change["workload"]}：Mean 改善 {counts["meanDeltaMs"]["lower"]}/3、退步 {counts["meanDeltaMs"]["higher"]}/3；P99 改善 {counts["p99DeltaMs"]["lower"]}/3、退步 {counts["p99DeltaMs"]["higher"]}/3。',
            f'{change["workload"]}: Mean improved {counts["meanDeltaMs"]["lower"]}/3, regressed {counts["meanDeltaMs"]["higher"]}/3; P99 improved {counts["p99DeltaMs"]["lower"]}/3, regressed {counts["p99DeltaMs"]["higher"]}/3.')), '']
    lines += [choose(zh, ('负数表示改善。相同 repetition 只是同一轮换次序里的描述性对照，不代表同时运行或统计显著。A 同时改变进度发布和结果查找；这两个小改动未单独消融，不能分配各自的收益。B 在 A 之上改变复制批次形成和轮末进展返回；其他改造顺序、跨机器和长期压测均 NOT RUN。不能因为局部下降就采用退步的全程结果。',
        'Negative means improvement. Matching repetition numbers are descriptive controls within a rotated sequence, not simultaneous execution or statistical significance. A changes publication and result lookup together; their individual contribution is not isolated. B changes replication batch formation and final-turn progress reporting on top of A. Other orders, multi-host and soak tests are NOT RUN. A local reduction cannot justify an E2E regression.')), '',
        '| Workload | Variant | Trial | Mean / P99 ms | TPS |', '|---|---|---:|---:|---:|']
    for row in summary['samples']:
        if row['kind'] != 'diagnostic':
            lines.append(f'| {row["kind"]} | {row["variant"]} | {row["repetition"]} | {shared.pair(row["issueLatency"])} | {row["tps"]:.1f} |')
    return lines + ['']


def position_lines(summary, stages, zh):
    lines = ['## '+choose(zh, ('分：1～12 逐项说明', 'Details: all twelve positions')), '']
    for number, (key, title, _) in enumerate(shared.STAGES, 1):
        rows = [stages[v][key] for v in VARIANTS]
        h, j = rows[-2:]
        gap = shared.gap(h['meanMs'], j['meanMs'] if j else None)
        lines += [f'### {number}. {shared.ZH[number-1] if zh else title}', '',
            '| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |',
            '|---:|---:|---:|---:|---:|', '| '+' | '.join(shared.pair(r) for r in rows)+f' | {gap} |', '',
            choose(zh, shared.WORK[number-1]), '', choose(zh, CAUSES[number]), '',
            choose(zh, ('**证据边界。** 上表是实测差额；下方子区间解释等待位置。源码能确认这些依赖，不等于证明它们独占解释 H/J 的全部差距。没有逐请求 CPU/暂停证据的剩余项仍为 UNKNOWN。',
                '**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.')), '',
            choose(zh, ('**下一步。** ', '**Next step.** ')) + choose(zh, NEXT[number]), '',
            choose(zh, ('**本轮已尝试。** ', '**Tried in this run.** ')) + choose(zh,
                ('A 减少逐条进度发布/查找成本，B 再做同轮复制合批；相邻版本差额如下。除第 5/9 项直接路径外，其他变化先视为到达节奏、批次与前序工作改变后的结果，不能声称改了未变的算法。',
                 'A reduces per-entry publication/lookup work; B adds same-turn replication batching. Adjacent differences follow. Outside direct position-5/9 paths, changes first indicate effects of arrival cadence, batches and preceding work, not a new algorithm in unchanged code.')), '',
            f'A − previous Mean: {shared.gap(rows[1]["meanMs"], rows[0]["meanMs"])}; B − A Mean: {shared.gap(h["meanMs"], rows[1]["meanMs"])}; B − A P99: {shared.gap(h["p99Ms"], rows[1]["p99Ms"])}.', '',
            f'[H source / 源码](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{shared.SOURCE_OWNERS[number-1]}) · [Measured intervals](pooled-stages.json) · `{key}`', '']
        if number == 9:
            lines += [choose(zh, ('[JRaft 1.4.1 官方源码：BallotBox.commitAt 的多数派授票与 onCommitted 通知]',
                                   '[JRaft 1.4.1 official source: quorum grants and onCommitted in BallotBox.commitAt]'))+
                      '(https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java)', '']
    return lines


def physical_lines(physical, zh):
    lines = ['### '+choose(zh, ('实际批次与持久化次数：是否真的减少工作',
                                'Realized batches and persistence: was work actually reduced?')), '',
        '| Workload | Variant | Leader append batches | Leader entries/batch | Three-node data forces | Metadata forces | Outbound replication messages |',
        '|---|---|---:|---:|---:|---:|---:|']
    for kind, cohort in physical['pooled'].items():
        for variant in VARIANTS:
            total = cohort[variant]['physicalTotal']
            leader, all_nodes = total['stableLeader'], total['threeNodes']
            batches, entries = leader['appendBatches'], leader['appendEntries']
            average = entries / batches if entries is not None and batches else None
            lines.append(f'| {kind} | {variant} | {shared.unknown(batches)} | {shared.unknown(average)} | '+
                ' | '.join(shared.unknown(all_nodes[key]) for key in
                           ('dataForces', 'metadataForces', 'outboundReplicationMessages'))+' |')
    return lines + ['', choose(zh, ('这是三个副本分别抓取的生产计数差值，抓取不是同一瞬间。每条请求分摊次数不是逐请求归因；Follower 在抓取外完成的尾部可能不计入，完整性与各副本值见原始表。复制消息包含请求、ACK 和心跳，不是网络包数量；日志批次数不是 fsync 次数。J 没有同口径原生计数，UNKNOWN 不是 0。',
        'These are production-counter deltas from three sequential node scrapes, not one atomic snapshot. Amortized counts are not per-request attribution; follower work outside snapshots may be omitted, with coverage/per-node values retained in raw evidence. Replication messages include requests, ACKs and heartbeats, not network packets. Append batches are not fsync counts. J lacks equivalent native counters: UNKNOWN is not zero.')), '',
        '[All physical counts and scrape qualification](physical-counters.json)', '']


def focused_children(children, paths, zh):
    rows = [
        ('admission.offerToBatchDrain', ('1.3v2 入队→共同出队 🧵', '1.3v2 Offer → common drain 🧵'), children),
        ('admission.batchDrainToReserved', ('1.4v2 出队→索引预留 🧠', '1.4v2 Drain → reservation 🧠'), children),
        ('phase9.beforeSend', ('9A 接纳→首次发送 🧵', '9A Admission → first send 🧵'), paths),
        ('phase8.outboundAndReceive', ('8.1 发出→对端入口 🌐', '8.1 Send → follower entry 🌐'), paths),
        ('phase8.followerQueue', ('8.2 对端等待开始存储 🧵', '8.2 Follower storage queue 🧵'), paths),
        ('phase8.followerPersistence', ('8.3 对端持久化 💾', '8.3 Follower persistence 💾'), paths),
        ('phase8.followerCompletion', ('8.4 对端落盘→回 ACK 🧵', '8.4 Follower durable → ACK 🧵'), paths),
        ('phase8.returnAndLeaderConsumption', ('8.5 ACK 回程与消费 🌐🧵', '8.5 ACK return and handling 🌐🧵'), paths),
        ('phase9.ackToDispatch', ('9C ACK→提交派发 🧵', '9C ACK → commit dispatch 🧵'), paths),
        ('phase12.queue', ('12.1 提交排队 🧵', '12.1 Commit queue 🧵'), children),
        ('phase12.persistence', ('12.2 提交执行/发布观察 💾🧵', '12.2 Commit execution/publication observation 💾🧵'), children),
        ('phase12.ownerPickup', ('12.3 Apply 前回执分界 🧵', '12.3 Pre-Apply callback boundary 🧵'), children),
        ('phase12.stateHandoff', ('12.4 进度发布→State 计算 🧵', '12.4 Published progress → State computation 🧵'), children),
    ]
    lines = ['### '+choose(zh, ('重点子段：旧版、A、B 与 J 并排', 'Focused children: previous, A, B and J side by side')), '',
        '| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms |',
        '|---|---:|---:|---:|---:|']
    for key, label, source in rows:
        values = []
        for variant in VARIANTS:
            item = source[variant].get(key)
            if source is paths and shared.complete_path_mean(paths, variant, key) is None:
                item = None
            values.append(shared.pair(item) if item else 'UNKNOWN/N/A')
        lines.append('| '+choose(zh, label)+' | '+' | '.join(values)+' |')
    return lines + ['', choose(zh, ('本表与后面的完整子表是同一批请求的重复视图，不能重复相加。缺少完整首 ACK 尝试身份的细项保持 UNKNOWN；H 专用细项在 J 侧为 N/A。',
        'These are repeated views of the same requests as the complete tables below; do not add them twice. Children lacking complete first-ACK attempt identity remain UNKNOWN; H-specific markers are N/A for J.')), '']


def mechanism(zh):
    text = lambda a, b: a if zh else b
    return '\n'.join(['flowchart LR',
        '  subgraph H["HyperRaft"]', '    direction TB',
        f'    H1["🧵 {text("接纳：与 ACK/回执共享协议线程", "Admission shares owner with ACKs/receipts")}"]',
        f'    H2["🧠 {text("本轮已有请求一起准备；窗口 1", "Prepare already-admitted turn entries; W1")}"]',
        f'    H3["🌐💾 {text("Follower 落盘并回 ACK", "Follower persists and ACKs")}"]',
        f'    H4["💾 {text("确认本地已持久化 + 多数派 → 提交位置持久化", "Confirm local durability + quorum → persist commit progress")}"]',
        f'    H5["🧮🧠 {text("顺序 Apply；原始进度快照；精确查找", "Sequential Apply; raw progress snapshot; exact lookup")}"]',
        f'    H6["🧵 {text("通知结果线程 → 清理 → 回业务结果", "Notify result worker → retire → business result")}"]',
        '    H1 --> H2 --> H3 --> H4 --> H5 --> H6', '  end',
        '  subgraph J["JRaft 1.4.1"]', '    direction TB',
        f'    J1["🧵 {text("Apply 消费者攒批 → 日志管理器入口", "Apply consumer batches → log-manager entry")}"]',
        f'    J2["🧠 {text("内存日志供复制器；磁盘消费者独立推进", "Memory logs feed replicators; disk consumer progresses separately")}"]',
        f'    J3["🌐💾 {text("Follower 落盘并回 ACK", "Follower persists and ACKs")}"]',
        f'    J4["🧠 {text("持久化多数派 → 通知 FSM", "Durable quorum → notify FSM")}"]',
        f'    J5["🧮 {text("顺序 Apply → 当前适配器完成 Future", "Sequential Apply → adapter completes Future")}"]',
        '    J1 --> J2 --> J3 --> J4 --> J5', '  end', '  H ~~~ J', ''])


def delivery_lines(barriers, waits, zh):
    lines = ['### '+choose(zh, ('第 5 项：保留细分，观察成本是否转移', 'Position 5: retained detail reveals shifted costs')), '',
        '| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |', '|---|---:|---:|---:|---|']
    for key, labels in zip(PARTS, BARRIER_LABELS):
        lines.append('| '+choose(zh, labels)+' | '+' | '.join(shared.pair(barriers[v][key]) for v in VARIANTS[:-1])+' | N/A |')
    lines += ['', choose(zh, ('六段逐请求闭合到 5，P99 不相加。5.N2 可含进度发布和暂停，5.N3 从通知调用开始计时，包含调用与线程接手；5.N5 可含其他清理和先前回调，不是纯排队。J 无 H 专用门槛，所以 N/A 不是 0。原始冷首笔 5.1～5.6 和更细区间继续保留。',
        'The six parts close exactly to 5 per request; P99 values do not add. 5.N2 can include publication/pauses; 5.N3 starts at notification invocation and includes that call plus worker handoff; 5.N5 can include other cleanup and earlier callbacks. J lacks H-specific barriers: N/A is not zero. Original cold 5.1–5.6 and deeper operations remain below.')), '',
        '| Exclusive child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |', '|---|---:|---:|---:|']
    labels = {
        'notificationLaterApply': ('通知前：后续完整 Apply', 'Before notice: later complete Apply'),
        'notificationPriorNotices': ('通知前：前面通知调用', 'Before notice: prior notifications'),
        'notificationRemaining': ('通知前：剩余，含进度发布/探针/暂停', 'Before notice: remainder including publication/probes/pauses'),
        'decisionOtherRetirement': ('通知到决定：其他清理', 'Notice to decision: other cleanup'),
        'decisionPriorCallbacks': ('通知到决定：先前回调', 'Notice to decision: prior callbacks'),
        'decisionWaitRemaining': ('通知到决定：未归因剩余', 'Notice to decision: unattributed remainder'),
        'ownRetirement': ('本收条：七个清理操作', 'Own receipt: seven cleanup operations'),
        'decisionRemaining': ('本收条：决定与操作间剩余', 'Own receipt: decision/inter-operation remainder'),
        'otherRetirement': ('派发前：其他清理', 'Before delivery: other cleanup'),
        'priorCallbacksExcludingRetirement': ('派发前：前面回调扣除嵌套清理', 'Before delivery: prior callbacks excluding nested cleanup'),
        'dispatchRemaining': ('派发前：未归因剩余', 'Before delivery: unattributed remainder'),
    }
    for key, label in labels.items():
        lines.append('| '+choose(zh, label)+' | '+' | '.join(shared.pair(waits[v]['parts'][key]) for v in VARIANTS[:-1])+' |')
    return lines + ['', '[Full correlated barrier evidence](delivery-barriers.json) · [Exclusive work partitions](delivery-wait-detail.json)', '']


def require_analysis_inputs(summary, analysis):
    from normal_path_optimization import require_analysis_digests
    require_analysis_digests(analysis, summary)


def report(root, cold_file, output):
    from normal_path_optimization import require_steady_terminal, validate_cold, validation_stamp
    require_steady_terminal(root)
    summary, cold = shared.read(root/'summary.json'), shared.read(cold_file)
    # New experiment pins, native/binary qualification and raw manifests must
    # match. An old experiment with the same matrix shape is not this experiment.
    with tempfile.TemporaryDirectory(prefix='hyperraft-path-report-cold-') as directory:
        observed_cold = validate_cold(root.parent/'cold', Path(directory))
    if observed_cold != cold:
        raise ValueError('cold summary differs from independently revalidated raw input')
    require_analysis_inputs(summary, cold_file.parent)
    paths = shared.read(cold_file.parent/'pipeline-paths.json')
    deep = shared.read(cold_file.parent/'pipeline-deep-summary.json')
    barriers = shared.read(cold_file.parent/'delivery-barriers.json')
    stages, fixed, children = shared.populations(root, summary, VARIANTS, CHECKPOINTS)
    output.mkdir(parents=True, exist_ok=True)
    shared.evidence_bundle(root, cold_file, output, summary, cold, validation_stamp)
    evidence = output/'evidence.md'
    evidence.write_text(evidence.read_text().replace('63 sustained', '36 sustained')
        .replace('63 组持续', '36 组持续')
        .replace('normal_structural_review.py', 'normal_path_optimization_report.py')
        .replace('The workflow conclusion is not asserted here while this report is generated inside that workflow.',
                 'This report is generated offline from preserved raw evidence and does not infer the workflow conclusion.')
        .replace('报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。',
                 '本报告离线读取已保留原始记录，不从报告生成成功推断整个 Actions 工作流成功。'))
    pooled, waits = {}, {}
    for variant in VARIANTS[:-1]:
        cohorts = barriers[variant]
        if len(cohorts) != 3 or any(c['status'] != 'PASS' or c['count'] != 2048 for c in cohorts):
            raise ValueError('incomplete position-5 cohorts')
        pooled[variant] = {key: shared.distribution([row['partsNanos'][key] for c in cohorts for row in c['rows']]) for key in PARTS}
        cases = [c for c in summary['samples'] if c['variant'] == variant and c['kind'] == 'diagnostic']
        details = [wait_analysis(root/c['folder'], b) for c, b in zip(cases, cohorts)]
        waits[variant] = dict(cases=details, parts={key: shared.distribution([row['partsNanos'][key] for d in details for row in d['rows']]) for key in details[0]['parts']})
    increments = [shared.trial_increment_summary(summary, a, b, kind) for a, b in zip(VARIANTS[:2], VARIANTS[1:3]) for kind in shared.KINDS[:2]]
    result, identity = acceptance(fixed), provenance(summary['sources']['r5']['commit'])
    physical = physical_extract(root)
    # The extractor's physical counters are reusable; old delivery-only scope prose is not.
    physical['scope']['delivery'] = 'Path optimization: A removes State overhead; B coalesces same-turn sends. Changed batches/cadence can affect counters; exclusive causal shares remain UNKNOWN.'
    physical['scope']['allocation'] = 'Whole-process heap allocation only; per-method and direct/native allocation remain UNKNOWN.'
    for name, value in [('pooled-stages', stages), ('pooled-fixed', fixed), ('pooled-children', children), ('pooled-delivery', pooled), ('delivery-barriers', barriers), ('delivery-wait-detail', waits), ('stage-increments', increments), ('acceptance', result), ('report-source', identity), ('physical-counters', physical)]:
        (output/(name+'.json')).write_text(json.dumps(value, indent=2)+'\n')
    for language, zh in [('zh-CN', True), ('en', False)]:
        shared.resource_overview(output, language, stages)
        chart = output/f'overview.{language}.svg'
        chart.write_text(chart.read_text().replace('S5 融合任务', '已有融合任务').replace('S5 fused work', 'Existing fused work'))
        (output/f'flow.{language}.mmd').write_text(shared.flow(stages, zh))
        (output/f'mechanism.{language}.mmd').write_text(mechanism(zh))
        lines = overview(summary, fixed, result, identity, zh)
        lines += shared.resource_lines(stages, language, zh)
        lines += [choose(zh, ('诊断全程（含观察成本）：', 'Diagnostic E2E (including observer cost):')), '', '| Variant | Mean / P99 ms |', '|---|---:|']
        lines += [f'| {v} | {shared.pair(stages[v]["e2e"])} |' for v in VARIANTS]
        lines += ['', choose(zh, ('不能将上面诊断数字直接和无阶段探针的延迟相减来估算某个优化。图中最小叶子只是最小已观察操作，仍可能含内部等待；没有逐请求 CPU 证据就不能把墙钟称作 CPU。',
            'Do not subtract diagnostic and agent-free latency to estimate an optimization. The smallest leaf is only the smallest observed operation and can contain internal waiting; wall time is not CPU without request-aligned CPU evidence.')), '']
        lines += experiment_lines(summary, increments, zh)
        lines += physical_lines(physical, zh)
        lines += ['## '+choose(zh, ('为什么会等：两边怎样推进', 'Why requests wait: how each side progresses')), '', '```mermaid', mechanism(zh).rstrip(), '```', '',
            f'[Mermaid](mechanism.{language}.mmd)', '', choose(zh, ('这张图只表达源码确认的依赖；内部各箭头没有独立测量就不标假耗时。上面的带数值流程图和下面子表才是测量。提交/Apply/任期/持久化条件均保留；没有把结果提前到持久化前。',
                'This diagram shows source-confirmed dependencies; unmeasured internal arrows are not assigned invented durations. Timed flow/child tables carry the measurements. Commit, Apply, term and durability requirements remain; results are not returned before durability.')), '']
        lines += position_lines(summary, stages, zh)
        lines += [choose(zh, ('**复制准备探针边界。** B 的 prepareAppend 在接纳时刻可以故意返回空发送计划，等本轮结束再组批。因此 PREPARE 的无 offer/原因标签只反映那一刻的状态，不能直接当“窗口堵塞时间”。本报告不使用这些计数独占归因；实际发送仍用 TRACK/SENT/传输发布关联，第 8/9 项边界未改变。',
            '**Replication-preparation marker boundary.** B may deliberately return an empty send plan from prepareAppend during admission and form the batch at turn end. A PREPARE no-offer/reason label therefore describes only that instant, not measured window-blocking time. This report does not use those counts for exclusive attribution. Actual sends remain correlated through TRACK/SENT/transport publication; position-8/9 boundaries are unchanged.')), '']
        lines += focused_children(children, paths, zh)
        lines += shared.children_lines(children, paths, deep, zh, VARIANTS)
        lines += delivery_lines(pooled, waits, zh)
        lines += shared.cold_lines(cold, zh)
        lines += ['', choose(zh, ('## 实施与采用边界', '## Implementation and adoption boundary')), '',
            choose(zh, ('本轮只检验 A 的 State 附带成本和 B 的同轮复制合批，不把内存前缀复制、主动通知、磁盘自主消费等旧能力当作新增收益。单独调窗口、扩大预算、换网络协议、去掉本地持久化条件均未在本轮实施。前面只有测得改善的场景才能称为收益；退步按负载/分位记录，不永久排除整个机制。更多专机、多机及低负载公平性测量为 NOT RUN。',
                'This run isolates A’s ancillary State work and B’s same-turn replication on top; accepted-memory replication, active notification and autonomous disk consumption are existing capabilities. Window tuning, larger budgets, transport replacement and removing leader-local durability were not implemented here. Only observed improvements count as benefits; regressions retain workload/percentile scope rather than disproving an entire mechanism. Dedicated, multi-host and further low-load fairness measurements are NOT RUN.')), '',
            '[Physical counters](physical-counters.json) · [Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)', '']
        (output/f'README.{language}.md').write_text('\n'.join(lines))
    shared.check_local_links(output)
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('measurement', 'cold-summary', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    arguments = parser.parse_args()
    print(json.dumps(report(arguments.measurement, arguments.cold_summary, arguments.output), indent=2))
