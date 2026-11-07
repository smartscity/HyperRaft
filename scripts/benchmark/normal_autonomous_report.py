#!/usr/bin/env python3
"""Bilingual overview-first report for autonomous storage and capacity controls."""
import argparse
from collections import defaultdict
from collections import Counter
from datetime import datetime, timezone
import json
from pathlib import Path
import subprocess
from normal_autonomous_storage import BASE, validate
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES
from normal_pipeline_report import batch_evidence, chart
from normal_pipeline_analysis import analyze as handoffs
from normal_five_report import ZH, flow_diagram
from normal_autonomous_diagrams import generate as diagrams
from normal_autonomous_notes import NOTES
from normal_autonomous_findings import collect as collect_findings, detail as measured_detail


def fmt(value):
    return 'N/A' if value is None else f'{value["meanMs"]:.3f} / {value["p99Ms"]:.3f}'


def delta(after, before, key='meanMs'):
    return (after[key]/before[key]-1)*100


def mean(values):
    return sum(values)/len(values)


def overview_findings(pooled, zh):
    lines=[]
    for kind,label in [('fixed-default','空历史负载' if zh else 'Empty-history workload'),
                       ('fixed-history','预载历史负载' if zh else 'Preloaded-history workload')]:
        b,h,j=(pooled[kind+'/'+v] for v in ['BASE_W1','CANDIDATE_W1','J_SHARED'])
        if zh:
            lines += [f'**{label}。** 新版全程均值 {h["meanMs"]:.3f} ms，旧版 {b["meanMs"]:.3f} ms（{delta(h,b):+.2f}%）；P99 从 {b["p99Ms"]:.3f} 到 {h["p99Ms"]:.3f} ms（{delta(h,b,"p99Ms"):+.2f}%）。JRaft 均值 / P99 为 {j["meanMs"]:.3f} / {j["p99Ms"]:.3f} ms。','']
        else:
            lines += [f'**{label}.** Candidate E2E mean is {h["meanMs"]:.3f} ms versus BASE {b["meanMs"]:.3f} ms ({delta(h,b):+.2f}%); P99 changes from {b["p99Ms"]:.3f} to {h["p99Ms"]:.3f} ms ({delta(h,b,"p99Ms"):+.2f}%). JRaft mean / P99 is {j["meanMs"]:.3f} / {j["p99Ms"]:.3f} ms.','']
    return lines


def jraft_batches(folder, leader, expected):
    """Count observed leader RocksDB calls with exact measured-entry coverage."""
    covered, sizes = set(), []
    for line in (folder/'stages.jfr.jsonl').open():
        event = json.loads(line)
        if event.get('type')!='io.hyperraft.AccountStage' or event.get('stage')!='IO' or event.get('node')!=leader:
            continue
        indices=set(range(event['firstIndex'],event['lastIndex']+1))
        if not indices & expected:
            continue
        if not indices <= expected or covered & indices:
            raise ValueError('incomplete or duplicate JRaft physical batch')
        covered |= indices
        sizes.append(len(indices))
    if covered != expected:
        raise ValueError('JRaft physical batches do not cover every measured request')
    return dict(batches=len(sizes),entries=len(covered),meanEntries=len(covered)/len(sizes),
                entryHistogram=dict(sorted(Counter(sizes).items())))


