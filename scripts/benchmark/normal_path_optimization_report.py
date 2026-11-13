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
    ('5.N6 派发→调用方收到结果 🧵🧠', '5.N6 Delivery → caller completion 🧵🧠'),
)

# These describe dependencies, not a claim that the current candidate is faster.
CAUSES = dict(enumerate(shared.CAUSES, 1))
CAUSES[7] = tuple(text.replace('最终兼容融合', '已有兼容融合') for text in CAUSES[7])
CAUSES.update({
    1: (
        '已确认的机制：请求已经入队，但必须等负责 Raft 的线程轮到接纳它。这个线程还要收存储回执、处理 ACK、检查提交和准备复制。H 的磁盘消费者已经能独立往下写，下一批接纳也不必等上一批落盘；剩余共享点是接纳、ACK 和存储回执仍由同一个协议线程处理，不能再用“只准一个 APPEND”解释现在的慢。J 的接纳消费者、磁盘消费者和复制器分别推进；它也有排队和锁。J 在进入日志管理器时结束计时，H 在预留索引后结束，所以全部差额不能归给这一个线程。本轮没有改准入队列或扩大每轮处理限额。复制合批是否减少后续 ACK 工作、让接纳更及时，需要数据验证；Leader 存储批次和回执是否减少，则要另看实际计数。',
        'Confirmed mechanism: an enqueued request waits for the Raft owner to take its admission opportunity. That owner also collects storage receipts, handles ACKs, checks commits and prepares replication. H disk consumption already progresses independently, and admission need not wait for the preceding batch to persist. Admission, ACK handling and storage receipts still share one protocol owner; a single-APPEND restriction is no longer the explanation. J progresses admission, disk consumption and replication separately, with its own queues and locks. J ends this span at log-manager entry while H ends after index reservation, so the entire gap cannot be assigned to owner work. This change does not replace admission or increase its per-turn limits. Whether replication batching reduces later ACK work and improves admission needs measurement; any reduction in leader storage batches or receipts needs separate counter evidence.'),
    5: (
        '已确认的机制：两边都返回真实账户结果。H 每条 Apply 后通知结果线程，再清理收条和派发；J 的本次适配器在 FSM 回调中完成 Future。H 原先每条进度发布都把时间转成字符串，再由管理 DTO 解析回来；本轮只保存原始时间，把展示转换放到读取管理状态时。发布仍发生在逐条通知之前。精确结果查找也不再对整段 payload 反复计算哈希，但仍核对完整条目。减少了哪些代码工作可以确认；它们在各段墙钟差额中的独占占比仍 UNKNOWN。',
        'Confirmed mechanism: both return real account results. H notifies a result worker after each Apply, then retires receipts and dispatches; this J adapter completes its Future from the FSM callback. H previously formatted a timestamp for each progress publication and parsed it again in its administrative DTO. The change retains raw time and projects display values when management state is read, still publishing before each notification. Exact result lookup also avoids repeatedly hashing the entire payload while preserving full-entry equality. Removed code work is confirmed; its exclusive share of wall-time gaps is UNKNOWN.'),
    8: (
        '已确认的机制：这段包含传输、Follower 排队和写盘，以及 ACK 回来后被 Leader 处理的时间。J 也要等对端持久化回复；两边都不是“发出即成功”。窗口按对端分别维护，每个对端窗口为 1：前一批还占着窗口时，后一批不能发给这个对端，ACK 到达也要被处理后才可能释放窗口。对端窗口可用且满足其他发送条件时，旧 H 可能在本轮第一小批接纳后发送；同轮后来接纳的请求不能加入已经发出的那一批。本版等这一轮接纳结束，再从已接纳的连续日志中取一批。每个对端每次仍最多 32 条/49,152 字节，多出的条目留待后续发送。若实际批次变大，每条请求分摊的落盘和 ACK 次数才可能下降。首份成功 ACK 来自哪个对端、其 8.1～8.5 如何组成，见子表；J 没有同口径全部子探针，缺项为 UNKNOWN，不能归结为网络协议本身慢。',
        'Confirmed mechanism: this span includes transport, follower queueing and disk persistence, ACK return and leader handling. J also waits for durable follower replies; neither succeeds merely on send. Each peer has its own W1 window. While an earlier batch occupies that slot, the next batch cannot be sent to that peer; a returned ACK must still be processed before it can release the slot. When the peer window and other send conditions allowed it, old H could send after the first small admission in a turn. Later admissions in that turn could not join the batch already sent. The new version waits for the bounded admission turn to end, then selects a batch from the contiguous accepted log. Each peer send remains limited to 32 entries/49,152 bytes; additional entries await later sends. Only if realized batches grow can disk/ACK operations per request fall. First-successful-ACK identity and 8.1–8.5 details are below. J lacks equivalent fine markers, so absent children remain UNKNOWN rather than proof of a slower transport protocol.'),
    9: (
        '先分清三件事：9A 是接纳后到首次发送；9B 是首次发送到 Leader 观察到首份成功 ACK；9C 是这份 ACK 到提交任务派发。首份 ACK 不保证所需的持久化条件已经满足，因此 9C 还可能包含等待本地持久化、检查多数派条件和等待提交队列容量，不能全部解释为派发线程慢。本轮复制合批可能先让首批多等本轮剩余时间，再让后批少等一个网络/写盘往返，必须看整个 9 和全程。轮末真实发送会返回“有进展”，防止调度器误以为没工作而休眠；窗口满时仍返回没进展，避免空转。H 和 J 都可以用已接纳内存日志复制，但 H 保留 Leader 本地持久化加多数派的条件；J 三副本中可由两个持久化 Follower 组成多数派。本轮不放松这个差异。各条件占多少差额，只凭父项无法唯一确认。',
        'Separate three waits: 9A runs from admission to first send; 9B ends when the leader observes the first successful ACK; 9C runs from that ACK to commit dispatch. The first ACK does not guarantee that every required durability condition is satisfied. Thus 9C can still include local persistence, quorum checks and waiting for commit-queue capacity, not just dispatcher delay. Same-turn batching may make the first entry wait for the remainder of this bounded turn while saving a later entry another network/disk round trip; evaluate all of 9 and E2E. A final-turn send now reports actual progress so the dispatcher does not park after productive work; a full window still reports no work to avoid spinning. H and J replicate accepted memory logs, but H preserves leader-local durability plus quorum; J can form a three-node majority from two durable followers. This experiment does not weaken that difference. The parent interval cannot uniquely identify each condition’s causal share.'),
    12: (
        '这里是已决定派发提交、但状态机还没开始这笔业务。H 要等提交持久化，再等状态机工作线程处理到这条；J 等自己的状态机（FSM）被通知并处理到这条，没有 H 的独立提交位置落盘任务。状态机顺序执行：前一条做完业务，还要发布进度、查找并通知结果，后一条才能继续。本轮减少这些逐条执行的附带工作，意图缩短排在后面请求的 12.4。正在运行的状态机可以先于协议线程收取回执看见已持久化进度，因此不能说每条都在等那个回执。12.1～12.4 用来分清：任务还没开始写盘、正在持久化、持久化后到回执标记，以及状态机开始业务前的剩余等待。晚到回执如何计入，以下方子表的实际顺序为准。',
        'Commit is dispatched but this business operation has not started. H waits for durable commit progress and for the state-machine worker to reach the entry; J waits for its own state machine (FSM) notification and preceding entries, without H’s separate commit-index persistence task. State execution is sequential: after an earlier operation it still publishes progress, finds its result and notifies it before moving on. Removing repeated ancillary work targets later entries’ 12.4. A running state machine may observe durable progress before the owner collects its receipt, so that callback is not every request’s prerequisite. Children 12.1–12.4 distinguish waiting for storage to start, persistence, the interval to the receipt marker and remaining delay before business execution. Late receipts are accounted for according to the observed order in the child tables.'),
})
NEXT = dict(enumerate(shared.NEXT, 1))
NEXT.update({
    1: ('如果主要时间仍在队列里，就沿同一请求的时间线查清：协议线程当时在处理哪些 ACK、哪些存储回执，还是没有运行。如果主要时间在取出请求之后，就分别看索引预留、请求绑定和探针记录。确认是每轮处理限额导致停下、且仍有可做工作后，再试改限额，并检查其他 Group 是否被拖慢。',
        'If most time remains in the queue, follow the same request timeline: which ACKs or storage receipts was the owner processing, or was it not running? If most time follows dequeue, inspect index reservation, request binding and probe recording separately. Change a per-turn limit only after confirming that it stopped progress while useful work remained, then check whether other Groups are delayed.'),
    5: ('对照 5.N2 和 12.4、无探针 CPU/分配；若没改善，继续对发布、结果查找、通知调用分别取完整调用 CPU/分配证据。不能将业务回调塞回 State 线程或提前到 Apply 前。',
        'Compare 5.N2, 12.4 and agent-free CPU/allocation. If they do not improve, measure full-call CPU/allocation for publication, lookup and notification separately. Keep callbacks off State and never notify success before Apply.'),
    8: ('先沿首份成功 ACK 对应的对端和发送尝试看子表。如果主要时间在对端排队，就查前面还有哪些存储任务；如果在落盘，就看实际 force 次数和服务时间；如果在 ACK 已返回之后，就查 Leader 入队和处理等待。缺少对应身份的请求保留 UNKNOWN，不用所有 Follower 的平均值代替。每次只验证其中一个位置，并检查全程和 P99。',
        'Follow the peer and send attempt that produced the first successful ACK. If follower queueing dominates, identify the preceding storage tasks. If persistence dominates, inspect actual force counts and service time. If time remains after ACK return, inspect leader admission and handling waits. Retain UNKNOWN when identity is missing; averages across all followers cannot replace this path. Validate one location at a time against E2E and P99.'),
    9: ('先单独修正工作记账：把外层已完成的首批接纳计入这一轮的进展/退出判断，让队列仍有可接纳请求时有机会进入下一轮；保留 250µs、最多 4 轮、ACK/回执配额、容量和控制屏障，并验证 Group 公平性。新增从 ReplicaAgent 真实入口执行的测试，不能只手动调用两次接纳。RPC 仍最多 32 条，首批已满时不能期待合成 64 条；先验证第二批是否更早接纳，再看 9A 和全程。PREPARE 空计划可能只是故意延后，不是窗口堵塞证据。9B 按第 8 项查首 ACK 路径；9C 对齐本地持久化、所需投票到齐、提交队列可用和实际派发时刻，找出最后一个未满足的条件。',
        'First fix the work accounting: include the outer loop’s completed initial admission in turn progress/exit decisions so eligible queued requests can reach the next round. Retain 250µs, at most four rounds, ACK/receipt quotas, capacity and control barriers; check Group fairness. Test through the real ReplicaAgent entry, not only two manual admissions. An RPC remains limited to 32 entries; an already-full first batch cannot become a 64-entry RPC. Verify earlier second-batch admission before judging 9A and E2E. An empty PREPARE plan may be deliberate deferral, not window blocking. Analyze 9B through the first-ACK path. For 9C align local durability, required votes, commit capacity and actual dispatch to find the last unmet condition.'),
    10: ('关联队列里的 APPEND/COMMIT 实际批次，检查同轮复制是否使提交更早到达、却堆在旧存储任务后面。只合并相邻兼容任务，不越过任期、快照或独占屏障；同时验证全程，不能只转移等待。',
         'Correlate realized APPEND/COMMIT batches to see whether same-turn replication submits commits sooner only to queue behind old work. Merge only adjacent compatible tasks, retain term/snapshot/exclusive barriers and judge E2E rather than shifted waits.'),
    12: ('先用 12.1～12.4 定位等待。提交任务还没开始时，查它前面的存储任务；持久化本身长时，查实际写入与 force；持久化后仍没开始业务时，查状态机正在处理的前序条目，以及逐条发布进度和通知结果的工作。回执若晚于业务开始，就不能把它当成这笔请求仍在等待的条件。分别验证，保持状态机只读取已强制持久化的提交进度。',
         'Use 12.1–12.4 to locate the wait. Before commit storage starts, identify preceding storage tasks. During persistence, inspect actual writes and forces. After durability, identify preceding State entries and their per-entry progress publication and result notification. A receipt arriving after business execution starts was not a prerequisite wait for that request. Test these locations separately while allowing State to read only forced durable commit progress.'),
})


