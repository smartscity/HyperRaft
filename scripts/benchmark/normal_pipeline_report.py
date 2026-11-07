#!/usr/bin/env python3
"""Overview-first bilingual report for bounded pipelined admission."""
import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
import json
from pathlib import Path
from normal_pipelined_admission import validate
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES
from normal_pipeline_analysis import analyze as storage_handoff
from normal_pipeline_diagrams import generate as mechanism_diagrams
from normal_pipeline_notes import NOTES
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
             text(35, 74, '单位 ms；实心条为平均，细线端点为 P99。共用线性刻度，重叠位置不可求和。' if zh else
                  'ms; solid bar = mean, capped line = P99. Shared linear scale; overlapping spans are not additive.', 16),
             text(410, 112, 'HyperRaft 有界预接纳 W1' if zh else 'HyperRaft pipeline W1', 20), text(900, 112, 'JRaft W1', 20)]
    for row, i in enumerate(order):
        key, title, _ = STAGES[i-1]
        y = 155+row*88
        parts += [f'<rect x="25" y="{y-25}" width="1350" height="80" rx="8" fill="{("#fff4df" if i in [1,9,12] else "white")}"/>',
                  text(40, y, f'{i}. {ZH[i-1] if zh else title}', 14),
                  resource_icon(40, y+10, 'disk' if i in [7,11] else 'network' if i==8 else 'cpu' if i in [3,4] else 'memory')]
        label_x = 64
        if i in [9,12]:
            parts.append(resource_icon(64,y+10,'disk'))
            label_x = 88
        if i == 9:
            parts.append(resource_icon(88,y+10,'network'))
            label_x = 112
        label = ('待写 / 共享 I/O 调度' if zh else 'Pending writes / shared I/O scheduling') if i==6 else (RESOURCE if zh else EN_RESOURCE)[i-1]
        if i == 12:
            label = '提交后 / Apply（H 含 commit 落盘）' if zh else 'After dispatch / Apply; H commit persistence'
        parts.append(text(label_x, y+24, label, 11))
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