def findings(summary, stages, batches, parts, zh):
    pick = lambda a,b: a if zh else b
    variants = ['BASE_W1','WIDE_W1','CANDIDATE_W1']
    lines = ['### '+pick('已测变化：等待是否减少或迁移','Measured changes: less waiting or displaced waiting'),'',
             pick('| 指标（诊断，均值） | BASE | WIDE | CANDIDATE |','| Diagnostic metric (mean) | BASE | WIDE | CANDIDATE |'),
             '|---|---:|---:|---:|']
    for key,title in [('admission',pick('1. 准入 ms','1. Admission ms')),
                      ('storage_queue',pick('6. 写入前等待 ms','6. Pre-I/O wait ms')),
                      ('commit_ready',pick('9. 提交派发前 ms','9. Before commit dispatch ms')),
                      ('apply_dispatch',pick('12. 提交派发后 ms','12. After commit dispatch ms'))]:
        lines.append('| '+title+' | '+' | '.join(f'{stages[v][key]["meanMs"]:.3f}' for v in variants)+' |')
    for key,title in [('reservedToSubmitted',pick('预留→发起存储提交 ms','Reserved→storage submission initiated ms')),
                      ('submittedToIo',pick('发起存储提交→I/O ms','Storage submission initiated→I/O ms'))]:
        lines.append('| '+title+' | '+' | '.join(f'{mean([p["spans"][key]["meanMs"] for p in parts if p["variant"]==v]):.3f}' for v in variants)+' |')
    for field,title in [('batches',pick('实际落盘批次总数','Total physical append batches')),
                        ('entriesPerBatch',pick('每批平均条数','Mean entries per physical batch'))]:
        values=[]
        for v in variants:
            selected=[b for b in batches if b['variant']==v]
            count=sum(b['batches'] for b in selected)
            values.append(str(count) if field=='batches' else f'{sum(b["entries"] for b in selected)/count:.2f}')
        lines.append('| '+title+' | '+' | '.join(values)+' |')
    lines += ['',pick('每组诊断请求数相同；均值按请求等权，实际批次按完整 DURABLE 事件计数。表中的父子区间不能相加。',
                       'Diagnostic populations are equal; means weight requests equally and batches count complete DURABLE events. Parent/child spans must not be added.'),'',
              pick('**源码和测试已确认的原因。** 存储消费者不再逐批等 协议线程收取；这是本次实现完成的结构变化。数值下降的份额仍需实验判断：CANDIDATE 对 BASE 是组合收益，CANDIDATE 对 WIDE 用于检验是否只有扩容起作用，但没有单独拆出合批、提交入队与消费者循环各自的贡献。',
                   '**Confirmed mechanism.** Storage consumption no longer waits for per-batch owner collection; the decisive test establishes that structural change. CANDIDATE versus BASE measures the combined change. CANDIDATE versus WIDE tests beyond capacity alone, but does not isolate coalescing, queued commits and autonomous consumption individually.'),'',
              pick('**提交条件满足后的观察。** 下表保留每轮数据；UNKNOWN 表示持久化可见性先于完成标记而发生观测竞态，不能伪造非负等待或删除该请求。',
                   '**After observed commit prerequisites.** Per-round data follows. UNKNOWN preserves a race where durable state becomes visible before its marker; do not fabricate a nonnegative wait or discard that request.'),'',
              pick('| 版本 / 轮次 | 落盘及 ACK 均已观测→提交派发 Mean ms | 有符号观测偏移 Mean ms | append 标记竞态数 | Apply 早于 commit 结束标记数 |',
                   '| Variant / round | Durable + ACK → commit dispatch Mean ms | Signed observation offset Mean ms | Append marker races | Apply before commit-end marker |'),'|---|---:|---:|---:|---:|']
    for sample in summary['samples']:
        if sample['kind']!='diagnostic' or sample['engine']!='HYPERRAFT':
            continue
        attribution=sample['attribution']
        value=attribution['meansMs']['durableAndAckToCommitDispatch']
        skew=attribution.get('commitDispatchBeforeAppendMarker',{})
        signed=skew.get('signedMeanMs',value)
        lines.append(f'| {sample["variant"]}/{sample["repetition"]} | '+('UNKNOWN' if value is None else f'{value:.3f}')+
                     ' | '+('UNKNOWN' if signed is None else f'{signed:.3f}')+f' | {skew.get("count",0)} | '+
                     str(attribution.get('applyBeforeDurableMarker',{}).get('count',0))+' |')
    return lines+['',pick('有符号偏移保留全部请求及标记竞态；它是观测时刻之差，不是负等待，也不是独占 协议线程调度耗时。',
                          'Signed offsets retain every request and marker race. They are timestamp differences, not negative waits or exclusive owner-scheduling costs.'),'']