def choose(zh, pair):
    return pair[0 if zh else 1]


def localize_shared_labels(lines, zh):
    """Translate inherited display labels without modifying raw rows or keys."""
    if not zh:
        return lines
    headers = {
        'Variant': '版本',
        'H before Mean / P99 ms': 'H 旧版 Mean / P99 ms',
        'H final Mean / P99 ms': 'H 最终版 Mean / P99 ms',
        'Entries': '条目数',
        'Durable append batches': '已持久化日志批次',
        'Mean entries/batch': '平均条目/批',
        'Apply before owner callback / requests': 'Apply 早于协议线程回执 / 请求数',
        'Apply before durable marker / requests': 'Apply 早于持久化标记 / 请求数',
        'Unknown first-ACK attempt / requests': '首 ACK 尝试身份未知 / 请求数',
        'Sent before marker / requests': '发送早于持久化标记 / 请求数',
        'Post-marker Mean / P99 ms': '持久化标记之后 Mean / P99 ms',
        'Observed partition': '已观察工作分区',
        'Profile': '探针配置',
        'Engine': '引擎',
        'Trial': '轮次',
        'E2E ms': '全程 ms',
        'Child / 起止与资源': '子区间 / 起止与资源',
        'Wall ms': '墙钟耗时 ms',
        'Exclusive observed methods (ms)': '方法自身观察耗时（扣除已观察子调用，ms）',
        'Admission alternative view': '准入的另一种分区视图',
        'Child': '子区间',
        'Operation': '操作',
    }
    links = {
        '[Mermaid source]': '[Mermaid 源码]',
        '[Complete partition definitions and all checkpoints]': '[完整分区定义与全部改造阶段]',
    }
    translated = []
    for index, line in enumerate(lines):
        if line.startswith('|') and index + 1 < len(lines) and lines[index + 1].startswith('|---'):
            line = '| ' + ' | '.join(headers.get(cell.strip(), cell.strip())
                                    for cell in line.split('|')[1:-1]) + ' |'
        elif line.startswith('| Observer marker lag (not additive) |'):
            line = line.replace('Observer marker lag (not additive)', '观察标记偏移（不可重复相加）', 1)
        for original, label in links.items():
            if line.startswith(original):
                line = label + line[len(original):]
        translated.append(line)
    return translated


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
    chinese_status = {'PASS': '已达到（PASS）', 'NOT_MET': '尚未达到（NOT_MET）'}
    lines = [choose(zh, ('# 写入路径优化：整体与逐步骤对照', '# Write-path optimization: overview and detailed comparison')), '',
        choose(zh, ('**2 倍目标：' + chinese_status.get(result['status'], result['status']) + '。** 同并发下 H 全程 Mean ≤ J 的一半，且 P99 ≤ J。下面逐个负载判定，不用诊断探针成绩代替无阶段探针对照。',
                    '**2× target: ' + result['status'] + '.** At matched concurrency, H E2E Mean must be at most half of J and P99 no higher. Each workload is evaluated separately using agent-free controls, not diagnostic timings.')), '',
        choose(zh, ('旧版 → A 减少逐条 State 成本 → B 再加同轮复制合批；J 为同轮 JRaft 1.4.1。旧报告保留，本报告结论只来自本次矩阵。',
                    'Previous → A lowers per-entry State cost → B adds same-turn replication batching; J is matched JRaft 1.4.1. Prior reports are preserved; current conclusions use this matrix alone.')), '',
        f'[Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]}) · '+choose(zh,
            ('[证据](evidence.md) · [源码身份](report-source.json) · [验收判定](acceptance.json)',
             '[Evidence](evidence.md) · [Source identity](report-source.json) · [Acceptance](acceptance.json)')), '',
        choose(zh, (f'生成报告时的 HEAD：`{identity["reportHead"]}`；实测最终源码：`{summary["sources"]["r5"]["commit"]}`；当前生产代码和构建配置是否一致：`{identity["currentProductionMatches"]}`。',
                    f'Report HEAD: `{identity["reportHead"]}`; measured final source: `{summary["sources"]["r5"]["commit"]}`; current production/build match: `{identity["currentProductionMatches"]}`.')), '',
        choose(zh, ('| 改造阶段 | 源码版本 |', '| Checkpoint | Source |')), '|---|---|']
    for key, value in summary['sources'].items():
        lines.append(f'| {key} | `{value["commit"]}` |')
    lines += ['', choose(zh, ('1 Group、3 副本同 JVM；共享 GitHub Actions 主机；相同账户业务和真实 Apply 结果；并发 64、窗口 1、32 条/批、49,152 bytes/RPC，J 的 applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。每格重复 3 次并轮换顺序。复制传输为 H Aeron 与 J Bolt/TCP，不能把本机结果当跨机 RTT 或生产容量。',
        'One Group, three replicas in one JVM on a shared GitHub Actions runner; identical account business and actual Apply results; concurrency 64, W1, batch32, 49,152 bytes/RPC; J applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. Three rotated repetitions per cell. H uses Aeron and J Bolt/TCP; same-host results are not multi-host RTT or production capacity.')), '',
        '## ' + choose(zh, ('总：无阶段探针的全程和资源', 'Overview: agent-free E2E and resources')), '',
        choose(zh, ('每负载合并 3×4096 条原始请求后重新计算分位数；不是平均三个 P99。512 条预热在同 JVM 的独立 fleet，计时 fleet 重建；history 在计时前追加 4096 条历史。没有 Java agent/阶段探针，但生产物理计数开启。CPU/堆分配来自整个 JVM，含驱动、三副本和后台线程；不含直接/native/mmap 分配。它们不是步骤 CPU，也不能证明 zero GC。',
            'Quantiles are recomputed from 3×4096 raw requests per workload, not averaged P99 values. A separate fleet in the same JVM performs 512 warmup requests; the measured fleet is rebuilt, with 4096 prior operations for history. No Java agent or stage probes, but production physical counters remain enabled. CPU/heap allocation cover the whole JVM, including driver, three replicas and background threads; direct/native/mmap allocation is excluded. These are not per-stage CPU or zero-GC proof.')), '']
    for kind, cohort in fixed.items():
        lines += [choose(zh, ('| 负载 | 版本 | Mean / P99 / P99.9 ms | TPS | CPU ms/请求 | 堆分配 KiB/请求 | GC 次数 / ms |',
                             '| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |')),
                  '|---|---|---:|---:|---:|---:|---:|']
        for variant, labels in zip(VARIANTS, LABELS):
            v = cohort[variant]
            lines.append(f'| {kind} | {variant}: {choose(zh, labels)} | {shared.pair(v["latency"])} / {v["latency"]["p999Ms"]:.3f} | {v["tps"]:.1f} | {shared.unknown(v["cpuMsPerRequest"])} | {shared.unknown(v["allocatedKiBPerRequest"])} | {shared.unknown(v["gcCount"])} / {shared.unknown(v["gcMillis"])} |')
        h, old, j = (cohort[v]['latency'] for v in ('H_AFTER', 'H_BEFORE', 'JRAFT'))
        gate = result['populations'][kind]
        status_label = chinese_status.get(gate['status'], gate['status']) if zh else gate['status']
        lines += ['', f'**{kind}: {status_label}** — H/J Mean {gate["meanRatio"]:.3f}×; P99 {gate["p99Ratio"]:.3f}×. '+choose(zh, ('Mean 目标', 'Mean target'))+f' ≤ {gate["targetMeanMs"]:.3f} ms; P99 ≤ {gate["targetP99Ms"]:.3f} ms.', '',
            choose(zh, ('B 对旧版', 'B versus previous'))+f': Mean {shared.gap(h["meanMs"], old["meanMs"])}; P99 {shared.gap(h["p99Ms"], old["p99Ms"])}. '+choose(zh, ('B 对 J', 'B versus J'))+f': Mean {shared.gap(h["meanMs"], j["meanMs"])}; P99 {shared.gap(h["p99Ms"], j["p99Ms"])}.', '']
    return lines


