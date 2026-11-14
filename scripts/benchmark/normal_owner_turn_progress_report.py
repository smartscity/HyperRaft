#!/usr/bin/env python3
"""Publish a three-way, evidence-qualified first-round progress comparison.

Only this experiment's labels, prose and adoption decision live here. Shared
reducers own request correlation, timing boundaries and numerical populations.
This read-side Adapter never performs timed work or mutates runtime state.
"""
import argparse
import json
from pathlib import Path
import tempfile

import normal_structural_review as shared
from normal_path_optimization_report import acceptance, provenance, localize_shared_labels, BARRIER_LABELS
from normal_delivery_barriers import PARTS
from normal_delivery_physical import extract as physical_extract
from normal_delivery_wait_analysis import analyze as wait_analysis

VARIANTS = ('H_BEFORE', 'H_AFTER', 'JRAFT')
CHECKPOINTS = ('before', 'r5')
LABELS = (('改动前', 'Before'), ('首轮推进记账修正', 'First-round progress accounting'), ('JRaft 1.4.1', 'JRaft 1.4.1'))
CAUSES = dict(enumerate(shared.CAUSES, 1))
CAUSES[7] = tuple(text.replace('最终兼容融合', '已有兼容融合') for text in CAUSES[7])
CAUSES.update({
    1: (
        'H 的磁盘消费者已独立推进，接纳不必等上一批落盘；请求仍要等唯一协议线程处理到它。该线程同时处理 ACK、存储回执和控制消息。改动前，空闲入口接纳首批后进入内层循环，内层却没有把刚才的接纳计入本轮工作；若没有 ACK/回执，它可能直接结束，即使队列里还有请求且容量允许。外层收取存储回执也有同一记账遗漏；本次把这些已完成工作统一带入继续推进判断，不扩大轮数或时间预算。J 的接纳消费者、复制器与磁盘消费者分别推进。J 的第 1 项在日志管理器入口结束，H 在预留索引后结束，全部差额不能归给这个缺陷。',
        'H disk consumption already progresses independently, so admission need not await the preceding force. Requests still share one protocol owner with ACKs, storage receipts and control messages. Previously an idle entry admitted its first batch outside the inner loop, but the loop did not count that work. With no ACK/receipt it could exit despite queued requests and available capacity. Outer storage-receipt collection has the same omission. This change carries that completed work into one continuation decision without enlarging rounds or time budget. J separates admission, replicator and disk-consumer progress. J ends position 1 at log-manager entry, while H ends after index reservation; the entire gap cannot be assigned to this defect.'),
    6: (
        '请求已经分配索引，但自己的日志任务仍未开始。H 的存储队列还要执行排在前面的日志与提交任务；每个副本内按顺序消费。磁盘消费者自主推进不等于磁盘能同时完成所有队列任务。首轮继续接纳可能让更多请求提前进入这里，使第 1 项下降、第 6 项上升；只有全程同时改善，才是少等待而非换了排队位置。J 也有落盘队列，但没有 H 这条独立提交位置持久化任务。',
        'An index is assigned, but this append has not started storage. H still executes preceding log and commit tasks in per-replica order. Autonomous consumption does not make all queued I/O simultaneous. Continuing admission may move requests here sooner, lowering position 1 while increasing position 6. Only E2E improvement distinguishes removed waiting from relocation. J also has a disk queue but lacks H’s separate commit-index persistence task.'),
    8: (
        '这段包括发送、Follower 收取/排队/落盘、ACK 回程和 Leader 消费，不能当作纯网络 RTT。两边都等待持久化投票。W1 是每个对端各一个在途窗口，前批 ACK 必须处理后才能继续使用该窗口。轮末组批已在改动前存在，本次没有新增传输、零拷贝或窗口策略；接纳节奏可能间接改变实际发送批次。首 ACK 的身份缺失时，父项保留完整样本，子项只能标 UNKNOWN，不能拿全部 Follower 的均值填空。',
        'This includes send, follower reception/queueing/persistence, ACK return and leader handling; it is not pure network RTT. Both wait for durable votes. W1 is one in-flight slot per peer, released only after the previous ACK is processed. Turn-end batching already exists before this fix; no transport, zero-copy or window policy is added. Admission cadence may indirectly change realized sends. When first-ACK identity is missing, retain the complete parent population and mark missing children UNKNOWN rather than substitute all-follower averages.'),
    9: (
        '先看 9A 接纳到首次发送、9B 首次发送到首份成功 ACK、9C 首 ACK 到提交派发。首份 ACK 不一定已经满足多数派或本地持久化，因此 9C 不是纯派发开销。首轮修正让已有接纳工作不会被误当作本轮无进展；它不保证多接纳一批、不保证发出更大批次，也不绕过 W1。H 与 J 都可用已接纳内存日志复制；H 仍要求 Leader 本地持久化加多数派，J 三副本中两个持久化 Follower 可组成多数派。本次保持该差异。',
        'Separate 9A admission-to-first-send, 9B first-send-to-first-successful-ACK and 9C ACK-to-commit-dispatch. A first ACK need not satisfy quorum or local durability, so 9C is not pure dispatch overhead. The fix prevents completed outer admission from being treated as no progress; it does not guarantee another admitted batch, a larger send or bypass of W1. Both engines can replicate accepted memory logs. H still requires leader-local durability plus quorum; J can form a three-node majority from two durable followers. This experiment retains that difference.'),
    12: (
        'H 已派发提交，但业务还没开始：可能等前面的存储任务、提交信息持久化，或顺序状态机处理到本条。J 等 FSM 通知和前序业务，没有 H 的独立提交位置写盘任务。已在运行的 State 能先于协议线程收取回执看见已强制持久化进度，所以回执不是每笔请求的必等条件。先看 12.1～12.4 的实际顺序，再判断剩余时间；本次未改 State 或持久化算法，变化可能来自上游到达节奏。',
        'H has dispatched commit but business execution has not begun: earlier storage work, commit persistence or preceding sequential State work may remain. J waits for FSM notification and preceding work without H’s independent commit-index write. Running State can observe forced durable progress before owner receipt collection, so the receipt is not every request’s prerequisite. Use the observed 12.1–12.4 order before assigning the remaining wait. State and durability algorithms are unchanged here; deltas may reflect upstream cadence.'),
})
NEXT = dict(enumerate(shared.NEXT, 1))
NEXT.update({
    1: ('用真实入口测试区分空闲首批、忙碌入口、ACK 推进及边界退出；实测再看 1.3v2 队列驻留是否下降。若仍高，沿同一请求关联协议线程的 ACK/回执/控制工作与运行空隙；不能仅把所有时间叫线程调度。',
        'Use real-entry tests for idle-first, busy-entry, ACK progress and bounded exits; then check measured 1.3v2 residence. If it remains high, align the request with owner ACK/receipt/control work and execution gaps instead of labelling all time scheduling.'),
    6: ('把日志任务入队、前序 APPEND/COMMIT 身份、实际开始和 force 关联，判断是否只是从 1 转移到 6。只在相邻任务兼容时合批，保留任期/快照/失败回执屏障；验收同时看全程和低负载尾部。',
        'Correlate enqueue, preceding APPEND/COMMIT identities, actual start and force to test relocation from 1 to 6. Batch only adjacent compatible work, retaining term/snapshot/failure barriers; judge E2E and low-load tails together.'),
    9: ('9A 按同一批次对齐已接纳、可发送、窗口释放、组包和实际发送。先验证修正是否真的让第二批更早接纳，再判断发送是否更早；满 32 条的 RPC 不能变成 64 条。9B 查首 ACK 路径，9C 找最后满足的本地持久化/投票/提交容量条件；不删除安全条件换数字。',
        'For 9A align accepted range, send eligibility, window release, preparation and actual send for the same batch. First verify earlier second-batch admission, then earlier transmission; a full 32-entry RPC cannot become 64. Trace 9B’s first ACK and identify 9C’s last unmet local-durability/vote/commit-capacity condition without removing safety checks.'),
    10: ('关联提交任务前面的日志任务，判断提前接纳是否增加这里的排队；只合并相邻兼容任务，保留空闲独立 flush 和任务失败回执。',
         'Identify log tasks ahead of commit and test whether earlier admission increases this queue. Merge only adjacent compatible tasks, retain standalone idle flush and every failure completion.'),
})


