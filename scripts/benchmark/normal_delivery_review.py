#!/usr/bin/env python3
"""Bilingual result-delivery comparison from qualified, preserved raw populations."""
import argparse
import json
from pathlib import Path

import normal_structural_review as shared
from normal_delivery_stages import validation_stamp
from normal_delivery_barriers import PARTS

VARIANTS = ('H_BEFORE', 'H_S1', 'H_AFTER', 'JRAFT')
LABELS = (
    ('🧠 状态安装结束→索引可见', '🧠 Installed → visible applied index'),
    ('🧵 索引可见→通知开始（含后续 Apply/进度发布）', '🧵 Visible → notification (batch tail/progress publication)'),
    ('🧵 通知开始→响应决定', '🧵 Notification → response decision'),
    ('🧠 响应决定→本收条清理入队完成', '🧠 Decision → this receipt retired/enqueued'),
    ('🧵 清理入队完成→实际派发', '🧵 Retired/enqueued → actual delivery'),
    ('🧵 派发开始→调用方收到结果', '🧵 Delivery → caller completion'),
)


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
    for name, value in [('pooled-stages',stages), ('pooled-fixed',fixed), ('pooled-children',children), ('delivery-barriers',barriers), ('pooled-delivery',pooled)]:
        (output / (name + '.json')).write_text(json.dumps(value, indent=2)+'\n')
    increments = [shared.trial_increment_summary(summary,a,b,kind) for a,b in zip(VARIANTS[:2],VARIANTS[1:3]) for kind in shared.KINDS[:2]]
    (output/'stage-increments.json').write_text(json.dumps(increments,indent=2)+'\n')
    for language, zh in [('zh-CN',True),('en',False)]:
        choose = lambda a,b: a if zh else b
        lines = [choose('# 两步结果返回优化：整体与逐步骤对比','# Two result-delivery changes: overview and step comparison'),'']
        lines += [choose('D 是同探针未优化基线；A 逐条 Apply 通知；B 在 A 上分块清理并及时派发。36 组持续负载和 12 组冷首笔。参数 W1、32 条/批、同步持久化；三副本同 JVM、共享主机。CPU/堆分配为整个进程成本；不是生产容量或 zero-GC 证明。','D is the unchanged baseline with identical probes; A publishes each applied entry; B adds chunked retirement/delivery. 36 sustained and 12 cold cases, W1, batch32 and synchronous durability. Three replicas share one JVM on a hosted runner. CPU/heap allocation are process totals, not production capacity or zero-GC proof.'),'',f'[Actions](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]}) · [Evidence](evidence.md)','',choose('## 总：无阶段探针的全程及资源','## Overview: agent-free E2E and resources'),'','| Workload | Variant | Mean / P99 ms | TPS | CPU ms/request | Heap KiB/request |','|---|---|---:|---:|---:|---:|']
        for kind, cohort in fixed.items():
            for variant in VARIANTS:
                r = cohort[variant]
                lines.append(f'| {kind} | {variant} | {shared.pair(r["latency"])} | {r["tps"]:.1f} | {shared.unknown(r["cpuMsPerRequest"])} | {shared.unknown(r["allocatedKiBPerRequest"])} |')
        lines += ['',choose('累计顺序增量不是单独消融。逐次方向、Mean/P99、CPU/分配的原值见 [相邻增量](stage-increments.json)；不能相加 P99 或重叠阶段。','Cumulative increments are not isolated ablations. Per-trial directions and Mean/P99/CPU/allocation values are in [increments](stage-increments.json). Never add percentiles or overlapping spans.'),'']
        shared.resource_overview(output, language, stages)
        lines += shared.resource_lines(stages,language,zh)
        lines += [choose('## 第 5 项：互斥子区间','## Position 5: exclusive child intervals'),'','| Span | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |','|---|---:|---:|---:|---|']
        for key, labels in zip(PARTS,LABELS):
            lines.append('| '+labels[0 if zh else 1]+' | '+' | '.join(shared.pair(pooled[v][key]) for v in VARIANTS[:-1])+' | N/A |')
        lines += ['',choose('每条请求六段严格闭合到第 5 项。清理完成到派发包含其他收条清理、先前回调及线程停顿，不是纯清理 CPU。J 无这两道 H 批次门槛，用完整第 5 项及全程比较，不伪造零耗时。','All six children close exactly to position 5 per request. Retired-to-delivery includes other retirement, preceding callbacks and pauses, not pure cleanup CPU. J has no equivalent H barriers; compare its full 5 and E2E, never invented zeros.'),'']
        lines += [choose('### 等待窗口内实际观察到的工作（重叠视图，不再相加）','### Observed work inside waiting windows (overlays, not extra time)'), '', '| Overlay | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |', '|---|---:|---:|---:|']
        for key, labels in [('otherBusiness', ('通知之前的后续业务', 'Later business before notification')), ('otherRetirement', ('清理后到派发之间的其他收条清理', 'Other receipt retirement before delivery')), ('precedingCallbacks', ('清理后到派发之间的先前回调', 'Preceding callbacks before delivery'))]:
            lines.append('| '+labels[0 if zh else 1]+' | '+' | '.join(shared.pair(pooled[v]['overlays'][key]) for v in VARIANTS[:-1])+' |')
        lines += ['']
        for number, (key,title,_) in enumerate(shared.STAGES,1):
            a,b,j=(stages[v][key] for v in shared.FOCUS)
            lines += [f'### {number}. {shared.ZH[number-1] if zh else title}','','| D Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |','|---:|---:|---:|---:|',f'| {shared.pair(a)} | {shared.pair(b)} | {shared.pair(j)} | {shared.gap(b["meanMs"],j["meanMs"] if j else None)} |','',shared.WORK[number-1][0 if zh else 1],'']
            if number == 5:
                lines += [choose('已尝试：A 提前逐条通知，B 分块退休后派发；相邻结果和子段见上。真实收益必须同时体现在无阶段探针全程、P99 和资源，不能只凭局部等待下降。','Tried: A per-entry notification, then B chunked retirement/delivery. Compare adjacent results and children above. Validate local reductions against agent-free E2E, P99 and resources.'),'']
            else:
                lines += [shared.CAUSES[number-1][0 if zh else 1],'',choose('本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。','This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.'),'']
        lines += shared.children_lines(children,paths,deep,zh,VARIANTS)
        diagram = ['flowchart LR']
        for prefix, variant in [('D','H_BEFORE'),('A','H_S1'),('B','H_AFTER')]:
            diagram.append(f'  subgraph {prefix}["{prefix}: {variant}"]')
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