def experiment_lines(summary, increments, zh):
    lines = ['## '+choose(zh, ('分阶段收益与退步', 'Incremental gains and regressions')), '']
    for change in increments:
        lines += [choose(zh, ('| 负载 | 改动 | 轮次 | Mean 差额 ms | P99 差额 ms |',
                             '| Workload | Change | Trial | Mean delta ms | P99 delta ms |')), '|---|---|---:|---:|---:|']
        for row in change['repetitions']:
            lines.append(f'| {change["workload"]} | {change["before"]} → {change["after"]} | {row["repetition"]} | {row["meanDeltaMs"]:+.3f} | {row["p99DeltaMs"]:+.3f} |')
        counts = change['directions']
        lines += ['', choose(zh, (f'{change["workload"]}：Mean 改善 {counts["meanDeltaMs"]["lower"]}/3、退步 {counts["meanDeltaMs"]["higher"]}/3；P99 改善 {counts["p99DeltaMs"]["lower"]}/3、退步 {counts["p99DeltaMs"]["higher"]}/3。',
            f'{change["workload"]}: Mean improved {counts["meanDeltaMs"]["lower"]}/3, regressed {counts["meanDeltaMs"]["higher"]}/3; P99 improved {counts["p99DeltaMs"]["lower"]}/3, regressed {counts["p99DeltaMs"]["higher"]}/3.')), '']
    lines += [choose(zh, ('负数表示改善。相同 repetition 只是同一轮换次序里的描述性对照，不代表同时运行或统计显著。A 同时改变进度发布和结果查找；这两个小改动未单独消融，不能分配各自的收益。B 在 A 之上改变复制批次形成和轮末进展返回；其他改造顺序、跨机器和长期压测均 NOT RUN。不能因为局部下降就采用退步的全程结果。',
        'Negative means improvement. Matching repetition numbers are descriptive controls within a rotated sequence, not simultaneous execution or statistical significance. A changes publication and result lookup together; their individual contribution is not isolated. B changes replication batch formation and final-turn progress reporting on top of A. Other orders, multi-host and soak tests are NOT RUN. A local reduction cannot justify an E2E regression.')), '',
        choose(zh, ('| 负载 | 版本 | 轮次 | Mean / P99 ms | TPS |',
                    '| Workload | Variant | Trial | Mean / P99 ms | TPS |')), '|---|---|---:|---:|---:|']
    for row in summary['samples']:
        if row['kind'] != 'diagnostic':
            lines.append(f'| {row["kind"]} | {row["variant"]} | {row["repetition"]} | {shared.pair(row["issueLatency"])} | {row["tps"]:.1f} |')
    return lines + ['']