def choose(zh, pair):
    return pair[0 if zh else 1]


def overview(summary, fixed, target, identity, zh):
    lines = [choose(zh, ('# 首轮推进记账修正：整体与逐步骤对比', '# First-round progress fix: overview and step comparison')), '',
        '**'+choose(zh, ('2 倍目标：', '2× target: '))+target['status']+'**. '+choose(zh, ('同并发 64，H 无阶段探针全程 Mean ≤ J 的一半，且 P99 ≤ J；默认与历史负载分别验收。',
        'At concurrency 64, agent-free H E2E Mean must be ≤ half of J and P99 ≤ J; default and history workloads are judged separately.')), '',
        f'[Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]}) · '+choose(zh, ('[证据](evidence.md) · [源码身份](report-source.json) · [验收判定](acceptance.json)', '[Evidence](evidence.md) · [Source identity](report-source.json) · [Acceptance](acceptance.json)')), '',
        choose(zh, (f'生成 HEAD：`{identity["reportHead"]}`；实测最终源码：`{summary["sources"]["r5"]["commit"]}`；当前生产/构建匹配：`{identity["currentProductionMatches"]}`。生成时间、实测环境与分析代码差异见源码身份及证据文件。',
        f'Report HEAD: `{identity["reportHead"]}`; measured final source: `{summary["sources"]["r5"]["commit"]}`; current production/build match: `{identity["currentProductionMatches"]}`. Generation time, measured environment and analysis drift are retained in source identity/evidence.')), '',
        choose(zh, ('| 改造阶段 | 源码 |', '| Checkpoint | Source |')), '|---|---|']
    lines += [f'| {key} | `{summary["sources"][key]["commit"]}` |' for key in CHECKPOINTS]
    lines += ['', choose(zh, ('改动前是上一轮最终候选；本次只改首轮进展记账，覆盖外层已完成的存储回执收取与首批接纳。原有 State 优化、轮末复制合批、磁盘自主消费、内存前缀复制和主动结果通知两边均保留，不重复计作本次收益。旧报告保留。',
        'Before is the preceding final candidate. Only first-round progress accounting changes, including outer storage-receipt collection and first admission. Existing State optimization, turn-end replication batching, autonomous storage, accepted-memory replication and active result notification remain in both H versions; they are not new gains. Historical reports are preserved.')), '',
        choose(zh, ('1 Group、3 副本同 JVM，共享 GitHub Actions runner；相同账户业务与真实 Apply 结果；并发 64、每对端 W1、最多 32 条/49,152 bytes。JRaft 1.4.1：applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。H Aeron，J Bolt/TCP；本机对照不是跨机 RTT 或容量 SLA。27 组持续负载按三轮均衡轮换，另有 12 组独立冷首笔。',
        'One Group and three replicas in one JVM on a shared Actions runner; identical account business and actual Apply results; concurrency 64, W1 per peer, maximum 32 entries/49,152 bytes. JRaft 1.4.1: applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. H uses Aeron, J Bolt/TCP; same-host results are not multi-host RTT or capacity SLA. There are 27 balanced sustained cases over three rotations, plus 12 independent cold first writes.')), '',
        choose(zh, ('**实际技术路径。** JRaft 使用默认 `RocksDBLogStorage`，`sync=true`、`syncMeta=true`，并非靠只写内存取得对比结果。HyperRaft 使用真实 Aeron；本次账户路径显式使用 `AccountCodec`，固定负载的 `AccountPayloadCodec` 包装它，不是 SBE 账户编码。外层发送已实现小帧 `tryClaim` 和大帧有界 direct frame pool；内层 `RaftPeerCodec` 仍在堆上聚合 payload，入站仍复制到 `byte[]`。因此端到端零拷贝、zero allocation 和 zero GC 都尚未成立；whole-JVM 堆分配总量也不能证明某笔请求因 GC 变慢。调用链及证据见[系统性源码评审](../../../engineering/Write-Path-Systemic-Review-2026-11-14.md)。',
        '**Actual technology path.** JRaft uses its default `RocksDBLogStorage` with `sync=true` and `syncMeta=true`; the comparison does not rely on memory-only writes. HyperRaft uses real Aeron. This account path explicitly supplies `AccountCodec`, wrapped by `AccountPayloadCodec` for fixed workloads, rather than SBE account encoding. Outbound outer frames already use small-frame `tryClaim` and a bounded direct frame pool for larger frames. Inner `RaftPeerCodec` payload aggregation remains on the heap, and inbound delivery still copies into `byte[]`. End-to-end zero copy, zero allocation and zero GC are therefore not established; whole-JVM heap allocation totals cannot establish that GC delayed a particular request. See the [systemic source review](../../../engineering/Write-Path-Systemic-Review-2026-11-14.md) for call paths and evidence.')), '',
        choose(zh, ('冷首笔原子诊断已补齐类加载观测：ClassLoad 阈值为 0，并核对实际录制设置及稳定期起点。它只证明被检查类型的加载时机，不证明全部初始化完成。旧报告曾使用 100µs 过滤阈值，冷诊断观察成本不同，不能直接相减归因；无探针全程及持续负载 1～12 的计时边界保持不变。',
        'Cold atomic diagnostics now record ClassLoad at threshold 0 and verify actual recording settings and the stable-interval start. This proves checked type-loading timing, not all initialization. Earlier reports used a 100µs filter; cold observer cost differs and cannot be subtracted as a causal speedup. Agent-free E2E and sustained positions 1–12 retain their timing boundaries.')), '',
        '## '+choose(zh, ('总：无阶段探针全程与资源', 'Overview: agent-free E2E and resources')), '',
        choose(zh, ('每格合并 3×4096 个原始请求重算分位数，不平均 P99。512 条预热使用同 JVM 的独立 fleet，计时 fleet 重建；history 在计时前追加 4096 条。无 Java agent/阶段探针，但物理计数开启。CPU/堆分配包含驱动、三副本和后台线程；直接/native/mmap 分配为 UNKNOWN，不能据此证明 zero GC。',
        'Each cell pools 3×4096 raw requests and recomputes quantiles; P99s are not averaged. A separate same-JVM fleet performs 512 warmups; the measured fleet is rebuilt, with 4096 prior requests for history. No Java agent/stage probes, but physical counters remain enabled. CPU/heap allocation include the driver, three replicas and background workers; direct/native/mmap allocation is UNKNOWN, not zero-GC proof.')), '']
    for kind in shared.KINDS[:2]:
        cohort=fixed[kind]
        lines += [choose(zh, ('| 负载 | 版本 | Mean / P99 / P99.9 ms | TPS | CPU ms/请求 | 堆分配 KiB/请求 | GC 次数 / ms |',
            '| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |')), '|---|---|---:|---:|---:|---:|---:|']
        for variant,label in zip(VARIANTS,LABELS):
            v=cohort[variant]
            lines.append(f'| {kind} | {variant}: {choose(zh,label)} | {shared.pair(v["latency"])} / {v["latency"]["p999Ms"]:.3f} | {v["tps"]:.1f} | {shared.unknown(v["cpuMsPerRequest"])} | {shared.unknown(v["allocatedKiBPerRequest"])} | {shared.unknown(v["gcCount"])} / {shared.unknown(v["gcMillis"])} |')
        h,old,j=(cohort[v]['latency'] for v in ('H_AFTER','H_BEFORE','JRAFT'))
        gate=target['populations'][kind]
        lines += ['', f'**{kind}: {gate["status"]}** — H/J Mean {gate["meanRatio"]:.3f}×; P99 {gate["p99Ratio"]:.3f}×. '+choose(zh, ('目标', 'Target'))+f': Mean ≤ {gate["targetMeanMs"]:.3f} ms; P99 ≤ {gate["targetP99Ms"]:.3f} ms.', '',
            choose(zh, ('修正后 − 改动前：', 'After − before: '))+f'Mean {shared.gap(h["meanMs"],old["meanMs"])}; P99 {shared.gap(h["p99Ms"],old["p99Ms"])}. '+choose(zh, ('修正后 − J：', 'After − J: '))+f'Mean {shared.gap(h["meanMs"],j["meanMs"])}; P99 {shared.gap(h["p99Ms"],j["p99Ms"])}.', '']
    return lines


