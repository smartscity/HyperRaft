#!/usr/bin/env python3
"""Bilingual evidence-bound stage review for the five-change fixed-work experiment."""
import argparse
from collections import defaultdict
from html import escape
import json
import math
from pathlib import Path

from normal_five_changes import reduce_output, VARIANTS
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES
from normal_matrix_resources import lifecycle

ZH = ['准入等待', '接纳至 Apply（9+12）', '业务计算', '状态安装', '结果交付', '存储任务排队',
      'Leader 日志持久化', '首次发送至 ACK', '接纳至提交派发', 'commit 任务排队', 'commit 元数据持久化', '提交派发至 Apply']
RESOURCE = ['调度 / 内存', '复合区间', 'CPU', 'CPU / 堆分配', '调度 / 内存', '共享 I/O 队列',
            '磁盘 force / 元数据', '网络 + Follower 磁盘 + ACK 消费', '调度 + 磁盘 + 复制',
            '共享 I/O 队列', '磁盘 / 目录 force', '前序 Apply + 读取 + 调度']
EN_RESOURCE = ['Scheduling / memory', 'Composite interval', 'CPU', 'CPU / allocation', 'Scheduling / memory',
               'Shared I/O queue', 'Disk force / metadata', 'Network + follower disk + ACK handling',
               'Scheduling + disk + replication', 'Shared I/O queue', 'Disk / directory force',
               'Prior Apply + retrieval + scheduling']
PAIRS = [('1', 'R0_COPY', 'R1_COPY'), ('2', 'R1_COPY', 'R2_SHARED'), ('3', 'R2_SHARED', 'R3_SHARED'),
         ('4 default', 'R3_SHARED', 'R4_W1'), ('4 window 2', 'R4_W1', 'R4_W2'),
         ('4 window 4', 'R4_W1', 'R4_W4'), ('4 window 8', 'R4_W1', 'R4_W8'),
         ('5', 'R4_W1', 'R5_W1'), ('J business', 'J_COPY', 'J_SHARED')]


def text(x, y, value, size=14, color='#23334d', anchor='start'):
    return f'<text x="{x}" y="{y}" fill="{color}" font-size="{size}" text-anchor="{anchor}">{escape(str(value))}</text>'


def resource_icon(x, y, kind):
    start = f'<g transform="translate({x},{y})" stroke="#65758a" fill="none" stroke-width="1.2">'
    if kind == 'disk':
        shape = '<path d="M0 3v10c0 4 16 4 16 0V3"/><ellipse cx="8" cy="3" rx="8" ry="3"/><path d="M0 9c0 4 16 4 16 0"/>'
    elif kind == 'network':
        shape = '<path d="M3 3l10 5-10 6"/><circle cx="3" cy="3" r="2.3"/><circle cx="13" cy="8" r="2.3"/><circle cx="3" cy="14" r="2.3"/>'
    elif kind == 'cpu':
        shape = '<rect x="3" y="3" width="10" height="10" rx="1"/><path d="M6 0v3m4-3v3M6 13v3m4-3v3M0 6h3m-3 4h3m10-4h3m-3 4h3"/>'
    else:
        shape = '<rect x="0" y="1" width="16" height="4" rx="1"/><rect x="0" y="7" width="16" height="4" rx="1"/><rect x="0" y="13" width="16" height="4" rx="1"/>'
    return start+shape+'</g>'