def adoption_lines(fixed, zh):
    """State adoption limits from the existing fixed-work populations only."""
    lines = ['### '+choose(zh, ('本次是否值得采用', 'Does this candidate merit adoption?')), '',
        choose(zh, ('这是实验分支候选。CI 通过只说明对应检查通过，不能代替性能采用判断。',
                    'This is an experimental branch candidate. Passing CI does not establish performance adoption.')), '']
    for kind, values in fixed.items():
        old, a, b = (values[v] for v in VARIANTS[:3])
        lines += [choose(zh, (
            f'**{kind}，A：** 堆分配 {shared.unknown(old["allocatedKiBPerRequest"])}→{shared.unknown(a["allocatedKiBPerRequest"])} KiB/请求；全程 Mean 差额 {shared.gap(a["latency"]["meanMs"], old["latency"]["meanMs"])}，P99 差额 {shared.gap(a["latency"]["p99Ms"], old["latency"]["p99Ms"])}。',
            f'**{kind}, A:** heap allocation {shared.unknown(old["allocatedKiBPerRequest"])}→{shared.unknown(a["allocatedKiBPerRequest"])} KiB/request; E2E Mean delta {shared.gap(a["latency"]["meanMs"], old["latency"]["meanMs"])}; P99 delta {shared.gap(a["latency"]["p99Ms"], old["latency"]["p99Ms"])}.')), '',
            choose(zh, (
            f'**{kind}，B 相对 A：** 全程 Mean 差额 {shared.gap(b["latency"]["meanMs"], a["latency"]["meanMs"])}，P99 差额 {shared.gap(b["latency"]["p99Ms"], a["latency"]["p99Ms"])}；CPU {shared.unknown(a["cpuMsPerRequest"])}→{shared.unknown(b["cpuMsPerRequest"])} ms/请求。',
            f'**{kind}, B versus A:** E2E Mean delta {shared.gap(b["latency"]["meanMs"], a["latency"]["meanMs"])}; P99 delta {shared.gap(b["latency"]["p99Ms"], a["latency"]["p99Ms"])}; CPU {shared.unknown(a["cpuMsPerRequest"])}→{shared.unknown(b["cpuMsPerRequest"])} ms/request.')), '']
    all_regress = all(values['H_AFTER']['latency']['meanMs'] > values['H_S1']['latency']['meanMs']
        and values['H_AFTER']['latency']['p99Ms'] > values['H_S1']['latency']['p99Ms']
        and values['H_AFTER']['cpuMsPerRequest'] is not None
        and values['H_S1']['cpuMsPerRequest'] is not None
        and values['H_AFTER']['cpuMsPerRequest'] > values['H_S1']['cpuMsPerRequest']
        for values in fixed.values())
    if all_regress:
        lines += [choose(zh, ('**B/R5 未获性能采用资格：两个负载的 Mean、P99 和 CPU 都比 A 退步，不建议作为性能优化推广。** 保留实验记录、当前候选及分阶段源码版本用于复现；本报告不会静默回滚代码。',
            '**B/R5 does not qualify for performance adoption: Mean, P99 and CPU regress versus A in both workloads. Do not promote it as a performance improvement.** Preserve the experiment, current candidate and checkpoint pins for reproduction; this report does not silently revert code.')), '']
    lines += [choose(zh, ('A 的分配变化与延迟变化必须分开判断：少分配不代表每种负载都更快。上面是整个 JVM 的堆分配，不是逐方法贡献；A 的两个代码改动没有单独消融，不能给各自分配收益。三轮方向见下表，共享主机结果不等于统计显著或生产 SLA。',
        'Judge A’s allocation and latency changes separately: fewer allocations do not make every workload faster. These are whole-JVM heap totals, not per-method contributions; A’s two code changes were not isolated. Trial directions follow. Shared-runner observations do not establish statistical significance or a production SLA.')), '']
    return lines


