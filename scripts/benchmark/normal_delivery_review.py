#!/usr/bin/env python3
"""Bilingual result-delivery comparison from qualified, preserved raw populations."""
import argparse
import json
import textwrap
from xml.sax.saxutils import escape
from pathlib import Path

import normal_structural_review as shared
from normal_delivery_stages import validation_stamp
from normal_delivery_barriers import PARTS
from normal_delivery_physical import extract as physical_extract
from normal_delivery_findings import lines as finding_lines
from normal_delivery_wait_analysis import analyze as wait_analysis

VARIANTS = ('H_BEFORE', 'H_S1', 'H_AFTER', 'JRAFT')
LABELS = (
    ('🧠 状态安装结束→索引可见', '🧠 Installed → visible applied index'),
    ('🧵 索引可见→通知开始（含后续 Apply/进度发布）', '🧵 Visible → notification (batch tail/progress publication)'),
    ('🧵 通知开始→响应决定', '🧵 Notification → response decision'),
    ('🧠 响应决定→本收条清理入队完成', '🧠 Decision → this receipt retired/enqueued'),
    ('🧵 清理入队完成→实际派发', '🧵 Retired/enqueued → actual delivery'),
    ('🧵 派发开始→调用方收到结果', '🧵 Delivery → caller completion'),
)


NEXT = (
('本轮未改接纳。若仍慢，按子段区分请求已经排队但 owner 未取走、owner 正在处理其他工作、索引预留本身；下一次只优化最大的已测区间。保留有界队列、索引顺序和任期检查，用同口径第 1+9 项及全程验收，避免把等待后移。', 'Admission is unchanged here. If slow, separate an enqueued request not yet consumed, other owner work and index reservation itself. Target the largest measured child next. Preserve bounded capacity, index ordering and term checks; validate positions 1+9 and E2E to detect displaced waits.'),
('第 2 项是总等待，不应另加线程或单独优化；先用第 9/12 项定位到底是提交前还是 Apply 前。用两段逐请求闭合检查排除重复计时。', 'Position 2 is an aggregate wait, not a separate optimization target. Use 9/12 to distinguish pre-commit from pre-Apply waiting and verify per-request closure.'),
('若计算仍占主要差额，先关联账户计算的分配、编码和同线程暂停；只减少重复计算或分配，不改变账户业务结果。固定业务输入验证结果和无探针全程，本轮未测试新的算法。', 'If computation dominates the gap, correlate account allocation, encoding and same-thread pauses. Remove redundant work without changing account results; validate fixed-input outcomes and agent-free E2E. No algorithm change was tested here.'),
('保持状态安装顺序与计算结果一致。若尾部突出，核对状态复制、对象分配及暂停证据，再决定是否复用不可变结果；不凭短方法的长尾认定锁竞争。本轮未改状态安装。', 'Preserve state-install order and computed results. If tails dominate, inspect copying, allocation and pause evidence before considering immutable-result reuse. A short method with a long tail does not establish contention. Installation is unchanged here.'),
('A 与 B 分别检验两道批次门槛。后续只针对仍大的互斥子段：通知前剩余时间看进度发布，通知到决定看结果 worker 接手，派发前看其他清理/回调与剩余。不能把回调放回 State 线程，也不能在 Apply 前成功。进一步方案尚未运行。', 'A and B test the two batching barriers separately. Target only the remaining large exclusive child: progress publication before notice, result-worker handoff before decision, or other cleanup/callbacks and remainder before delivery. Keep callbacks off State and never succeed before Apply. Further proposals are NOT RUN.'),
('若存储排队增加，先对照实际批次和在途任务，判断是否更早返回结果使下一批更早进入。不能越过 FIFO 依赖；下一次可验证有界合批，但须同时看低负载尾部和跨 Group 公平性。本轮未调存储批次。', 'If storage queueing rises, compare actual batches and inflight work: earlier results may admit the next work sooner. Preserve FIFO dependencies. A later bounded-batching experiment must include low-load tails and cross-Group fairness; storage batching was not tuned here.'),
('先核对日志数据和恢复元数据各自 force 的次数、批次大小与耗时，再判断有界合批是否值得。不能关闭 sync、减少崩溃恢复所需信息，或将同步成功替换成内存入队成功。本轮保留原持久化路径。', 'Compare data/metadata force counts, batch sizes and durations before proposing bounded batching. Do not disable sync, omit recovery information or replace durable success with memory admission. Persistence is unchanged here.'),
('按首次 ACK 对端身份看网络送达、对端排队/落盘和 ACK 返回；只优化最大的已确认部分。保持 W1 与每批 32 条可比。网络时间包含对端工作，不能用换协议解释所有差额；本轮未换传输。', 'Use the identified first-ACK peer to separate outbound transport, follower queue/disk and ACK return. Target the largest confirmed part and preserve W1/batch32. This is not pure network RTT; transport was not changed here.'),
('分别看发前、首次发送到 ACK、ACK 到提交派发。若结果返回优化只改变这些区间，先核对实际批次与请求到达节奏，不能当成提交算法改进。下一步只改最大剩余子段，保留本地持久化、term 和多数派条件。', 'Inspect pre-send, send-to-ACK and ACK-to-commit-dispatch separately. If result-delivery changes these spans, first check batches and arrival cadence; this is not evidence of a new commit algorithm. Target the largest residual child while preserving local durability, term and quorum requirements.'),
('本轮不取消提交持久化任务；J 的 N/A 不能当作可直接删掉 H 任务的依据。若排队仍大，关联前序 append、合并提交和消费者开始时刻，验证减少重复任务，而非绕过日志依赖。', 'Do not remove commit persistence because J has N/A. If queueing remains large, correlate preceding append work, coalesced commits and consumer start to test redundant-work reduction without bypassing log dependencies.'),
('按子操作核对校验、数据/元数据发布及晚记录标记；完整任务可能延伸到 Apply 后。先分清请求真正等待了多少，再讨论优化。不可用删持久化或改变恢复语义来获得表面收益。', 'Inspect validation, data/metadata publication and late markers. The full task can extend beyond Apply; identify actual request waiting before optimizing. Never remove durability or change recovery semantics for apparent gains.'),
('区分提交完成条件、State 排队和前序业务 Apply。A 改的是后续通知位置，可能同时改变 State 每批执行节奏；应结合第 3/4/5 项和全程看收益。不要把已越过 Apply 的第 11 项尾部再次相加。', 'Separate commit readiness, State queueing and preceding business Apply. A changes notification placement and may change State batch cadence; assess 3/4/5 and E2E together. Never add the part of 11 occurring after Apply again.'),
)