def adoption_lines(fixed, zh):
    lines=['### '+choose(zh, ('收益与采用边界', 'Benefits and adoption limits')), '']
    for kind,cohort in fixed.items():
        old,new=(cohort[v] for v in VARIANTS[:2])
        improved=new['latency']['meanMs']<old['latency']['meanMs'] and new['latency']['p99Ms']<=old['latency']['p99Ms']
        lines += [f'**{kind}: '+choose(zh, ('本轮全程改善条件', 'This-run E2E improvement condition'))+f' = {"PASS" if improved else "NOT_MET"}**. '+choose(zh, ('要求 Mean 下降且 P99 不升；这与对 J 的两倍目标是两个判定。', 'Requires lower Mean and no higher P99; this is separate from the 2× J target.')), '',
            f'CPU {shared.unknown(old["cpuMsPerRequest"])}→{shared.unknown(new["cpuMsPerRequest"])} ms/'+choose(zh, ('请求', 'request'))+f'; '+choose(zh, ('堆分配', 'heap allocation'))+f' {shared.unknown(old["allocatedKiBPerRequest"])}→{shared.unknown(new["allocatedKiBPerRequest"])} KiB/'+choose(zh, ('请求', 'request'))+'.', '']
    lines += [choose(zh, ('CI 通过不能代替性能采用。只有两个负载同时满足上述全程条件，才能称本轮在这些样本上改善；局部步骤下降、少分配或少发消息都不够。三次轮换是描述性比较，不证明统计显著或所有硬件都更快。',
        'CI success cannot establish performance adoption. Both workloads must meet these E2E conditions to claim improvement in these samples; a lower local step, fewer allocations or fewer messages are insufficient. Three rotations are descriptive, not statistical significance or a guarantee across hardware.')), '']
    return lines


