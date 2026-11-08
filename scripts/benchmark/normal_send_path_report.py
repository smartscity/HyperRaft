#!/usr/bin/env python3
"""Plain-language bilingual first-send diagnosis with the full twelve-position view."""
from collections import defaultdict
import argparse
import gzip
import json
from pathlib import Path
from xml.sax.saxutils import escape

from normal_stage_analysis import STAGES
from normal_repeated_analysis import distribution
from normal_pipeline_report import chart
from normal_five_report import ZH, flow_diagram

LABELS={
 'PREVIOUS_OUTBOUND':('上一批占名额：还未到 Follower 处理入口','Earlier flight: before follower handler'),
 'PREVIOUS_FOLLOWER_QUEUE':('上一批占名额：Follower 等待开始存储','Earlier flight: follower storage queue'),
 'PREVIOUS_FOLLOWER_IO':('上一批占名额：Follower 正在持久化','Earlier flight: follower persistence'),
 'PREVIOUS_FOLLOWER_COMPLETION':('上一批占名额：写完后等待发送 ACK','Earlier flight: durable to ACK publication'),
 'PREVIOUS_ACK_RETURN':('上一批占名额：ACK 返回及 Leader 消费','Earlier flight: ACK return and leader consumption'),
 'WINDOW_TRANSITION':('ACK 处理至窗口状态记录的边界间隙','ACK to window-observation transition'),
 'EARLIER_FLIGHT':('上一批仍占着发送名额','Earlier flight still occupies the send window'),
 'DEFERRED_ACK':('上一批已回复，但确认仍待本地落盘后推进','Earlier ACK awaits local-durability promotion'),
 'CURRENT_PREPARATION':('线程在取出、整理当前要发送的日志','Preparing the current log batch'),
 'OTHER_PREPARATION':('线程在准备其他批次或尝试取日志','Preparing another batch or checking for logs'),
 'CURRENT_PUBLICATION':('编码并提交当前复制消息','Encoding and publishing the current message'),
 'OTHER_PUBLICATION':('编码并提交其他复制消息','Encoding and publishing another message'),
 'STORAGE_COMPLETION':('线程在收取存储完成结果并执行回调','Collecting storage completions and callbacks'),
 'INBOX_ACK':('线程在处理收到的复制确认','Processing queued replication acknowledgements'),
 'INBOX_APPEND':('线程在接纳新的写入请求','Admitting new writes'),
 'INBOX_BATCH':('线程在处理入口消息或新写入','Processing ingress messages or writes'),
 'COMMIT_CHECK':('线程在检查、派发提交','Checking and dispatching commits'),
 'HEARTBEAT':('线程在处理心跳','Processing heartbeats'),
 'PUMP_OTHER':('发送循环中的检查和推进','Checks and progress inside the send loop'),
 'OWNER_OTHER':('协议线程内其余工作及执行中停顿','Other owner work and pauses within calls'),
 'OWNER_ENTRY':('调用 step 后、进入协议处理前的等待','Waiting at protocol-step entry'),
 'OUTSIDE_OWNER_QUEUED':('发送已排队，但协议处理尚未运行到下一轮','Send queued, outside the protocol step'),
 'OUTSIDE_OWNER_NOT_QUEUED':('尚未排入发送队列，且未在协议处理内','Not queued for sending, outside the protocol step'),
 'J_SEND_PREPARATION':('JRaft 正在准备首次发送的批次','JRaft preparing the first-send batch'),
 'J_BEFORE_PREPARATION':('JRaft 尚未开始该批次发送准备','JRaft before that batch preparation')}