def stages_svg(output, language, stages, candidate='R5_W1', label='HyperRaft R5 / window 1'):
    zh = language == 'zh-CN'
    h, j = stages[candidate], stages['J_SHARED']
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" width="1400" height="1140" viewBox="0 0 1400 1140">',
        '<rect width="1400" height="1140" fill="#f4f7fc"/>',
        '<g font-family="Arial, PingFang SC, sans-serif">',
        text(38, 44, '普通写入：十二位置对照' if zh else 'Normal writes: twelve measured positions', 26),
        text(38, 76, 'SHARED 同业务；每条显示 Mean / P99，单位 ms。条长为对数刻度，细线为 P99。' if zh else
             'Same SHARED business model. Mean / P99 in ms. Bars use a logarithmic scale; thin lines show P99.', 15),
        text(385, 116, label, 20, '#2075bc'), text(890, 116, 'JRaft SHARED', 20, '#ca7632')]
    maximum = max(row['p99Ms'] for v in [h, j] for row in v.values() if row)
    scale = lambda value: 405 * math.log1p(value*1000)/math.log1p(maximum*1000)
    for i, (key, title, _) in enumerate(STAGES):
        y = 155+i*72
        parts += [f'<rect x="25" y="{y-24}" width="1350" height="65" rx="8" fill="white"/>',
                  text(40, y, f'{i+1}. {ZH[i] if zh else title}', 14),
                  resource_icon(40, y+8, 'disk' if i in [6,10] else 'network' if i == 7 else 'cpu' if i in [2,3] else 'memory'),
                  text(63, y+20, RESOURCE[i] if zh else EN_RESOURCE[i], 11, '#65758a')]
        for x, color, values in [(385, '#2075bc', h), (890, '#ca7632', j)]:
            value = values[key]
            if value is None:
                parts += [text(x, y, 'N/A — 独立阶段未暴露' if zh else 'N/A — no separate exposed stage', 13)]
                continue
            parts += [text(x, y-3, f'{value["meanMs"]:.3f} / {value["p99Ms"]:.3f}', 14, color),
                f'<line x1="{x}" y1="{y+15}" x2="{x+scale(value["p99Ms"]):.2f}" y2="{y+15}" stroke="{color}" stroke-width="2"/>',
                f'<line x1="{x+scale(value["p99Ms"]):.2f}" y1="{y+3}" x2="{x+scale(value["p99Ms"]):.2f}" y2="{y+26}" stroke="{color}" stroke-width="2"/>',
                f'<rect x="{x}" y="{y+8}" width="{max(1,scale(value["meanMs"])):.2f}" height="14" rx="3" fill="{color}"/>']
    parts += [text(38, 1040, '磁盘、网络、内存是参与资源；并非把整个区间归因为该资源。JVM / GC / 抢占可影响多处。' if zh else
                    'Resource labels identify participants, not exclusive causation. JVM, GC and preemption may affect many stages.', 15),
              text(38, 1070, '2 = 9 + 12；6/7/8、10/11 为嵌套或并行区间。不可相加全部十二项，也不可相加 P99。' if zh else
                    '2 = 9 + 12. 6/7/8 and 10/11 overlap or nest. Do not sum all twelve positions or their P99s.', 15),
              text(38, 1100, '固定 2,048 请求 × 3 轮诊断；独立于 4,096 请求的无探针性能结果。' if zh else
                    '2,048 fixed requests × 3 diagnostic rounds; separate from the 4,096-request probe-free results.', 15), '</g></svg>']
    (output/f'stages.{language}.svg').write_text('\n'.join(parts))


def flow_diagram(stages, zh, candidate='R5_W1', label='HyperRaft R5'):
    lines = ['```mermaid', 'flowchart LR']
    for prefix, variant, label in [('H', candidate, label), ('J', 'J_SHARED', 'JRaft SHARED')]:
        lines += [f'  subgraph {prefix}["{label}"]', '    direction TB']
        for number in [1, 9, 12, 3, 4, 5]:
            key, title, _ = STAGES[number-1]
            value = stages[variant][key]
            name = ZH[number-1] if zh else title
            resource = RESOURCE[number-1] if zh else EN_RESOURCE[number-1]
            lines += [f'    {prefix}{number}["{number}. {name}<br/>{value["meanMs"]:.3f} / {value["p99Ms"]:.3f} ms<br/>{resource}"]']
        lines += [f'    {prefix}1 --> {prefix}9 --> {prefix}12 --> {prefix}3 --> {prefix}4 --> {prefix}5', '  end']
    lines += ['```', ('各节点：Mean / P99。其余嵌套位置见上方十二项对照；箭头表示流程顺序，不表示各段 P99 可相加。' if zh else
                      'Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.')]
    return lines