def experiment_lines(summary, increments, zh):
    lines=['## '+choose(zh, ('独立改动的逐轮收益与退步', 'Per-trial gains and regressions of the isolated fix')), '']
    for change in increments:
        lines += [choose(zh, ('| 负载 | 轮次 | Mean 差额 ms | P99 差额 ms |', '| Workload | Trial | Mean delta ms | P99 delta ms |')), '|---|---:|---:|---:|']
        for row in change['repetitions']:
            lines.append(f'| {change["workload"]} | {row["repetition"]} | {row["meanDeltaMs"]:+.3f} | {row["p99DeltaMs"]:+.3f} |')
        counts=change['directions']
        lines += ['', choose(zh, (f'Mean 改善 {counts["meanDeltaMs"]["lower"]}/3、退步 {counts["meanDeltaMs"]["higher"]}/3；P99 改善 {counts["p99DeltaMs"]["lower"]}/3、退步 {counts["p99DeltaMs"]["higher"]}/3。',
            f'Mean improved {counts["meanDeltaMs"]["lower"]}/3, regressed {counts["meanDeltaMs"]["higher"]}/3; P99 improved {counts["p99DeltaMs"]["lower"]}/3, regressed {counts["p99DeltaMs"]["higher"]}/3.')), '']
    return lines+[choose(zh, ('负数表示改善；同一轮次不是同时运行。唯一生产变量是首轮进展记账；没有扩大窗口、批次、线程池或调度预算。不能把之前的多项改造收益归给本次修正，也不能把不同 runner 的旧报告相减当作因果。',
        'Negative means improvement; matching trial numbers are not simultaneous execution. The sole production variable is first-round accounting, with no larger window, batch, pool or turn budget. Do not credit earlier changes to this fix or subtract historical runners as causal evidence.')), '']