def findings(summary, stages, handoffs, batches, zh):
    """Explain measured displacement separately from unisolated causal shares."""
    variants = ['BASE_W1','CANDIDATE_W1']
    mean = lambda values: sum(values)/len(values)
    hand = {v: {k: mean([x['spans'][k]['meanMs'] for x in handoffs if x['variant']==v])
                for k in ['reservedToSubmitted','submittedToIo']} for v in variants}
    # All diagnostic cells contain exactly 2048 requests; no percentiles are averaged.
    batch_counts = {v: sum(x['batches'] for x in batches if x['variant']==v) for v in variants}
    entry_counts = {v: sum(x['entries'] for x in batches if x['variant']==v) for v in variants}
    lag = {v: mean([x['attribution']['meansMs']['durableAndAckToCommitDispatch'] for x in summary['samples']
                   if x['kind']=='diagnostic' and x['variant']==v]) for v in variants}
    b,a = (stages[v] for v in variants)
    h0,h1 = (hand[v] for v in variants)
    n0,n1 = (batch_counts[v] for v in variants)
    entries0,entries1 = (entry_counts[v]/batch_counts[v] for v in variants)
    first = f'{b["admission"]["meanMs"]:.3f} → {a["admission"]["meanMs"]:.3f}'
    before = f'{h0["reservedToSubmitted"]:.3f} → {h1["reservedToSubmitted"]:.3f}'
    after = f'{h0["submittedToIo"]:.3f} → {h1["submittedToIo"]:.3f}'
    dispatch = f'{lag[variants[0]]:.3f} → {lag[variants[1]]:.3f}'
    lines = ['### '+('本轮原因：时间搬到了哪里' if zh else 'This trial: where the time moved'), '']
    if zh:
        lines += [f'**已测到的等待转移。** 第 1 项平均 {first} ms；第 6 项中“预留→派发”却从 {before} ms。“派发→开始 I/O”仅为 {after} ms。因此，第 6 项的增加主要发生在派发前，不能把它描述成共享存储线程变慢。结合前面的 1+9 和全程数据，可判断提前出队是否真正缩短了完成时间。', '',
                  f'**合批没有达到预期。** 同样 6144 条诊断请求，实际 Leader 落盘批次由 {n0} 增至 {n1}（{(n1/n0-1)*100:+.2f}%），平均每批由 {entries0:.2f} 降至 {entries1:.2f} 条。源码中，存储空闲后会先写已经预留的集合，再处理入口的新请求；所谓合批只合并该集合里的请求，不保证补满一批。执行顺序和批次变小都已确认，但派发当时入口是否还有可补入的请求未独立记录，不能把全部退步都归给这一顺序。', '',
                  f'**剩余提交派发等待没有被消除。** 本地持久化和首个成功 ACK 均已观测后，到提交派发的平均等待为 {dispatch} ms。新增待写队列仍依赖协议线程收取存储完成、满足提交条件并继续派发。这里仍有协议工作，尚未拆出纯线程唤醒的份额；“提前接纳”本身没有实现 JRaft 式独立磁盘消费者的持续推进。', '',
                  '**下一轮顺序。** 先记录每次派发时的待写条数、入口可用条数及实际存储批次，单独验证派发前的有界补齐；保持条数、字节上限和控制消息公平性。再用已有预留模型研究共享工作线程上的顺序磁盘消费，明确 term、索引及失败回执归属。以上均为下一步方案（NOT RUN），本轮不继续盲目加深队列或把新方案直接合并。', '']
    else:
        lines += [f'**Measured displacement.** Position 1 mean changes {first} ms, while reservation-to-submission within position 6 changes {before} ms. Submission-to-I/O is only {after} ms. The increase in position 6 therefore occurs mainly before submission; it is not evidence of a slower shared storage worker. Evaluate 1+9 and E2E above to determine whether earlier dequeueing shortens completion.', '',
                  f'**Coalescing missed its goal.** For the same 6144 diagnostic entries, actual leader append batches increase from {n0} to {n1} ({(n1/n0-1)*100:+.2f}%), with mean batch size falling {entries0:.2f} → {entries1:.2f}. When storage becomes idle, the owner flushes already-reserved entries before processing fresh ingress. Coalescing combines that reserved set without ensuring a full batch. Source confirms the order and measurements confirm smaller batches, but ingress availability at each submission was not independently recorded; the entire regression cannot be assigned to this order.', '',
                  f'**Remaining dispatch wait persists.** The later-of-local-durability/first-successful-ACK-to-dispatch mean changes {dispatch} ms. The new pending queue still depends on owner collection, commit eligibility and further dispatch. This includes protocol work, with the pure wakeup share unisolated. Earlier admission has not introduced JRaft-style autonomous disk-consumer progression.', '',
                  '**Next experiment order.** Record pending count, available ingress and realized storage batches at every dispatch; isolate bounded top-up before submission while preserving size limits and control fairness. Then investigate ordered disk consumption on shared workers with explicit term, index and failure-receipt ownership. These are NOT RUN proposals; do not blindly deepen the queue or merge this candidate on the present results.', '']
    return lines


