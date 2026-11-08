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
from normal_path_breakdown import analyze as path_analysis

LABELS={
 'GROUP_ACK_DELIVERY':('上一批 ACK 尚未到 Leader 入口','Earlier ACK before leader delivery'),
 'GROUP_ACK_QUEUE':('上一批 ACK 已入队，等协议线程处理','Earlier ACK queued for owner handling'),
 'GROUP_ACK_ADMISSION':('上一批 ACK 进入临界区和入队','Earlier ACK admission and enqueue'),
 'GROUP_ACK_HANDLE':('上一批 ACK 解码、检查和更新确认','Earlier ACK decoding and progress update'),
 'GROUP_FOLLOWER_IO':('上一批仍在 Follower 持久化','Earlier batch persisting on follower'),
 'GROUP_PREVIOUS_OTHER':('上一批去程、对端排队和写完后交接','Earlier outbound, follower queue and completion'),
 'GROUP_OBSERVATION':('ACK 到窗口记录的观测边界间隙','ACK-to-window observation gap'),
 'GROUP_SEND_LOOP':('复制循环中的检查与推进（含探针）','Send-loop checks and progress, including probes'),
 'GROUP_COMMIT_CHECK':('检查并派发提交（含探针）','Commit checking and dispatch, including probes'),
 'GROUP_PREPARE_SEND':('取日志、组消息并发布（含探针）','Read, prepare and publish messages, including probes'),
 'GROUP_OTHER_OWNER':('其他协议处理及轮次间等待（详表逐项拆分）','Other owner work and inter-step waits; detailed below'),
 'GROUP_OWNER_WORK':('其余推进、准备与发布（含探针开销）','Remaining progress/preparation/publication, including probes'),
 'PREVIOUS_ACK_BEFORE_RECEIVE':('上一批 ACK 发出后，尚未到 Leader 收包入口','Earlier ACK: before leader delivery'),
 'PREVIOUS_ACK_ADMISSION_WAIT':('ACK 已到，等待进入收包临界区','ACK delivered: before inbox admission'),
 'PREVIOUS_ACK_ADMISSION_WORK':('ACK 入队检查和入队操作','ACK admission checks and enqueue'),
 'PREVIOUS_ACK_INBOX_WAIT':('ACK 已入队，等协议线程开始处理','ACK queued: waiting for owner handling'),
 'PREVIOUS_ACK_PROCESSING':('协议线程解码、检查并接受 ACK','Owner decoding/checking/accepting ACK'),
 'PREVIOUS_FOLLOWER_FORCE_DATA':('上一批占名额：Follower 同步日志数据','Earlier flight: follower data force'),
 'PREVIOUS_FOLLOWER_FORCE_METADATA':('上一批占名额：Follower 同步元数据','Earlier flight: follower metadata force'),
 'PREVIOUS_FOLLOWER_FORCE_DIRECTORY':('上一批占名额：Follower 同步目录','Earlier flight: follower directory force'),
 'PREVIOUS_FOLLOWER_IO_OTHER':('上一批占名额：Follower 其余存储工作','Earlier flight: other follower storage work'),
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

for _key,_labels in {
 'STORAGE_COMPLETION':('协议线程正收取存储结果','owner collecting storage results'),
 'INBOX_ACK':('协议线程正处理其他 ACK','owner processing other ACKs'),
 'INBOX_APPEND':('协议线程正接纳新写入','owner admitting new writes'),
 'INBOX_BATCH':('协议线程正处理其他入口工作','owner processing other ingress work'),
 'PREPARATION':('协议线程正准备复制日志','owner preparing replication logs'),
 'PUBLICATION':('协议线程正发布复制消息','owner publishing replication messages'),
 'COMMIT_CHECK':('协议线程正检查并派发提交','owner checking/dispatching commit'),
 'HEARTBEAT':('协议线程正处理心跳','owner processing heartbeats'),
 'PUMP_OTHER':('协议线程正推进复制循环','owner advancing the send loop'),
 'OWNER_OTHER':('协议线程内其他工作或停顿','other owner work or in-call pauses'),
 'OWNER_ENTRY':('协议处理入口尚未通过','waiting at owner-step entry'),
 'OUTSIDE_OWNER':('协议线程尚未进入下一轮处理','outside the protocol-owner step')}.items():
 LABELS['PREVIOUS_ACK_INBOX_WAIT_'+_key]=('ACK 已入队：'+_labels[0],'ACK queued: '+_labels[1])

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



COMPETITOR=[
 ('JRaft 先将请求放进 apply Disruptor，由消费者成批交给日志管理器。它把内存中已接纳的日志和磁盘已经写完的日志分开管理；磁盘队列还有容量就可以接下一批。HyperRaft 现在也已有有界预接纳和自主存储消费，不能再把差距解释为“根本没做解耦”。',
  'JRaft batches its apply Disruptor into the log manager and separates accepted in-memory logs from durable logs. With disk-queue capacity it can accept another batch. HyperRaft now also has bounded admission and autonomous storage consumption; the gap cannot be explained as absent decoupling.'),
 ('JRaft 收齐足够的持久化确认后通知状态机；HyperRaft 还要走提交位置持久化和完成交接。差距应落回第 9、12 项的实测组成。',
  'JRaft notifies the FSM after sufficient durable votes; HyperRaft also persists committed progress and hands off completion. Locate the measured difference in positions 9 and 12.'),
 ('两边执行同一个账户负载模型；JRaft 从自己的状态机迭代器调用它。本项不代表 JRaft 使用了更简单的业务。',
  'Both execute the same account workload model; JRaft invokes it from its FSM iterator. This is not evidence of simpler business work in JRaft.'),
 ('两边安装同一类账户状态，触发它的线程和队列不同。这里尚没有证据说明某一边的安装算法更优。',
  'Both install the same kind of account state through different scheduling paths. No independent evidence establishes a superior installation algorithm.'),
 ('本基准的 JRaft 适配器在状态机完成时结束 Future；HyperRaft 驱动需要继续轮询成功条件。这里比较的是这两个适配器的交付路径，不能推广为所有客户端。',
  'This JRaft adapter completes its future from the FSM; the HyperRaft driver polls completion conditions. These are adapter-specific delivery paths, not universal client behavior.'),
 ('JRaft 也有磁盘队列，会由专门的消费者再次合批后调用 RocksDB。HyperRaft 的共享存储工作线程也会消费和合批。排队差额要对照实际批次、存储服务时间和唤醒，不能归结为只有一边用了队列。',
  'JRaft also queues disk work and coalesces it before RocksDB. HyperRaft shared storage workers also consume and coalesce commands. Compare actual batches, storage service and wakeups; queue presence alone is not the cause.'),
 ('JRaft 用 RocksDB WriteBatch，并开启同步写；HyperRaft 写日志文件并发布持久化元数据。两边都要保证持久化，但同步操作的数量和实现不同。',
  'JRaft uses RocksDB WriteBatch with synchronous writes; HyperRaft writes log files and publishes durable metadata. Both preserve durability but execute different synchronization operations.'),
 ('JRaft 也必须收到 Follower 的持久化确认，不能靠省掉对端落盘完成成功。下面比较两边对端的实际排队和存储耗时。',
  'JRaft also requires durable follower acknowledgements; success does not bypass follower persistence. Compare observed follower queues and storage below.'),
 ('JRaft 可以从已接纳的内存日志准备复制，收到持久化票数后由 BallotBox 推进提交。HyperRaft 还保留持久化前缀约束；但这只能说明依赖不同，不能把本轮发送前的全部时间都算给它。下面用实际窗口状态和线程活动继续定位。',
  'JRaft can prepare replication from accepted in-memory logs and advances commit through BallotBox durable votes. HyperRaft retains a durable-prefix guard. This explains a dependency, not all pre-send latency; use actual window/owner observations below.'),
 ('JRaft 普通提交路径没有一个等价的“单独持久化提交位置”任务，所以本项是 N/A。它仍然写持久化日志及任期等元数据。',
  'JRaft ordinary commit has no equivalent standalone commit-index persistence task, hence N/A. It still persists logs and term/vote metadata.'),
 ('JRaft 不执行这里对应的独立提交位置同步。HyperRaft 若要减少此处工作，必须先证明故障恢复和成功回执仍满足现有约定。',
  'JRaft does not execute this independent commit-position synchronization. Reducing HyperRaft work requires preserving recovery and successful-completion contracts.'),
 ('JRaft 将已提交位置送进 FSM 队列，可合并通知后顺序执行日志；它仍会等前面的请求执行完。HyperRaft 还包含提交存储和结果交接，下面分开列出。',
  'JRaft queues committed progress into the FSM, coalesces notifications and applies logs in order; it still waits behind preceding requests. HyperRaft additionally includes commit storage and handoff, split below.')]


def fmt(a):return 'N/A' if a is None else f"{a['meanMs']:.3f} / {a['p99Ms']:.3f}"


def build(root,analysis,out,ack_root=None,ack_analysis=None):
    summary=json.loads((root/'summary.json').read_text());deep=json.loads((analysis/'deep-summary.json').read_text())
    ack=(json.loads((ack_analysis/'deep-summary.json').read_text()) if ack_analysis else None)
    ack_summary=(json.loads((ack_root/'summary.json').read_text()) if ack_root else None)
    ack_groups=group_ack(ack_analysis,ack) if ack else None
    raw=defaultdict(list);traces=defaultdict(list);samples=defaultdict(list);path_values=defaultdict(lambda:defaultdict(list))
    for sample in summary['samples']:
        folder=root/sample['folder'];v=sample['variant'];samples[sample['kind']+'/'+v].append(sample)
        if sample['kind']=='diagnostic':
            traces[v]+=[json.loads(line) for line in (folder/'request-stages.jsonl').open()]
            for key,values in path_analysis(folder)['values'].items():path_values[v][key]+=values
        else:
            result=json.loads((folder/'matrix.json').read_text())
            raw[sample['kind']+'/'+v]+=[r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']]
    pooled={k:distribution(v) for k,v in raw.items()}
    stages={v:{k:distribution([r['stages'][k] for r in rows]) if k in rows[0]['stages'] else None
               for k,_,_ in STAGES} for v,rows in traces.items()}
    path_stats={v:{k:distribution(vals) for k,vals in fields.items()} for v,fields in path_values.items()}
    out.mkdir(parents=True,exist_ok=True)
    if ack:
        (out/'ack-deep-summary.json').write_text(json.dumps(ack,indent=2)+'\n')
        (out/'ack-grouped-summary.json').write_text(json.dumps(ack_groups,indent=2)+'\n')
        (out/'ack-request-paths.jsonl.gz').write_bytes((ack_analysis/'request-paths.jsonl.gz').read_bytes())
    (out/'review-data.json').write_text(json.dumps(dict(pooled=pooled,stages=stages,deep=deep,path=path_stats),indent=2)+'\n')
    mapping={'CANDIDATE_W1':stages['H_W1'],'J_SHARED':stages['J_W1']}
    run=summary['workflow']['runId'];source=summary['sources']['r5']['commit']
    for lang in ('zh-CN','en'):
        zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
        chart(out,lang,mapping)
        p=out/f'overview.{lang}.svg';s=p.read_text().replace('核心位置：候选与 JRaft','核心位置：HyperRaft 与 JRaft').replace('有界预接纳','发送路径诊断').replace('HyperRaft pipeline','HyperRaft send diagnosis')
        s=s.replace('位于9内','与9重叠').replace('位于12内','与12重叠').replace('lie within 9','overlap 9').replace('and 10/11 within 12','and 10/11 overlap 12')
        p.write_text(s)
        lines=['# '+pick('普通写入：发送前到底在等什么','Normal writes: what waits before the first send'),'',
            pick('报告日期：2026-11-08（Asia/Singapore）。','Report date: 2026-11-08 (Asia/Singapore).'),'',
            f'[Actions {run}](https://github.com/smartscity/HyperRaft/actions/runs/{run}) · '+source,'',
            pick('本轮只新增诊断，没有修改协议、存储算法或线程调度。18 个样本、三轮，复制窗口 W1；每引擎两种无探针负载各 4096 请求/轮，独立深度诊断 2048 请求/轮，均另起 512 请求预热。总计 61440 个测量请求。',
                 'Diagnostics only: no protocol, storage-algorithm or scheduling change. 18 samples, three rounds, W1. Each engine has two probe-free workloads at 4096 requests/round and separate deep diagnostics at 2048, each with a separate 512-request warmup. Total: 61440 measured requests.'),'',
            pick('W1 表示每个对端同时最多一批未确认消息。三副本和驱动在同一 JVM；同一机器、Java 21、1 GiB 堆、64 并发、29 字节命令。对齐 32 条入口批次、49152 字节消息、JRaft pipeline/sync/syncMeta 和 4096 Disruptor 槽。实际落盘批次不保证相同。HyperRaft 无探针容量 4096 条/64 MiB，诊断 256 条/1 MiB，不能混池或相减估算探针开销。',
                 'W1 permits at most one unacknowledged batch per peer. Three replicas and driver share a JVM: same host, Java 21, 1-GiB heap, 64 inflight and 29-byte commands. Match 32-entry ingress batches, 49152-byte messages, JRaft pipeline/sync/syncMeta and 4096 Disruptor slots; actual disk batches can differ. HyperRaft uses 4096 entries/64 MiB probe-free and 256 entries/1 MiB diagnostically; do not pool or subtract those populations as probe overhead.'),'',
            f"Environment: {summary['environment']['cpuCores']} vCPU / {summary['environment']['cpuModel']} / {summary['environment']['filesystem']} / JDK {summary['environment']['jdkVersion']}.",'',
            pick('深度打点会增加事件和调度负担。本轮拆分解释本轮观察，不能把旧报告的 5.865 ms 与新数值相减，冒充优化收益；也不是跨机器容量或 SLA。',
                 'Deep probes add events and scheduling work. This decomposition explains this run; subtracting the old 5.865 ms is not an optimization gain. Not multi-machine capacity or an SLA.'),'',
            '## '+pick('总：全程与核心位置','Overview: end-to-end and core positions'),'',
            '| '+pick('负载 / 引擎','Workload / engine')+' | Mean / P99 / P99.9 ms | TPS |','|---|---:|---:|']
        for key,val in pooled.items():
            ss=samples[key];tps=sum(s['successful'] for s in ss)*1e9/sum(s['elapsedNanos'] for s in ss)
            lines.append(f"| {key} | {val['meanMs']:.3f} / {val['p99Ms']:.3f} / {val['p999Ms']:.3f} | {tps:.1f} |")
        if ack:
            lines[4:4]=[pick('本篇保留第一轮的全程与十二项对比，再加入独立 ACK 补充诊断。当前生产代码与两轮相同；补充轮只增加 Benchmark 探针，离线报告脚本在下载后完善。两轮数据不混池，详见[验证记录](verification.json)与[证据清单](../../evidence/2026-11-08-send-path/README.md)。',
                'This report retains the first run’s E2E/twelve-position comparison and adds a separate ACK diagnostic cohort. Current production code matches both runs; the supplement adds Benchmark probes, and offline reporting is refined after download. Cohorts remain separate; see [verification](verification.json) and [evidence](../../evidence/2026-11-08-send-path/README.md).'),'']
        lines+=['','| '+pick('同负载差距','Matched-workload gap')+' | '+pick('H−J Mean / P99 / P99.9 ms','H−J Mean / P99 / P99.9 ms')+' | '+pick('第 1 / 2 / 3 轮 Mean 差 ms','Round 1 / 2 / 3 Mean gap ms')+' |','|---|---:|---:|']
        for kind in ('fixed-default','fixed-history'):
            h,j=pooled[kind+'/H_W1'],pooled[kind+'/J_W1']
            delta=' / '.join(f"{h[k]-j[k]:+.3f}" for k in ('meanMs','p99Ms','p999Ms'))
            rounds=[]
            for rep in range(1,4):
                hm=next(x['issueLatency']['meanMs'] for x in samples[kind+'/H_W1'] if x['repetition']==rep)
                jm=next(x['issueLatency']['meanMs'] for x in samples[kind+'/J_W1'] if x['repetition']==rep)
                rounds.append(f"{hm-jm:+.3f}")
            lines.append(f"| {kind} | {delta} | {' / '.join(rounds)} |")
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
                     '**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.'),'',
                '**'+pick('JRaft 怎样处理同一件事。','How JRaft handles the work.')+'** '+COMPETITOR[n-1][0 if zh else 1],'',
                pick('[源码依据：固定 JRaft 1.4.1 与当前生产路径](../2026-11-07-replication-breakdown/source-comparison.md)；[本轮数值与逐请求分解](review-data.json)。',
                     '[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).'),'']
            if n in (8,9):lines+=path_section(path_stats,n,lang)
            if n==9:
                lines+=deep_section(deep,lang)
                if ack:
                    arun=ack_summary['workflow']['runId'];asha=ack_summary['sources']['r5']['commit']
                    lines+=['#### '+pick('继续打碎 ACK 返回：独立补充诊断','Deeper ACK return: separate supplemental diagnosis'),'',
                        f'[Actions {arun}](https://github.com/smartscity/HyperRaft/actions/runs/{arun}) · {asha}','',
                        pick('以下是另一轮、另一台托管 runner 上的六个诊断样本，共 12288 请求。生产算法相同，新增 ACK 收包/入队/处理打点；不是上方那组毫秒数的进一步相减，也不与上方混池。两边依然同负载、同 W1。',
                             'A separate six-case run on another hosted runner, 12288 requests. Production algorithms match; ACK arrival/admission/handling probes are added. These values neither subtract from nor pool with the earlier cohort. H/J remain matched within this run at W1.'),'',
                        pick('ACK 先到 Leader 的收包入口，再经过入队检查，进入消息队列，最后由协议线程取出、解码并更新确认状态。发送名额在这条链推进后才释放。现在每个边界都有同一条 RPC 的身份，不能把到达后的排队再叫网络耗时。',
                             'An ACK reaches leader delivery, passes admission, enters the inbox, then is consumed/decoded by the owner to update progress. Send capacity is released as this chain advances. The same RPC identity links every boundary; post-arrival queueing is not network time.'),'']
                    lines += [pick('**JRaft 为什么路径不同。** 它的 RPC 回复回调会进入该副本的复制处理，取得复制器锁、核对顺序并推进确认；HyperRaft 先把 ACK 放进副本入口队列，再等协议线程取出。JRaft 仍有 RPC 调度、锁及顺序等待；本轮没有同边界的 JRaft ACK 入队计时，不能把它写成零。见[源码核对](source-comparison.md)。',
                        '**How JRaft differs.** Its RPC response callback enters replicator handling, acquires its lock, checks sequence and advances progress. HyperRaft first queues the ACK for a later owner step. JRaft still has RPC scheduling, locking and ordering waits; equivalent ACK ingress timing is UNKNOWN here, not zero. See [source review](source-comparison.md).'),'']
                    lines += ack_summary_section(ack_groups,lang)
                    ack_dependency_diagram(out,ack_groups,lang)
                    lines += [f'![ACK paths](ack-flow.{lang}.svg)','',pick('图中 HyperRaft 毫秒数是当前请求等待窗口与上一批 ACK 各段的交集均值，不是完整 ACK 往返；JRaft 同边界缺测处明确标 UNKNOWN。',
                        'HyperRaft values are intersections of the current wait window with the earlier ACK phases, not a full ACK round trip. Equivalent missing JRaft boundaries are UNKNOWN.'),'']
                    deep_chart(out,ack_groups,lang,prefix='ack-summary')
                    lines += [x.replace('send-wait.','ack-wait.') for x in deep_section(ack,lang)]
                    deep_chart(out,ack,lang,prefix='ack-wait')
            if n==12:
                lines += ['| '+pick('第 12 项内部均值','Position-12 internal mean')+' | HyperRaft ms | JRaft ms |','|---|---:|---:|']
                for field,title12 in [('commitQueueOverlap',pick('提交任务排队','Commit queue')),('commitIoOverlap',pick('提交元数据持久化','Commit metadata persistence')),('commitCallbackOverlap',pick('完成发布/协议线程收取','Publication/owner collection')),('afterCallbackOverlap',pick('收取后到当前业务开始','After owner marker to current computation'))]:
                    x=sum(s['attribution']['meansMs'][field] for s in samples['diagnostic/H_W1'])/3
                    lines.append(f'| {title12} | {x:.3f} | N/A |')
                prev=sum(s['attribution']['meansMs']['previousBusinessOverlap'] for s in samples['diagnostic/J_W1'])/3
                other=sum(s['attribution']['meansMs']['uncovered'] for s in samples['diagnostic/J_W1'])/3
                lines+=['',pick(f'JRaft 的第 12 项中，{prev:.3f} ms 与前面请求的业务计算/安装重叠，其余 {other:.3f} ms 包含调度、读取、迭代等，尚未独立拆开。它们可以相加，但不是固定先后两道工序。',
                    f'Within JRaft position 12, {prev:.3f} ms overlaps preceding business computation/install; {other:.3f} ms remains scheduling/reads/iteration, internally unsplit. These additive categories are not two fixed sequential operations.'),'']
            lines += [history_note(n,zh),'']
        retrospective_path=out/'retrospective.json'
        if retrospective_path.exists():
            retro=json.loads(retrospective_path.read_text())
            lines+=['## '+pick('回查原来的 5.865 ms','Revisiting the original 5.865 ms'),'',
                pick('这是旧 run 42376878427 的 6144 个原始请求重新关联，不是新压测。它没有 ACK 收包和线程内部打点，所以只能定位到下面这些位置；不能拿本轮新比例回填旧数据。',
                     'This re-correlates 6144 original requests from run 42376878427, not a new benchmark. It lacks ACK ingress and owner internals; do not backfill current shares into old data.'),'',
                '| '+pick('旧等待里的实际位置','Position within the original wait')+' | Mean / P99 ms |','|---|---:|']
            for key,value in sorted(retro['parts'].items(),key=lambda kv:-kv[1]['meanMs']):
                label=(pick('旧探针未拆开的其余时间','Remaining time not split by old probes') if key=='REMAINING_NOT_SPLIT' else LABELS[key][0 if zh else 1])
                lines.append(f'| {label} | {fmt(value)} |')
            lines+=['',pick('约 2.952 ms 发生在上一批 ACK 发出后到 Leader 接受确认之间；约 0.911 ms 与上一批的对端持久化重叠。还有 1.641 ms 当时未拆开。这正是新增 ACK 到达和线程工作打点的依据。',
                           'About 2.952 ms lies between prior ACK publication and leader acceptance; about 0.911 ms overlaps prior follower persistence. Another 1.641 ms was unsplit. This motivated the new ACK delivery and owner-work observations.'),'']
        lines+=['## '+pick('结论与下一步','Findings and next steps'),'']
        if ack:lines += [pick('以下优先级来自补充 ACK 诊断；与主表是不同测量群体。','Priorities below use the supplemental ACK cohort, separately from the main tables.'),'']
        lines+=(ack_priorities(ack,ack_groups,lang) if ack else conclusion(deep,lang))
        lines += ['',pick('[旧报告（保留）](../2026-11-07-replication-breakdown/final-report.zh-CN.md) · [设计及测量约定](../../../engineering/Normal-Write-Send-Path-Diagnostics-2026-11-08.md) · [原始统计](review-data.json)',
                         '[Preserved previous report](../2026-11-07-replication-breakdown/final-report.en.md) · [Design/measurement contract](../../../engineering/Normal-Write-Send-Path-Diagnostics-2026-11-08.md) · [Statistics](review-data.json)'),'']
        (out/f'final-report.{lang}.md').write_text('\n'.join(lines))
        deep_chart(out,deep,lang)