def physical_lines(physical, zh):
    lines=['### '+choose(zh, ('实际工作量：批次、强制持久化与复制消息', 'Realized work: batches, forces and replication messages')), '',
        choose(zh, ('| 负载 | 版本 | Leader 日志批次 | Leader 条目/批 | 三副本数据 force | 元数据 force | 复制消息 |', '| Workload | Variant | Leader append batches | Entries/batch | Three-node data forces | Metadata forces | Replication messages |')), '|---|---|---:|---:|---:|---:|---:|']
    for kind in shared.KINDS[:2]:
        for variant in VARIANTS:
            row=physical['pooled'][kind][variant];leader=row['physicalTotal']['stableLeader'];all_nodes=row['physicalTotal']['threeNodes'];batches=leader.get('appendBatches');entries=leader.get('appendBatchEntries');size=entries/batches if entries is not None and batches else None
            lines.append('| '+kind+' | '+variant+' | '+' | '.join(shared.unknown(v) for v in (batches,size,all_nodes.get('dataForces'),all_nodes.get('metadataForces'),all_nodes.get('outboundReplicationMessages')))+' |')
    return lines+['',choose(zh, ('三副本抓取不是同一瞬间，尾部可能在抓取后才完成；每请求分摊不是逐请求归因。复制消息含请求、ACK 与心跳，不等于网络包；日志批次数不等于 fsync 次数。J 同口径物理计数缺失为 UNKNOWN。实际更多/更少工作必须和全程、P99、CPU 一起判断。',
        'Three-node snapshots are sequential and may exclude follower work completed after the snapshot. Amortized per-request work is not causal attribution. Replication messages include requests, ACKs and heartbeats, not packets; append batches are not fsync counts. Missing equivalent J counters remain UNKNOWN. Judge changed work alongside E2E, P99 and CPU.')), '', '[Physical counters](physical-counters.json)', '']


def focus_observation(number, stages, children, paths, zh):
    lines=[]
    if number==1:
        for key,label in (('admission.offerToBatchDrain',('入队→整批取出','Offer → batch drain')),('admission.batchDrainToReserved',('取出→索引预留','Drain → reservation'))):
            lines.append(choose(zh,label)+': '+ ' → '.join(shared.pair(children[v].get(key)) for v in VARIANTS[:2])+' ms.')
    elif number==9:
        for key,label in (('phase9.beforeSend','9A'),('phase9.replication','9B = 8'),('phase9.ackToDispatch','9C')):
            lines.append(label+': '+ ' / '.join(v+' '+shared.pair(paths[v].get(key)) for v in VARIANTS)+' ms.')
    elif number==12:
        for key,label in (('phase12.queue','12.1'),('phase12.persistence','12.2'),('phase12.ownerPickup','12.3'),('phase12.stateHandoff','12.4')):
            lines.append(label+': '+' → '.join(shared.pair(children[v].get(key)) for v in VARIANTS[:2])+' ms.')
    if not lines:return []
    return [choose(zh, ('**本次定位（Mean/P99）。** ', '**Observed locations (Mean/P99).** '))+' '.join(lines), '',
        choose(zh, ('这些是同一父项的分区或明确标记的重复视图。没有逐请求因果证据时，不能从均值变化认定某个条件独占造成跨引擎差额；分位数不相加。',
        'These are parent partitions or explicitly repeated views. Changes in means do not establish an exclusive cross-engine cause without request-aligned evidence; quantiles do not add.')), '']