def position_observation(number, stages, children, paths, zh):
    """Describe measured locations without promoting an overlap to a root cause."""
    if children is None or paths is None or number not in (1, 8, 9, 12):
        return []
    old, a, b, j = (stages[v] for v in VARIANTS)
    if number == 1:
        queue = children['H_AFTER']['admission.offerToBatchDrain']['meanMs']
        reserve = children['H_AFTER']['admission.batchDrainToReserved']['meanMs']
        text = choose(zh, (
            f'本次 B 的准入 Mean 为 {b["admission"]["meanMs"]:.3f} ms，旧版 {old["admission"]["meanMs"]:.3f}、A {a["admission"]["meanMs"]:.3f}、J {j["admission"]["meanMs"]:.3f} ms。B 的入队→整批取出为 {queue:.3f} ms，取出→预留索引为 {reserve:.3f} ms。等待主要落在哪一段由这些边界定位；入队→取出还含队列操作和观察成本，不能把它全部称为线程未运行。此处没有直接改准入算法，不能把间接变化当成已解决准入瓶颈。',
            f'B admission Mean is {b["admission"]["meanMs"]:.3f} ms, versus previous {old["admission"]["meanMs"]:.3f}, A {a["admission"]["meanMs"]:.3f} and J {j["admission"]["meanMs"]:.3f} ms. B spends {queue:.3f} ms from offer to batch drain and {reserve:.3f} ms from drain to index reservation. These boundaries locate the wait; offer-to-drain also includes queue operations and observation, so it is not all time when the thread was not running. Admission itself was not changed here; indirect movement does not establish that its bottleneck is solved.'))
    elif number == 8:
        coverage = paths['H_AFTER']['coverage']
        missing, total = len(coverage['unknownFirstAckAttemptRequests']), coverage['totalRequests']
        text = choose(zh, (
            f'第 8 项完整样本 Mean：A {a["replication"]["meanMs"]:.3f}→B {b["replication"]["meanMs"]:.3f} ms，J 为 {j["replication"]["meanMs"]:.3f} ms。B 有 {missing}/{total} 条请求无法唯一关联首次 ACK 的发送尝试，父项仍保留这些请求。',
            f'Full-cohort position-8 Mean is A {a["replication"]["meanMs"]:.3f}→B {b["replication"]["meanMs"]:.3f} ms; J is {j["replication"]["meanMs"]:.3f} ms. B has {missing}/{total} requests without unique first-ACK attempt identity; the parent interval retains them.'))
        if missing:
            persistence = paths['H_AFTER'].get('phase8.followerPersistence')
            returned = paths['H_AFTER'].get('phase8.returnAndLeaderConsumption')
            if persistence and returned:
                text += ' '+choose(zh, (
                    f'仅在身份已知的 {persistence["count"]} 条子集中，对端持久化 Mean 为 {persistence["meanMs"]:.3f} ms，ACK 回程及 Leader 处理为 {returned["meanMs"]:.3f} ms。这些是定位线索，不是完整样本的分解；不能与 A/J 全样本直接相减，也不能据此把全部差额归给网络或磁盘。完整样本细项继续标 UNKNOWN。',
                    f'Within only the {persistence["count"]} requests with known identity, follower persistence Mean is {persistence["meanMs"]:.3f} ms and ACK return/leader handling is {returned["meanMs"]:.3f} ms. These are location clues, not a full-cohort partition. Do not subtract them from complete A/J cohorts or assign the entire gap to network or disk. Full-cohort children remain UNKNOWN.'))
    elif number == 9:
        values = {v: paths[v] for v in VARIANTS}
        descriptions = []
        for key, name in (('phase9.beforeSend', '9A'), ('phase9.replication', '9B'), ('phase9.ackToDispatch', '9C')):
            av, bv, jv = (values[v][key]['meanMs'] for v in ('H_S1', 'H_AFTER', 'JRAFT'))
            descriptions.append(f'{name}: A {av:.3f}→B {bv:.3f} ms; J {jv:.3f} ms')
        largest = max(('phase9.beforeSend', 'phase9.replication', 'phase9.ackToDispatch'),
                      key=lambda key: values['H_AFTER'][key]['meanMs']-values['JRAFT'][key]['meanMs'])
        name = {'phase9.beforeSend': '9A', 'phase9.replication': '9B', 'phase9.ackToDispatch': '9C'}[largest]
        text = '；'.join(descriptions)+'. '+choose(zh, (
            f'B/J 的最大 Mean 差额位于 {name}。这说明应先定位这一段的实际等待，不能从整个第 9 项直接断言网络慢。9A/9B/9C 按同一请求闭合；对轮末接纳条件的源码检查解释可能的等待机制，其独占贡献仍未测得。',
            f'The largest B/J Mean gap lies in {name}. Locate that interval’s actual wait before attributing all of position 9 to transport. These three intervals close per request. The source-level admission-turn condition identifies a possible mechanism, not its isolated measured contribution.'))
    else:
        parts = ('phase12.queue', 'phase12.persistence', 'phase12.ownerPickup', 'phase12.stateHandoff')
        labels = ('12.1', '12.2', '12.3', '12.4')
        text = choose(zh, (f'第 12 项 Mean：旧版 {old["apply_dispatch"]["meanMs"]:.3f}→A {a["apply_dispatch"]["meanMs"]:.3f}→B {b["apply_dispatch"]["meanMs"]:.3f} ms；J 为 {j["apply_dispatch"]["meanMs"]:.3f} ms。',
            f'Position-12 Mean: previous {old["apply_dispatch"]["meanMs"]:.3f}→A {a["apply_dispatch"]["meanMs"]:.3f}→B {b["apply_dispatch"]["meanMs"]:.3f} ms; J is {j["apply_dispatch"]["meanMs"]:.3f} ms.'))
        text += ' '+'; '.join(f'{label}: A {children["H_S1"][key]["meanMs"]:.3f}→B {children["H_AFTER"][key]["meanMs"]:.3f} ms' for key, label in zip(parts, labels))
        text += '. '+choose(zh, ('把状态机开始前的剩余等待与提交排队/持久化分开看：某一段减少，仍可能被其他段增加抵消。J 没有 H 的独立提交位置落盘任务，不能为它编造 12.1～12.4 同构分解；H 内部各段也不是跨引擎差额的独占解释。',
            'Separate the remaining wait before State starts from commit queueing/persistence: a reduction in one can be offset by increases elsewhere. J lacks H’s independent commit-position persistence task; do not invent matching J 12.1–12.4 parts. Nor do H’s internal parts exclusively explain the cross-engine gap.'))
    return [choose(zh, ('**本次观察。** ', '**Observed in this run.** '))+text, '']