def ack_dependency_diagram(out,grouped,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b;v=grouped['variants']['H_W1']['parts']
    ms=lambda k:f"{v[k]['meanMs']:.3f} ms"
    lines=['flowchart LR','  subgraph H["'+pick('HyperRaft W1：当前等待窗口内的交集均值','HyperRaft W1: intersections with the current wait')+'"]','    direction TB',
      '    H0["'+pick('上一批发出 ACK','Earlier batch publishes ACK')+'"]',
      '    H1["'+pick('到 Leader 收包入口之前','Before leader delivery')+'<br/>'+ms('GROUP_ACK_DELIVERY')+'"]',
      '    H2["'+pick('进入临界区并入队','Admission and enqueue')+'<br/>'+ms('GROUP_ACK_ADMISSION')+'"]',
      '    H3["'+pick('ACK 在队列里等协议线程','ACK waits in the owner inbox')+'<br/>'+ms('GROUP_ACK_QUEUE')+'"]',
      '    H4["'+pick('解码、检查、更新确认','Decode, check, advance progress')+'<br/>'+ms('GROUP_ACK_HANDLE')+'"]',
      '    H5["'+pick('释放名额<br/>后续批次才能推进','Release capacity for later batches')+'"]',
      '    H0 --> H1 --> H2 --> H3 --> H4 --> H5','  end',
      '  subgraph J["JRaft 1.4.1 W1"]','    direction TB',
      '    J0["'+pick('上一批发出 ACK','Earlier batch publishes ACK')+'"]',
      '    J1["'+pick('RPC 回复回调','RPC response callback')+'<br/>UNKNOWN"]',
      '    J2["'+pick('取得复制器锁<br/>核对回复顺序','Acquire replicator lock<br/>check response order')+'<br/>UNKNOWN"]',
      '    J3["'+pick('处理确认、推进复制','Handle acknowledgement, advance replication')+'<br/>UNKNOWN"]',
      '    J4["'+pick('回调路径可继续发送','Callback path can continue sending')+'"]',
      '    J0 --> J1 --> J2 --> J3 --> J4','  end','  H ~~~ J',
      '  classDef wait fill:#fff0d5,stroke:#bd7b15,color:#453006',
      '  classDef observed fill:#e9f4ff,stroke:#2879b9,color:#183750',
      '  class H2,H3 wait','  class H0,H1,H4,H5 observed']
    (out/f'ack-flow.{lang}.mmd').write_text('\n'.join(lines)+'\n')


def ack_priorities(deep,grouped,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
    h,j=deep['variants']['H_W1'],deep['variants']['J_W1'];g=grouped['variants']['H_W1']['parts']
    queue=g['GROUP_ACK_QUEUE']['meanMs'];network=g['GROUP_ACK_DELIVERY']['meanMs'];disk=g['GROUP_FOLLOWER_IO']['meanMs']
    return [pick(f"**优先做 ACK 已到之后的处理。** 已到 ACK 平均还有 {queue:.3f} ms 在本端队列里，具体被哪些工作占住已列明。先独立验证有界成批消费 ACK、合并重复提交/复制检查；每次只改一个额度，保留换任期、冲突和控制消息顺序。验收 ACK 排队下降，同时第 1/9/12 项及无探针全程不退步。",
                 f"**First isolate processing of already-arrived ACKs.** They spend {queue:.3f} ms in the local queue, with the occupying owner work identified above. Independently test bounded ACK draining and coalesced commit/replication checks, one quota at a time. Preserve term/conflict/control order and require shorter residence without regressions in positions 1/9/12 or probe-free E2E."),'',
            pick(f"**随后查 ACK 到达之前。** {network:.3f} ms 在 Leader 收包入口之前，继续测发送发布、接收轮询、解码三个边界，再决定接收调度方案。仅改入队后的消费不能消掉这段。",
                 f"**Then isolate pre-delivery ACK time.** {network:.3f} ms occurs before leader delivery. Separate publication, receive polling and decoding before choosing receive scheduling; inbox draining does not remove this span."),'',
            pick(f"**磁盘是后续独立项。** 前一批 Follower 持久化占本窗口 {disk:.3f} ms，已分成数据、元数据、目录同步及其余工作。验证每批实际同步次数和有界合批，保留落盘后才确认的保证。",
                 f"**Persistence is a separate follow-up.** Prior follower persistence accounts for {disk:.3f} ms of this window, split into data/metadata/directory force and other work. Measure actual force counts and bounded coalescing while preserving durable-before-ACK semantics."),'',
            pick(f"**JRaft 差距的证据边界。** 同轮写完后到首次发送，HyperRaft {h['postDurable']['meanMs']:.3f} ms、JRaft {j['postDurable']['meanMs']:.3f} ms。JRaft 的回复回调处理路径由源码确认，但没有同边界的 ACK 入队计时，所以不能把这 {h['postDurable']['meanMs']-j['postDurable']['meanMs']:.3f} ms 差额全部算给某一段。以上优化均 NOT RUN；本轮交付的是定位和验证，不是提速结果。",
                 f"**Limits of the JRaft attribution.** In the same supplemental run, post-I/O to first send is {h['postDurable']['meanMs']:.3f} ms for HyperRaft versus {j['postDurable']['meanMs']:.3f} ms for JRaft. Source confirms JRaft callback processing, but equivalent ACK ingress timing is absent; the entire {h['postDurable']['meanMs']-j['postDurable']['meanMs']:.3f} ms gap cannot be assigned to one segment. Proposed optimizations are NOT RUN. This delivery locates and validates waiting, not speedup.")]


def group_ack(analysis,deep):
    rows=[json.loads(line) for line in gzip.decompress((analysis/'request-paths.jsonl.gz').read_bytes()).splitlines()]
    values=defaultdict(list)
    for row in rows:
        if row['variant']!='H_W1':continue
        totals=defaultdict(int)
        for key,value in row['parts'].items():
            if key=='PREVIOUS_ACK_BEFORE_RECEIVE':group='GROUP_ACK_DELIVERY'
            elif key.startswith('PREVIOUS_ACK_INBOX_WAIT'):group='GROUP_ACK_QUEUE'
            elif key.startswith('PREVIOUS_ACK_ADMISSION'):group='GROUP_ACK_ADMISSION'
            elif key=='PREVIOUS_ACK_PROCESSING':group='GROUP_ACK_HANDLE'
            elif key.startswith('PREVIOUS_FOLLOWER_FORCE') or key=='PREVIOUS_FOLLOWER_IO_OTHER':group='GROUP_FOLLOWER_IO'
            elif key in ('PREVIOUS_OUTBOUND','PREVIOUS_FOLLOWER_QUEUE','PREVIOUS_FOLLOWER_COMPLETION'):group='GROUP_PREVIOUS_OTHER'
            elif key=='WINDOW_TRANSITION':group='GROUP_OBSERVATION'
            elif key.startswith('PREVIOUS') or key=='DEFERRED_ACK':raise ValueError('unclassified supplemental wait')
            elif key=='PUMP_OTHER':group='GROUP_SEND_LOOP'
            elif key=='COMMIT_CHECK':group='GROUP_COMMIT_CHECK'
            elif key in ('CURRENT_PREPARATION','CURRENT_PUBLICATION','OTHER_PREPARATION','OTHER_PUBLICATION'):group='GROUP_PREPARE_SEND'
            else:group='GROUP_OTHER_OWNER'
            totals[group]+=value
        if sum(totals.values())!=row['postDurable']:raise ValueError('grouped ACK window mismatch')
        for key in ('GROUP_ACK_DELIVERY','GROUP_ACK_QUEUE','GROUP_ACK_ADMISSION','GROUP_ACK_HANDLE',
                    'GROUP_FOLLOWER_IO','GROUP_PREVIOUS_OTHER','GROUP_OBSERVATION','GROUP_SEND_LOOP','GROUP_COMMIT_CHECK','GROUP_PREPARE_SEND','GROUP_OTHER_OWNER'):
            values[key].append(totals[key])
    h=dict(deep['variants']['H_W1']);h['parts']={k:distribution(v) for k,v in values.items()}
    return {'variants':{'H_W1':h,'J_W1':deep['variants']['J_W1']},'detail':deep['variants']['H_W1']['parts']}


def ack_summary_section(grouped,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
    h=grouped['variants']['H_W1'];parts=h['parts'];detail=grouped['detail']
    queued=parts['GROUP_ACK_QUEUE']['meanMs'];before=parts['GROUP_ACK_DELIVERY']['meanMs']
    outside=detail.get('PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER',{}).get('meanMs',0)
    storage=detail.get('PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION',{}).get('meanMs',0)
    commit=detail.get('PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK',{}).get('meanMs',0)
    admission=detail.get('PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND',{}).get('meanMs',0)
    pump=detail.get('PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER',{}).get('meanMs',0)
    lines=['**'+pick(f"先看这 {h['postDurable']['meanMs']:.3f} ms 的完整账单。",'Start with the complete post-I/O account.')+'**','',
           '| '+pick('等待位置','Observed position')+' | Mean / P99 ms |','|---|---:|']
    for key,value in sorted(parts.items(),key=lambda kv:-kv[1]['meanMs']):
        lines.append(f"| {LABELS[key][0 if zh else 1]} | {fmt(value)} |")
    lines+=['',f'![ACK summary](ack-summary.{lang}.svg)','',
        pick(f'**已经能说明的原因。** W1 下，上一批还没被确认，下一批就没有发送名额。ACK 到了也不立即释放名额：它要先排进队列，再等协议线程处理。这一轮已入队等待为 {queued:.3f} ms，其中约 {queued-outside:.3f} ms 与协议线程里的其他工作重叠，仅约 {outside:.3f} ms 在协议处理方法之外。具体包括收取存储结果 {storage:.3f} ms、检查/派发提交 {commit:.3f} ms、接纳新写入 {admission:.3f} ms、复制循环检查 {pump:.3f} ms。它不是一个笼统的“网络慢”。',
             f'**Established dependency.** With W1, an unacknowledged earlier batch holds the send slot. ACK arrival alone does not release it: the owner must consume the queued ACK. Of {queued:.3f} ms in the queue, about {queued-outside:.3f} ms overlaps other owner work and only {outside:.3f} ms is outside the owner step. Components include storage completion collection {storage:.3f} ms, commit checking/dispatch {commit:.3f} ms, new admission {admission:.3f} ms and send-loop checks {pump:.3f} ms. This is observed local queueing.'),'',
        pick(f'**仍需继续定位的内部原因。** 到收包入口之前的 {before:.3f} ms 仍包含传输、接收轮询和解码，尚不能说哪项占主导。线程方法内的时间还包含抢占、GC 和打点成本；复制循环/窗口观测尤其包含本轮探针。它们已经有具体位置，但可省多少仍需无探针对照。',
             f'**Remaining internal attribution.** The {before:.3f} ms before delivery still combines transport, polling and decoding. Method wall time includes preemption, GC and instrumentation; send-loop/window observations include these probes. Positions are located, but removable cost requires a probe-free control.'),'']
    return lines


def history_note(n,zh):
    pick=lambda a,b:a if zh else b
    if n==1:
        note=pick('旧 run 42376878427 中，自主存储版准入均值 4.850→5.347 ms，容量对照 WIDE 为 3.698 ms。说明“已经解耦”并不保证入口排队会消失。更早的 T1 单独唤醒导致实际批次缩小；本轮未重做 T1，不能据此排除所有唤醒策略。',
                  'In prior run 42376878427, autonomous storage changed admission mean from 4.850 to 5.347 ms; capacity control WIDE was 3.698 ms. Decoupling does not guarantee removal of ingress waiting. Earlier T1 wakeup shrank batches; T1 was not repeated and does not rule out every wakeup strategy.')
    elif n in (6,7):
        note=pick('旧 run 42376878427 中，同样 6144 条日志，HyperRaft 实际 append 从 412 次增到 590 次，每批 14.91→10.41 条；JRaft 是 773 次、每批 7.95 条。旧版自主消费增加了同步路径的执行次数，但 JRaft 批次更小仍更快，已经不能用“JRaft 只是批次更大”解释。新的合批策略尚未试验。',
                  'Prior run 42376878427 used 6144 entries: HyperRaft appends rose from 412 to 590 (14.91 to 10.41 entries/batch), versus JRaft 773 (7.95/batch). Autonomous consumption increased synchronization executions, but JRaft was faster with smaller batches; larger batches alone cannot explain it. A new coalescing policy is untested.')
    elif n==9:
        note=pick('旧 run 42376878427 中，自主存储使接纳→发送从 17.150 降到 14.519 ms，但 ACK→提交派发只从 4.204 降到 4.104 ms。该改动没有消除后半段等待。本轮新增的细分用于决定下一项独立改动；ACK 批量消费、窗口调整、未落盘前缀复制在本轮均 NOT RUN。',
                  'Prior run 42376878427 changed accepted→send from 17.150 to 14.519 ms, but ACK→dispatch only from 4.204 to 4.104 ms. The latter wait remained. Current detail selects the next isolated change; ACK batching, window changes and unpersisted-prefix replication are NOT RUN here.')
    elif n in (10,11,12):
        note=pick('旧 run 42376878427 中，第 12 项 10.979→15.699 ms；提交 I/O 2.655→2.667 ms，主要增长在提交队列 0.714→3.473 ms、完成收取 1.234→3.857 ms。不能把那次退步都说成磁盘变慢。有界收取和提交合并尚未作为独立方案验证。',
                  'Prior run 42376878427 changed position 12 from 10.979 to 15.699 ms. Commit I/O was 2.655→2.667 ms; queueing rose 0.714→3.473 and completion collection 1.234→3.857 ms. That regression was not exclusively slower disk. Bounded collection and commit coalescing remain independently untested.')
    else:
        note=pick('本轮没有改变本项算法，也没有对本项候选方案做独立性能试验；不能把尚未尝试写成“已排除”。旧版自主存储的整体性能采纳仍为 NOT_MET，不能因某一项均值较低改成全面有效。',
                  'No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win.')
    return '**'+pick('已尝试及排除范围。','Tried options and rejection limits.')+'** '+note+' '+pick('[旧报告及原实验范围](../2026-11-07-replication-breakdown/final-report.zh-CN.md)。旧数值只讲历史，不与本轮相减算收益。',
        '[Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.')


def path_section(stats,n,lang):
    zh=lang=='zh-CN';pick=lambda a,b:a if zh else b
    h,j=stats['H_W1'],stats['J_W1']
    lines=[]
    if n==9:
        fields=[('phase9.beforeSend',pick('9A 接纳到首次发送','9A Accepted to first send')),
                ('phase9.replication',pick('9B 首次发送到有效 ACK（就是第 8 项）','9B First send to effective ACK (position 8)')),
                ('phase9.ackToDispatch',pick('9C 有效 ACK 到提交派发','9C Effective ACK to commit dispatch'))]
        lines+=['| '+pick('顺序拆分','Sequential split')+' | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |','|---|---:|---:|']
        for k,label in fields:lines.append(f"| {label} | {fmt(h[k])} | {fmt(j[k])} |")
        lines+=['',pick('这三段均值加起来就是第 9 项；第 8 项不再额外加一次。下面继续拆 9A 中本地已经写完、仍没首次发送的部分。',
                       'These three means sum to position 9; do not add position 8 again. Below, split the portion of 9A after local durability.'),'']
    else:
        lines+=['| '+pick('本轮的全部 Follower 日志观测','All follower-entry observations in this run')+' | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |','|---|---:|---:|']
        for k,label in [('allFollowers.queue',pick('对端收到后到开始存储','Follower receipt to storage start')),('allFollowers.persistence',pick('对端同步存储操作','Follower synchronous storage'))]:
            lines.append(f"| {label} | {fmt(h[k])} | {fmt(j[k])} |")
        lines+=['',pick('每引擎 12288 条 Follower 日志观测。这里比较两边实际存储路径，不是挑最先回复的副本；不能把两行相加当作第 8 项。',
                       '12288 follower-entry observations per engine. These compare observed storage paths, not the first-ACK peer; their sum is not position 8.'),'',
                '| '+pick('HyperRaft 实际有效 ACK 所属路径','HyperRaft path of the actual effective ACK')+' | Mean / P99 ms |','|---|---:|']
        for k,label in [('outboundAndReceive',pick('发出到对端处理入口','Send to follower handler')),('followerQueue',pick('对端等开始存储','Follower waits for storage')),('followerPersistence',pick('对端正在持久化','Follower persistence')),('followerCompletion',pick('对端写完到发出 ACK','Durable to ACK publication')),('returnAndLeaderConsumption',pick('ACK 返回及 Leader 处理','ACK return and leader consumption'))]:
            lines.append(f"| {label} | {fmt(h['phase8.'+k])} |")
        lines+=['',pick('上述五段均值合计等于 HyperRaft 第 8 项。JRaft 旧 ACK 探针没有副本身份，不能伪造一组对应五段；JRaft 的总耗时与全部 Follower 的两段仍可核对。ACK 返回段尚未分清传输和本端消息排队，不称为纯网络。',
                       'These five means sum to HyperRaft position 8. JRaft ACK markers lack peer identity; do not fabricate a matching five-way path. Its total and all-follower observations remain comparable. ACK return still combines transport and leader queuing, not pure network.'),'']
    return lines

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
        pick('**HyperRaft 的这段等待被逐点分完。** 下面均值相加必须等于上表“本地写完后→首次发送”。先把“上一批占着名额”的时间单列，剩下按线程当时正在做的事情划分。一个时间点只记一次；P99 不能相加。主表沿实际最先发送的那个对端解释等待，另一个对端是否也被卡住见后面的独立观察。',
             '**Exhaustive HyperRaft partition.** Means below must sum to its post-I/O window. Count an earlier blocked flight first, then classify remaining time by actual owner activity. Each instant is counted once; P99s are not additive. The partition follows the actual first-send peer; independent observations below show whether the alternative peer also lacked capacity.'),'',
        '| '+pick('当时在等/做什么','Observed wait/work')+' | Mean / P99 ms | '+pick('占这段比例','Share')+' |','|---|---:|---:|']
    total=h['postDurable']['meanMs']
    for key,a in sorted(h['parts'].items(),key=lambda kv:-kv[1]['meanMs']):
        lines.append(f"| {LABELS[key][0 if zh else 1]} | {fmt(a)} | {a['meanMs']/total*100 if total else 0:.2f}% |")
    lines+=['',f'![Send wait](send-wait.{lang}.svg)','',
        pick('这里“正在执行”是方法内经过的时间，包含可能的抢占、GC 或探针开销，不等于纯 CPU。线程外的时间表示尚未进入下一次协议处理，不能单凭它认定是 OS、睡眠还是锁。ACK 处理到窗口状态记录之间的小间隙单列，它不是已证明的额外磁盘等待。发送名额不足和线程忙可能同时发生；主表优先记名额不足，不声称二者没有重叠。',
             'Time inside a method includes possible preemption, GC and probe overhead, not pure CPU. Outside-step time does not alone identify OS scheduling, sleeping or locks. The ACK-to-window-observation gap is separately labeled, not proven extra disk waiting. Window blocking and owner work can overlap; the main partition gives blocking priority rather than denying overlap.'),'',
        '| '+pick('独立重叠观察（不可加到主表）','Independent overlaps (not additive to the partition)')+' | Mean ms |','|---|---:|']
    for k,label in [('windowBlocked',pick('发送名额/待提升确认阻止继续发','Window/deferred-ACK prevents sending')),('allPeerWindowsBlocked',pick('两个对端都没有空闲发送名额','Neither peer has send capacity')),('otherPeerHasCapacity',pick('另一个对端仍有空闲发送名额（不等于已可发送）','Other peer has capacity (not full send eligibility)')),('ownerActive',pick('处于线程处理方法内','Inside observed owner methods')),('sendQueued',pick('对端仍在待发送队列','Peer remains queued for sending'))]:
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
        if k=='PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER':
            text=pick('ACK 已经在本端队列里，但协议循环没有执行到下一轮。下一步只验证“ACK 入队后通知共享调度器”这一项，同时补调度器唤醒/park 时间点；不能把这段全说成网络或 JVM。验收 ACK 排队与全程均下降，并检查低负载 P99 和其他 Group 公平性。',
                      'The ACK is already queued locally while the owner step is not running. Isolate ACK-enqueue notification to the shared dispatcher and instrument actual wake/park boundaries. Require shorter ACK residence and E2E without low-load P99 or Group-fairness regression; this is not all network/JVM time.')
        elif k.startswith('PREVIOUS_ACK_INBOX_WAIT_'):
            text=pick('ACK 已到，正在等表中这项协议线程工作让出执行机会。下一步独立验证有界成批消费已到 ACK，例如每轮 1/4/8 条，减少逐条交接；不能越过更早的换任期、冲突或控制消息。验收本项排队、第 9/12 项及无探针全程，防止只是把等待转移给新写入。',
                      'The ACK has arrived and waits behind the named owner work. Isolate bounded draining of already-arrived ACKs, for example quotas 1/4/8. Preserve earlier term/conflict/control ordering. Check this residence, positions 9/12 and probe-free E2E, rejecting shifted admission waiting.')
        elif k=='PREVIOUS_ACK_BEFORE_RECEIVE':
            text=pick('ACK 尚未进入 Leader 收包入口，入队后的消费优化不能消掉这段。下一步拆发送发布、Aeron 接收轮询和解码，验证接收轮询/唤醒策略；同 JVM 传输也有轮询与调度，不能称为纯网线耗时。',
                      'The ACK has not reached leader delivery; inbox-drain optimization cannot remove this span. Split publication, Aeron polling and decoding before isolating poll/wakeup changes. Same-JVM transport still includes scheduling, not pure wire time.')
        elif k in ('PREVIOUS_ACK_ADMISSION_WAIT','PREVIOUS_ACK_ADMISSION_WORK'):
            text=pick('ACK 已进入收包入口，耗时在进入临界区或入队检查内。下一步关联该线程的监视器等待和临界区工作，再分别验证缩短锁内工作；不能只凭这段墙钟时间认定全部在抢锁。',
                      'The ACK is at delivery but delayed in admission entry/checks. Correlate that thread’s monitor waits and critical-section work, then isolate reduced locked work. Wall time alone does not prove exclusive contention.')
        elif k=='PREVIOUS_ACK_PROCESSING':
            text=pick('协议线程已经拿到 ACK，仍在解码、校验和推进确认。下一步逐个计解码、状态更新和重复提交/复制检查，单独验证合并重复检查；必须保持任期、顺序及失败边界。',
                      'The owner has the ACK and is decoding/checking/advancing progress. Split decoding, state updates and repeated commit/replication checks, then isolate coalescing redundant checks while preserving term/order/failure boundaries.')
        elif k.startswith('PREVIOUS_FOLLOWER_FORCE') or k=='PREVIOUS_FOLLOWER_IO_OTHER':
            text=pick('前一批在对端持久化，所以发送名额没有释放。先统计实际每批条数、每批同步调用次数与对应耗时，再验证有界合批能否减少同步次数。持久化成功后才回 ACK 的要求保持不变；扩大窗口只能增加重叠，不能让磁盘本身变快。',
                      'The prior batch is persisting on the follower, holding the send slot. Count actual entries and force calls per batch, then isolate bounded coalescing. Keep durable-before-ACK semantics; a wider window overlaps work but does not accelerate the disk.')
        elif k in ('EARLIER_FLIGHT','DEFERRED_ACK','WINDOW_TRANSITION') or k.startswith('PREVIOUS_'):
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


def deep_chart(out,deep,lang,prefix='send-wait'):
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
    svg+=['</g></svg>'];(out/f'{prefix}.{lang}.svg').write_text('\n'.join(svg))


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for k in ('input','analysis','output'):p.add_argument('--'+k,type=Path,required=True)
    p.add_argument('--ack-input',type=Path);p.add_argument('--ack-analysis',type=Path)
    a=p.parse_args();build(a.input,a.analysis,a.output,a.ack_input,a.ack_analysis)