def render(root, output):
    summary = validate(root)
    output.mkdir(parents=True, exist_ok=True)
    repository = Path(__file__).resolve().parents[2]
    def git(*args):
        return subprocess.check_output(['git',*args],cwd=repository,text=True).strip()
    measured = summary['sources']['r5']['commit']
    current = dict(head=git('rev-parse','HEAD'),worktree=git('status','--porcelain').splitlines())
    current['productionDrift'] = git('diff','--name-only',measured,'--',':(glob)hyperraft-*/src/main/**',
                                    ':(glob)**/*.gradle*','gradle.properties','settings.gradle.kts').splitlines()
    current['analysisDrift'] = git('diff','--name-only',measured,'--','scripts/benchmark').splitlines()
    timestamps = [json.loads((root/s['folder']/'environment.json').read_text())['timestamp'] for s in summary['samples']]
    current['measurementTimestampRange'] = [min(timestamps),max(timestamps)]
    grouped, timelines, batches, parts, latency = defaultdict(list), defaultdict(list), [], [], defaultdict(list)
    j_batches = []
    for sample in summary['samples']:
        folder = root/sample['folder']
        if sample['kind'] == 'diagnostic':
            rows = [json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
            timelines[sample['variant']] += rows
            if sample['engine'] == 'HYPERRAFT':
                leader = sample['stages']['leader']
                batches.append(dict(variant=sample['variant'], repetition=sample['repetition'],
                    **batch_evidence(folder, leader, {r['index'] for r in rows})))
                parts.append(dict(variant=sample['variant'], repetition=sample['repetition'], **handoffs(folder, leader)))
            else:
                j_batches.append(dict(variant=sample['variant'],repetition=sample['repetition'],
                    **jraft_batches(folder,sample['stages']['leader'],{r['index'] for r in rows})))
        else:
            key = sample['kind']+'/'+sample['variant']
            rows = json.loads((folder/'matrix.json').read_text())['driver']['rows']
            values = [row['completedNanos']-row['issuedNanos'] for row in rows]
            grouped[key].append(dict(sample, rawDistribution=distribution(values)))
            latency[key] += values
    pooled = {k: distribution(values) for k,values in latency.items()}
    stages = {v: {key: distribution([r['stages'][key] for r in rows]) if key in rows[0]['stages'] else None
                  for key,_,_ in STAGES} for v,rows in timelines.items()}
    joint = {v: dict(admissionToDispatch=distribution([r['stages']['admission']+r['stages']['commit_ready'] for r in rows]),
                     total=distribution([r['total'] for r in rows])) for v,rows in timelines.items()}
    decisions = {}
    for control in ['BASE','WIDE']:
        decisions[control] = 'MET' if all(
            pooled[k+'/CANDIDATE_W1']['meanMs'] < pooled[k+'/'+control+'_W1']['meanMs']
            and all(pooled[k+'/CANDIDATE_W1'][q] <= pooled[k+'/'+control+'_W1'][q] for q in ['p99Ms','p999Ms'])
            and all(delta(next(x for x in grouped[k+'/CANDIDATE_W1'] if x['repetition']==n)['rawDistribution'],
                          next(x for x in grouped[k+'/'+control+'_W1'] if x['repetition']==n)['rawDistribution']) < 0
                    for n in [1,2,3]) for k in ['fixed-default','fixed-history']) else 'NOT_MET'
    decision = dict(against=decisions, adoption='MET' if set(decisions.values())=={'MET'} else 'NOT_MET',
        criterion='Both W1 workloads versus both controls: lower pooled mean, non-regressing P99/P99.9, lower means in all three rounds. Descriptive review, not significance or SLA.')
    detailed = collect_findings(root,summary,parts)
    data = dict(pooled=pooled,stages=stages,joint=joint,appendBatches=batches,jraftAppendBatches=j_batches,
                storageHandoffs=parts,decision=decision,currentSource=current,detailedEvidence=detailed)
    (output/'review-data.json').write_text(json.dumps(data,indent=2)+'\n')
    diagrams(output,stages,summary['sources']['r5']['commit'])
    for lang in ['zh-CN','en']:
        zh = lang=='zh-CN'
        pick = lambda a,b: a if zh else b
        chart(output,lang,stages)
        svg = output/f'overview.{lang}.svg'
        svg.write_text(svg.read_text().replace('HyperRaft 有界预接纳 W1','HyperRaft 自主存储消费 W1').replace('HyperRaft pipeline W1','HyperRaft autonomous storage W1')
            .replace('6/7/8 位于9内，10/11位于12内。','6/7/8 与9重叠，10/11与12重叠；标记可跨边界。')
            .replace('6/7/8 lie within 9, and 10/11 within 12.','6/7/8 overlap 9; 10/11 overlap 12. Markers can cross boundaries.'))
        lines = ['# '+pick('普通写入：自主存储消费、容量对照与 JRaft','Normal writes: autonomous storage, capacity control and JRaft'),'',
            f'[Actions {summary["workflow"]["runId"]}](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]})','',
            pick('报告日期（UTC）：','Report date (UTC): ')+datetime.now(timezone.utc).date().isoformat(),'',
            pick('实测候选源码：','Measured candidate source: ')+summary['sources']['r5']['commit'],'',
            pick('测量环境时间戳范围：','Measurement environment timestamps: ')+str(current['measurementTimestampRange'])+'. '+
            pick('生成时 HEAD：','HEAD when generated: ')+current['head']+'. '+
            pick('当前生产/构建输入与实测源码：','Current production/build inputs versus measured source: ')+
            ('MATCH' if not current['productionDrift'] else 'DRIFT')+'. '+
            pick('分析脚本：','Analysis scripts: ')+('MATCH' if not current['analysisDrift'] else 'DRIFT')+'. '+
            pick('工作区改动和逐文件差异见 review-data.json；最终二进制与归档核对见 verification.json。报告生成不是重新压测。',
                 'Worktree changes and file drift appear in review-data.json; final binary/artifact checks appear in verification.json. Report generation is not a new benchmark.'),'',
            pick('BASE：上一版两批预接纳，源码 ','BASE: previous two-batch ahead admission, source ')+BASE+'. '+
            pick('WIDE：只扩大该版本待写容量，仍由协议线程逐批派发。CANDIDATE：有界自主存储消费、消费者合批和提交排队。J：JRaft 1.4.1。',
                 'WIDE changes only its pending capacity and keeps owner-driven dispatch. CANDIDATE adds bounded autonomous consumption, consumer coalescing and queued commit. J is JRaft 1.4.1.'),'',
            pick('72 个样本、三轮，复制窗口 W1/W2。每个无探针场景 4096 次请求；诊断场景 2048 次；各自独立 512 次预热。无历史和预载 4096 条历史分别比较；并发 64。',
                 '72 samples, three rounds, replication windows W1/W2. Each probe-free case has 4096 requests; each diagnostic has 2048; each uses a separate 512-request warmup. Empty and 4096-record history are compared separately, with 64 requests in flight.'),'',
            pick('三副本与驱动同 JVM，Java 21、1 GiB 堆，GitHub 托管机器；不是跨机器容量或 SLA。物理环境：',
                 'Three replicas and driver share a Java 21/1-GiB JVM on hosted hardware; not multi-machine capacity or an SLA. Environment: ')+
                 f'{summary["environment"]["cpuCores"]} vCPU, {summary["environment"]["cpuModel"]}, {summary["environment"]["filesystem"]}, JDK {summary["environment"]["jdkVersion"]}.','',
            pick('对齐：32 条入口批次、49,152 字节消息上限、窗口 1/2、JRaft applyBatch=32、pipeline/sync/syncMeta=true。JRaft Disruptor 为 4096 槽（旧报告为 1024）。槽代表事件，不等同于 HyperRaft 的条数/字节容量额度；实际落盘批次、force 次数及最大内存不宣称相等。',
                 'Aligned: 32-entry admission batches, 49,152-byte message limits, windows 1/2, JRaft applyBatch=32 and pipeline/sync/syncMeta=true. JRaft has 4096 Disruptor slots (1024 in the prior report). Event slots differ from HyperRaft entry/byte credits; realized disk batches, force counts and maximum memory are not claimed equal.'),'',
            pick('HyperRaft 无探针配置为 4096 条 / 64 MiB，诊断配置为 256 条 / 1 MiB；同类场景的三个 HyperRaft 版本使用相同配置。诊断与无探针不是同一容量环境，不能混池或相减为探针开销。',
                 'HyperRaft uses 4096 entries / 64 MiB in probe-free cases and 256 entries / 1 MiB in diagnostics, consistently across its three variants within each case type. Diagnostic and probe-free capacities differ; never pool them or subtract them to estimate probe overhead.'),'',
            pick('WIDE 的容量只覆盖待写项，另有一个活动批次；CANDIDATE 的容量包括待写、执行中和完成待收取项。64 并发低于扩大后的配置上限。两者不是所有条件都相同的单变量实验；结合此对照区分扩容效应，不能把剩余差额独归某个方法。',
                 'WIDE bounds pending work plus one separate active batch; CANDIDATE bounds queued, running and uncollected work together. Input concurrency 64 is below the enlarged configured limits. This control helps distinguish capacity effects but does not isolate every internal change or justify exclusive method-level attribution.'),'',
            '## '+pick('总：全程与核心资源位置','Overview: end-to-end and core resource positions'),'',
            '**'+pick('稳定性能验收：','Stable performance adoption: ')+decision['adoption']+'**. '+pick('同时看两种负载、均值、P99/P99.9 和三轮方向；正确性通过不等于性能通过。','Review both workloads, means, P99/P99.9 and all three rounds; correctness is not performance acceptance.'),'',
            *overview_findings(pooled,zh),
            pick('| 负载 / 版本 | Mean / P99 / P99.9 ms | TPS | 平均相对 BASE |','| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean vs BASE |'),
            '|---|---:|---:|---:|']
        for key,value in pooled.items():
            kind,v = key.split('/')
            base = pooled[kind+'/BASE_W'+('2' if v.endswith('W2') else '1')]
            samples = grouped[key]
            tps = sum(s['successful'] for s in samples)*1e9/sum(s['elapsedNanos'] for s in samples)
            lines.append(f'| {key} | {value["meanMs"]:.3f} / {value["p99Ms"]:.3f} / {value["p999Ms"]:.3f} | {tps:.1f} | {delta(value,base):+.2f}% |')
        lines += ['',pick('负数表示延迟降低。吞吐按总成功数/总测量时长计算；P99 从逐请求原始值重算，没有平均百分位。',
                          'Negative deltas mean lower latency. TPS is total successes/total measured duration. Quantiles are recomputed from individual requests, never averaged.'),'',
                  pick('下图来自另外运行的诊断样本。对应的诊断全程和连续路径列在后面；不能把它当成上方无探针全程的拆分。',
                       'The chart uses separately executed diagnostic cases. Their E2E and sequential path follow below; this is not a partition of the probe-free E2E above.'),'',f'![Overview](overview.{lang}.svg)','',
                  '### '+pick('相对旧版与仅扩容版：三轮方向','Against BASE and capacity-only WIDE: three-round direction'),'',
                  pick('| 对照 / 负载 / 窗口 | Mean / P99 / P99.9 变化 | 第 1 / 2 / 3 轮均值变化 |',
                       '| Control / workload / window | Mean / P99 / P99.9 change | Round 1 / 2 / 3 mean change |'),'|---|---:|---:|']
        for control in ['BASE','WIDE']:
            for kind in ['fixed-default','fixed-history']:
                for window in [1,2]:
                    before,after = kind+'/'+control+'_W'+str(window),kind+'/CANDIDATE_W'+str(window)
                    changes=[delta(next(x for x in grouped[after] if x['repetition']==n)['rawDistribution'],next(x for x in grouped[before] if x['repetition']==n)['rawDistribution']) for n in [1,2,3]]
                    lines.append(f'| {control}/{kind}/W{window} | '+ ' / '.join(f'{delta(pooled[after],pooled[before],q):+.2f}%' for q in ['meanMs','p99Ms','p999Ms'])+' | '+' / '.join(f'{x:+.2f}%' for x in changes)+' |')
        lines += ['', '### '+pick('同请求 1+9 与诊断全程','Same-request 1+9 and diagnostic E2E'),'',
                  pick('| 版本 | 1+9 Mean / P99 ms | 诊断全程 Mean / P99 ms |',
                       '| Variant | 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |'),'|---|---:|---:|']
        for v,values in joint.items():
            lines.append(f'| {v} | {fmt(values["admissionToDispatch"])} | {fmt(values["total"])} |')
        lines += ['']+findings(summary,stages,batches,parts,zh)
        lines += ['',pick('第 2 项=9+12。6/7/8 的工作与9重叠，10/11与12重叠；持久化状态可见后才写观测标记，因此个别结束标记可能跨过派发或业务启动边界。只按同请求时间窗取交集，不直接相减构造剩余等待；重叠区间和 P99 不可相加。诊断与无探针数据分开解释。',
                          'Position 2=9+12. Work in 6/7/8 overlaps 9; 10/11 overlaps 12. Post-publication markers can cross dispatch or business-start boundaries. Use per-request interval intersections, not unchecked subtraction, for residual waits. Never add overlapping spans or P99 values. Keep diagnostic and probe-free populations separate.'),'']
        flow = flow_diagram(stages,zh,'CANDIDATE_W1',pick('HyperRaft 自主存储消费 W1','HyperRaft autonomous storage W1'))
        flow = [line.replace('前序 Apply + 读取 + 调度','提交持久化 / Apply 调度').replace(
            'Prior Apply + retrieval + scheduling','Commit persistence / Apply scheduling')
            if line.startswith('    H12[') else line for line in flow]
        flow.insert(flow.index('```',1),'  H ~~~ J')
        lines += flow+['','## '+pick('分：十二步骤','Detail: twelve positions'),'']
        for i,(key,title,_) in enumerate(STAGES):
            variants=['BASE_W1','WIDE_W1','CANDIDATE_W1','J_SHARED']
            b,w,h,j=(stages[v][key] for v in variants)
            lines += [f'### {i+1}. {ZH[i] if zh else title}','',
                '| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |',
                '|---:|---:|---:|---:|','| '+' | '.join(fmt(x) for x in [b,w,h,j])+' |','',
                pick('相对 BASE / WIDE 的均值变化：','Mean change versus BASE / WIDE: ')+f'{delta(h,b):+.2f}% / {delta(h,w):+.2f}%.']
            if j:
                lines += [pick('相对 JRaft：','Versus JRaft: ')+f'Mean {h["meanMs"]-j["meanMs"]:+.3f} ms ({delta(h,j):+.2f}%); P99 {h["p99Ms"]-j["p99Ms"]:+.3f} ms ({delta(h,j,"p99Ms"):+.2f}%).']
                lower=[h[q]<j[q] for q in ['meanMs','p99Ms']]
                if all(lower):
                    lines += [pick('本轮 HyperRaft 的均值和 P99 都更低；本项不是 JRaft 领先的来源。',
                                   'HyperRaft has lower mean and P99 here; this position does not explain a JRaft lead in this run.')]
                elif not any(lower):
                    lines += [pick('本轮 HyperRaft 的均值和 P99 都更高；以下说明已确认的依赖，以及尚未量化的差额来源。',
                                   'HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.')]
                else:
                    lines += [pick('本轮均值与 P99 的方向不一致，不能统一称为更快或更慢。',
                                   'Mean and P99 move in different directions; a uniform faster/slower conclusion is not supported.')]
            if i in [2,3]:
                lines += [pick('根因状态：UNKNOWN；本轮没有业务计算或状态安装的独立热点证据。',
                               'Root-cause status: UNKNOWN; this run does not isolate a computation or state-installation hotspot.')]
            else:
                lines += [pick('根因状态：路径机制已确认；其对跨引擎差额的独占贡献尚未量化。',
                               'Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.')]
            lines += ['']+measured_detail(i+1,detailed,stages,batches,j_batches,zh)
            name={0:'admission',4:'delivery',6:'storage',8:'replication',11:'apply'}.get(i)
            if name:
                lines += ['',f'![{name}](compare-{name}.{lang}.svg)','', '<details>','<summary>Mermaid</summary>','',
                    '```mermaid',(output/f'compare-{name}.{lang}.mmd').read_text().strip(),'```','','</details>','']
            lines += ['',NOTES[i][0 if zh else 1],'',pick('[源码证据](source-comparison.md) · [原始统计](review-data.json)',
                         '[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)'),'']
        lines += ['## '+pick('落盘批次与第 6 项拆分','Physical append batches and position-6 partition'),'',
                  pick('| 版本 / 轮次 | 实际落盘批次数 / 每批条数 | 预留→发起提交 Mean ms | 发起提交→I/O Mean ms |',
                       '| Variant / round | Durable append batches / entries per batch | Reserved → submitted Mean ms | Submitted → I/O Mean ms |'),'|---|---:|---:|---:|']
        for b in batches:
            p=next(p for p in parts if p['variant']==b['variant'] and p['repetition']==b['repetition'])['spans']
            lines.append(f'| {b["variant"]}/{b["repetition"]} | {b["batches"]} / {b["meanEntries"]:.2f} | {p["reservedToSubmitted"]["meanMs"]:.3f} | {p["submittedToIo"]["meanMs"]:.3f} |')
        for b in j_batches:
            lines.append(f'| {b["variant"]}/{b["repetition"]} | {b["batches"]} / {b["meanEntries"]:.2f} | N/A | N/A |')
        lines += ['',pick('JRaft 的实际批次来自 Leader RocksDB appendEntries 的 IO 事件，每个测量索引恰好覆盖一次。JRaft 磁盘合批器可累积多个入口事件（源码容量 256 个回调批次，并受缓冲阈值和消费批次结束影响）；HyperRaft 的物理 append 上限为 32 条 / 49,152 字节。入口 applyBatch=32 不会让这两个物理上限相等。表中实测批次用于验证这种差异是否在本轮实际发生，不等同于 force 次数。',
                          'JRaft batches count leader RocksDB appendEntries IO events with exact once-only measured-index coverage. Its disk batcher can accumulate multiple ingress events (source capacity: 256 callback batches, also limited by buffer thresholds and end-of-consumer-batch). HyperRaft physical appends cap at 32 entries / 49,152 bytes. Matching ingress applyBatch=32 does not equalize these physical limits. Observed batches establish whether that difference materialized in this run, not force counts.'),'']
        lines += ['', '### '+pick('进程资源旁证（无探针）','Process resource evidence (probe-free)'),'',
                  pick('| 负载 / 版本 | CPU ms / 请求 | 分配 KiB / 请求 | GC 次数 / ms |',
                       '| Workload / variant | CPU ms / request | Allocated KiB / request | GC count / ms |'),'|---|---:|---:|---:|']
        for key,samples in grouped.items():
            successful=sum(s['successful'] for s in samples)
            resources={field:sum(s['resourcesDelta'][field] for s in samples)
                       for field in ['processCpuNanos','allocatedBytes','gcCount','gcMillis']}
            lines.append(f'| {key} | {resources["processCpuNanos"]/successful/1e6:.3f} | '
                         f'{resources["allocatedBytes"]/successful/1024:.2f} | {resources["gcCount"]} / {resources["gcMillis"]} |')
        lines += ['',pick('这些是测量区间内整个 JVM 的计数，包括三个副本与驱动。GC 总量、CPU 或分配变化只能提供线索；没有与慢请求逐个关联，不能把某个 P99 尖峰归因于 JVM。',
                          'These counters cover the whole JVM during measurement, including all replicas and the driver. GC totals, CPU and allocations are clues; without request-aligned events they do not explain individual P99 spikes.'),'']
        lines += ['',pick('HyperRaft 批次数来自完整 Leader DURABLE 事件，不等于 force 次数。SUBMITTED 表示发起存储提交，尚未完成实际入队。两段逐请求严格相加等于第 6 项，但百分位不可相加。第二段包含入队准备、有序队列驻留、前序 I/O 及共享调度，不能全部叫线程池等待；旧版更多等待发生在派发前。',
            'HyperRaft batches come from complete leader DURABLE events, not force counts. SUBMITTED marks initiation, before actual enqueue. The two spans exactly partition each request’s position 6, but percentiles are not additive. The second span includes enqueue preparation, ordered queue residence, prior I/O and shared scheduling; it is not exclusively executor wait. Older controls retain more waiting before submission.'),'',
            '## '+pick('证据边界、已尝试范围与下一步','Evidence limits, tried scope and next steps'),'',
            pick('本轮已实现并测试：共享工作线程不经协议线程逐批确认就能连续落盘，跨接纳批次合批，提交任务有序排队，按实际剩余容量额度接纳，工作配额让出共享线程；失败和关闭保留终态回执。WIDE 只检验扩容，不能单独归因消费者合批与提交排队各自的份额。',
                 'Implemented and tested: continuous persistence without per-batch owner collection, cross-admission coalescing, ordered commit commands, admission using remaining credits and bounded shared-worker yielding, with terminal failure/shutdown receipts. WIDE tests capacity; it does not separately quantify coalescing versus commit-queue contributions.'),'',
            pick('下一步应按实际退步最大的区间做独立试验：准入调度、消费者实际批次、持久化动作、复制发送资格或结果交付。未运行的方案保持 NOT RUN；不能因均值下降就忽略 P99，也不能把 JVM/网络/磁盘标签当独占归因。低负载、跨 Group 的时延与专用多机容量未在此计时矩阵中验证。',
                 'Choose subsequent isolated experiments from the largest measured regressions: admission scheduling, realized disk batches, persistence operations, replication eligibility or result delivery. Untested proposals remain NOT RUN. Mean gains cannot erase P99 regressions; JVM/network/disk labels are not exclusive attribution. Low-load, cross-Group latency and dedicated multi-machine capacity are not timed here.'),'',
            pick('队列模型以重叠回执区间的并集统计占用，不能沿用旧的单存储槽分类相加。若提交派发先于 append 完成后的观测标记，保留标记偏差并把该非负等待统计记为 UNKNOWN；实际 commit I/O 仍必须晚于 append 标记。所有请求保留，没有筛掉慢请求或负偏差请求。',
                 'The queue model unions overlapping receipt lifetimes; old single-slot categories cannot be added. If commit dispatch precedes the post-append observation marker, preserve the skew and mark that nonnegative wait statistic UNKNOWN; actual commit I/O must still follow the append marker. All requests remain, including slow requests and marker races.'),'',
            pick('原始证据为 Actions artifact 的 measurement、compatibility、provenance；verification.json 记录最终核对。',
                 'Raw evidence resides in the Actions artifact measurement, compatibility and provenance directories; verification.json records final checks.'),'',
            '### '+pick('下一轮按什么顺序做（均为 NOT RUN）','Next isolated experiments, in order (all NOT RUN)'),'',
            pick('1. 先处理协议线程的完成通知与入口消费：记录每次不接纳的理由，试验有界批量收取已完成回执，并合并重复的提交检查和复制调度。验收第 1 项入口驻留、第 9 项剩余派发等待和第 12 项完成收取，而不只看出队速度；保留每个请求的回执与任期/失败边界。',
                 '1. Address owner completion collection and ingress consumption first: record each admission-skip reason, test bounded collection of ready receipts and coalesced commit/replication checks. Evaluate position-1 residence, residual position-9 dispatch and position-12 collection, preserving every receipt and term/failure boundary.'),'',
            pick('2. 单独稳定消费端实际批次：在现有条数/字节限制内验证合并策略，记录实际写入次数及每批条数。不要用更深队列代替合批；同时检查低负载 P99、提交任务等待和其他 Group 的公平性。',
                 '2. Independently stabilize realized consumer batches within existing entry/byte limits. Count physical calls and entries per batch; deeper queues are not a substitute. Check low-load P99, commit queueing and other Groups’ fairness.'),'',
            pick('3. 拆清首次发送资格：关联可用复制窗口、实际消息批次、持久化前缀和协议线程调度，再评估让已接纳内存日志支持复制。必须先明确换任期、截断、失败和回收的归属，不能只删发送条件。',
                 '3. Separate first-send eligibility: correlate available windows, realized message batches, durable prefixes and owner scheduling before exposing admitted memory logs to replication. Define term changes, truncation, failure and reclamation ownership before changing send guards.'),'',
            pick('4. 分别测日志数据、元数据文件和目录同步：确定第 7/11 项内各动作的实际贡献，再评估减少重复持久化工作的方案。JRaft 本轮批次更小仍有较低的持久化耗时，不能继续用“它批次更大”解释；任何改法都必须保留恢复和持久化保证。每个方案独立对照旧版、WIDE 和 JRaft，最终仍验无探针全程 Mean/P99/P99.9。',
                 '4. Measure segment-data, metadata-file and directory synchronization separately before reducing repeated persistence work. JRaft has lower observed persistence latency despite smaller realized batches here, so larger batches are not the explanation. Preserve recovery/durability guarantees. Compare each isolated change against BASE, WIDE and JRaft and retain probe-free E2E Mean/P99/P99.9 acceptance.'),'',
            pick('[保留的上一版报告](../2026-11-07-pipelined-admission/final-report.zh-CN.md)。历史 T1/T3/T6 的排除范围只适用于各自原运行。',
                 '[Preserved previous report](../2026-11-07-pipelined-admission/final-report.en.md). Historical T1/T3/T6 rejection scopes remain limited to their original runs.'),'']
        (output/f'final-report.{lang}.md').write_text('\n'.join(lines))


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    render(args.input,args.output)