def stage_review(stages, zh):
    # Proposed next experiments, not claims that an unmeasured mechanism caused a span.
    advice = [
        ('结合有界 owner 推进检查准入；分别测锁等待与待调度时间，保持相同 inflight 和跨 Group 公平性。',
         'Check admission after bounded owner continuation; measure monitor wait and runnable delay separately at matched inflight and cross-group load.'),
        ('这是 9+12 的复合区间；按同一请求核对总和，以 E2E 和尾部判定，不能重复计算收益。',
         'This is 9+12. Verify same-request sums and decide using E2E and tails; do not count gains twice.'),
        ('保持相同账户和校验语义；只有 CPU profile 定位后再改计算，复验同请求结果和快照。',
         'Preserve account and validation semantics. Change computation only after CPU profiling, then compare identical outcomes and snapshots.'),
        ('用 COPY/SHARED 配对及历史分桶验证结构共享；检查 Java 分配、旧根不可变、完整回执与 outbox。',
         'Use paired COPY/SHARED and history buckets to validate sharing; check Java allocation, immutable old roots and complete receipts/outbox.'),
        ('分离 Future 完成到驱动观察的延迟；验证回调线程与轮询开销，避免把驱动延迟算成协议工作。',
         'Separate future completion from driver observation; inspect callback ownership and polling cost before assigning it to protocol work.'),
        ('检查共享 I/O 排队和 owner 完成回收；与物理 I/O 区间分开，测负载下队列界限。',
         'Inspect shared I/O queuing and owner completion collection separately from physical I/O; verify queue bounds under load.'),
        ('保留同步持久化语义；结合 force 次数/批次字节与物理指标，专用磁盘复验，不用异步落盘换取低延迟。',
         'Preserve synchronous durability. Compare force counts, batch bytes and physical metrics; recheck on dedicated storage.'),
        ('此段含网络、Follower 落盘与 ACK 消费；分别观察收发、durable 和消费时刻，再用网络隔离实验核验。',
         'This span includes transport, follower persistence and ACK handling. Observe each boundary and validate with isolated-network experiments.'),
        ('对比内存 HIT、首次发送前等待、窗口占用和早到 ACK；保持 commit 资格，依据全程选择窗口。',
         'Compare memory hits, pre-send wait, occupancy and early ACKs; retain commit eligibility and select windows using E2E outcomes.'),
        ('JRaft 没有同义独立标记，不能填零；HyperRaft 需分离队列等待与前序存储任务。',
         'JRaft exposes no equivalent standalone marker; do not fill zero. Separate HyperRaft queue wait from preceding storage work.'),
        ('JRaft 缺少同义边界，不直接判胜负；记录元数据/目录 force，任何合并须保持持久化与恢复契约。',
         'No equivalent JRaft boundary supports a direct ranking. Record metadata/directory force; any coalescing must preserve durability and recovery.'),
        ('区分前序业务、读取与调度交集；补精确 durable 发布边界才能完成 tD/tP/tA 拆分，提交提前可能令该段变长。',
         'Separate prior-business, retrieval and scheduling intersections. Exact durable publication is still needed for tD/tP/tA; earlier commit dispatch can lengthen this span.')]
    lines = ['', ('## 逐步骤判断与下一步验证' if zh else '## Per-position assessment and next verification'), '',
             '| '+('位置 | 观测优劣（R5 对 JRaft SHARED） | 怎么更优、如何证伪 |' if zh else
                    'Position | Observed R5 vs JRaft SHARED | Improvement candidate and falsification |'), '|---|---|---|']
    for i, (key, title, _) in enumerate(STAGES):
        a, b = stages['R5_W1'][key], stages['J_SHARED'][key]
        if a is None or b is None:
            finding = '不具备同义独立测量，不排名。' if zh else 'No comparable separate boundary; no ranking.'
        else:
            mean, tail = a['meanMs']-b['meanMs'], a['p99Ms']-b['p99Ms']
            finding = (f'Mean 差 {mean:+.3f} ms；P99 差 {tail:+.3f} ms。负值较好，正值较差。' if zh else
                       f'Mean difference {mean:+.3f} ms; P99 difference {tail:+.3f} ms. Negative is better; positive is worse.')
        lines.append(f'| {i+1}. {ZH[i] if zh else title} | {finding} | {advice[i][0 if zh else 1]} |')
    return lines