REVIEWS=[
 ('请求在入口队列等协议线程接纳。两边都用了 Disruptor，但 JRaft 的结束标记更早。先关联入口驻留与下文线程忙碌区间；下一步验证有界处理完成结果和 ACK，避免让新请求一直等。',
  'Requests wait for owner admission. Both use Disruptor, but JRaft ends this measurement earlier. Correlate residence with the owner work below, then isolate bounded completion/ACK collection.'),
 ('这是第 9+12 项合计。它不是额外一段耗时，也不能单独归因磁盘或网络。优化应分别验收发送前、复制确认和提交后的等待。',
  'This is positions 9+12, not additional latency or exclusive disk/network cost. Validate pre-send, replication acknowledgement and post-dispatch waits separately.'),
 ('当前请求的账户计算。没有改变业务算法；差距不能归因于本次打点。只有独立 CPU/分配证据支持时才优化计算。',
  'Current-request account computation. The business algorithm is unchanged; probes do not establish a computation cause. Require independent CPU/allocation evidence.'),
 ('把计算结果安装为新的内存状态。此处不等于客户端已收到结果；调度或 GC 可能放大短操作，尚未独立确认。',
  'Installing the new in-memory state does not mean client completion. Scheduling/GC can inflate this short operation but is not independently attributed.'),
 ('状态安装后到驱动看到成功。HyperRaft 适配器需要继续 poll 并核对提交/Apply；JRaft 状态机完成 Future。这是适配器差异，下一步分开测 Future 完成与驱动发现。',
  'State installation to driver-observed success. HyperRaft polls and checks commit/Apply; JRaft completes the future from its state machine. Split future completion from driver observation.'),
 ('提交存储任务到真正开始写之前的等待，还包括前置准备。自主存储已经实现，但任务仍可能排在其他写入后。验证实际队列和批次，不把整段叫线程池开销。',
  'Pre-I/O preparation and queueing. Autonomous consumption exists, but commands can follow earlier work. Measure actual queues/batches rather than calling this exclusively executor overhead.'),
 ('Leader 的同步存储操作。HyperRaft 的文件日志及元数据同步与 JRaft 的 RocksDB 写批次不同。先关联实际批次和同步调用；不能关持久化来换成绩。',
  'Leader synchronous storage. HyperRaft file/metadata synchronization differs from JRaft RocksDB batches. Correlate actual batches and force calls; do not disable durability.'),
 ('首次发送到首次有效 ACK，包含对端写盘与两端处理，不是纯网络。若发送名额等待占主导，就沿这条链继续看 Follower 落盘、返回和 Leader 消费；已有细分报告保留，但旧毫秒数不搬成本轮结果。',
  'First send to first effective ACK includes follower persistence and both endpoints, not pure network RTT. If the send window dominates, investigate this chain. Prior breakdown values are preserved, not relabeled as current timings.'),
 ('接纳到提交派发。下文给出发送前的逐请求实测分解。先找最大的已测部分，再做一个独立改动；此轮仅测量，没有性能优化。',
  'Accepted to commit dispatch. The per-request pre-send decomposition follows. Target the largest measured component with an isolated change; this run measures and does not optimize.'),
 ('HyperRaft 的提交命令在有序存储队列里等待，可能排在日志写入之后。JRaft 没有对应独立提交位置写入任务，N/A 不是缺测零值。候选是安全有界合批，不能让提交越过依赖的日志。',
  'HyperRaft commit commands wait in the ordered storage queue. JRaft has no equivalent independent commit-index task; N/A is not a missing zero. Coalescing must preserve dependent append ordering.'),
 ('HyperRaft 持久化提交位置。JRaft 没有同样的独立操作。本次没有改变它；合并更新必须先验证恢复语义，不能直接删除。',
  'HyperRaft persists committed progress; JRaft has no equivalent independent operation. No change here; coalescing requires recovery validation, not deletion.'),
 ('提交派发到当前业务开始，HyperRaft 包含 10/11 及完成收取、Apply 调度；JRaft 是状态机队列、日志读取和前面请求执行。当前业务计算属于第 3 项。先按对应区间确认，再单独验证收取/调度策略。',
  'Dispatch to current computation. HyperRaft includes 10/11, receipt collection and Apply scheduling; JRaft includes FSM queueing, reads and prior requests. Current computation is position 3. Isolate collection/scheduling changes.')]


def fmt(a):return 'N/A' if a is None else f"{a['meanMs']:.3f} / {a['p99Ms']:.3f}"