def barrier_chart(output, language, pooled):
    zh = language == 'zh-CN'
    title = '第 5 项：六个互斥子区间' if zh else 'Position 5: six exclusive child intervals'
    names = ['D 改造前', 'A 逐条通知', 'B 分块派发'] if zh else ['D Before', 'A Per-entry notice', 'B Chunked delivery']
    colors = ['#64748b', '#2778b4', '#15917f']
    maximum = max(pooled[v][k]['meanMs'] for v in VARIANTS[:-1] for k in PARTS) or 1
    lines = ['<svg xmlns="http://www.w3.org/2000/svg" width="1400" height="900" viewBox="0 0 1400 900">',
             '<rect width="1400" height="900" fill="#f8fafc"/>',
             '<g font-family="Arial, PingFang SC, sans-serif" fill="#1e293b">',
             f'<text x="35" y="45" font-size="26" font-weight="bold">{title}</text>']
    for column, name in enumerate(names):
        lines.append(f'<text x="{430+column*310}" y="95" font-size="20" font-weight="bold">{escape(name)}</text>')
    for row, (key, labels) in enumerate(zip(PARTS, LABELS)):
        y = 140 + row * 110
        lines.append(f'<path d="M30 {y-25} H1370" stroke="#dbe3eb"/>')
        for offset, label in enumerate(textwrap.wrap(labels[0 if zh else 1], width=20 if zh else 36)):
            lines.append(f'<text x="35" y="{y+offset*22}" font-size="17">{escape(label)}</text>')
        for column, variant in enumerate(VARIANTS[:-1]):
            x = 430 + column * 310
            value = pooled[variant][key]
            lines.append(f'<rect x="{x}" y="{y-10}" width="{value["meanMs"]/maximum*260:.3f}" height="24" rx="3" fill="{colors[column]}"/>')
            lines.append(f'<text x="{x}" y="{y+42}" font-size="17">{value["meanMs"]:.3f} / {value["p99Ms"]:.3f} ms</text>')
    caption = ('条长=Mean，所有行共用刻度；数字=Mean / P99。子段分位数不可相加。' if zh else 'Bars = Mean on one shared scale; labels = Mean / P99. Never add child percentiles.')
    note = ('JRaft 无这两道 H 门槛，对应子段 N/A；完整第 5 项与全程见总表。' if zh else 'JRaft has no matching H barriers: children are N/A; compare full position 5 and E2E.')
    lines += [f'<text x="35" y="835" font-size="17">{caption}</text>', f'<text x="35" y="870" font-size="17">{note}</text>', '</g></svg>']
    (output / f'barriers.{language}.svg').write_text('\n'.join(lines)+'\n')