def position_lines(summary, stages, zh, children=None, paths=None):
    lines = ['## '+choose(zh, ('分：1～12 逐项说明', 'Details: all twelve positions')), '']
    for number, (key, title, _) in enumerate(shared.STAGES, 1):
        rows = [stages[v][key] for v in VARIANTS]
        h, j = rows[-2:]
        gap = shared.gap(h['meanMs'], j['meanMs'] if j else None)
        lines += [f'### {number}. {shared.ZH[number-1] if zh else title}', '',
            choose(zh, ('| 旧版 Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean 差额 / 相对差额 |',
                        '| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |')),
            '|---:|---:|---:|---:|---:|', '| '+' | '.join(shared.pair(r) for r in rows)+f' | {gap} |', '',
            *position_observation(number, stages, children, paths, zh),
            choose(zh, shared.WORK[number-1]), '', choose(zh, CAUSES[number]), '',
            choose(zh, ('**证据边界。** 上表是实测差额；下方子区间解释等待位置。源码能确认这些依赖，不等于证明它们独占解释 H/J 的全部差距。没有逐请求 CPU/暂停证据的剩余项仍为 UNKNOWN。',
                '**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.')), '',
            choose(zh, ('**下一步。** ', '**Next step.** ')) + choose(zh, NEXT[number]), '',
            choose(zh, ('**本轮已尝试。** ', '**Tried in this run.** ')) + choose(zh,
                ('A 减少每条 Apply 之后的进度发布和结果查找工作，既可能缩短本条的第 5 项，也可能让后条更早开始、缩短第 12 项。B 改变同轮复制批次，重点观察第 8/9 项及后续接纳节奏。相邻版本差额如下；其他位置的变化要结合到达节奏、实际批次和前序工作解释，不能声称改了未变的算法。',
                 'A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.')), '',
            choose(zh, ('A − 旧版 Mean 差额：', 'A − previous Mean: '))+f'{shared.gap(rows[1]["meanMs"], rows[0]["meanMs"])}; '+
                choose(zh, ('B − A Mean 差额：', 'B − A Mean: '))+f'{shared.gap(h["meanMs"], rows[1]["meanMs"])}; '+
                choose(zh, ('B − A P99 差额：', 'B − A P99: '))+f'{shared.gap(h["p99Ms"], rows[1]["p99Ms"])}.', '',
            f'[{choose(zh, ("H 源码", "H source"))}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{shared.SOURCE_OWNERS[number-1]}) · '+
                choose(zh, ('[实测区间](pooled-stages.json)', '[Measured intervals](pooled-stages.json)'))+f' · `{key}`', '']
        if number == 9:
            lines += [choose(zh, ('[JRaft 1.4.1 官方源码：BallotBox.commitAt 的多数派授票与 onCommitted 通知]',
                                   '[JRaft 1.4.1 official source: quorum grants and onCommitted in BallotBox.commitAt]'))+
                      '(https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java)', '']
    return lines


def physical_lines(physical, zh):
    lines = ['### '+choose(zh, ('实际批次与持久化次数：是否真的减少工作',
                                'Realized batches and persistence: was work actually reduced?')), '',
        choose(zh, ('| 负载 | 版本 | Leader 日志写入批次 | Leader 条目/批 | 三副本数据强制持久化次数 | 元数据强制持久化次数 | 发出的复制消息数 |',
                    '| Workload | Variant | Leader append batches | Leader entries/batch | Three-node data forces | Metadata forces | Outbound replication messages |')),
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
        choose(zh, ('[全部物理计数及采集资格](physical-counters.json)',
                    '[All physical counts and scrape qualification](physical-counters.json)')), '']