def render(root, output):
    summary = validate(root)
    output.mkdir(parents=True, exist_ok=True)
    raw, traces, groups = defaultdict(list), defaultdict(list), defaultdict(list)
    batches, handoffs = [], []
    for sample in summary['samples']:
        folder = root/sample['folder']
        if sample['kind'] == 'diagnostic':
            rows = [json.loads(x) for x in (folder/'request-stages.jsonl').read_text().splitlines()]
            traces[sample['variant']] += rows
            if sample['engine'] == 'HYPERRAFT':
                handoffs.append(dict(variant=sample['variant'], repetition=sample['repetition'],
                    **storage_handoff(folder, sample['stages']['leader'])))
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
    rounds = {}
    for kind in ['fixed-default','fixed-history']:
        for window in [1,2]:
            values = []
            for repetition in [1,2,3]:
                means = []
                for variant in [f'BASE_W{window}',f'CANDIDATE_W{window}']:
                    sample = next(x for x in groups[kind+'/'+variant] if x['repetition']==repetition)
                    result = json.loads((root/sample['folder']/'matrix.json').read_text())
                    means.append(distribution([r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']])['meanMs'])
                values.append((means[1]/means[0]-1)*100)
            rounds[f'{kind}/W{window}'] = values
    stable = all(
        pooled[kind+'/CANDIDATE_W1']['meanMs'] < pooled[kind+'/BASE_W1']['meanMs']
        and all(pooled[kind+'/CANDIDATE_W1'][q] <= pooled[kind+'/BASE_W1'][q] for q in ['p99Ms','p999Ms'])
        and all(v < 0 for v in rounds[kind+'/W1'])
        for kind in ['fixed-default','fixed-history'])
    decision = dict(defaultWindowStableImprovement='MET' if stable else 'NOT_MET',
                    criterion='Both W1 workloads: lower pooled mean, non-regressing P99/P99.9, and lower mean in all three rounds. Descriptive hosted review, not significance or SLA.')
    (output/'review-data.json').write_text(json.dumps(dict(pooled=pooled, stages=stages, joint=joint,
        appendBatches=batches, storageHandoffs=handoffs, roundMeanChanges=rounds, decision=decision), indent=2)+'\n')
    mechanism_diagrams(output, stages, summary['sources']['r5']['commit'])
    for lang in ['zh-CN', 'en']:
        zh = lang == 'zh-CN'
        pick = lambda a, b: a if zh else b
        chart(output, lang, stages)
        lines = ['# '+pick('普通写入：有界预接纳与 JRaft 对比', 'Normal writes: bounded pipelined admission versus JRaft'), '',
                 f'[Actions {summary["workflow"]["runId"]}](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]})', '',
                 pick('报告整理日期：', 'Report date: ')+str(datetime.now(timezone.utc).date())+' (UTC).', '',
                 pick('实测候选源码：', 'Measured candidate source: ')+summary['sources']['r5']['commit'], '',
                 pick('计时来自上述 Actions 运行；报告增加的第 6 项拆分与机制图使用已有原始事件离线生成，没有新增计时或改变生产代码。当前代码与实测源码的对应关系、门禁和文件校验见随报告保留的 verification.json。',
                      'Timings come from the linked Actions run. The position-6 split and mechanism diagrams are offline analyses of existing events, without new timing or production changes. Retained verification.json records current/measured source correspondence, gates and file checks.'), '',
                 pick('基线为 52858aa 的 Runtime 行为，使用同一公共压测程序和依赖重测。54 个样本，三轮；窗口 1/2，空历史/预装 4096 历史，各 4096 请求；独立诊断每轮 2048 请求。三副本与驱动同 JVM，Java 21、1 GiB，GitHub 托管环境。不是跨机器容量或 SLA 结论。',
                      'The control restores Runtime behavior from 52858aa with the same harness/dependencies. 54 samples, three rounds; windows 1/2, empty/4096-record history, 4096 requests per probe-free case; 2048 per diagnostic case. Three replicas and driver share a Java 21/1-GiB JVM on GitHub hosted hardware. Not distributed capacity or an SLA.'), '',
                 pick('BASE 是改造前当前代码（包含已有完成唤醒和提前提交检查），CANDIDATE 只增加本次有界预接纳与待写合批；J 为 JRaft 1.4.1。W1/W2 表示复制窗口上限为 1/2，默认仍是 W1。',
                      'BASE is the pre-change current runtime, including existing completion wakeup and early commit checks; CANDIDATE adds only bounded ahead admission and pending coalescing. J is JRaft 1.4.1. W1/W2 denote replication windows 1/2; W1 remains the default.'), '',
                 pick('实测为 2026-11-07 UTC；共同环境是 2 vCPU AMD EPYC 7763、约 8 GB 内存、ext4、Temurin 21.0.13，单 JVM 堆为 1 GiB。已对齐入口/复制相关的 32 条批次参数、49,152 字节消息上限、复制窗口及同步设置；JRaft 磁盘消费者仍有自身二次合批。实际落盘批次和 force 次数没有被假定为相同。',
                      'Measured on 2026-11-07 UTC: 2-vCPU AMD EPYC 7763, about 8 GB RAM, ext4, Temurin 21.0.13 and a 1-GiB JVM heap. Admission/replication-related 32-entry settings, 49,152-byte message limits, replication windows and sync settings match. JRaft retains its own disk-consumer batching; realized disk batches and force counts are not assumed identical.'), '',
                 pick('fixed-default 为无预装历史，fixed-history 为预装 4096 条历史。Mean 是平均值；P99/P99.9 用于观察少数慢请求。Leader/Follower 为主副本/跟随副本；ACK 为复制确认，Apply 为日志提交后的业务执行。',
                      'fixed-default has no preloaded history; fixed-history preloads 4096 records. Mean is the average; P99/P99.9 describe slow requests. ACK means replication acknowledgement; Apply is business execution after commitment.'), '',
                 '## '+pick('总：全程与核心位置', 'Overview: end-to-end and core positions'), '',
                 pick('| 负载 / 版本 | 平均 / P99 / P99.9 ms | TPS | 对同窗口基线的平均 / P99 变化 |', '| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean / P99 change vs matched baseline |'),
                 '|---|---:|---:|---:|']
        verdict = [pick('**本轮采用评审：', '**Adoption review: ')+decision['defaultWindowStableImprovement']+'**. '+
                   pick('默认 W1 的两种负载均满足均值降低、P99/P99.9 不退步、三轮均值都改善。收益仅限本轮配置，下面继续对照 JRaft。' if stable else
                        '默认 W1 尚未同时满足“两个负载均值降低、P99/P99.9 不退步、三轮均值都改善”。保留为已验证正确性的候选，暂不据此宣称稳定提速或完成追平 JRaft。',
                        'Both W1 workloads have lower means, non-regressing P99/P99.9 and lower means in all three rounds. Gains are scoped to this experiment; compare JRaft below.' if stable else
                        'W1 does not jointly satisfy lower means in both workloads, non-regressing P99/P99.9 and lower means in every round. Retain as a correctness-verified candidate; stable acceleration or parity with JRaft is not established.'), '']
        for kind in ['fixed-default','fixed-history']:
            a,b,j = (pooled[kind+'/'+v] for v in ['CANDIDATE_W1','BASE_W1','J_SHARED'])
            verdict.append(f'- {kind} / W1: '+pick('对旧版平均 / P99 变化 ', 'Mean / P99 change versus baseline ')+
                           f'{(a["meanMs"]/b["meanMs"]-1)*100:+.2f}% / {(a["p99Ms"]/b["p99Ms"]-1)*100:+.2f}%; '+
                           pick('对 JRaft 平均差 ', 'mean gap versus JRaft ')+f'{(a["meanMs"]/j["meanMs"]-1)*100:+.2f}%.')
        at = lines.index('## '+pick('总：全程与核心位置', 'Overview: end-to-end and core positions'))+2
        lines[at:at] = verdict+['']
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
                  pick('| 版本 | 同请求 1+9 平均 / P99 ms | 诊断全程平均 / P99 ms |', '| Variant | Same-request 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |'),
                  '|---|---:|---:|']
        for variant, value in joint.items():
            fmt_joint = lambda k: f'{value[k]["meanMs"]:.3f} / {value[k]["p99Ms"]:.3f}'
            lines.append(f'| {variant} | {fmt_joint("admissionToDispatch")} | {fmt_joint("total")} |')
        lines += ['', pick('P99 从每个请求的区间之和重新计算，没有相加两个 P99。若第 1 项下降而 1+9 或全程不降，不能判定提速。',
                           'P99 is recalculated from per-request sums, never added across distributions. Lower position 1 without lower 1+9 or E2E does not establish a speedup.'), '']
        diagram = flow_diagram(stages, zh, 'CANDIDATE_W1', 'HyperRaft 有界预接纳 W1' if zh else 'HyperRaft pipeline W1')
        fence_at = diagram.index(chr(96)*3, 1)
        diagram[fence_at:fence_at] = ['  H ~~~ J',
            '  classDef hyper fill:#edf5ff,stroke:#2075bc,color:#18334a',
            '  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313',
            '  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c',
            '  class H3,H4,H5 hyper', '  class J1,J9,J12,J3,J4,J5 jraft',
            '  class H1,H9,H12 focus']
        diagram = [line.replace('前序 Apply + 读取 + 调度', '提交持久化 / Apply 调度').replace('Prior Apply + retrieval + scheduling', 'Commit persistence / Apply scheduling')
                   if 'H12[' in line else line for line in diagram]
        lines += diagram+['']+findings(summary, stages, handoffs, batches, zh)+['## '+pick('分：十二步骤', 'Detail: twelve positions'), '']
        for i, (key, title, _) in enumerate(STAGES):
            h, b, j = (stages[v][key] for v in ['CANDIDATE_W1','BASE_W1','J_SHARED'])
            fmt = lambda x: 'N/A' if x is None else f'{x["meanMs"]:.3f} / {x["p99Ms"]:.3f}'
            lines += [f'### {i+1}. {ZH[i] if zh else title}', '',
                      pick('| 旧版 W1 平均 / P99 ms | 新版 W1 平均 / P99 ms | JRaft W1 平均 / P99 ms |', '| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |'),
                      '|---:|---:|---:|', f'| {fmt(b)} | {fmt(h)} | {fmt(j)} |', '']
            if h and b:
                lines += [pick('相对基线，均值变化 ', 'Against baseline, mean changes ')+
                          f'{(h["meanMs"]/b["meanMs"]-1)*100:+.2f}%; P99 {(h["p99Ms"]/b["p99Ms"]-1)*100:+.2f}%.' ]
            if h and j:
                lines += [pick('相对 JRaft，均值差 ', 'Against JRaft, mean gap ')+
                          f'{h["meanMs"]-j["meanMs"]:+.3f} ms ({(h["meanMs"]/j["meanMs"]-1)*100:+.2f}%); P99 {h["p99Ms"]-j["p99Ms"]:+.3f} ms ({(h["p99Ms"]/j["p99Ms"]-1)*100:+.2f}%).']
            diagram_name = {0:'admission',4:'delivery',6:'storage',8:'replication',11:'apply'}.get(i)
            if diagram_name:
                source = (output/f'compare-{diagram_name}.{lang}.mmd').read_text().strip()
                lines += ['', f'![{diagram_name}](compare-{diagram_name}.{lang}.svg)', '',
                          '<details>', '<summary>Mermaid</summary>', '', '```mermaid', source, '```', '', '</details>', '',
                          pick('有数值的区间为实测；其他框表示源码依赖，未独立计时。箭头不是按比例时间轴。',
                               'Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.'), '']
            section = [1,3,5,5,5,2,2,3,3,4,4,4][i]
            lines += ['', NOTES[i][0 if zh else 1], '',
                      f'[Source S{section} / S6](source-comparison.md) · [Raw statistics](review-data.json)', '']
        lines += ['## '+pick('同轮试验记录：收益和退步', 'Within-run experiment ledger: gains and regressions'), '',
                  pick('| 负载 / 窗口 | 平均 / P99 / P99.9 变化 | 第 1、2、3 轮平均变化 |', '| Workload / window | Mean / P99 / P99.9 change | Mean change in rounds 1, 2, 3 |'), '|---|---:|---:|']
        for kind in ['fixed-default', 'fixed-history']:
            for window in [1, 2]:
                before, after = (kind+'/'+v+str(window) for v in ['BASE_W','CANDIDATE_W'])
                delta = lambda a,b,q: (a[q]/b[q]-1)*100
                a,b = pooled[after],pooled[before]
                per_round = rounds[f'{kind}/W{window}']
                lines.append(f'| {kind} / W{window} | '+ ' / '.join(f'{delta(a,b,q):+.2f}%' for q in ['meanMs','p99Ms','p999Ms'])+' | '+', '.join(f'{v:+.2f}%' for v in per_round)+' |')
        lines += ['', '### '+pick('进程资源计数：辅助证据', 'Process resource counters: supporting evidence'), '',
                  pick('| 负载 / 版本 | CPU ms / 成功请求 | Java 分配 KiB / 成功请求 | 三轮 GC 累计 ms |',
                       '| Workload / variant | CPU ms / success | Java allocated KiB / success | GC ms across three rounds |'),
                  '|---|---:|---:|---:|']
        for key, samples in groups.items():
            count = sum(x['successful'] for x in samples)
            def counter(name, divisor):
                values = [x.get('resourcesDelta',{}).get(name) for x in samples]
                if any(not isinstance(v,(int,float)) or v < 0 for v in values):
                    return 'UNKNOWN'
                return f'{sum(values)/divisor:.3f}'
            lines.append(f'| {key} | {counter("processCpuNanos",count*1e6)} | {counter("allocatedBytes",count*1024)} | {counter("gcMillis",1)} |')
        lines += ['', pick('这些计数覆盖同一 JVM 中的三副本与驱动，不与各阶段墙钟耗时相加。Java 分配不含全部 native 内存，GC 累计也不是某个慢请求的因果证明。',
                           'These counters cover the three replicas and driver in one JVM and cannot be added to stage wall times. Java allocation excludes native memory; aggregate GC is not causal evidence for an individual slow request.'), '']
        lines += ['', pick('方向不一致表示结果不稳定；均值下降但尾部升高表示有取舍。本轮联合改变预接纳和有界合批，无法把它们各自的收益独立量化。',
                           'Mixed directions are unstable evidence; lower means with worse tails are a tradeoff. This trial combines ahead admission and bounded coalescing, so their individual contributions are not isolated.'), '',
                  '## '+pick('队列驻留、真实批次与剩余派发等待', 'Queue residence, realized batches and remaining dispatch wait'), '',
                  pick('| 版本 / 轮次 | 入口队列驻留平均 ms | 落盘批次数 / 平均条数 | 已观测落盘与 ACK 至派发平均 ms |', '| Variant / round | Ingress residence Mean ms | Durable append batches / mean entries | Durable + ACK to dispatch Mean ms |'),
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
                  '### '+pick('把第 6 项拆开，核对等待是否搬家', 'Split position 6 to identify moved waiting'), '',
                  pick('| 版本 / 轮次 | 预留→派发 平均 / P99 ms | 派发→开始 I/O 平均 / P99 ms |', '| Variant / round | Reserved → submitted Mean / P99 ms | Submitted → I/O start Mean / P99 ms |'),
                  '|---|---:|---:|']
        for sample in handoffs:
            parts = [' / '.join(f'{sample["spans"][k][q]:.3f}' for q in ['meanMs','p99Ms']) for k in ['reservedToSubmitted','submittedToIo']]
            lines.append(f'| {sample["variant"]} / {sample["repetition"]} | {parts[0]} | {parts[1]} |')
        lines += ['', pick('第一段包括预留后的待写队列驻留及派发准备；第二段包括提交余下工作和共享执行器等待。每请求两段严格相加等于第 6 项，但 P99 不可相加。它们都不是独占的纯队列耗时。这个拆分只使用已有事件做离线分析，没有改变实测代码或增加探针。',
                           'The first span includes pending residence and dispatch preparation; the second includes remaining submission and shared-worker delay. They exactly partition each request’s position 6, but their P99s cannot be added. Neither isolates a pure queue. This offline split uses existing events without changing measured code or adding probes.'), '',
                  '## '+pick('试验范围与下一步', 'Experiment scope and next steps'), '',
                  pick('本轮只改变接纳与持久化的交接；没有改变业务、存储格式、成功条件、完成适配器或线程池。窗口 1/2 分开比较。旧的唤醒、提前检查和缩锁试验属于旧报告，不能跨运行相减。先核对第 1+9 项及全程是否共同改善，再决定扩大队列或改成独立磁盘消费者；后两者本轮未实施（NOT RUN）。',
                       'Only admission/persistence handoff changes; business logic, formats, success conditions, completion adapters and worker pools do not. Compare each window separately. Historical wakeup/order/lock trials are not cross-run controls. Verify joint 1+9 and E2E before expanding capacity or introducing an autonomous disk consumer; both remain NOT RUN.'), '',
                  pick('资源归因仍有 UNKNOWN：没有每请求对齐的纯设备、纯网络、GC 或抢占份额。N/A 不表示零。低负载和跨 Group 门禁属于正确性验证，本矩阵没有额外声称对应的专用负载性能结论。',
                       'Exclusive device/network/GC/preemption shares remain UNKNOWN. N/A is not zero. Low-load and multi-Group correctness gates do not constitute dedicated performance measurements for those loads.'), '',
                  pick('原始证据：同一 artifact 的 measurement/summary.json、receipt.json、逐请求记录和 provenance。最终验收需同时核对构建、兼容门禁、全部样本与干扰检查，工作流绿色本身不是性能通过。',
                       'Raw evidence: measurement/summary.json, receipt.json, per-request records and provenance in the same artifact. Acceptance requires build, compatibility, all samples and interference checks; a green workflow alone is not a performance pass.'), '']
        lines += [pick('[历史试验与旧报告](../2026-11-07-current-overview/final-report.zh-CN.md)：T1/T3/T6 保留原运行对照，只作为历史排除范围。',
                       '[Historical trials and prior report](../2026-11-07-current-overview/final-report.en.md): T1/T3/T6 retain their original within-run controls and scope of rejection.'), '']
        (output/f'final-report.{lang}.md').write_text('\n'.join(lines))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    render(args.input.resolve(), args.output.resolve())