def mechanism_review(summary, stages, zh):
    lines = ['', ('## 独立改动对应的阶段证据' if zh else '## Stage evidence for each isolated change'), '',
             ('这里使用独立的诊断样本；每格是 Mean / P99（ms），不与无探针时延相减。' if zh else
              'These are separate diagnostic samples. Each cell is Mean / P99 (ms); do not subtract these values from probe-free latency.'), '',
             '| Phase | Before → after | Position | Before ms | After ms |', '|---|---|---|---:|---:|']
    focuses = {'1':[1,8,9,12], '2':[3,4,12], '3':[8,9,12], '5':[1,9,12], 'J business':[3,4,12]}
    for phase, before, after in PAIRS:
        for number in focuses.get(phase, [8,9,12]):
            key, title, _ = STAGES[number-1]
            a, b = stages[before][key], stages[after][key]
            lines.append(f'| {phase} | {before} → {after} | {number}. {ZH[number-1] if zh else title} | {a["meanMs"]:.3f} / {a["p99Ms"]:.3f} | {b["meanMs"]:.3f} / {b["p99Ms"]:.3f} |')
    lines += ['', ('## 复制推进：发送前等待与窗口' if zh else '## Replication progress: pre-send wait and windows'), '',
              ('槽交集包含排队、执行与 owner 回收，不是纯磁盘；占用率是至少一个 data flight 在途的时间比例，不是窗口填充率。窗口字节为日志载荷及固定条目开销，不等于 JVM 堆占用。' if zh else
               'Slot intersections include queueing, execution and owner collection, not pure disk time. Occupancy means at least one data flight is pending, not the fraction of window capacity filled. Window bytes count payload and fixed entry overhead, not JVM heap occupancy.'), '',
              '| Variant / round | Pre-send Mean ms | APPEND / COMMIT / READ overlap ms | Peer occupancy range | Peak flights / bytes | Memory HIT / calls | Deferred ACK | Retry / tracked |',
              '|---|---:|---:|---:|---:|---:|---:|---:|']
    for sample in summary['samples']:
        if sample['kind'] != 'diagnostic' or sample['engine'] != 'HYPERRAFT':
            continue
        r = sample['replication']; w = r['peerWindows']; wait = r['waitIntersections']
        occupancy = list(w['dataFlightOccupancy'].values())
        slots = ' / '.join(f'{wait["preSendStorage"+key]["meanMs"]:.3f}' for key in ['APPEND','COMMIT','READ'])
        memory = r['replicationMemory']
        lines.append(f'| {sample["variant"]}/{sample["repetition"]} | {wait["preSendTotal"]["meanMs"]:.3f} | {slots} | {min(occupancy)*100:.1f}–{max(occupancy)*100:.1f}% | {w["observedPeakFlights"]} / {w["observedPeakRetainedBytes"]} | {memory["hits"]} / {memory["calls"]} | {r["acknowledgementOutcomes"].get("DEFERRED",0)} | {w["retryPerTrackedDataRequest"]:.4f} |')
    return lines