def batching_lines(summary, physical, zh):
    lines = ['### '+choose(zh, ('合批的前提有没有成立', 'Did the batching premise hold?')), '',
        choose(zh, ('先分清两种批次。上表是无阶段探针负载里的日志写入批次；下表是诊断负载里每个对端的实际复制发送批次。它们不是同一个对象，也不是同一批计时请求，不能互相替代。',
                    'Distinguish two batch types: the table above counts append batches under agent-free load; the table below counts per-peer replication sends under diagnostics. They are different operations and request populations, not interchangeable measurements.')), '']
    for kind in shared.KINDS[:2]:
        a, b = (physical['pooled'][kind][v]['physicalTotal'] for v in ('H_S1', 'H_AFTER'))
        av, bv = (x['stableLeader'] for x in (a, b))
        per_batch = [x['appendEntries']/x['appendBatches'] if x['appendBatches'] else None for x in (av, bv)]
        lines += [choose(zh, (
            f'{kind}，A→B：Leader 日志条目/批 {shared.unknown(per_batch[0])}→{shared.unknown(per_batch[1])}；三副本数据 force 次数 {shared.unknown(a["threeNodes"]["dataForces"])}→{shared.unknown(b["threeNodes"]["dataForces"])}。这些计数衡量执行了多少工作，不直接说明请求的等待是否更短。',
            f'{kind}, A→B: leader append entries/batch {shared.unknown(per_batch[0])}→{shared.unknown(per_batch[1])}; three-node data forces {shared.unknown(a["threeNodes"]["dataForces"])}→{shared.unknown(b["threeNodes"]["dataForces"])}. These counts measure how much work occurred, not whether requests waited less.')), '']
    lines += [choose(zh, ('| 版本 | 轮次 | 观测发送批次 | 平均条目/批 | 重试次数 | 观察结束时尚未闭合的发送 |',
                          '| Variant | Trial | Observed send batches | Mean entries/batch | Retries | Flights still open at observation end |')),
              '|---|---:|---:|---:|---:|---:|']
    for variant in VARIANTS[:-1]:
        for row in summary['samples']:
            if row['kind'] == 'diagnostic' and row['variant'] == variant:
                peer = row['replication']['peerWindows']
                batch = peer['sendBatchEntries']
                lines.append(f'| {variant} | {row["repetition"]} | {batch["count"]} | {batch["mean"]:.3f} | {peer["retries"]} | {peer["rightCensoredFlights"]} |')
    lines += ['', choose(zh, ('该表保留重试和观察尾部限制，不能把有缺口的观测均值当作完整同样本比较。J 没有等价探针，发送批次为 UNKNOWN；不能用它的配置上限 32 当实际均值。是否少发了网络包也不能由这里直接推断。',
        'Retain retry and observation-tail limits: an incomplete observed mean is not a complete matched-cohort comparison. J lacks equivalent markers, so its realized send batches are UNKNOWN; the configured limit of 32 is not an observed mean. These counts also do not directly establish fewer network packets.')), '',
        choose(zh, ('**源码确认的条件缺口。** “等到本轮末再发”不保证本轮能多接纳一批。例如存储原先空闲、队列已有 64 条小请求且没有 ACK/完成回执：外层先接纳 32 条，用掉当前轮的唯一接纳机会；进入存储推进循环后，没有新的 ACK/回执，本轮也没有第二次接纳机会。外层刚做完的接纳没有计入内层的 `roundWork`，于是内层以“没做工作”退出，剩余 32 条只能等下次调度，即使总预算和容量仍有余量。这不需要请求恰好晚到才会发生。若 ACK 推进了 `roundWork`，或者这一轮开始时已有存储工作、首个接纳机会尚未用掉，路径又会不同。',
        '**Source-confirmed condition gap.** Deferring sends until turn end does not guarantee another admission in that turn. For example, start with idle storage, 64 small requests already queued, and no ACK/completion: the outer loop admits 32 and spends the round’s single admission opportunity. The storage-progress loop then has no new ACK/receipt and no second admission opportunity. It does not count the outer admission in `roundWork`, exits as if no work occurred, and leaves the other 32 for another dispatch despite remaining total budget and capacity. No late-arrival race is needed. An ACK that advances `roundWork`, or a turn that starts busy with its first admission opportunity unused, takes a different path.')), '',
        choose(zh, ('**这能证明什么。** 控制流缺口已确认，但当前数据没有统计每条慢请求是否走了这条退出路径，所以不能把 B 的全部退步归给它。原有复制测试手动接纳两批，证明两批已经接纳后可以合并准备，并未证明 ReplicaAgent 会在这个场景接纳第二批。下一步先补真实入口场景并修工作记账，保持所有限额，再重新比较；首批若已有 32 条，也不能突破 RPC 上限合成 64 条。',
        '**What this proves.** The control-flow gap is confirmed, but this run does not count which delayed requests took that exit, so it cannot exclusively explain B’s regression. The existing replication test manually admits two batches: it proves coalescing after both are admitted, not that ReplicaAgent admits the second in this scenario. Next test the real entry and fix work accounting with all limits retained, then compare again. A first batch already containing 32 entries cannot exceed the RPC cap and become 64.')), '',
        f'[{choose(zh, ("ReplicaAgent 接纳与退出条件", "ReplicaAgent admission and exit conditions"))}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · '+
        f'[{choose(zh, ("复制测试覆盖范围", "Replication test scope"))}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/LeaderReplicationTurnTest.java) · '+
        choose(zh, ('[R5 接纳循环源码复核](publication/r5-owner-turn-source-review.md)',
                    '[R5 admission-turn source review](publication/r5-owner-turn-source-review.md)')), '']
    return lines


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
        choose(zh, ('| 子区间 | 旧版 Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms |',
                    '| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms |')),
        '|---|---:|---:|---:|---:|']
    for key, label, source in rows:
        values = []
        for variant in VARIANTS:
            item = source[variant].get(key)
            if source is paths and shared.complete_path_mean(paths, variant, key) is None:
                item = None
            unavailable = 'N/A' if variant == 'JRAFT' and key.startswith('phase12.') else 'UNKNOWN'
            values.append(shared.pair(item) if item else unavailable)
        lines.append('| '+choose(zh, label)+' | '+' | '.join(values)+' |')
    return lines + ['', choose(zh, ('本表与后面的完整子表是同一批请求的重复视图，不能重复相加。缺少完整首 ACK 尝试身份的细项保持 UNKNOWN；H 专用细项在 J 侧为 N/A。',
        'These are repeated views of the same requests as the complete tables below; do not add them twice. Children lacking complete first-ACK attempt identity remain UNKNOWN; H-specific markers are N/A for J.')), '']


