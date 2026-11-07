#!/usr/bin/env python3
"""Overview-first bilingual report for bounded pipelined admission."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
from normal_pipelined_admission import validate
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES
from normal_five_report import ZH, RESOURCE, EN_RESOURCE, flow_diagram, resource_icon, text


def batch_evidence(folder, leader, expected):
    """Count complete leader durable batches, never equate them with fsync calls."""
    events = (json.loads(line) for line in (folder/'stages.jfr.jsonl').read_text().splitlines())
    covered, sizes = set(), []
    for event in events:
        if event.get('type') != 'io.hyperraft.WriteStage' or event.get('stage') != 'DURABLE' or event.get('node') != leader:
            continue
        indices = set(range(event['firstIndex'], event['lastIndex']+1))
        if not indices & expected:
            continue
        if not indices <= expected or covered & indices or len(indices) != event['requests']:
            raise ValueError('incomplete or duplicated durable batch')
        covered |= indices
        sizes.append(len(indices))
    if covered != expected:
        raise ValueError('durable batches do not cover every measured request')
    return dict(batches=len(sizes), entries=len(covered), meanEntries=len(covered)/len(sizes),
                entryHistogram=dict(sorted(Counter(sizes).items())))


def chart(output, language, stages):
    zh = language == 'zh-CN'
    order = [1, 6, 7, 8, 9, 10, 11, 12, 3, 4, 5]
    variants = [('CANDIDATE_W1', 410, '#2075bc'), ('J_SHARED', 900, '#c07828')]
    maximum = max(stages[v][STAGES[i-1][0]]['p99Ms']
                  for v, _, _ in variants for i in order if stages[v][STAGES[i-1][0]])
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" width="1400" height="1230" viewBox="0 0 1400 1230">',
             '<rect width="1400" height="1230" fill="#f4f7fc"/>',
             '<g font-family="Arial, PingFang SC, sans-serif">',
             text(35, 40, '核心位置：候选与 JRaft' if zh else 'Core positions: candidate versus JRaft', 26),
             text(35, 74, 'Mean / P99 ms；共用线性刻度。位置有重叠，不可求和。' if zh else
                  'Mean / P99 ms; shared linear scale. Overlapping positions are not additive.', 16),
             text(410, 112, 'HyperRaft pipeline W1', 20), text(900, 112, 'JRaft W1', 20)]
    for row, i in enumerate(order):
        key, title, _ = STAGES[i-1]
        y = 155+row*88
        parts += [f'<rect x="25" y="{y-25}" width="1350" height="80" rx="8" fill="{("#fff4df" if i in [1,9,12] else "white")}"/>',
                  text(40, y, f'{i}. {ZH[i-1] if zh else title}', 14),
                  resource_icon(40, y+10, 'disk' if i in [7,11] else 'network' if i==8 else 'cpu' if i in [3,4] else 'memory'),
                  text(64, y+24, (RESOURCE if zh else EN_RESOURCE)[i-1], 11)]
        for v, x, color in variants:
            val = stages[v][key]
            if val is None:
                parts += [text(x, y, 'N/A', 15)]
                continue
            scale = lambda t: 405*t/maximum
            parts += [text(x, y, f'{val["meanMs"]:.3f} / {val["p99Ms"]:.3f}', 15, color),
                      f'<rect x="{x}" y="{y+12}" width="{max(.5,scale(val["meanMs"])):.2f}" height="16" fill="{color}"/>',
                      f'<path d="M{x} {y+20}H{x+scale(val["p99Ms"]):.2f}m0 -9v18" stroke="{color}" fill="none"/>']
    parts += [text(35, 1150, '2=9+12；6/7/8 位于9内，10/11位于12内。P99 不可相加。' if zh else
                   '2=9+12; 6/7/8 lie within 9, and 10/11 within 12. Never add P99 values.', 16),
              text(35, 1180, '资源标签不是独占耗时；网络含跟随副本落盘，JVM 尾部原因尚未独立确认。' if zh else
                   'Resources are not exclusive attribution; network includes follower disk. JVM tail causes remain unisolated.', 14),
              '</g></svg>']
    (output/f'overview.{language}.svg').write_text('\n'.join(parts))


NOTES = [
('已接纳索引现在与持久化索引分离，上一批 APPEND/COMMIT 期间可预接纳至多两批；磁盘仍按序执行。第 1 项下降可能只是等待转入第 6/9 项，须看全程和实际磁盘批次。JRaft 同样分离接纳/持久化，但其 ACCEPT 计时终点更早。下一步量化出队、预留、实际 I/O 和完成收取；旧的单独唤醒未获稳定收益。',
 'Accepted and durable indices are now separate, allowing at most two pending batches during APPEND/COMMIT. Disk remains ordered. A lower position 1 may merely move waiting into 6/9. JRaft also separates progress but its ACCEPT endpoint is earlier. Correlate reservation, I/O and completion; earlier wake-only trials did not yield stable gains.'),
('本项是第 9+12 项总等待，不能重复累加。用同一请求的总和核对是否把提交前的等待移到了提交后；先前局部派发改善并未保证全程改善。',
 'This encompasses 9+12. Check their same-request sum for shifted waits. Earlier local dispatch gains did not guarantee E2E gains.'),
('两边执行同一账户计算。此次只改接纳，没有改业务算法；波动不能直接归因于算法。先解决主要等待，再用 CPU 证据决定是否优化。',
 'Both execute the same account computation. Admission changed, not the business algorithm. Timing variation is not algorithmic attribution; prioritize larger waits before CPU-led optimization.'),
('两边复用账户状态模型。本轮没有改状态安装；结构共享优势不能独归某个 Raft 引擎。若分配随历史增长，再做同输入对照；未试方案不能算排除。',
 'Both reuse the account state model. State installation is unchanged. Structural sharing is not engine-exclusive; investigate allocation with history only if evidence warrants it. Untested approaches remain open.'),
('HyperRaft 普通压测适配器需轮询提交、Apply 和回执；JRaft 状态机直接完成 Future。此次没有改这个差异，无法把本行变化当成通知机制改善。下一步拆进度可见、轮询、回执和编解码，保留成功条件。',
 'HyperRaft normal benchmark completion polls commit/Apply/receipts; JRaft completes its Future from the state machine. That adapter difference is unchanged. Split visibility, polling, receipt lookup and codecs before changing completion.'),
('提前预留后，等待前一批 I/O 的时间可能移入本项。不能仅凭本行升高就认定线程池变慢。JRaft 磁盘消费者还能二次合批；两边实际磁盘批次尚需逐批比对。',
 'Earlier reservation may move prior-I/O waiting into this span; an increase does not alone imply a slower executor. JRaft can batch again at its disk consumer. Compare realized disk batches.'),
('候选把小的预接纳批次按原条数/字节上限合并，底层段文件、元数据和同步条件未改。JRaft 使用同步 RocksDB WriteBatch。需对照真实批次和 force 次数，不能把全部差额归给设备。',
 'The candidate combines small pending batches within existing size limits; segment, metadata and sync semantics are unchanged. JRaft uses synchronous RocksDB WriteBatch. Match actual batches and force counts before attributing gaps to the device.'),
('两边都可重叠本地落盘与复制。本项包含跟随副本处理、落盘、返回确认和 Leader 消费，不是纯 RTT。窗口已对齐；没有证据可把剩余差额全部归为网络。',
 'Both overlap local I/O and replication. This span includes follower handling/persistence and ACK consumption, not pure RTT. Windows match; the residual is not exclusively network time.'),
('第 9 项仍包含预接纳后等磁盘、复制往返和提交派发。候选保留单个实际存储操作及协议线程收取完成；并非完全独立的磁盘流水线。JRaft 的 BallotBox 直接通知 FSMCaller。按第 1+9 项和全程验收，不能只追一行。',
 'Position 9 still includes pending-storage wait, replication and commit dispatch. The candidate retains one actual storage operation and owner collection, not an autonomous disk pipeline. JRaft BallotBox notifies FSMCaller. Evaluate 1+9 and E2E together.'),
('HyperRaft 提交持久化任务排队仍存在；JRaft 普通路径没有同义独立任务，N/A 不等于零。下一步核对任务频率和队列；不能直接消除可靠性所需工作。',
 'HyperRaft still queues commit persistence. JRaft has no equivalent standalone task on this ordinary path; N/A is not zero. Measure task frequency/queueing without deleting required durability work.'),
('提交位置仍显式落盘；JRaft 所核对路径在内存更新提交位置后通知业务队列。没有删除或关闭同步持久化。要减少次数，先验证安全合并和崩溃恢复，不能把均值当成保证可节省值。',
 'Commit position is still explicitly persisted. JRaft updates memory and notifies its business queue on the inspected path. Sync was not removed. Safe combining and crash recovery must precede reducing persistence work.'),
('包含提交持久化、业务调度、读取和前序业务。JRaft 可合并提交通知但仍有排队。预接纳可能改变到达批次，影响长尾；拆慢请求而不是把 P99 峰值直接归为 GC。先前窗口扩大也未保证本项改善。',
 'Includes commit persistence, scheduling, reads and preceding business. JRaft coalesces commit notifications but still queues. Pipelining changes arrival batches and may affect tails; split slow requests rather than labeling P99 as GC. Larger windows previously did not guarantee improvement.')
]


def render(root, output):
    summary = validate(root)
    output.mkdir(parents=True, exist_ok=True)
    raw, traces, groups = defaultdict(list), defaultdict(list), defaultdict(list)
    batches = []
    for sample in summary['samples']:
        folder = root/sample['folder']
        if sample['kind'] == 'diagnostic':
            rows = [json.loads(x) for x in (folder/'request-stages.jsonl').read_text().splitlines()]
            traces[sample['variant']] += rows
            if sample['engine'] == 'HYPERRAFT':
                batches.append(dict(variant=sample['variant'], repetition=sample['repetition'],
                    **batch_evidence(folder, sample['stages']['leader'], {r['index'] for r in rows})))
        else:
            result = json.loads((folder/'matrix.json').read_text())
            key = sample['kind']+'/'+sample['variant']
            raw[key] += [x['completedNanos']-x['issuedNanos'] for x in result['driver']['rows']]
            groups[key].append(sample)
    pooled = {k: distribution(v) for k, v in raw.items()}
    stages = {v: {k: distribution([r['stages'][k] for r in rows]) if k in rows[0]['stages'] else None
                  for k, _, _ in STAGES} for v, rows in traces.items()}
    joint = {v: {
        'admissionToDispatch': distribution([r['stages']['admission']+r['stages']['commit_ready'] for r in rows]),
        'total': distribution([sum(r['stages'][k] for k in ['admission','commit_ready','apply_dispatch','compute','install','delivery']) for r in rows])
    } for v, rows in traces.items()}
    (output/'review-data.json').write_text(json.dumps(dict(pooled=pooled, stages=stages, joint=joint, appendBatches=batches), indent=2)+'\n')
    for lang in ['zh-CN', 'en']:
        zh = lang == 'zh-CN'
        pick = lambda a, b: a if zh else b
        chart(output, lang, stages)
        lines = ['# '+pick('普通写入：有界预接纳与 JRaft 对比', 'Normal writes: bounded pipelined admission versus JRaft'), '',
                 f'[Actions {summary["workflow"]["runId"]}](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]})', '',
                 pick('候选源码：', 'Candidate source: ')+summary['sources']['r5']['commit'], '',
                 pick('基线为 52858aa 的 Runtime 行为，使用同一公共压测程序和依赖重测。54 个样本，三轮；窗口 1/2，空历史/预装 4096 历史，各 4096 请求；独立诊断每轮 2048 请求。三副本与驱动同 JVM，Java 21、1 GiB，GitHub 托管环境。不是跨机器容量或 SLA 结论。',
                      'The control restores Runtime behavior from 52858aa with the same harness/dependencies. 54 samples, three rounds; windows 1/2, empty/4096-record history, 4096 requests per probe-free case; 2048 per diagnostic case. Three replicas and driver share a Java 21/1-GiB JVM on GitHub hosted hardware. Not distributed capacity or an SLA.'), '',
                 '## '+pick('总：全程与核心位置', 'Overview: end-to-end and core positions'), '',
                 '| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean / P99 change vs matched baseline |',
                 '|---|---:|---:|---:|']
        for key, value in pooled.items():
            kind, variant = key.split('/')
            control = pooled[kind+('/BASE_W2' if variant.endswith('W2') or variant=='J_W2' else '/BASE_W1')]
            # Sum measurement durations reconstructed from each measured success/TPS pair.
            samples = groups[key]
            tps = sum(x['successful'] for x in samples)/sum(x['successful']/x['tps'] for x in samples)
            lines.append('| '+key+' | '+' / '.join(f'{value[q]:.3f}' for q in ['meanMs','p99Ms','p999Ms'])+
                         f' | {tps:.1f} | '+ ' / '.join(f'{(value[q]/control[q]-1)*100:+.2f}%' for q in ['meanMs','p99Ms'])+' |')
        lines += ['', pick('负值表示耗时下降。吞吐按成功数/总测量时长汇总；均值改善但长尾退步时不宣称全面胜出。诊断与无探针是不同样本，不互相相减。',
                           'Negative latency deltas are improvements. Throughput uses total successes/total measured duration. Better means with worse tails are not universal wins. Diagnostic and probe-free samples must not be subtracted.'), '',
                  f'![Overview](overview.{lang}.svg)', '',
                  pick('### 第 1 项减少是否真的节省时间', '### Does lower admission time save total latency?'), '',
                  '| Variant | Same-request 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |',
                  '|---|---:|---:|']
        for variant, value in joint.items():
            fmt_joint = lambda k: f'{value[k]["meanMs"]:.3f} / {value[k]["p99Ms"]:.3f}'
            lines.append(f'| {variant} | {fmt_joint("admissionToDispatch")} | {fmt_joint("total")} |')
        lines += ['', pick('P99 从每个请求的区间之和重新计算，没有相加两个 P99。若第 1 项下降而 1+9 或全程不降，不能判定提速。',
                           'P99 is recalculated from per-request sums, never added across distributions. Lower position 1 without lower 1+9 or E2E does not establish a speedup.'), '']
        diagram = flow_diagram(stages, zh, 'CANDIDATE_W1', 'HyperRaft pipeline W1')
        diagram.insert(diagram.index(chr(96)*3, 1), '  H ~~~ J')
        lines += diagram+['', '## '+pick('分：十二步骤', 'Detail: twelve positions'), '']
        for i, (key, title, _) in enumerate(STAGES):
            h, b, j = (stages[v][key] for v in ['CANDIDATE_W1','BASE_W1','J_SHARED'])
            fmt = lambda x: 'N/A' if x is None else f'{x["meanMs"]:.3f} / {x["p99Ms"]:.3f}'
            lines += [f'### {i+1}. {ZH[i] if zh else title}', '',
                      '| Baseline W1 Mean / P99 | Candidate W1 Mean / P99 | JRaft W1 Mean / P99 |',
                      '|---:|---:|---:|', f'| {fmt(b)} | {fmt(h)} | {fmt(j)} |', '']
            if h and b:
                lines += [pick('相对基线，均值变化 ', 'Against baseline, mean changes ')+
                          f'{(h["meanMs"]/b["meanMs"]-1)*100:+.2f}%; P99 {(h["p99Ms"]/b["p99Ms"]-1)*100:+.2f}%.' ]
            if h and j:
                lines += [pick('相对 JRaft，均值差 ', 'Against JRaft, mean gap ')+
                          f'{h["meanMs"]-j["meanMs"]:+.3f} ms ({(h["meanMs"]/j["meanMs"]-1)*100:+.2f}%).']
            lines += ['', NOTES[i][0 if zh else 1], '']
        lines += ['## '+pick('同轮试验记录：收益和退步', 'Within-run experiment ledger: gains and regressions'), '',
                  '| Workload / window | Mean / P99 / P99.9 change | Mean change in rounds 1, 2, 3 |', '|---|---:|---:|']
        for kind in ['fixed-default', 'fixed-history']:
            for window in [1, 2]:
                before, after = (kind+'/'+v+str(window) for v in ['BASE_W','CANDIDATE_W'])
                delta = lambda a,b,q: (a[q]/b[q]-1)*100
                a,b = pooled[after],pooled[before]
                per_round = []
                for repetition in [1,2,3]:
                    def round_stats(group):
                        sample = next(x for x in groups[group] if x['repetition']==repetition)
                        result = json.loads((root/sample['folder']/'matrix.json').read_text())
                        return distribution([r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']])
                    per_round.append(delta(round_stats(after),round_stats(before),'meanMs'))
                lines.append(f'| {kind} / W{window} | '+ ' / '.join(f'{delta(a,b,q):+.2f}%' for q in ['meanMs','p99Ms','p999Ms'])+' | '+', '.join(f'{v:+.2f}%' for v in per_round)+' |')
        lines += ['', pick('方向不一致表示结果不稳定；均值下降但尾部升高表示有取舍。本轮联合改变预接纳和有界合批，无法把它们各自的收益独立量化。',
                           'Mixed directions are unstable evidence; lower means with worse tails are a tradeoff. This trial combines ahead admission and bounded coalescing, so their individual contributions are not isolated.'), '',
                  '## '+pick('队列驻留、真实批次与剩余派发等待', 'Queue residence, realized batches and remaining dispatch wait'), '',
                  '| Variant / round | Ingress residence Mean ms | Durable append batches / mean entries | Durable + ACK to dispatch Mean ms |',
                  '|---|---:|---:|---:|']
        for sample in summary['samples']:
            if sample['kind'] != 'diagnostic' or sample['engine'] != 'HYPERRAFT':
                continue
            b = next(x for x in batches if x['variant']==sample['variant'] and x['repetition']==sample['repetition'])
            residence = sample['admission']['spans']['mailboxResidence']['meanMs']
            dispatch = sample['attribution']['meansMs']['durableAndAckToCommitDispatch']
            lines.append(f'| {sample["variant"]} / {sample["repetition"]} | {residence:.3f} | {b["batches"]} / {b["meanEntries"]:.2f} | {dispatch:.3f} |')
        lines += ['', pick('批次来自 Leader 的完整 DURABLE 事件，不等于物理 force 次数。派发等待从本地持久化和首个成功 ACK 两者较晚的观测点起算，包含剩余协议推进；并非纯线程调度。JRaft 同义细分未单独测量。',
                           'Batches come from complete leader DURABLE events, not physical force counts. Dispatch wait starts at the later observation of local durability and the first successful ACK; it includes remaining protocol progress, not just thread scheduling. Equivalent JRaft subspans are not separately measured.'), '',
                  '## '+pick('试验范围与下一步', 'Experiment scope and next steps'), '',
                  pick('本轮只改变接纳与持久化的交接；没有改变业务、存储格式、成功条件、完成适配器或线程池。窗口 1/2 分开比较。旧的唤醒、提前检查和缩锁试验属于旧报告，不能跨运行相减。先核对第 1+9 项及全程是否共同改善，再决定扩大队列或改成独立磁盘消费者；后两者本轮未实施（NOT RUN）。',
                       'Only admission/persistence handoff changes; business logic, formats, success conditions, completion adapters and worker pools do not. Compare each window separately. Historical wakeup/order/lock trials are not cross-run controls. Verify joint 1+9 and E2E before expanding capacity or introducing an autonomous disk consumer; both remain NOT RUN.'), '',
                  pick('资源归因仍有 UNKNOWN：没有每请求对齐的纯设备、纯网络、GC 或抢占份额。N/A 不表示零。低负载和跨 Group 门禁属于正确性验证，本矩阵没有额外声称对应的专用负载性能结论。',
                       'Exclusive device/network/GC/preemption shares remain UNKNOWN. N/A is not zero. Low-load and multi-Group correctness gates do not constitute dedicated performance measurements for those loads.'), '',
                  pick('原始证据：同一 artifact 的 measurement/summary.json、receipt.json、逐请求记录和 provenance。最终验收需同时核对构建、兼容门禁、全部样本与干扰检查，工作流绿色本身不是性能通过。',
                       'Raw evidence: measurement/summary.json, receipt.json, per-request records and provenance in the same artifact. Acceptance requires build, compatibility, all samples and interference checks; a green workflow alone is not a performance pass.'), '']
        (output/f'final-report.{lang}.md').write_text('\n'.join(lines))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    render(args.input.resolve(), args.output.resolve())
