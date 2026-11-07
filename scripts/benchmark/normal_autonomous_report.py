#!/usr/bin/env python3
"""Bilingual overview-first report for autonomous storage and capacity controls."""
import argparse
from collections import defaultdict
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


def fmt(value):
    return 'N/A' if value is None else f'{value["meanMs"]:.3f} / {value["p99Ms"]:.3f}'


def delta(after, before, key='meanMs'):
    return (after[key]/before[key]-1)*100


def mean(values):
    return sum(values)/len(values)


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
    for key,title in [('reservedToSubmitted',pick('预留→存储入队 ms','Reserved→storage enqueue ms')),
                      ('submittedToIo',pick('存储入队→I/O ms','Storage enqueue→I/O ms'))]:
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
              pick('**源码和测试已确认的原因。** 存储消费者不再逐批等 owner 收取；这是本次实现完成的结构变化。数值下降的份额仍需实验判断：CANDIDATE 对 BASE 是组合收益，CANDIDATE 对 WIDE 排除了“只有扩容”的解释，但没有单独拆出合批、提交入队与消费者循环各自的贡献。',
                   '**Confirmed mechanism.** Storage consumption no longer waits for per-batch owner collection; the decisive test establishes that structural change. CANDIDATE versus BASE measures the combined change. CANDIDATE versus WIDE tests beyond capacity alone, but does not isolate coalescing, queued commits and autonomous consumption individually.'),'',
              pick('**提交条件满足后的观察。** 下表保留每轮数据；UNKNOWN 表示持久化可见性先于完成标记而发生观测竞态，不能伪造非负等待或删除该请求。',
                   '**After observed commit prerequisites.** Per-round data follows. UNKNOWN preserves a race where durable state becomes visible before its marker; do not fabricate a nonnegative wait or discard that request.'),'',
              '| Variant / round | Durable + ACK → commit dispatch Mean ms | Marker skew requests |','|---|---:|---:|']
    for sample in summary['samples']:
        if sample['kind']!='diagnostic' or sample['engine']!='HYPERRAFT':
            continue
        attribution=sample['attribution']
        value=attribution['meansMs']['durableAndAckToCommitDispatch']
        skew=attribution.get('commitDispatchBeforeAppendMarker',{})
        lines.append(f'| {sample["variant"]}/{sample["repetition"]} | '+('UNKNOWN' if value is None else f'{value:.3f}')+f' | {skew.get("count",0)} |')
    return lines+['']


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
    data = dict(pooled=pooled,stages=stages,joint=joint,appendBatches=batches,storageHandoffs=parts,decision=decision,currentSource=current)
    (output/'review-data.json').write_text(json.dumps(data,indent=2)+'\n')
    diagrams(output,stages,summary['sources']['r5']['commit'])
    for lang in ['zh-CN','en']:
        zh = lang=='zh-CN'
        pick = lambda a,b: a if zh else b
        chart(output,lang,stages)
        svg = output/f'overview.{lang}.svg'
        svg.write_text(svg.read_text().replace('HyperRaft 有界预接纳 W1','HyperRaft 自主存储消费 W1').replace('HyperRaft pipeline W1','HyperRaft autonomous storage W1'))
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
            pick('对齐：32 条入口批次、49,152 字节消息上限、窗口 1/2、JRaft applyBatch=32、pipeline/sync/syncMeta=true。JRaft Disruptor 为 4096 槽（旧报告为 1024）。槽代表事件，不等同于 HyperRaft 的条数/字节信用；实际落盘批次、force 次数及最大内存不宣称相等。',
                 'Aligned: 32-entry admission batches, 49,152-byte message limits, windows 1/2, JRaft applyBatch=32 and pipeline/sync/syncMeta=true. JRaft has 4096 Disruptor slots (1024 in the prior report). Event slots differ from HyperRaft entry/byte credits; realized disk batches, force counts and maximum memory are not claimed equal.'),'',
            pick('HyperRaft 无探针配置为 4096 条 / 64 MiB，诊断配置为 256 条 / 1 MiB；同类场景的三个 HyperRaft 版本使用相同配置。诊断与无探针不是同一容量环境，不能混池或相减为探针开销。',
                 'HyperRaft uses 4096 entries / 64 MiB in probe-free cases and 256 entries / 1 MiB in diagnostics, consistently across its three variants within each case type. Diagnostic and probe-free capacities differ; never pool them or subtract them to estimate probe overhead.'),'',
            pick('WIDE 的容量只覆盖待写项，另有一个活动批次；CANDIDATE 的容量包括待写、执行中和完成待收取项。64 并发低于扩大后的配置上限。两者不是所有条件都相同的单变量实验；结合此对照区分扩容效应，不能把剩余差额独归某个方法。',
                 'WIDE bounds pending work plus one separate active batch; CANDIDATE bounds queued, running and uncollected work together. Input concurrency 64 is below the enlarged configured limits. This control helps distinguish capacity effects but does not isolate every internal change or justify exclusive method-level attribution.'),'',
            '## '+pick('总：全程与核心资源位置','Overview: end-to-end and core resource positions'),'',
            '**'+pick('稳定性能验收：','Stable performance adoption: ')+decision['adoption']+'**. '+pick('同时看两种负载、均值、P99/P99.9 和三轮方向；正确性通过不等于性能通过。','Review both workloads, means, P99/P99.9 and all three rounds; correctness is not performance acceptance.'),'',
            pick('| 负载 / 版本 | Mean / P99 / P99.9 ms | TPS | 平均相对 BASE |','| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean vs BASE |'),
            '|---|---:|---:|---:|']
        for key,value in pooled.items():
            kind,v = key.split('/')
            base = pooled[kind+'/BASE_W'+('2' if v.endswith('W2') else '1')]
            samples = grouped[key]
            tps = sum(s['successful'] for s in samples)*1e9/sum(s['elapsedNanos'] for s in samples)
            lines.append(f'| {key} | {value["meanMs"]:.3f} / {value["p99Ms"]:.3f} / {value["p999Ms"]:.3f} | {tps:.1f} | {delta(value,base):+.2f}% |')
        lines += ['',pick('负数表示延迟降低。吞吐按总成功数/总测量时长计算；P99 从逐请求原始值重算，没有平均百分位。',
                          'Negative deltas mean lower latency. TPS is total successes/total measured duration. Quantiles are recomputed from individual requests, never averaged.'),'',f'![Overview](overview.{lang}.svg)','',
                  '### '+pick('排除单纯扩容：候选相对 WIDE','Capacity control: candidate versus WIDE'),'',
                  '| Workload / window | Mean / P99 / P99.9 change | Round 1 / 2 / 3 mean change |','|---|---:|---:|']
        for kind in ['fixed-default','fixed-history']:
            for window in [1,2]:
                before,after = (kind+'/'+v+str(window) for v in ['WIDE_W','CANDIDATE_W'])
                changes=[delta(next(x for x in grouped[after] if x['repetition']==n)['rawDistribution'],next(x for x in grouped[before] if x['repetition']==n)['rawDistribution']) for n in [1,2,3]]
                lines.append(f'| {kind}/W{window} | '+ ' / '.join(f'{delta(pooled[after],pooled[before],q):+.2f}%' for q in ['meanMs','p99Ms','p999Ms'])+' | '+' / '.join(f'{x:+.2f}%' for x in changes)+' |')
        lines += ['', '### '+pick('同请求 1+9 与诊断全程','Same-request 1+9 and diagnostic E2E'),'',
                  '| Variant | 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |','|---|---:|---:|']
        for v,values in joint.items():
            lines.append(f'| {v} | {fmt(values["admissionToDispatch"])} | {fmt(values["total"])} |')
        lines += ['']+findings(summary,stages,batches,parts,zh)
        lines += ['',pick('第 2 项=9+12；6/7/8 位于9内，10/11位于12内。重叠区间和 P99 不可相加。诊断与无探针数据分开解释。',
                          'Position 2=9+12; 6/7/8 lie within 9 and 10/11 within 12. Never add overlapping spans or P99 values. Keep diagnostic and probe-free populations separate.'),'']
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
            name={0:'admission',4:'delivery',6:'storage',8:'replication',11:'apply'}.get(i)
            if name:
                lines += ['',f'![{name}](compare-{name}.{lang}.svg)','', '<details>','<summary>Mermaid</summary>','',
                    '```mermaid',(output/f'compare-{name}.{lang}.mmd').read_text().strip(),'```','','</details>','']
            lines += ['',NOTES[i][0 if zh else 1],'','[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)','']
        lines += ['## '+pick('落盘批次与第 6 项拆分','Physical append batches and position-6 partition'),'',
                  '| Variant / round | Durable append batches / entries per batch | Reserved → submitted Mean ms | Submitted → I/O Mean ms |','|---|---:|---:|---:|']
        for b in batches:
            p=next(p for p in parts if p['variant']==b['variant'] and p['repetition']==b['repetition'])['spans']
            lines.append(f'| {b["variant"]}/{b["repetition"]} | {b["batches"]} / {b["meanEntries"]:.2f} | {p["reservedToSubmitted"]["meanMs"]:.3f} | {p["submittedToIo"]["meanMs"]:.3f} |')
        lines += ['', '### '+pick('进程资源旁证（无探针）','Process resource evidence (probe-free)'),'',
                  '| Workload / variant | CPU ms / request | Allocated KiB / request | GC count / ms |','|---|---:|---:|---:|']
        for key,samples in grouped.items():
            successful=sum(s['successful'] for s in samples)
            resources={field:sum(s['resourcesDelta'][field] for s in samples)
                       for field in ['processCpuNanos','allocatedBytes','gcCount','gcMillis']}
            lines.append(f'| {key} | {resources["processCpuNanos"]/successful/1e6:.3f} | '
                         f'{resources["allocatedBytes"]/successful/1024:.2f} | {resources["gcCount"]} / {resources["gcMillis"]} |')
        lines += ['',pick('这些是测量区间内整个 JVM 的计数，包括三个副本与驱动。GC 总量、CPU 或分配变化只能提供线索；没有与慢请求逐个关联，不能把某个 P99 尖峰归因于 JVM。',
                          'These counters cover the whole JVM during measurement, including all replicas and the driver. GC totals, CPU and allocations are clues; without request-aligned events they do not explain individual P99 spikes.'),'']
        lines += ['',pick('批次数来自完整 Leader DURABLE 事件，不等于 force 次数。两段逐请求严格相加等于第 6 项，但百分位不可相加。新版第二段包含有界存储队列驻留、前序 I/O 及共享调度，不能全部叫线程池等待；旧版更多等待发生在派发前。',
            'Batches come from complete leader DURABLE events, not force counts. The two spans exactly partition each request’s position 6, but percentiles are not additive. In the candidate the second span includes ordered queue residence, prior I/O and shared scheduling; it is not exclusively executor wait. Older controls retain more waiting before submission.'),'',
            '## '+pick('证据边界、已尝试范围与下一步','Evidence limits, tried scope and next steps'),'',
            pick('本轮已实现并测试：共享工作线程不经协议线程逐批确认就能连续落盘，跨接纳批次合批，提交任务有序排队，按实际剩余信用接纳，工作配额让出共享线程；失败和关闭保留终态回执。WIDE 只检验扩容，不能单独归因消费者合批与提交排队各自的份额。',
                 'Implemented and tested: continuous persistence without per-batch owner collection, cross-admission coalescing, ordered commit commands, admission using remaining credits and bounded shared-worker yielding, with terminal failure/shutdown receipts. WIDE tests capacity; it does not separately quantify coalescing versus commit-queue contributions.'),'',
            pick('下一步应按实际退步最大的区间做独立试验：准入调度、消费者实际批次、持久化动作、复制发送资格或结果交付。未运行的方案保持 NOT RUN；不能因均值下降就忽略 P99，也不能把 JVM/网络/磁盘标签当独占归因。低负载、跨 Group 的时延与专用多机容量未在此计时矩阵中验证。',
                 'Choose subsequent isolated experiments from the largest measured regressions: admission scheduling, realized disk batches, persistence operations, replication eligibility or result delivery. Untested proposals remain NOT RUN. Mean gains cannot erase P99 regressions; JVM/network/disk labels are not exclusive attribution. Low-load, cross-Group latency and dedicated multi-machine capacity are not timed here.'),'',
            pick('队列模型以重叠回执区间的并集统计占用，不能沿用旧的单存储槽分类相加。若提交派发先于 append 完成后的观测标记，保留标记偏差并把该非负等待统计记为 UNKNOWN；实际 commit I/O 仍必须晚于 append 标记。所有请求保留，没有筛掉慢请求或负偏差请求。',
                 'The queue model unions overlapping receipt lifetimes; old single-slot categories cannot be added. If commit dispatch precedes the post-append observation marker, preserve the skew and mark that nonnegative wait statistic UNKNOWN; actual commit I/O must still follow the append marker. All requests remain, including slow requests and marker races.'),'',
            pick('原始证据为 Actions artifact 的 measurement、compatibility、provenance；verification.json 记录最终核对。',
                 'Raw evidence resides in the Actions artifact measurement, compatibility and provenance directories; verification.json records final checks.'),'',
            pick('[保留的上一版报告](../2026-11-07-pipelined-admission/final-report.zh-CN.md)。历史 T1/T3/T6 的排除范围只适用于各自原运行。',
                 '[Preserved previous report](../2026-11-07-pipelined-admission/final-report.en.md). Historical T1/T3/T6 rejection scopes remain limited to their original runs.'),'']
        (output/f'final-report.{lang}.md').write_text('\n'.join(lines))


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    render(args.input,args.output)