def mechanism(zh):
    text = lambda a, b: a if zh else b
    return '\n'.join(['flowchart LR',
        '  subgraph H["HyperRaft"]', '    direction TB',
        f'    H1["🧵 {text("接纳：与 ACK/回执共享协议线程", "Admission shares owner with ACKs/receipts")}"]',
        f'    H2["🧠 {text("轮末取一批已接纳日志；每个对端窗口 1", "Select an accepted-log batch at turn end; W1 per peer")}"]',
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
        choose(zh, ('| 子区间 | 旧版 Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |',
                    '| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |')), '|---|---:|---:|---:|---|']
    for key, labels in zip(PARTS, BARRIER_LABELS):
        lines.append('| '+choose(zh, labels)+' | '+' | '.join(shared.pair(barriers[v][key]) for v in VARIANTS[:-1])+' | N/A |')
    lines += ['', choose(zh, ('六段逐请求闭合到 5，P99 不相加。5.N2 可含进度发布和暂停，5.N3 从通知调用开始计时，包含调用与线程接手；5.N5 可含其他清理和先前回调，不是纯排队。本矩阵通过 writeLocally 调用生产结果通知路径，5.N6 包含本地回调、结果解码和 Future 完成，不是客户端 RPC 的网络回程。J 无 H 专用门槛，所以 N/A 不是 0。原始冷首笔 5.1～5.6 和更细区间继续保留。',
        'The six parts close exactly to 5 per request; P99 values do not add. 5.N2 can include publication/pauses; 5.N3 starts at notification invocation and includes that call plus worker handoff; 5.N5 can include other cleanup and earlier callbacks. This matrix invokes production result notification through writeLocally. Its 5.N6 includes local callbacks, result decoding and Future completion, not a client RPC network return. J lacks H-specific barriers: N/A is not zero. Original cold 5.1–5.6 and deeper operations remain below.')), '',
        choose(zh, ('| 不重叠子区间 | 旧版 Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |',
                    '| Exclusive child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |')), '|---|---:|---:|---:|']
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
    return lines + ['', choose(zh, ('[完整关联分界证据](delivery-barriers.json) · [不重叠工作分区](delivery-wait-detail.json)',
                                   '[Full correlated barrier evidence](delivery-barriers.json) · [Exclusive work partitions](delivery-wait-detail.json)')), '']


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
        lines += adoption_lines(fixed, zh)
        lines += localize_shared_labels(shared.resource_lines(stages, language, zh), zh)
        lines += [choose(zh, ('诊断全程（含观察成本）：', 'Diagnostic E2E (including observer cost):')), '',
            choose(zh, ('| 版本 | Mean / P99 ms |', '| Variant | Mean / P99 ms |')), '|---|---:|']
        lines += [f'| {v} | {shared.pair(stages[v]["e2e"])} |' for v in VARIANTS]
        lines += ['', choose(zh, ('不能将上面诊断数字直接和无阶段探针的延迟相减来估算某个优化。图中最小叶子只是最小已观察操作，仍可能含内部等待；没有逐请求 CPU 证据就不能把墙钟称作 CPU。',
            'Do not subtract diagnostic and agent-free latency to estimate an optimization. The smallest leaf is only the smallest observed operation and can contain internal waiting; wall time is not CPU without request-aligned CPU evidence.')), '']
        lines += experiment_lines(summary, increments, zh)
        lines += physical_lines(physical, zh)
        lines += batching_lines(summary, physical, zh)
        lines += ['## '+choose(zh, ('为什么会等：两边怎样推进', 'Why requests wait: how each side progresses')), '', '```mermaid', mechanism(zh).rstrip(), '```', '',
            f'[{choose(zh, ("Mermaid 源码", "Mermaid source"))}](mechanism.{language}.mmd)', '', choose(zh, ('这张图只表达源码确认的依赖；内部各箭头没有独立测量就不标假耗时。上面的带数值流程图和下面子表才是测量。提交/Apply/任期/持久化条件均保留；没有把结果提前到持久化前。',
                'This diagram shows source-confirmed dependencies; unmeasured internal arrows are not assigned invented durations. Timed flow/child tables carry the measurements. Commit, Apply, term and durability requirements remain; results are not returned before durability.')), '']
        lines += position_lines(summary, stages, zh, children, paths)
        lines += [choose(zh, ('**复制准备探针边界。** B 的 prepareAppend 在接纳时刻可以故意返回空发送计划，等本轮结束再组批。因此 PREPARE 的无 offer/原因标签只反映那一刻的状态，不能直接当“窗口堵塞时间”。本报告不使用这些计数独占归因；实际发送仍用 TRACK/SENT/传输发布关联，第 8/9 项边界未改变。',
            '**Replication-preparation marker boundary.** B may deliberately return an empty send plan from prepareAppend during admission and form the batch at turn end. A PREPARE no-offer/reason label therefore describes only that instant, not measured window-blocking time. This report does not use those counts for exclusive attribution. Actual sends remain correlated through TRACK/SENT/transport publication; position-8/9 boundaries are unchanged.')), '']
        lines += focused_children(children, paths, zh)
        lines += localize_shared_labels(shared.children_lines(children, paths, deep, zh, VARIANTS), zh)
        lines += delivery_lines(pooled, waits, zh)
        lines += localize_shared_labels(shared.cold_lines(cold, zh), zh)
        lines += ['', choose(zh, ('## 实施与采用边界', '## Implementation and adoption boundary')), '',
            choose(zh, ('本轮只检验 A 的 State 附带成本和 B 的同轮复制合批，不把内存前缀复制、主动通知、磁盘自主消费等旧能力当作新增收益。单独调窗口、扩大预算、换网络协议、去掉本地持久化条件均未在本轮实施。前面只有测得改善的场景才能称为收益；退步按负载/分位记录，不永久排除整个机制。更多专机、多机及低负载公平性测量为 NOT RUN。',
                'This run isolates A’s ancillary State work and B’s same-turn replication on top; accepted-memory replication, active notification and autonomous disk consumption are existing capabilities. Window tuning, larger budgets, transport replacement and removing leader-local durability were not implemented here. Only observed improvements count as benefits; regressions retain workload/percentile scope rather than disproving an entire mechanism. Dedicated, multi-host and further low-load fairness measurements are NOT RUN.')), '',
            choose(zh, ('[物理计数](physical-counters.json) · [验收判定](acceptance.json) · [逐轮改动差额](stage-increments.json) · [证据](evidence.md)',
                        '[Physical counters](physical-counters.json) · [Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)')), '']
        (output/f'README.{language}.md').write_text('\n'.join(lines))
    shared.check_local_links(output)
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('measurement', 'cold-summary', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    arguments = parser.parse_args()
    print(json.dumps(report(arguments.measurement, arguments.cold_summary, arguments.output), indent=2))