def report(root, cold_file, output):
    summary, cold = shared.read(root / 'summary.json'), shared.read(cold_file)
    paths = shared.read(cold_file.parent / 'pipeline-paths.json')
    deep = shared.read(cold_file.parent / 'pipeline-deep-summary.json')
    barriers = shared.read(cold_file.parent / 'delivery-barriers.json')
    stages, fixed, children = shared.populations(root, summary, VARIANTS, ('before', 's1', 'r5'))
    output.mkdir(parents=True, exist_ok=True)
    shared.evidence_bundle(root, cold_file, output, summary, cold, validation_stamp)
    evidence = output / 'evidence.md'
    evidence.write_text(evidence.read_text().replace('63 sustained', '36 sustained')
                        .replace('63 组持续', '36 组持续')
                        .replace('normal_structural_review.py', 'normal_delivery_review.py'))
    pooled = {}
    for variant in VARIANTS[:-1]:
        cohorts = barriers[variant]
        if len(cohorts) != 3 or any(c['status'] != 'PASS' or c['count'] != 2048 for c in cohorts):
            raise ValueError('incomplete stage-5 cohort')
        pooled[variant] = {key: shared.distribution([row['partsNanos'][key] for c in cohorts for row in c['rows']]) for key in PARTS}
        pooled[variant]['overlays'] = {key: shared.distribution([row['overlappingObservedWorkNanos'][key] for c in cohorts for row in c['rows']]) for key in ('otherBusiness', 'otherRetirement', 'precedingCallbacks')}
    waits = {}
    for variant in VARIANTS[:-1]:
        cases = [case for case in summary['samples'] if case['variant'] == variant and case['kind'] == 'diagnostic']
        details = [wait_analysis(root / case['folder'], barrier) for case, barrier in zip(cases, barriers[variant])]
        waits[variant] = dict(cases=details, parts={key: shared.distribution([
            row['partsNanos'][key] for detail in details for row in detail['rows']])
            for key in details[0]['parts']})
    (output / 'delivery-wait-detail.json').write_text(json.dumps(waits, indent=2)+'\n')
    for name, value in [('pooled-stages',stages), ('pooled-fixed',fixed), ('pooled-children',children), ('delivery-barriers',barriers), ('pooled-delivery',pooled)]:
        (output / (name + '.json')).write_text(json.dumps(value, indent=2)+'\n')
    physical = physical_extract(root)
    (output/'physical-counters.json').write_text(json.dumps(physical,indent=2)+'\n')
    increments = [shared.trial_increment_summary(summary,a,b,kind) for a,b in zip(VARIANTS[:2],VARIANTS[1:3]) for kind in shared.KINDS[:2]]
    (output/'stage-increments.json').write_text(json.dumps(increments,indent=2)+'\n')
    for language, zh in [('zh-CN',True),('en',False)]:
        choose = lambda a,b: a if zh else b
        lines = [choose('# 两步结果返回优化：整体与逐步骤对比','# Two result-delivery changes: overview and step comparison'),'']
        lines += [choose('D 是同探针未优化基线；A 逐条 Apply 通知；B 在 A 上分块清理并及时派发。36 组持续负载和 12 组冷首笔。对比 JRaft 1.4.1；参数 W1、32 条/批、同步持久化；三副本同 JVM、共享主机。CPU/堆分配为整个进程成本；不是生产容量或 zero-GC 证明。','D is the unchanged baseline with identical probes; A publishes each applied entry; B adds chunked retirement/delivery. 36 sustained and 12 cold cases against JRaft 1.4.1, W1, batch32 and synchronous durability. Three replicas share one JVM on a hosted runner. CPU/heap allocation are process totals, not production capacity or zero-GC proof.'),'',f'[Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]}) · [Evidence](evidence.md)','',choose('## 总：无阶段探针的全程及资源','## Overview: agent-free E2E and resources'),'','| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request |','|---|---|---:|---:|---:|---:|']
        for kind, cohort in fixed.items():
            for variant in VARIANTS:
                r = cohort[variant]
                lines.append(f'| {kind} | {variant} | {shared.pair(r["latency"])} / {r["latency"]["p999Ms"]:.3f} | {r["tps"]:.1f} | {shared.unknown(r["cpuMsPerRequest"])} | {shared.unknown(r["allocatedKiBPerRequest"])} |')
        lines += ['', choose('**结论：两步改造及验证完成，但性能采用未通过。** B 默认全程和 CPU 比 D 更差，仍慢于 JRaft；具体得失与下一步见第 5 项分析。', '**Verdict: both changes and validation are complete, but performance adoption is not accepted.** B regresses default E2E and CPU versus D and remains slower than JRaft; the position-5 analysis explains gains, losses and next steps.'), '', choose('测量日期：2026-11-13。当前生产代码与 B 相同；共同 Benchmark 来源 ', 'Measured 2026-11-13. Current production code matches B; common Benchmark source ') + '`' + summary['sources']['r5']['commit'] + '`。' + choose('测量后的改动仅补充离线分析、报告与证据，不是新一轮计时。', 'Post-measurement changes add offline analysis, report and evidence only; this is not another timed run.'), '', choose('固定负载没有 Java agent/阶段探针，但 benchmark.observe 生产计数开启。512 条预热使用同 JVM 的另一套 fleet，计时 fleet 重建；history 先写入 4096 条历史再记录计数基线。堆分配不含 direct/native/mmap。三次轮换顺序的总位置为 7 或 8，不是完全均衡；不做独立请求显著性推断。生产 RPC 正确性有验证，网络客户端 RPC 性能并非本轮嵌入式计时对象。', 'Fixed work has no Java agent/stage probes, but benchmark.observe production counters remain enabled. The 512 warmup writes use another fleet in the same JVM; the timed fleet is rebuilt. History preloads 4096 writes before counter baselines. Heap excludes direct/native/mmap. Three rotated trials have position sums of 7 or 8, not perfect balance; requests are not independent significance samples. Production RPC correctness is tested, but network-client RPC performance is outside this embedded benchmark.'), '']
        lines += ['',choose('累计顺序增量不是单独消融。逐次方向、Mean/P99、CPU/分配的原值见 [相邻增量](stage-increments.json)；不能相加 P99 或重叠阶段。','Cumulative increments are not isolated ablations. Per-trial directions and Mean/P99/CPU/allocation values are in [increments](stage-increments.json). Never add percentiles or overlapping spans.'),'']
        shared.resource_overview(output, language, stages)
        resource_file = output / f'overview.{language}.svg'
        resource_file.write_text(resource_file.read_text().replace('S5 融合任务', '已有融合任务').replace('S5 fused work', 'Existing fused work'))
        lines += shared.resource_lines(stages,language,zh)
        barrier_chart(output, language, pooled)
        lines += [f'![Stage 5](barriers.{language}.svg)', '']
        lines += [choose('## 第 5 项：互斥子区间','## Position 5: exclusive child intervals'),'','| Span | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |','|---|---:|---:|---:|---|']
        for child_number, (key, labels) in enumerate(zip(PARTS,LABELS), 1):
            lines.append('| 5.N'+str(child_number)+' '+labels[0 if zh else 1]+' | '+' | '.join(shared.pair(pooled[v][key]) for v in VARIANTS[:-1])+' | N/A |')
        lines += ['',choose('5.N1～5.N6 是新增互斥视图，原有 5.1～5.6 细节保留，不能将两套视图相加。每条请求六段严格闭合到第 5 项。“通知开始→响应决定”从通知调用开始计时，包含通知调用本身与 worker 接手，不能全部叫队列等待。清理完成到派发包含其他收条清理、先前回调及线程停顿，不是纯清理 CPU。J 无这两道 H 批次门槛，用完整第 5 项及全程比较，不伪造零耗时。','5.N1–5.N6 are a new exclusive view; legacy 5.1–5.6 details remain and must not be added to it. All six children close exactly to position 5 per request. Notification-to-decision starts at notification invocation, including that call and worker handoff; it is not pure queue waiting. Retired-to-delivery includes other retirement, preceding callbacks and pauses, not pure cleanup CPU. J has no equivalent H barriers; compare its full 5 and E2E, never invented zeros.'),'']
        lines += [choose('### 等待窗口内实际观察到的工作（重叠视图，不再相加）','### Observed work inside waiting windows (overlays, not extra time)'), '', '| Overlay | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |', '|---|---:|---:|---:|']
        for key, labels in [('otherBusiness', ('通知之前的后续业务', 'Later business before notification')), ('otherRetirement', ('清理后到派发之间的其他收条清理', 'Other receipt retirement before delivery')), ('precedingCallbacks', ('清理后到派发之间的先前回调', 'Preceding callbacks before delivery'))]:
            lines.append('| '+labels[0 if zh else 1]+' | '+' | '.join(shared.pair(pooled[v]['overlays'][key]) for v in VARIANTS[:-1])+' |')
        lines += ['']
        lines += [choose('### 将两道门槛中的工作继续分开（各自互斥）', '### Exclusive work partitions within each barrier'), '',
                  '| Parent / child | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |', '|---|---:|---:|---:|']
        for key, labels in [
            ('notificationLaterApply', ('通知前：后续完整 Apply（含结果编码）', 'Before notice: later complete Apply (including result encoding)')),
            ('notificationPriorNotices', ('通知前：前面请求的通知调用（墙钟）', 'Before notice: earlier notification calls (wall time)')),
            ('notificationRemaining', ('通知前：剩余时间（进度发布、探针及暂停等）', 'Before notice: remainder (progress publication, probes, pauses)')),
            ('decisionOtherRetirement', ('通知到决定：同 worker 的其他清理', 'Notice to decision: other cleanup on this worker')),
            ('decisionPriorCallbacks', ('通知到决定：同 worker 的先前回调', 'Notice to decision: earlier callbacks on this worker')),
            ('decisionWaitRemaining', ('通知到决定：剩余未归因时间', 'Notice to decision: unattributed remainder')),
            ('ownRetirement', ('本收条清理：七个已测操作', 'Own cleanup: seven measured operations')),
            ('decisionRemaining', ('本收条清理：决定及操作间剩余时间', 'Own cleanup: decision and inter-operation remainder')),
            ('otherRetirement', ('派发前：其他收条清理', 'Before delivery: other receipt retirement')),
            ('priorCallbacksExcludingRetirement', ('派发前：前面回调（扣除嵌套清理）', 'Before delivery: preceding callbacks, excluding nested retirement')),
            ('dispatchRemaining', ('派发前：上述操作之外的剩余时间', 'Before delivery: remaining time outside those operations'))]:
            lines.append('| '+labels[0 if zh else 1]+' | '+' | '.join(shared.pair(waits[v]['parts'][key]) for v in VARIANTS[:-1])+' |')
        lines += ['', choose('前三行合成“索引可见→通知”；接着三行合成“通知→响应决定”；再两行合成“响应决定→清理完成”；最后三行合成“清理完成→派发”。逐请求纳秒闭合，P99 不相加。剩余时间是未归因，不等于空闲或操作系统调度。APPLY_EXECUTE 是墙钟，仍可含暂停；不应解释成纯业务 CPU。', 'The first three rows partition visible-to-notification; the next three partition notification-to-decision; the next two partition decision-to-retired; the final three partition retired-to-delivery. Each request closes in nanoseconds; P99 values do not add. Remainder is unattributed, not inferred idleness or OS scheduling. APPLY_EXECUTE is wall time including possible pauses, not pure business CPU.'), '']
        lines += finding_lines(fixed, stages, pooled, waits, children, physical, zh)
        lines += [choose('## 分：1～12 项逐步骤对照', '## Details: positions 1–12'), '']
        for number, (key,title,_) in enumerate(shared.STAGES,1):
            a,m,b,j=(stages[v][key] for v in VARIANTS)
            lines += [f'### {number}. {shared.ZH[number-1] if zh else title}','','| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |','|---:|---:|---:|---:|---:|',f'| {shared.pair(a)} | {shared.pair(m)} | {shared.pair(b)} | {shared.pair(j)} | {shared.gap(b["meanMs"],j["meanMs"] if j else None)} |','',shared.WORK[number-1][0 if zh else 1],'']
            if number == 5:
                lines += [shared.CAUSES[4][0 if zh else 1], '']
                lines += [choose('已尝试：A 提前逐条通知，B 分块退休后派发；相邻结果和子段见上。真实收益必须同时体现在无阶段探针全程、P99 和资源，不能只凭局部等待下降。','Tried: A per-entry notification, then B chunked retirement/delivery. Compare adjacent results and children above. Validate local reductions against agent-free E2E, P99 and resources.'),'']
            else:
                lines += [shared.CAUSES[number-1][0 if zh else 1].replace('S4 将外层编码', '现有实现将外层编码').replace('因此 S3→S4 的 9A 降低', '因此任何 9A 降低').replace('S4 defers outer encoding', 'The existing implementation defers outer encoding').replace('Evaluate S3→S4 changes', 'Evaluate any 9A reduction'),'',choose('本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。','This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.'),'']
            lines += [choose('**下一步与验证。** ', '**Next step and validation.** ') + NEXT[number-1][0 if zh else 1], '']
            lines += [f'[{choose("源码／计时归属", "Source / timing owner")}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{shared.SOURCE_OWNERS[number-1]}) · [raw](pooled-stages.json) · `{key}`', '']
            if number == 5:
                lines += [f'[Apply notification](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) · [Exclusive evidence](delivery-wait-detail.json)', '']
        lines += shared.children_lines(children,paths,deep,zh,VARIANTS)
        diagram = ['flowchart LR']
        for prefix, variant in [('D','H_BEFORE'),('A','H_S1'),('B','H_AFTER')]:
            title = {'D': choose('改造前', 'Before'), 'A': choose('逐条 Apply 通知', 'Per-entry Apply notice'), 'B': choose('加上分块派发', 'Plus chunked delivery')}[prefix]
            diagram.append(f'  subgraph {prefix}["{prefix}: {title}"]')
            diagram.append('    direction TB')
            for index, (key, labels) in enumerate(zip(PARTS, LABELS), 1):
                timing = shared.pair(pooled[variant][key])
                diagram.append(f'    {prefix}{index}["{labels[0 if zh else 1]}<br/>{timing} ms Mean / P99"]')
            diagram.append('    '+' --> '.join(f'{prefix}{i}' for i in range(1,7)))
            diagram.append('  end')
        diagram.append('  D ~~~ A ~~~ B')
        (output/f'delivery.{language}.mmd').write_text('\n'.join(diagram)+'\n')
        lines += [choose('## 第 5 项三个版本的流程对照','## Position 5 across all three checkpoints'),'','```mermaid',*diagram,'```','',f'[Mermaid](delivery.{language}.mmd)','']
        lines += shared.cold_lines(cold,zh)
        lines += ['',choose('旧报告保留；跨机器、长稳压测和其他改造顺序 NOT_RUN。','Old reports are preserved; multi-host, soak and alternative change orders are NOT_RUN.'),'']
        (output/f'flow.{language}.mmd').write_text(shared.flow(stages,zh))
        (output/f'README.{language}.md').write_text('\n'.join(lines))
    shared.check_local_links(output)


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('measurement','cold-summary','output'):
        parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args()
    report(args.measurement,args.cold_summary,args.output)