def history_review(rows, zh):
    lines = ['', ('## 同请求历史分桶' if zh else '## Matched request-history buckets'), '',
             ('诊断样本按已接纳请求序号分桶；每个桶三轮合并。分桶墙钟不等于 CPU 或 GC 归因。分配量仅有整段计数，桶内分配未测量。' if zh else
              'Diagnostic samples are bucketed by accepted request number and pooled over three rounds. Wall time is not CPU/GC attribution. Allocation has whole-interval counters only; per-bucket allocation was not measured.'), '',
             '| Variant | Request bucket | Install Mean / P99 ms | Stage 12 Mean / P99 ms |', '|---|---|---:|---:|']
    for variant in ['R1_COPY', 'R2_SHARED', 'R5_W1', 'J_COPY', 'J_SHARED']:
        for start in [1, 513, 1025, 1537]:
            selected = [r for r in rows[variant] if start <= r['requestId'] < start+512]
            a, b = [distribution([r['stages'][key] for r in selected]) for key in ['install', 'apply_dispatch']]
            lines.append(f'| {variant} | {start}–{start+511} | {a["meanMs"]:.3f} / {a["p99Ms"]:.3f} | {b["meanMs"]:.3f} / {b["p99Ms"]:.3f} |')
    return lines


def render(root, output):
    summary = reduce_output(root)
    output.mkdir(parents=True, exist_ok=True)
    pooled = defaultdict(list)
    stage_rows = defaultdict(list)
    for sample in summary['samples']:
        folder = root/sample['folder']
        if sample['kind'] == 'diagnostic':
            stage_rows[sample['variant']] += [json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
        else:
            result = json.loads((folder/'matrix.json').read_text())
            pooled[(sample['kind'], sample['variant'])] += [r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']]
    stats = {key: distribution(values) for key, values in pooled.items()}
    stages = {variant: {key: distribution([r['stages'][key] for r in rows if key in r['stages']])
                        if any(key in r['stages'] for r in rows) else None for key, _, _ in STAGES}
              for variant, rows in stage_rows.items()}
    diagnostic = {variant: dict(total=distribution([r['total'] for r in rows]), coreWait=distribution([sum(r['stages'][key] for key in ['admission', 'commit_ready', 'apply_dispatch']) for r in rows])) for variant, rows in stage_rows.items()}
    deltas = []
    for cell in ['fixed-default', 'fixed-history']:
        for phase, before, after in PAIRS:
            a, b = stats[(cell, before)], stats[(cell, after)]
            rounds = []
            for repetition in [1, 2, 3]:
                aa = next(s for s in summary['samples'] if s['kind'] == cell and s['variant'] == before and s['repetition'] == repetition)
                bb = next(s for s in summary['samples'] if s['kind'] == cell and s['variant'] == after and s['repetition'] == repetition)
                rounds.append((bb['issueLatency']['meanMs']/aa['issueLatency']['meanMs']-1)*100)
            deltas.append(dict(cell=cell, phase=phase, before=before, after=after,
                meanPercent=(b['meanMs']/a['meanMs']-1)*100, p99Percent=(b['p99Ms']/a['p99Ms']-1)*100,
                p999Percent=(b['p999Ms']/a['p999Ms']-1)*100, roundMeanPercent=rounds))
    write = dict(status='COMPLETE', comparisons=deltas,
                 pooled={f'{cell}/{variant}': value for (cell, variant), value in stats.items()}, stages=stages, diagnostic=diagnostic)
    (output/'review-data.json').write_text(json.dumps(write, indent=2)+'\n')
    for language in ['zh-CN', 'en']:
        zh = language == 'zh-CN'
        stages_svg(output, language, stages)
        lines = ['# '+('普通写入：五项独立改动的实测评审' if zh else 'Normal writes: measured review of five independent changes'), '',
            ('全部结论来自本次同 runner、同请求数、同初始历史的比较。旧报告保留。各改动是否更优由下表决定，设计优势不代替性能结果。' if zh else
             'All conclusions use this run with matched work and initial history on one runner. Earlier reports are preserved. Design arguments do not substitute for measured outcomes.'), '',
            ('范围：66 个无探针样本 + 33 个诊断样本；三副本与驱动同 JVM，hosted runner，非独占硬件容量基线。诊断 2,048 请求与无探针 4,096 请求分开解释。' if zh else
             'Scope: 66 probe-free samples and 33 diagnostic samples. Three replicas and driver share one JVM on a hosted runner; this is not a dedicated capacity baseline. Interpret 2,048-request diagnostics separately from 4,096-request probe-free samples.'), '',
            ('## 独立改动：哪里更好、哪里更差' if zh else '## Isolated changes: improvements and regressions'), '',
            '| '+('场景 | 阶段 | 前 → 后 | Mean Δ | P99 Δ | P99.9 Δ | 三轮 Mean Δ |' if zh else 'Cell | Phase | Before → after | Mean Δ | P99 Δ | P99.9 Δ | Three round Mean Δ |'),
            '|---|---|---|---:|---:|---:|---|']
        run_id = summary.get('workflow', {}).get('runId')
        if run_id:
            lines[2:2] = [f'[Actions run {run_id}](https://github.com/smartscity/HyperRaft/actions/runs/{run_id})', '']
        for d in deltas:
            lines.append(f'| {d["cell"]} | {d["phase"]} | {d["before"]} → {d["after"]} | {d["meanPercent"]:+.2f}% | {d["p99Percent"]:+.2f}% | {d["p999Percent"]:+.2f}% | '+', '.join(f'{x:+.2f}%' for x in d['roundMeanPercent'])+' |')
        lines += ['', ('负值表示延迟下降。三轮方向不一致、或尾部变差时，不把 pooled 均值下降称为稳定胜出。Phase 2 和 J business 是共享业务收益，不是 Raft 核心收益。窗口 2/4/8 为实验；默认仍为 1。' if zh else
                       'Negative values mean lower latency. Inconsistent round directions or worse tails prevent a stable-win claim. Phase 2 and J business measure shared business gains, not Raft-core gains. Windows 2/4/8 are experiments; the default remains 1.'), '',
                  ('## 无探针全程结果' if zh else '## Probe-free end-to-end results'), '',
                  '| Cell | Variant | Mean ms | P50 ms | P99 ms | P99.9 ms |', '|---|---|---:|---:|---:|---:|']
        for (cell, variant), value in stats.items():
            lines.append(f'| {cell} | {variant} | '+ ' | '.join(f'{value[key]:.3f}' for key in ['meanMs','p50Ms','p99Ms','p999Ms'])+' |')
        lines += ['', ('## 最终候选与同轮基线' if zh else '## Final candidate versus same-run controls'), '']
        for cell in ['fixed-default', 'fixed-history']:
            candidate = stats[(cell, 'R5_W1')]
            for reference in ['R0_COPY', 'J_SHARED']:
                baseline = stats[(cell, reference)]
                mean = (candidate['meanMs']/baseline['meanMs']-1)*100
                tail = (candidate['p99Ms']/baseline['p99Ms']-1)*100
                lines += [(f'- {cell}，R5 对 {reference}：Mean {mean:+.2f}%，P99 {tail:+.2f}%。' if zh else
                           f'- {cell}, R5 versus {reference}: Mean {mean:+.2f}%, P99 {tail:+.2f}%.')]
        lines += ['', ('R0 COPY → R5 SHARED 同时包含业务结构与 Raft 改动；它只代表整体效果。核心改动必须看前文相邻阶段配对，HyperRaft/JRaft 必须对齐 SHARED。' if zh else
                       'R0 COPY → R5 SHARED includes both business-state and Raft changes and measures the combined effect. Use adjacent-stage pairs for core attribution and match SHARED when comparing engines.'), '',
                  '| Runtime | Source commit |', '|---|---|']
        for runtime, source in summary['sources'].items():
            lines.append(f'| {runtime} | `{source["commit"]}` |')
        lines += ['', ('## 同请求组合指标（独立诊断样本）' if zh else '## Same-request joint metric (separate diagnostic samples)'), '',
                  '| Variant | E2E Mean / P99 / P99.9 ms | 1+9+12 Mean / P99 / P99.9 ms |', '|---|---:|---:|']
        for variant, value in diagnostic.items():
            cells = [' / '.join(f'{value[k][q]:.3f}' for q in ['meanMs', 'p99Ms', 'p999Ms']) for k in ['total', 'coreWait']]
            lines.append(f'| {variant} | {cells[0]} | {cells[1]} |')
        lines += ['', ('## 十二个位置：左右对照与资源角色' if zh else '## Twelve positions: side-by-side resource view'), '',
                  f'![Stages](stages.{language}.svg)', '', *flow_diagram(stages, zh), '',
                  ('JVM 停顿、GC、线程抢占可能作用于各段；资源角色不是已证明的独占耗时。第 8 项含网络、Follower 持久化及 ACK 消费，不能标成纯 RTT。COMMIT_DURABLE 是发布后的观测，不等同精确的 volatile 发布瞬间。' if zh else
                   'JVM pauses, GC and preemption may affect multiple intervals; resource roles are not proven exclusive costs. Stage 8 includes transport, follower persistence and ACK consumption, not pure RTT. COMMIT_DURABLE is observed after publication, not the exact volatile publication instant.'), '',
                  ('## 逐样本资源与验证' if zh else '## Per-sample resources and verification'), '',
                  '| Cell / variant / round | TPS | CPU ms/success | Java allocation KiB/success | GC ms | lifecycle RSS KiB |',
                  '|---|---:|---:|---:|---:|---:|']
        for sample in summary['samples']:
            if sample['kind'] == 'diagnostic':
                continue
            resources = sample['resourcesDelta']
            count = sample['successful']
            cpu = resources.get('processCpuNanos')
            allocated = resources.get('allocatedBytes')
            life_file = root/(sample['name']+'-lifecycle.txt')
            life = lifecycle(life_file) if life_file.exists() else {}
            cpu_text = f'{cpu/count/1e6:.3f}' if isinstance(cpu, (float,int)) else 'UNKNOWN'
            alloc_text = f'{allocated/count/1024:.3f}' if isinstance(allocated, (float,int)) else 'UNKNOWN'
            lines.append(f'| {sample["kind"]}/{sample["variant"]}/{sample["repetition"]} | {sample["tps"]:.1f} | {cpu_text} | {alloc_text} | {resources.get("gcMillis", "UNKNOWN")} | {life.get("maxRssKiB", "UNKNOWN")} |')
        lines += mechanism_review(summary, stages, zh)
        lines += stage_review(stages, zh)
        lines += history_review(stage_rows, zh)
        lines += ['', ('原始请求、环境、源码和 JAR 哈希、完整 JFR、槽/窗口分析均保留在 Actions artifact；本报告由完整原始文件重新校验后生成。每成功请求 Java 分配不含所有 native 内存；RSS 覆盖整个 JVM 生命周期。HyperRaft 物理指标与 JRaft 内部指标配置仍不对称，原生传输及存储实现也不同。' if zh else
                       'The Actions artifact retains raw requests, environment, source/JAR hashes, full JFR and slot/window analyses. This report is generated after full raw revalidation. Java allocation excludes some native memory; RSS covers the whole JVM lifecycle. HyperRaft physical metrics and JRaft internal metric settings remain asymmetric; native transports and storage implementations differ.'), '']
        (output/f'final-report.{language}.md').write_text('\n'.join(lines))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    render(args.input.resolve(), args.output.resolve())