def position_lines(summary, stages, children, paths, zh):
    lines=['## '+choose(zh, ('分：1～12 逐项说明', 'Details: all twelve positions')), '']
    for number,(key,title,_) in enumerate(shared.STAGES,1):
        before,after,j=(stages[v][key] for v in VARIANTS)
        lines += [f'### {number}. {shared.ZH[number-1] if zh else title}', '',
            choose(zh, ('| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |', '| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |')), '|---:|---:|---:|---:|---:|',
            f'| {shared.pair(before)} | {shared.pair(after)} | {shared.pair(j)} | {shared.gap(after["meanMs"],j["meanMs"] if j else None)} | {shared.gap(after["meanMs"],before["meanMs"])} |', '',
            choose(zh, ('**请求在等什么。** ', '**What the request waits for.** '))+choose(zh,shared.WORK[number-1]), '',
            choose(zh, ('**源码确认的机制。** ', '**Source-confirmed mechanism.** '))+choose(zh,CAUSES[number]), '']
        lines += focus_observation(number,stages,children,paths,zh)
        lines += [choose(zh, ('**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。',
            '**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.')), '',
            choose(zh, ('**下一步。** ', '**Next step.** '))+choose(zh,NEXT[number]), '',
            choose(zh, ('**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。',
                '**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.')), '',
            choose(zh, ('修正后 − 改动前 P99：', 'After − before P99: '))+shared.gap(after['p99Ms'],before['p99Ms'])+'.', '',
            f'[{choose(zh,("源码/计时归属","Source / measurement owner"))}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{shared.SOURCE_OWNERS[number-1]}) · [raw](pooled-stages.json) · `{key}`', '']
    return lines


def mechanism(zh):
    def text(a,b):return a if zh else b
    return '\n'.join(['flowchart LR','  subgraph H["HyperRaft"]','    direction TB',
        f'    H1["🧵 {text("队列取出首批并预留索引","Drain first batch and reserve indices")}"]',
        f'    H2["🧠 {text("本轮已做回执/接纳工作 → 纳入继续判断","Count completed receipts/admission in continuation")}"]',
        f'    H3["🧵 {text("容量/控制屏障/4轮与时间上限仍生效","Capacity/control barriers/4-round and time bounds remain")}"]',
        f'    H4["🌐💾 {text("轮末准备发送；每对端W1；持久化投票","Turn-end send; per-peer W1; durable votes")}"]',
        f'    H5["💾 {text("本地持久化+多数派 → 提交位置持久化","Local durability + quorum → persist commit progress")}"]',
        f'    H6["🧮🧵 {text("顺序Apply → 主动通知真实结果","Sequential Apply → active actual-result notification")}"]',
        '    H1 --> H2 --> H3 --> H4 --> H5 --> H6','  end',
        '  subgraph J["JRaft 1.4.1"]','    direction TB',
        f'    J1["🧵 {text("Apply消费者攒批 → 日志管理器","Apply consumer batches → log manager")}"]',
        f'    J2["🧠 {text("内存前缀供复制；磁盘消费者独立推进","Memory prefix for replication; separate disk consumer")}"]',
        f'    J3["🌐💾 {text("持久化多数派 → FSM通知","Durable quorum → FSM notification")}"]',
        f'    J4["🧮 {text("顺序Apply → 本次适配器完成Future","Sequential Apply → adapter completes Future")}"]',
        '    J1 --> J2 --> J3 --> J4','  end','  H ~~~ J',''])


