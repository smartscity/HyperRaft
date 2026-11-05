#!/usr/bin/env python3
"""Bilingual, same-run attribution of admission and replication progress."""
import argparse
from collections import defaultdict
import json
from pathlib import Path

from normal_owner_progress import validate
from normal_five_report import ZH, stages_svg, flow_diagram
from normal_matrix_resources import lifecycle
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES

PAIRS = [
    ('continuation / locked', 'F00', 'F10'),
    ('continuation / unlocked', 'F01', 'R5_W1'),
    ('unlock / no continuation', 'F00', 'F01'),
    ('unlock / continuation', 'F10', 'R5_W1'),
    ('head ACK', 'R5_W1', 'ACK_ONLY'),
    ('commit overlap', 'R5_W1', 'COMMIT_ONLY'),
    ('combined', 'R5_W1', 'CANDIDATE_W1'),
    ('window 2', 'CANDIDATE_W1', 'CANDIDATE_W2'),
    ('window 4', 'CANDIDATE_W1', 'CANDIDATE_W4'),
    ('JRaft', 'J_SHARED', 'CANDIDATE_W1'),
]


def percent(before, after):
    return (after/before-1)*100


def interaction(values):
    """Difference of differences in means; never add percentile effects."""
    return values['R5_W1']-values['F01']-values['F10']+values['F00']