def build(root,analysis,out):
    summary=json.loads((root/'summary.json').read_text());deep=json.loads((analysis/'deep-summary.json').read_text())
    raw=defaultdict(list);traces=defaultdict(list);samples=defaultdict(list)
    for sample in summary['samples']:
        folder=root/sample['folder'];v=sample['variant'];samples[sample['kind']+'/'+v].append(sample)
        if sample['kind']=='diagnostic':
            traces[v]+=[json.loads(line) for line in (folder/'request-stages.jsonl').open()]
        else:
            result=json.loads((folder/'matrix.json').read_text())
            raw[sample['kind']+'/'+v]+=[r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']]
    pooled={k:distribution(v) for k,v in raw.items()}
    stages={v:{k:distribution([r['stages'][k] for r in rows]) if k in rows[0]['stages'] else None
               for k,_,_ in STAGES} for v,rows in traces.items()}
    out.mkdir(parents=True,exist_ok=True)
    (out/'review-data.json').write_text(json.dumps(dict(pooled=pooled,stages=stages,deep=deep),indent=2)+'\n')
    mapping={'CANDIDATE_W1':stages['H_W1'],'J_SHARED':stages['J_W1']}
    run=summary['workflow']['runId'];source=summary['sources']['r5']['commit']
    for lang in ('zh-CN','en'):
        zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
        chart(out,lang,mapping)
        p=out/f'overview.{lang}.svg';s=p.read_text().replace('有界预接纳','发送路径诊断').replace('HyperRaft pipeline','HyperRaft send diagnosis')
        s=s.replace('位于9内','与9重叠').replace('位于12内','与12重叠').replace('lie within 9','overlap 9').replace('and 10/11 within 12','and 10/11 overlap 12')
        p.write_text(s)
        lines=['# '+pick('普通写入：发送前到底在等什么','Normal writes: what waits before the first send'),'',
            pick('报告日期：2026-11-08（Asia/Singapore）。','Report date: 2026-11-08 (Asia/Singapore).'),'',
            f'[Actions {run}](https://github.com/smartscity/HyperRaft/actions/runs/{run}) · '+source,'',
            pick('本轮只新增诊断，没有修改协议、存储算法或线程调度。18 个样本、三轮，复制窗口 W1；每引擎两种无探针负载各 4096 请求/轮，独立深度诊断 2048 请求/轮，均另起 512 请求预热。总计 61440 个测量请求。',
                 'Diagnostics only: no protocol, storage-algorithm or scheduling change. 18 samples, three rounds, W1. Each engine has two probe-free workloads at 4096 requests/round and separate deep diagnostics at 2048, each with a separate 512-request warmup. Total: 61440 measured requests.'),'',
            pick('三副本和驱动在同一 JVM；同一机器、Java 21、1 GiB 堆、64 并发、29 字节命令。对齐 32 条入口批次、49152 字节消息、JRaft pipeline/sync/syncMeta 和 4096 Disruptor 槽。实际落盘批次不保证相同。HyperRaft 无探针容量 4096 条/64 MiB，诊断 256 条/1 MiB，不能混池或相减估算探针开销。',
                 'Three replicas and driver share a JVM: same host, Java 21, 1-GiB heap, 64 inflight and 29-byte commands. Match 32-entry ingress batches, 49152-byte messages, JRaft pipeline/sync/syncMeta and 4096 Disruptor slots; actual disk batches can differ. HyperRaft uses 4096 entries/64 MiB probe-free and 256 entries/1 MiB diagnostically; do not pool or subtract those populations as probe overhead.'),'',
            f"Environment: {summary['environment']['cpuCores']} vCPU / {summary['environment']['cpuModel']} / {summary['environment']['filesystem']} / JDK {summary['environment']['jdkVersion']}.",'',
            pick('深度打点会增加事件和调度负担。本轮拆分解释本轮观察，不能把旧报告的 5.865 ms 与新数值相减，冒充优化收益；也不是跨机器容量或 SLA。',
                 'Deep probes add events and scheduling work. This decomposition explains this run; subtracting the old 5.865 ms is not an optimization gain. Not multi-machine capacity or an SLA.'),'',
            '## '+pick('总：全程与核心位置','Overview: end-to-end and core positions'),'',
            '| '+pick('负载 / 引擎','Workload / engine')+' | Mean / P99 / P99.9 ms | TPS |','|---|---:|---:|']
        for key,val in pooled.items():
            ss=samples[key];tps=sum(s['successful'] for s in ss)*1e9/sum(s['elapsedNanos'] for s in ss)
            lines.append(f"| {key} | {val['meanMs']:.3f} / {val['p99Ms']:.3f} / {val['p999Ms']:.3f} | {tps:.1f} |")
        lines+=['',pick('上表无探针，下图来自独立诊断；不要把图中耗时当作上表全程的组成。',
                       'The table is probe-free; the chart uses separate diagnostics. It does not partition the table’s E2E.'),'',f'![Overview](overview.{lang}.svg)','']
        flow=flow_diagram(mapping,zh,'CANDIDATE_W1','HyperRaft W1')
        flow.insert(flow.index('```',1),'  H ~~~ J')
        lines+=flow+['',pick('顺序是 1→9→12→3→4→5；9 包含 8，12 包含 HyperRaft 的 10/11。重叠区间和 P99 不能相加。',
                           'Serial path: 1→9→12→3→4→5. Position 9 contains 8; 12 contains HyperRaft 10/11. Overlapping spans and P99s are not additive.'),'',
                    '## '+pick('分：十二个测量位置','Detail: twelve measured positions'),'']
        for n,(key,title,_) in enumerate(STAGES,1):
            h,j=stages['H_W1'][key],stages['J_W1'][key]
            gap='N/A' if j is None else f"{h['meanMs']-j['meanMs']:+.3f} ms / {(h['meanMs']/j['meanMs']-1)*100:+.2f}%"
            lines += [f'### {n}. {ZH[n-1] if zh else title}','',
                '| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | '+pick('均值差','Mean gap')+' |','|---:|---:|---:|',
                f'| {fmt(h)} | {fmt(j)} | {gap} |','',REVIEWS[n-1][0 if zh else 1],'',
                pick('**证据状态。** 路径由源码确认；差额是本轮实测，不等于已证明某一个方法造成全部差距。',
                     '**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.'),'']
            if n==9:lines+=deep_section(deep,lang)
            if n==12:
                lines += ['| '+pick('第 12 项内部均值','Position-12 internal mean')+' | HyperRaft ms | JRaft ms |','|---|---:|---:|']
                for field,title12 in [('commitQueueOverlap',pick('提交任务排队','Commit queue')),('commitIoOverlap',pick('提交元数据持久化','Commit metadata persistence')),('commitCallbackOverlap',pick('完成发布/协议线程收取','Publication/owner collection')),('afterCallbackOverlap',pick('收取后到当前业务开始','After owner marker to current computation'))]:
                    x=sum(s['attribution']['meansMs'][field] for s in samples['diagnostic/H_W1'])/3
                    lines.append(f'| {title12} | {x:.3f} | N/A |')
                prev=sum(s['attribution']['meansMs']['previousBusinessOverlap'] for s in samples['diagnostic/J_W1'])/3
                other=sum(s['attribution']['meansMs']['uncovered'] for s in samples['diagnostic/J_W1'])/3
                lines+=['',pick(f'JRaft 的第 12 项中，{prev:.3f} ms 与前面请求的业务计算/安装重叠，其余 {other:.3f} ms 包含调度、读取、迭代等，尚未独立拆开。它们可以相加，但不是固定先后两道工序。',
                    f'Within JRaft position 12, {prev:.3f} ms overlaps preceding business computation/install; {other:.3f} ms remains scheduling/reads/iteration, internally unsplit. These additive categories are not two fixed sequential operations.'),'']
            lines += [pick('**已试过/未试过。** 本轮只验证打点，没有实施上述优化。旧版单独唤醒、扩容和自主存储的收益/退步保留在旧报告；不能把旧结果当成本轮因果实验。下一项方案为 NOT RUN。',
                           '**Tried/untried.** This run validates observations, not the proposed optimization. Earlier wakeup/capacity/autonomy results remain in the preserved reports and are not causal experiments for this run. Proposed changes: NOT RUN.'),'']
        lines+=['## '+pick('结论与下一步','Findings and next steps'),'']+conclusion(deep,lang)
        lines += ['',pick('[旧报告（保留）](../2026-11-07-replication-breakdown/final-report.zh-CN.md) · [设计及测量约定](../../../engineering/Normal-Write-Send-Path-Diagnostics-2026-11-08.md) · [原始统计](review-data.json)',
                         '[Preserved previous report](../2026-11-07-replication-breakdown/final-report.en.md) · [Design/measurement contract](../../../engineering/Normal-Write-Send-Path-Diagnostics-2026-11-08.md) · [Statistics](review-data.json)'),'']
        (out/f'final-report.{lang}.md').write_text('\n'.join(lines))
        deep_chart(out,deep,lang)


def deep_section(deep,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
    h,j=deep['variants']['H_W1'],deep['variants']['J_W1']
    lines=[pick('**先回答：本地写完后，到底在等什么？** 以下保留所有请求：发送早于本地写完的请求，这段记为 0，不删除。',
                '**What waits after local I/O?** Retain every request; sending before local completion contributes zero, rather than being removed.'),'',
        '| '+pick('区间','Interval')+' | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |','|---|---:|---:|',
        f"| {pick('接纳→首次发送','Accepted→first send')} | {fmt(h['preSend'])} | {fmt(j['preSend'])} |",
        f"| {pick('本地写完后→首次发送','After local I/O→first send')} | {fmt(h['postDurable'])} | {fmt(j['postDurable'])} |",'',
        pick(f"每引擎 {h['count']} 个请求；发送早于本地写完：HyperRaft {h['sentBeforeDurable']}，JRaft {j['sentBeforeDurable']}。这不是先写完才允许发的假设。",
             f"{h['count']} requests per engine; sent before local completion: HyperRaft {h['sentBeforeDurable']}, JRaft {j['sentBeforeDurable']}. No disk-then-send assumption."),'',
        pick('**HyperRaft 的这段等待被逐点分完。** 下面均值相加必须等于上表“本地写完后→首次发送”。先把“上一批占着名额”的时间单列，剩下按线程当时正在做的事情划分。一个时间点只记一次；P99 不能相加。',
             '**Exhaustive HyperRaft partition.** Means below must sum to its post-I/O window. Count an earlier blocked flight first, then classify remaining time by actual owner activity. Each instant is counted once; P99s are not additive.'),'',
        '| '+pick('当时在等/做什么','Observed wait/work')+' | Mean / P99 ms | '+pick('占这段比例','Share')+' |','|---|---:|---:|']
    total=h['postDurable']['meanMs']
    for key,a in sorted(h['parts'].items(),key=lambda kv:-kv[1]['meanMs']):
        lines.append(f"| {LABELS[key][0 if zh else 1]} | {fmt(a)} | {a['meanMs']/total*100 if total else 0:.2f}% |")
    lines+=['',f'![Send wait](send-wait.{lang}.svg)','',
        pick('这里“正在执行”是方法内经过的时间，包含可能的抢占、GC 或探针开销，不等于纯 CPU。线程外的时间表示尚未进入下一次协议处理，不能单凭它认定是 OS、睡眠还是锁。发送名额不足和线程忙可能同时发生；主表优先记名额不足，不声称二者没有重叠。',
             'Time inside a method includes possible preemption, GC and probe overhead, not pure CPU. Outside-step time does not alone identify OS scheduling, sleeping or locks. Window blocking and owner work can overlap; the main partition gives blocking priority rather than denying overlap.'),'',
        '| '+pick('独立重叠观察（不可加到主表）','Independent overlaps (not additive to the partition)')+' | Mean ms |','|---|---:|']
    for k,label in [('windowBlocked',pick('发送名额/待提升确认阻止继续发','Window/deferred-ACK prevents sending')),('ownerActive',pick('处于线程处理方法内','Inside observed owner methods')),('sendQueued',pick('对端仍在待发送队列','Peer remains queued for sending'))]:
        a=h['overlaps'].get(k)
        lines.append(f"| {label} | {a['meanMs'] if a else 0:.3f} |")
    lines+=['',pick('**JRaft 对应拆分。** 它没有相同的协议线程循环，不能硬套 HyperRaft 的分类。以下按该请求首次发送的真实副本及准备调用关联。',
                    '**JRaft counterpart.** It has no identical protocol-owner loop; do not impose HyperRaft categories. Associate the actual first-send peer and preparation call.'),'',
            '| '+pick('组成','Component')+' | Mean / P99 ms |','|---|---:|']
    for k,a in j['parts'].items():lines.append(f"| {LABELS[k][0 if zh else 1]} | {fmt(a)} |")
    lines+=['',pick('**三轮都保留。** 数值不同不删样本，也不拿另一台机器的旧数值补齐。','**All three rounds retained.** No sample is discarded or filled using older runners.'),'',
            '| '+pick('引擎 / 轮次','Engine / round')+' | '+pick('写完后至发送 Mean / P99 ms','Post-I/O to send Mean / P99 ms')+' |','|---|---:|']
    for s in deep['cases']:lines.append(f"| {s['variant']} / {s['repetition']} | {fmt(s['postDurable'])} |")
    return lines+['']


def conclusion(deep,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
    h=deep['variants']['H_W1'];top=sorted(h['parts'].items(),key=lambda kv:-kv[1]['meanMs'])[:3]
    lines=[pick('**本轮最大的三项实际位置：**','**Three largest observed positions in this run:**'),'']
    for k,a in top:lines.append(f"- {LABELS[k][0 if zh else 1]}：{a['meanMs']:.3f} ms.")
    lines+=['',pick('**怎么按原因继续验证。**','**Next falsifiable experiments.**'),'']
    for k,a in top:
        if k in ('EARLIER_FLIGHT','DEFERRED_ACK','WINDOW_TRANSITION') or k.startswith('PREVIOUS_'):
            text=pick('上一批释放名额慢：先关联它的 Follower 落盘、ACK 到达与 Leader 消费，再分别试 ACK 批量消费或复制窗口。验收要求名额占用与无探针全程一起下降；不能只扩大窗口掩盖处理变慢。',
                      'An earlier flight releases capacity late: correlate its follower durability, ACK arrival and leader consumption, then isolate ACK batching or window changes. Require both occupancy and probe-free E2E improvement.')
        elif k in ('CURRENT_PREPARATION','OTHER_PREPARATION','CURRENT_PUBLICATION','OTHER_PUBLICATION'):
            text=pick('取日志或组消息占时：区分本批和其他批，检查每次条数、缓存命中与编码次数，再单独改缓存/组批。保持日志身份、索引和任期不变，验证分段与全程均改善。',
                      'Preparation/publication dominates: separate this batch from others, inspect batch sizes/cache hits/encoding counts, then isolate cache or batching changes while preserving log identity/index/term.')
        elif k.startswith('OUTSIDE') or k=='OWNER_ENTRY':
            text=pick('线程尚未进入处理：继续关联 dispatcher 调用、实际 park 和锁等待，分别试唤醒与调度策略。不要直接把整段说成 JVM 尾延迟；低负载 P99 和跨 Group 公平性必须同时验证。',
                      'Execution has not entered the owner: correlate dispatcher calls, actual parks and monitor waiting before isolating wakeup/scheduling. Do not call the whole span JVM tail latency; verify low-load P99 and Group fairness.')
        else:
            text=pick('协议线程被其他工作占用：优先对表中这个具体方法设置有界处理额度，减少重复检查并及时回到发送。一次只改一个额度；验证发送等待、准入、提交和全程，防止只是把等待搬家。',
                      'Other owner work occupies the path: isolate a bounded quota for the identified method and coalesce redundant checks. Change one quota at a time; inspect sending, admission, commit and E2E to reject shifted waiting.')
        lines.append('- '+LABELS[k][0 if zh else 1]+' — '+text)
    lines+=['',pick('以上方案尚未执行（NOT RUN）。本轮完成的是把等待分到实际位置；对多个同时存在的限制，还需要独立改动验证能省多少，不能承诺把某段全删掉就能等量提速。',
                   'These changes are NOT RUN. The run locates observed waiting; independent changes must establish how much is removable when constraints overlap. No equal-sized speedup is promised.')]
    return lines


def deep_chart(out,deep,lang):
    zh=lang=='zh-CN';h=deep['variants']['H_W1'];j=deep['variants']['J_W1'];rows=sorted(h['parts'].items(),key=lambda kv:-kv[1]['meanMs'])
    height=180+len(rows)*58;maximum=max((a['meanMs'] for _,a in rows),default=1) or 1
    def text(x,y,s,size=15):return f'<text x="{x}" y="{y}" font-size="{size}">{escape(s)}</text>'
    svg=[f'<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="{height}" viewBox="0 0 1200 {height}"><rect width="1200" height="{height}" fill="#f4f7fc"/><g font-family="Arial, PingFang SC, sans-serif" fill="#213547">',
         text(25,35,'本地写完后，首次发送为什么还没发生' if zh else 'After local I/O: where first-send time goes',24),
         text(25,68,f"HyperRaft {h['postDurable']['meanMs']:.3f} ms · JRaft {j['postDurable']['meanMs']:.3f} ms"),
         text(25,94,'下方拆 HyperRaft；均值、每时刻只记一次；不是纯 CPU 或独占根因。' if zh else 'HyperRaft partition below: means, each instant once; not pure CPU or exclusive causation.')]
    for n,(k,a) in enumerate(rows):
        y=130+n*58;w=480*a['meanMs']/maximum
        svg += [text(25,y,LABELS[k][0 if zh else 1],14),f'<rect x="620" y="{y-17}" width="{max(.5,w):.2f}" height="22" fill="#2075bc"/>',text(1110,y,f"{a['meanMs']:.3f}")]
    svg+=['</g></svg>'];(out/f'send-wait.{lang}.svg').write_text('\n'.join(svg))


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for k in ('input','analysis','output'):p.add_argument('--'+k,type=Path,required=True)
    a=p.parse_args();build(a.input,a.analysis,a.output)