def delivery_lines(barriers, waits, zh):
    lines=['### '+choose(zh, ('第 5 项：保留结果通知和清理细分', 'Position 5: retained notification and retirement detail')), '',
        choose(zh, ('| 子区间 | 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J |', '| Child | Before Mean/P99 ms | After Mean/P99 ms | J |')), '|---|---:|---:|---|']
    for key,label in zip(PARTS,BARRIER_LABELS):
        lines.append('| '+choose(zh,label)+' | '+' | '.join(shared.pair(barriers[v][key]) for v in VARIANTS[:2])+' | N/A |')
    lines += ['',choose(zh, ('六段逐请求闭合到 5，P99 不相加。5.N2 包含进度发布及暂停；5.N3 含通知调用与交接；5.N5 可含前序回调及其他清理。5.N6 是 writeLocally 路径的本地结果解码/Future 完成，不是客户端网络回程。J 无 H 专用分界，N/A 不是 0。',
        'The six parts close to 5 per request; P99 does not add. 5.N2 includes progress publication/pauses, 5.N3 notification and handoff, 5.N5 preceding callbacks/other retirements. 5.N6 is local result decoding/Future completion through writeLocally, not a client network return. J lacks H-specific boundaries; N/A is not zero.')), '',
        choose(zh, ('| 不重叠细分 | 改动前 Mean/P99 ms | 修正后 Mean/P99 ms |', '| Exclusive child | Before Mean/P99 ms | After Mean/P99 ms |')), '|---|---:|---:|']
    labels={
        'notificationLaterApply':('通知前：后续完整Apply','Before notice: later complete Apply'),
        'notificationPriorNotices':('通知前：前序通知调用','Before notice: prior notices'),
        'notificationRemaining':('通知前：剩余，含发布/探针/暂停','Before notice: remainder including publication/probes/pauses'),
        'decisionOtherRetirement':('通知至决定：其他清理','Notice to decision: other retirements'),
        'decisionPriorCallbacks':('通知至决定：前序回调','Notice to decision: prior callbacks'),
        'decisionWaitRemaining':('通知至决定：未归因剩余','Notice to decision: unattributed remainder'),
        'ownRetirement':('本收条的七个清理操作','Own receipt: seven retirement operations'),
        'decisionRemaining':('本收条决定与操作间剩余','Own decision/inter-operation remainder'),
        'otherRetirement':('派发前：其他清理','Before delivery: other retirements'),
        'priorCallbacksExcludingRetirement':('派发前：前序回调扣除清理','Before delivery: prior callbacks excluding retirement'),
        'dispatchRemaining':('派发前：未归因剩余','Before delivery: unattributed remainder')}
    for key,label in labels.items():
        lines.append('| '+choose(zh,label)+' | '+' | '.join(shared.pair(waits[v]['parts'][key]) for v in VARIANTS[:2])+' |')
    return lines+['','[Full barriers](delivery-barriers.json) · [Exclusive wait detail](delivery-wait-detail.json)','']


def require_analysis_inputs(summary, analysis):
    from normal_owner_turn_progress import require_analysis_digests
    require_analysis_digests(analysis,summary)