def render(root, output):
    summary = validate(root)
    output.mkdir(parents=True, exist_ok=True)
    raw, requests = defaultdict(list), defaultdict(list)
    for sample in summary['samples']:
        folder = root/sample['folder']
        if sample['kind'] == 'diagnostic':
            requests[sample['variant']] += [json.loads(s) for s in (folder/'request-stages.jsonl').read_text().splitlines()]
        else:
            result = json.loads((folder/'matrix.json').read_text())
            raw[(sample['kind'], sample['variant'])] += [r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']]
    stats = {key: distribution(values) for key, values in raw.items()}
    stages = {v: {key: distribution([r['stages'][key] for r in rows if key in r['stages']])
                  if any(key in r['stages'] for r in rows) else None for key, _, _ in STAGES}
              for v, rows in requests.items()}
    diagnostic = {v: {'total': distribution([r['total'] for r in rows]),
                     'coreWait': distribution([sum(r['stages'][k] for k in
                                                 ['admission', 'commit_ready', 'apply_dispatch']) for r in rows])}
                  for v, rows in requests.items()}
    deltas = []
    for cell in ['fixed-default', 'fixed-history']:
        for phase, before, after in PAIRS:
            a, b = stats[(cell, before)], stats[(cell, after)]
            rounds = []
            for repetition in [1, 2, 3]:
                samples = {s['variant']: s for s in summary['samples']
                           if s['kind'] == cell and s['repetition'] == repetition}
                rounds.append(percent(samples[before]['issueLatency']['meanMs'], samples[after]['issueLatency']['meanMs']))
            deltas.append(dict(cell=cell, phase=phase, before=before, after=after,
                               **{q: percent(a[q], b[q]) for q in ['meanMs', 'p99Ms', 'p999Ms']}, rounds=rounds))
    data = dict(status='COMPLETE', comparisons=deltas, stages=stages, diagnostic=diagnostic,
                pooled={f'{c}/{v}': values for (c, v), values in stats.items()})
    (output/'review-data.json').write_text(json.dumps(data, indent=2)+'\n')
    advice = [
        ('按四段准入拆分和 storage 交集定位；不把队列驻留称为纯锁等待。', 'Use the four admission boundaries and storage intersections; queue residence is not pure lock wait.'),
        ('联合核对 9+12，防止等待位置转移。', 'Evaluate 9+12 jointly to detect shifted waiting.'),
        ('保持相同业务计算；仅在 CPU 证据支持时再改。', 'Keep business work identical; change only with CPU evidence.'),
        ('保留 SHARED 和完整历史；不删除业务语义换速度。', 'Retain SHARED and complete histories; preserve business semantics.'),
        ('区分结果编码、回调和驱动观察；当前未独立拆分。', 'Separate encoding, callbacks and driver observation; not independently measured here.'),
        ('结合共享 I/O 排队与批次大小，保留有界资源。', 'Inspect shared I/O queues and batch sizes while preserving bounds.'),
        ('比较实际 force 和批次；物理执行尚未完全分离。', 'Compare forces and batches; physical execution is not fully isolated.'),
        ('包含传输、Follower 落盘及 ACK 消费；不是纯 RTT。', 'Includes transport, follower persistence and ACK handling; not pure RTT.'),
        ('比较首次发送前等待、commit overlap 和窗口；按 E2E 接受优化。', 'Compare pre-send waits, commit overlap and windows; accept changes using E2E.'),
        ('JRaft 无同义独立边界，不能填零或直接排名。', 'JRaft lacks an equivalent separate boundary; do not substitute zero or rank.'),
        ('不删除持久化；任何合并须另证崩溃恢复契约。', 'Preserve durability; coalescing needs separate crash/recovery evidence.'),
        ('均值和 P99 同时检查；包含提交后持久化与 Apply 推进。', 'Check mean and P99 together; includes post-dispatch durability and Apply progress.')]
    for language in ['zh-CN', 'en']:
        zh = language == 'zh-CN'
        pick = lambda pair: pair[0 if zh else 1]
        stages_svg(output, language, stages, 'CANDIDATE_W1',
                   'HyperRaft 本轮候选 / 窗口 1' if zh else 'HyperRaft candidate / window 1')
        lines = ['# '+pick(('普通写入：准入与提交推进逐步骤评审', 'Normal writes: admission and commit progress review')), '',
                 f'[Actions run {summary["workflow"]["runId"]}](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]})', '',
                 pick(('测量源码 / 公共 harness：', 'Measured source / common harness: '))+
                 f'`{summary["sources"]["r5"]["commit"]}`.', '',
                 pick(('90 个样本：60 个无探针、30 个诊断，均为三轮。相同 SHARED 业务、请求数与历史；三副本和驱动同 JVM，hosted Ubuntu/Java 21。驱动直接调用本地提交 API，副本之间使用原生传输；不包含独立客户端 RPC 链路。不是专用硬件容量基线。旧报告原样保留；比较分母为本轮重测基线。',
                       '90 samples: 60 probe-free and 30 diagnostic, three rounds each. Matched SHARED business, work and history; three replicas and driver in one JVM on hosted Ubuntu/Java 21. The driver calls local submission APIs directly; replicas use native transport. A separate client RPC hop is excluded. Not a dedicated capacity baseline. Earlier reports are preserved; denominators use same-run controls.')), '',
                 pick(('## 全程结果（无探针）', '## End-to-end results (probe-free)')), '',
                 '| Cell | Variant | Mean / P99 / P99.9 ms |', '|---|---|---:|']
        for (cell, variant), s in stats.items():
            lines.append(f'| {cell} | {variant} | '+ ' / '.join(f'{s[q]:.3f}' for q in ['meanMs','p99Ms','p999Ms'])+' |')
        lines += ['', pick(('## 独立改动与尾部取舍', '## Isolated changes and tail tradeoffs')), '',
                  pick(('F00/F10/F01/R5_W1 分别是连续推进/缩锁的 00/10/01/11。缩锁轴包含原第 5 项的锁外处理与复制载荷移出锁；不是纯粹一个 monitor 指令。ACK_ONLY 与 COMMIT_ONLY 单独隔离本轮两个改动。默认窗口仍为 1。',
                        'F00/F10/F01/R5_W1 are continuation/unlock combinations 00/10/01/11. Unlock includes the original out-of-monitor dispatch and payload cloning changes, not just one monitor instruction. ACK_ONLY and COMMIT_ONLY isolate the two new changes. Default window remains 1.')), '',
                  '| Cell | Change | Before → after | Mean Δ | P99 Δ | P99.9 Δ | Round Mean Δ |', '|---|---|---|---:|---:|---:|---|']
        for d in deltas:
            lines.append(f'| {d["cell"]} | {d["phase"]} | {d["before"]} → {d["after"]} | '+
                         ' | '.join(f'{d[q]:+.2f}%' for q in ['meanMs','p99Ms','p999Ms'])+' | '+
                         ', '.join(f'{v:+.2f}%' for v in d['rounds'])+' |')
        lines += ['', pick(('负值表示更快；三轮方向不同或尾部退步时，不宣称稳定收益。下列交互项是均值的差中差，不是百分位相加；负值表示组合额外降低均值。',
                            'Negative means faster. Mixed round directions or worse tails prevent a stable-win claim. Interactions below are differences of mean differences, not sums of percentiles; negative means an additional combined mean reduction.'))]
        for cell in ['fixed-default', 'fixed-history']:
            value = interaction({v: stats[(cell, v)]['meanMs'] for v in ['F00','F10','F01','R5_W1']})
            lines += [f'- {cell}: phase-5 interaction {value:+.3f} ms.']
        lines += ['', pick(('## 十二位置：旧基线、候选、JRaft', '## Twelve positions: prior baseline, candidate and JRaft')), '',
                  pick(('每格 Mean / P99 ms，仅为独立诊断样本。2=9+12；6/7/8、10/11 存在嵌套或并行，不能把十二项或 P99 相加。',
                        'Each cell is Mean / P99 ms from separate diagnostic samples. 2=9+12; 6/7/8 and 10/11 nest or overlap. Do not sum all twelve positions or P99s.')), '',
                  '| '+pick(('位置 | R5 基线 | 本轮候选 W1 | JRaft SHARED | 候选−基线 Mean / P99 | 候选−JRaft Mean / P99 | 判断与下一步 |',
                              'Position | R5 baseline | Candidate W1 | JRaft SHARED | Candidate−baseline Mean / P99 | Candidate−JRaft Mean / P99 | Interpretation and next step |')),
                  '|---|---:|---:|---:|---:|---:|---|']
        for i, (key, title, _) in enumerate(STAGES):
            values = [stages[v][key] for v in ['R5_W1', 'CANDIDATE_W1', 'J_SHARED']]
            cells = ['N/A' if s is None else f'{s["meanMs"]:.3f} / {s["p99Ms"]:.3f}' for s in values]
            a, b, j = values
            for ref in [a, j]:
                cells.append('N/A' if ref is None or b is None else
                             f'{b["meanMs"]-ref["meanMs"]:+.3f} / {b["p99Ms"]-ref["p99Ms"]:+.3f}')
            lines.append(f'| {i+1}. {ZH[i] if zh else title} | '+' | '.join(cells)+' | '+pick(advice[i])+' |')
        lines += ['', f'![Stages](stages.{language}.svg)', '',
                  *flow_diagram(stages, zh, 'CANDIDATE_W1', 'HyperRaft 本轮候选' if zh else 'HyperRaft candidate'), '',
                  pick(('资源图标表示参与资源，不能证明独占归因。GC、JVM 停顿和抢占可能影响多段，尖峰未与暂停事件逐请求关联前不得归因为 GC。',
                        'Resource icons show participants, not exclusive causation. GC, JVM pauses and preemption may affect multiple spans; spikes are not attributed to GC without matched pause evidence.')), '',
                  pick(('## 同请求总等待', '## Same-request joint waiting')), '',
                  '| Variant | Diagnostic E2E Mean / P99 / P99.9 | 1+9+12 Mean / P99 / P99.9 |', '|---|---:|---:|']
        for v, s in diagnostic.items():
            lines.append(f'| {v} | '+' | '.join(' / '.join(f'{s[k][q]:.3f}' for q in ['meanMs','p99Ms','p999Ms']) for k in ['total','coreWait'])+' |')
        lines += ['', pick(('## 独立改动对应的第 1、9、12 项', '## Stages 1, 9 and 12 for every isolated control')), '',
                  '| Variant | 1 Mean / P99 ms | 9 Mean / P99 ms | 12 Mean / P99 ms |', '|---|---:|---:|---:|']
        for v, values in stages.items():
            lines.append(f'| {v} | '+' | '.join(f'{values[k]["meanMs"]:.3f} / {values[k]["p99Ms"]:.3f}'
                                               for k in ['admission','commit_ready','apply_dispatch'])+' |')
        lines += ['', pick(('## 第 1 项的完整四段分解', '## Complete four-part admission decomposition')), '',
                  pick(('每格 Mean / P99 ms。服务端→入队包含复制、锁获取和入队工作；队列驻留包含攒批、storage 屏障和等待调度，不能直接称为纯锁或纯 CPU。',
                        'Each cell is Mean / P99 ms. Server→offer includes cloning, monitor acquisition and admission work. Residence includes batching, storage barriers and scheduling; neither is pure lock or CPU time.')), '',
                  '| Variant / round | '+pick(('驱动→Runtime（本地） | Runtime→入队 | 队列驻留 | 取出→接纳 |',
                                                            'Driver→runtime (local) | Runtime→offer | Mailbox residence | Extracted→reserved |')),
                  '|---|---:|---:|---:|---:|']
        for s in summary['samples']:
            if 'admission' in s:
                spans = s['admission']['spans']
                lines.append(f'| {s["variant"]}/{s["repetition"]} | '+' | '.join(
                    f'{spans[k]["meanMs"]:.3f} / {spans[k]["p99Ms"]:.3f}' for k in
                    ['driverToRuntime','serverToOffer','mailboxResidence','extractedToReserved'])+' |')
        lines += ['', pick(('## 第 9 项：发送前等待及存储交集', '## Stage 9: pre-send wait and storage intersections')), '',
                  pick(('交集不是独占因果。owner 回收区间从持久化观测结束开始，仍含任务尾部与 future 发布；不等于精确的 ready-but-unscheduled。',
                        'Intersections are not exclusive causes. Owner-return intervals start at observed durability and still include task tail and future publication; they are not exact ready-but-unscheduled time.')), '',
                  '| Variant / round | Pre-send Mean | APPEND / COMMIT / READ overlap | Admission storage overlap | Admission outside slots | Peak flights | Deferred ACK |',
                  '|---|---:|---:|---:|---:|---:|---:|']
        for s in summary['samples']:
            if 'replication' not in s:
                continue
            r = s['replication']; w = r['waitIntersections']
            slots = ' / '.join(f'{w["preSendStorage"+k]["meanMs"]:.3f}' for k in ['APPEND','COMMIT','READ'])
            busy = sum(w['admissionStorage'+k]['meanMs'] for k in ['APPEND','COMMIT','READ','UNKNOWN'])
            lines.append(f'| {s["variant"]}/{s["repetition"]} | {w["preSendTotal"]["meanMs"]:.3f} | {slots} | {busy:.3f} | {w["admissionOutsideStorageSlots"]["meanMs"]:.3f} | {r["peerWindows"]["observedPeakFlights"]} | {r["acknowledgementOutcomes"].get("DEFERRED",0)} |')
        lines += ['', pick(('## 资源与证据边界', '## Resources and evidence boundaries')), '',
                  '| Cell / variant / round | TPS | CPU ms/success | Java allocation KiB/success | GC ms | RSS KiB |', '|---|---:|---:|---:|---:|---:|']
        for s in summary['samples']:
            if s['kind'] == 'diagnostic':
                continue
            r, n = s['resourcesDelta'], s['successful']
            cpu, alloc = r.get('processCpuNanos'), r.get('allocatedBytes')
            cpu = f'{cpu/n/1e6:.3f}' if isinstance(cpu, (int,float)) else 'UNKNOWN'
            alloc = f'{alloc/n/1024:.3f}' if isinstance(alloc, (int,float)) else 'UNKNOWN'
            path = root/(s['name']+'-lifecycle.txt')
            rss = lifecycle(path).get('maxRssKiB', 'UNKNOWN') if path.exists() else 'UNKNOWN'
            lines.append(f'| {s["kind"]}/{s["variant"]}/{s["repetition"]} | {s["tps"]:.1f} | {cpu} | {alloc} | {r.get("gcMillis", "UNKNOWN")} | {rss} |')
        lines += ['', pick(('原始请求、JFR、环境和源码/JAR 摘要在 Actions artifact。派生控制源码的每个替换文件均记录原 commit 与 SHA-256；派生本地 commit 不是上游版本。HyperRaft/JRaft 原生传输、存储和指标配置仍有差异；同 JVM 数据不证明跨机容量。',
                            'The Actions artifact retains requests, JFR, environment and source/JAR digests. Each substituted control source records its upstream commit and SHA-256; derived local commits are not upstream revisions. Native transport, storage and metric configurations still differ between engines; same-JVM evidence does not prove multi-machine capacity.')), '']
        (output/f'final-report.{language}.md').write_text('\n'.join(lines))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    render(args.input.resolve(), args.output.resolve())