def report(root,cold_file,output):
    from normal_owner_turn_progress import require_steady_terminal,validate_cold,validation_stamp
    require_steady_terminal(root)
    summary,cold=shared.read(root/'summary.json'),shared.read(cold_file)
    with tempfile.TemporaryDirectory(prefix='hyperraft-owner-turn-report-cold-') as directory:
        observed=validate_cold(root.parent/'cold',Path(directory))
    if observed!=cold:raise ValueError('cold summary differs from revalidated raw evidence')
    require_analysis_inputs(summary,cold_file.parent)
    paths=shared.read(cold_file.parent/'pipeline-paths.json');deep=shared.read(cold_file.parent/'pipeline-deep-summary.json');barriers=shared.read(cold_file.parent/'delivery-barriers.json')
    if any(set(view)!=set(VARIANTS) for view in (paths,deep,barriers)):
        raise ValueError('three complete before/after/J child populations required')
    stages,fixed,children=shared.populations(root,summary,VARIANTS,CHECKPOINTS)
    output.mkdir(parents=True,exist_ok=True)
    shared.evidence_bundle(root,cold_file,output,summary,cold,validation_stamp)
    evidence=output/'evidence.md';evidence.write_text(evidence.read_text().replace('63 sustained','27 sustained').replace('63 组持续','27 组持续').replace('normal_structural_review.py','normal_owner_turn_progress_report.py').replace('The workflow conclusion is not asserted here while this report is generated inside that workflow.','This offline report does not infer workflow conclusion from numerical validation.').replace('报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。','本报告离线读取原始证据；不从数值校验成功推断整个 Actions 工作流成功。'))
    pooled,waits={},{}
    for variant in VARIANTS[:2]:
        cohorts=barriers[variant]
        if len(cohorts)!=3 or any(c['status']!='PASS' or c['count']!=2048 for c in cohorts):raise ValueError('incomplete delivery cohort')
        pooled[variant]={key:shared.distribution([row['partsNanos'][key] for c in cohorts for row in c['rows']]) for key in PARTS}
        cases=[c for c in summary['samples'] if c['variant']==variant and c['kind']=='diagnostic']
        details=[wait_analysis(root/c['folder'],b) for c,b in zip(cases,cohorts)]
        waits[variant]=dict(cases=details,parts={key:shared.distribution([row['partsNanos'][key] for d in details for row in d['rows']]) for key in details[0]['parts']})
    increments=[shared.trial_increment_summary(summary,'H_BEFORE','H_AFTER',kind) for kind in shared.KINDS[:2]]
    target,identity=acceptance(fixed),provenance(summary['sources']['r5']['commit'])
    physical=physical_extract(root)
    physical['scope']['allocation']='Before/after whole-JVM heap allocation; per-method and direct/native allocation remain UNKNOWN.'
    physical['scope']['delivery']='Only first-round progress accounting for outer receipt collection/first admission changes. Admission cadence can affect later queues, batching and completion; exclusive causal shares remain UNKNOWN.'
    for name,value in [('pooled-stages',stages),('pooled-fixed',fixed),('pooled-children',children),('pooled-delivery',pooled),('delivery-barriers',barriers),('delivery-wait-detail',waits),('stage-increments',increments),('acceptance',target),('report-source',identity),('physical-counters',physical)]:
        (output/(name+'.json')).write_text(json.dumps(value,indent=2)+'\n')
    for language,zh in [('zh-CN',True),('en',False)]:
        shared.resource_overview(output,language,stages);chart=output/f'overview.{language}.svg';chart.write_text(chart.read_text().replace('S5 融合任务','已有融合任务').replace('S5 fused work','Existing fused work'))
        (output/f'flow.{language}.mmd').write_text(shared.flow(stages,zh));(output/f'mechanism.{language}.mmd').write_text(mechanism(zh))
        lines=overview(summary,fixed,target,identity,zh)+adoption_lines(fixed,zh)
        lines+=localize_shared_labels(shared.resource_lines(stages,language,zh),zh)
        lines+=[choose(zh,('诊断全程（含观察成本）：','Diagnostic E2E (including observer cost):')),'',choose(zh,('| 版本 | Mean/P99 ms |','| Variant | Mean/P99 ms |')),'|---|---:|']
        lines += [f'| {v} | {shared.pair(stages[v]["e2e"])} |' for v in VARIANTS]
        lines+=['',choose(zh,('诊断步骤不能与无阶段探针全程直接相减；最小叶子仅代表最小已观察操作，并非CPU指令级原子。墙钟含内部调用、排队、观察和暂停。','Do not subtract diagnostic stages from agent-free E2E. The smallest leaf is the smallest observed operation, not a CPU-instruction atomic cost; wall time includes internal calls, waits, observers and pauses.')),'']
        lines+=experiment_lines(summary,increments,zh)+physical_lines(physical,zh)
        lines+=['## '+choose(zh,('源码机制：两边如何推进','Source mechanisms: how both sides progress')),'','```mermaid',mechanism(zh).rstrip(),'```','',f'[Mermaid](mechanism.{language}.mmd)','',choose(zh,('这张图不为未测内部箭头编造耗时；数值在资源图和步骤表中。修正未扩大预算，也未改变提交、Apply、任期或持久化条件。','Untimed internal arrows have no invented durations; measurements are in resource figures and step tables. The fix enlarges no budget and retains commit, Apply, term and durability conditions.')),'']
        lines+=position_lines(summary,stages,children,paths,zh)
        lines+=localize_shared_labels(shared.children_lines(children,paths,deep,zh,VARIANTS),zh)
        lines+=delivery_lines(pooled,waits,zh)+localize_shared_labels(shared.cold_lines(cold,zh),zh)
        lines+=['## '+choose(zh,('结论边界与系统性下一步','Limits and systemic next steps')),'',choose(zh,('1、6、9、12 不是四个互不相关的慢函数：接纳更早会改变存储队列和发送批次，提交又依赖持久化投票，State 还依赖可恢复的提交进度。因此先用本次单变量验证真实入口的进展缺陷，再按同一请求关联前序存储任务、发送窗口和提交/State 条件。不要同时重写所有组件后失去归因。零拷贝与直接缓冲只减少部分复制/分配，不能消除这些依赖；本次结果既不能证明设计不可能超过 J，也不能保证最终达到两倍。超越 J 与达到一半延迟是不同门槛。专机、多机、长期容量和额外低负载公平性计时为 NOT RUN。','Positions 1, 6, 9 and 12 are not four unrelated slow functions. Earlier admission changes storage queues and send batches; commit depends on durable votes, and State on recoverable commit progress. First isolate the real-entry progress defect, then correlate preceding storage tasks, send windows and commit/State conditions along the same request. Rewriting every component together would lose attribution. Zero-copy/direct buffers remove only some copying/allocation, not these dependencies. This run neither proves the design cannot beat J nor guarantees half its latency. Beating J and halving its latency are distinct thresholds. Dedicated, multi-host, long-capacity and additional low-load fairness timing are NOT RUN.')),'','[Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)','']
        (output/f'README.{language}.md').write_text('\n'.join(lines))
    shared.check_local_links(output)
    return target


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('measurement','cold-summary','output'):parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args()
    print(json.dumps(report(args.measurement,args.cold_summary,args.output),indent=2))
