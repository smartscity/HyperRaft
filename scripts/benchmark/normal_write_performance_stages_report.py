#!/usr/bin/env python3
"""Render the five-stage experiment from qualified raw populations, never run it.

Pure shared reducers retain historical timing boundaries. This adapter owns the
new phase labels, adjacent comparisons and separate account-SBE population.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile

import normal_structural_review as shared
import normal_write_performance_stages as experiment
from normal_path_optimization_report import acceptance, provenance, localize_shared_labels
from normal_delivery_physical import extract as physical_extract
from normal_delivery_barriers import PARTS
from normal_delivery_wait_analysis import analyze as wait_analysis
from normal_owner_turn_progress_report import delivery_lines

VARIANTS=tuple(v[0] for v in experiment.VARIANTS)
CHECKPOINTS=('before','a1','buffers','c1','a2','notice','r5')
CHANGES=(('A1：先交给磁盘消费者，再准备发送','A1: hand disk work off before preparing sends'),
         ('B：保留不可变条目，实际发送时直接编码','B: retained immutable entries and encoding at publication'),
         ('C1：连续写入兼容日志记录','C1: contiguous compatible log writes'),
         ('A2：共享协议与网络推进','A2: shared protocol and network progress'),
         ('D1：减少尚不能终结的提前通知','D1: reduce premature nonterminal notifications'),
         ('D2：逐收条及时派发结果','D2: dispatch each retired receipt promptly'))
CAUSES=(
 ('请求在有界队列里等待负责本 Group 的协议推进。存储消费已独立，不能再把全部时间解释成“等上一批落盘”。本轮 A1 减少磁盘启动前的发送准备，B 将编码推迟到实际发送阶段，A2 再让网络与协议共用一个推进线程；它们也可能改变实际批次。J 的接纳消费者与复制器、磁盘消费者分开推进。两边准入终点不同，须同时看同请求 1+9A 和全程。',
  'The request waits for its Group protocol owner in a bounded queue. Disk consumption is already independent: the entire wait cannot be labelled waiting for the preceding force. A1 advances disk handoff, B defers encoding to publication, and A2 then shares one owner for network and protocol progress; realized batches can also change. J separates admission, replication and disk consumption. Admission endpoints differ, so inspect same-request 1+9A and E2E together.'),
 ('这是 9 与 12 的总区间，没有独立执行“第 2 项”的方法。9 的多数派依赖、12 的提交持久化和顺序 State 都能使它变长。',
  'This contains 9 and 12, not a separately executed method. Durable-quorum dependencies in 9 and commit persistence/sequential State in 12 can each extend it.'),
 ('两边执行相同账户计算，主对照都用 LEGACY。差额可能包含计算、类初始化、观察成本和暂停；仅墙钟无法分出各自贡献。SBE 的不同表示单列，不归入本表。',
  'Both execute the same account computation with LEGACY in the primary comparison. Wall time can include computation, initialization, observation and pauses; their separate contributions remain unidentified. The different SBE representation is reported separately.'),
 ('两边安装不可变账户状态并维护同样历史。分配量是整个 JVM 的计数，不能据它认定这一段就是 GC 或复制成本。',
  'Both install immutable account state and maintain the same history. Whole-JVM allocation cannot identify this span as GC or copying cost.'),
 ('业务结果已经生成，请求还要走通知、收条决定/清理、结果派发和调用方 Future 完成。D 的变化必须看这几段是否真的减少，而不是把完成点提前到 Apply 之前。J 在 FSM Apply 后完成适配器结果；返回语义相同。',
  'The result exists but still passes notification, receipt decision/retirement, delivery and caller Future completion. D must reduce these observed parts without moving completion before Apply. J completes the adapter result after FSM Apply with the same result semantics.'),
 ('已预留索引的请求等待日志任务开始。A1 可使任务更早交给存储，但前面的 APPEND/COMMIT 任务仍按序执行；1 下降、6 上升可能只是等待换了位置。J 也有日志队列。',
  'An indexed request waits for its append task to begin. A1 can hand it off earlier, but preceding APPEND/COMMIT work remains ordered. Lower 1 with higher 6 may relocate waiting. J also has a log queue.'),
 ('H 写兼容日志记录并 force；C1 改变组织写入的方式，保留可恢复格式和持久化要求。J 使用 sync=true 的 RocksDBLogStorage。方法墙钟还含系统调用等待、调度与暂停，不是纯设备服务时间。',
  'H writes compatible records and forces them. C1 changes write organization while preserving recoverable format and durability. J uses RocksDBLogStorage with sync=true. Method wall time includes system-call wait, scheduling and pauses, not pure device service.'),
 ('这是从旧首次发送标记到首份成功 ACK，含发送准备/发布、对端收件/排队/落盘、ACK 回程和 Leader 消费。它不是纯网络 RTT。B 把编码移到实际发送阶段，A2 后该阶段与协议共用线程；因此旧 8 可能增加而旧 9A 减少；实际 publication 单列后才能判断是否真的提速。',
  'This runs from the preserved first-send marker to the first successful ACK: sender work, follower reception/queue/persistence, ACK return and leader handling. It is not pure network RTT. B moves encoding to publication, which shares the protocol owner after A2; old 8 can therefore rise while old 9A falls; actual publication needs its separate correlated view.'),
 ('9A 等首次发送，9B 就是 8，9C 从首 ACK 到提交派发。首 ACK 不一定满足多数派或本地持久化，9C 不是纯派发开销。H 保留 Leader 本地持久化加多数派条件；J 的三副本可以由两个持久化 Follower 组成多数派。这项语义差异没有删除。',
  '9A precedes first send, 9B is 8, and 9C runs from first ACK to commit dispatch. A first ACK need not satisfy quorum or local durability, so 9C is not pure dispatch overhead. H retains leader-local durability plus quorum; J can form a three-node majority from two durable followers. That semantic difference remains.'),
 ('H 的提交进度任务等待前序存储工作。更早接纳可能增加这里的等待，更早交付磁盘和连续写入可能减少它；需看同任务的 10+11 及全程。J 没有对应的独立提交位置持久化队列，所以是 N/A，不是零耗时。',
  'H commit-progress tasks wait behind earlier storage work. Earlier admission can increase this wait; earlier disk handoff/contiguous writes can reduce it. Inspect same-task 10+11 and E2E. J has no equivalent separate commit-index persistence queue: N/A, not zero.'),
 ('H 持久化可恢复的提交进度，完成后 State 才能看到已发布进度。它可能与兼容 APPEND 共用工作；7 与 11 不可相加。J 没有同等独立区间；不能通过省略 H 的恢复约定换取分数。',
  'H persists recoverable commit progress before State can observe its publication. Compatible APPEND work may be shared; 7 and 11 do not add. J lacks an equivalent separate span; dropping H recovery guarantees is not an optimization.'),
 ('提交已派发，业务仍等提交存储、持久化发布或前序 State 工作。运行中的 State 可先于协议线程收取回执看到已发布进度；晚到回执不等于请求仍在等它。J 等 FSM 通知与前序业务。按 12.1～12.4 的实际顺序归因。',
  'Commit is dispatched but business waits for commit storage, durable publication or earlier State work. Running State can observe published progress before owner receipt pickup; a late receipt is not a prerequisite wait. J waits for FSM notification and preceding business. Attribute using observed 12.1–12.4 order.'))
NEXT=(
 ('关联排队请求与正在执行的 ACK、控制、存储回执及发送工作，优先处理最高的实测子段，保持有界公平性。','Align queued requests with ACK, control, storage-receipt and send work; target the largest observed child while preserving bounded fairness.'),
 ('分别处理 9 和 12 的最大子段；不对容器重复算收益。','Target the largest children of 9 and 12 without double-counting the container.'),
 ('保留业务一致性，用无探针对照及方法级 CPU/分配证据区分计算和暂停。','Preserve business equivalence and separate computation/pauses with agent-free controls and method-level CPU/allocation evidence.'),
 ('关联状态版本、历史大小和真实分配；先确认复制对象再改所有权。','Correlate state version/history size and actual allocations; identify copied objects before changing ownership.'),
 ('查看 5.N1～5.N6 和清理子项，验证 D 只移除多余等待；检查失败和停止时通知不丢。','Inspect 5.N1–5.N6/retirement children; verify D removes waiting and retains failure/shutdown notification.'),
 ('按批次关联提交时刻、前序任务、开始写和 force，验证是否只是从 1 移到 6。','Join task submission, preceding task, execution and force to test relocation from 1 to 6.'),
 ('对比真实写入次数、字节数、批大小和 force；保留截断、失败、恢复证据。','Compare actual write calls/bytes/batches/forces while retaining truncation, failure and recovery evidence.'),
 ('按同一帧关联出站接纳、编码、claim commit/成功 offer、对端及首 ACK；重试身份缺失保持 UNKNOWN。','Join admission, encoding, claim commit/successful offer, follower and first ACK by frame; missing retry identity stays UNKNOWN.'),
 ('检查最后满足的本地持久化、投票或提交容量条件；不移除安全判断。','Identify the last satisfied local-durability, vote or commit-capacity condition without removing safety checks.'),
 ('关联排在提交前的任务，验证有界兼容合并和独立空闲 flush。','Identify preceding tasks and verify bounded compatible merging plus independent idle flush.'),
 ('确认真实 force/发布及融合任务归属；优化持久化组织方式，不改变恢复语义。','Identify actual force/publication and fused ownership; improve persistence organization without changing recovery semantics.'),
 ('区分持久化完成、State 已可见、线程开始与前序业务；不得把晚观察点当安全屏障。','Separate durable completion, State visibility, execution start and preceding work; do not treat late observers as safety barriers.'))


def pick(zh,pair):return pair[0 if zh else 1]


def parity(fixed):
    validated=acceptance(fixed)
    populations={kind:dict(status='PASS' if value['meanRatio']<=1 and value['p99Ratio']<=1 else 'NOT_MET',
        meanRatio=value['meanRatio'],p99Ratio=value['p99Ratio']) for kind,value in validated['populations'].items()}
    return dict(status='PASS' if all(v['status']=='PASS' for v in populations.values()) else 'NOT_MET',populations=populations)


def codec_acceptance(codec):
    controls={kind:{'H_AFTER':rows['H_SBE'],'JRAFT':rows['J_SBE']} for kind,rows in codec.items()}
    return dict(representation='SBE_ONLY',parity=parity(controls),twoTimes=acceptance(controls))


def overview(summary,fixed,target,zh):
    matched=parity(fixed)
    lines=['# '+pick(zh,('五阶段写入优化：总览与逐步骤对比','Five-stage write optimization: overview and step comparison')),'',
        '**'+pick(zh,('第一门槛：Mean/P99 均不慢于 J','First threshold: Mean/P99 no slower than J'))+': '+matched['status']+'**.','',
        '**2× '+pick(zh,('验收','acceptance'))+': '+target['status']+'**. '+pick(zh,('两种固定负载各自要求 H Mean ≤ J Mean/2 且 H P99 ≤ J P99；任一负载不满足，整体就是 NOT_MET。','Each fixed workload requires H Mean ≤ J Mean/2 and H P99 ≤ J P99; either failing makes the overall result NOT_MET.')),'',
        pick(zh,('72 组主对照使用相同 LEGACY 账户编码；12 组冷首笔独立运行；另 12 组 H/J SBE 无探针对照使用同一 schema。主对照含 3 次轮换、1 Group、3 副本同 JVM、并发 64、有效数据窗口 W2（H 配置 2 / J 配置 1）、准入/复制批次最多 32 条（不是 force 批次上限）；J append body 软阈值 49,152 bytes；JRaft 1.4.1 applyBatch=32、sync=true、syncMeta=true、pipeline=true。','The 72 primary cases share LEGACY account encoding; 12 independent cold writes and 12 separate agent-free H/J SBE cases use their own populations. Primary settings: 3 rotations, 1 Group, 3 replicas in one JVM, concurrency 64, effective data window W2 (H native 2 / J native 1), admission/replication batches up to 32 entries (not a force-batch cap); J append-body soft threshold 49,152 bytes; JRaft 1.4.1 applyBatch=32, sync=true, syncMeta=true, pipeline=true.')),'',
        pick(zh,('固定负载各合并 3×4096 条原始请求重算 P99；不平均分位数。512 条预热在同 JVM 的独立 fleet，history 再预置 4096 条；计时 fleet 重建。CPU/堆分配包含驱动、三副本和后台线程，direct/native/mmap 为 UNKNOWN。共享 Actions 主机只提供本轮描述性对比，不是专机或跨机容量 SLA。','Each fixed cell pools 3×4096 raw requests and recomputes P99, never averaging quantiles. A separate same-JVM fleet warms 512 requests; history preloads 4096 and the timed fleet is rebuilt. CPU/heap allocation include driver, three replicas and background threads; direct/native/mmap are UNKNOWN. A shared Actions runner provides descriptive same-run evidence, not dedicated or multi-host capacity/SLA.')),'',
        pick(zh,('本轮固定 LEGACY、SBE 和无探针冷首笔都显式 benchmark.observe=false；原始 JVM 命令、各节点实际配置及 H 监听地址均校验。双方生产 metrics/export 关闭，同一套 Benchmark JVM CPU/堆分配采集保留。诊断格 observe=true，H 额外启用生产观测与专用探针；诊断的全程和 CPU 不能用于 2× 验收。固定负载的物理写入/force 次数为 UNKNOWN，不以诊断结果补造。旧 observe=true 报告仅作历史背景。','Fixed LEGACY, SBE and agent-free cold explicitly use benchmark.observe=false; original JVM commands, effective per-node settings and H listener state are checked. Production metrics/export are disabled on both engines; the same Benchmark JVM CPU/heap counters remain. Diagnostics use observe=true and additionally enable H production observability and dedicated probes; diagnostic E2E/CPU do not qualify the 2× target. Fixed physical write/force counts remain UNKNOWN, never filled from diagnostics. Older observe=true reports are historical context only.')),'',
        pick(zh,('窗口口径更正：旧“双方严格 W1”不成立；JRaft native 1 实际允许两条数据 RPC。新 BEFORE 也用有效 W2，旧 run 只作背景。J maxBodySize 是 append 数据软阈值，maxByteCountPerRpc 是 snapshot 参数；小账户请求通常先达到 32 条限制，不代表旧数据已证实字节越界。参见 [完整更正](fairness-correction.zh-CN.md)。','Window correction: the previous equal strict-W1 claim was false; JRaft native 1 admits two data RPCs. New BEFORE also uses effective W2; old runs are context only. J maxBodySize is an append-data soft threshold; maxByteCountPerRpc is for snapshots. Small account payloads ordinarily meet the 32-entry limit first, without proving old byte-limit violations. See the [full correction](fairness-correction.en.md).')),'',
        pick(zh,('磁盘合批没有人为改成相同算法：J 的 LogManager AppendBatcher 可聚合多个 32 条的接纳批次，再按 StableClosure 数量、缓冲字节阈值或 endOfBatch 刷盘；H 普通 append 任务仍最多 32 条。对齐的是业务、准入/复制上限与持久化语义，不是每次 fsync 必须同条数。实际磁盘合批另看诊断总体；固定负载物理批次和 force 次数为 UNKNOWN。','Disk aggregation algorithms remain native: J LogManager AppendBatcher can merge multiple 32-entry admission batches before flushing by StableClosure count, buffered-byte threshold or endOfBatch; H ordinary append tasks remain at most 32 entries. Business work, admission/replication limits and durability semantics are aligned; records per fsync are not forced equal. Actual disk aggregation belongs to the separate diagnostic population; fixed physical batch/force counts are UNKNOWN.')),'',
        '## '+pick(zh,('总：无阶段探针全程和资源','Overview: agent-free E2E and resources')),'']
    for kind in shared.KINDS[:2]:
        lines += [f'### {kind}','',pick(zh,('| 版本 | 原始请求数 | Mean / P99 / P99.9 ms | TPS | CPU ms/请求 | 堆分配 KiB/请求 | GC 次数/ms |','| Variant | Raw requests | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count/ms |')),'|---|---:|---:|---:|---:|---:|---:|']
        for variant in VARIANTS:
            row=fixed[kind][variant]
            lines.append(f'| {variant} | {row["requests"]} | {shared.pair(row["latency"])} / {row["latency"]["p999Ms"]:.3f} | {row["tps"]:.1f} | {shared.unknown(row["cpuMsPerRequest"])} | {shared.unknown(row["allocatedKiBPerRequest"])} | {shared.unknown(row["gcCount"])} / {shared.unknown(row["gcMillis"])} |')
        gate=target['populations'][kind]
        lines+=['',f'**{kind}: parity={matched["populations"][kind]["status"]}; 2×={gate["status"]}** — H/J Mean {gate["meanRatio"]:.3f}×, P99 {gate["p99Ratio"]:.3f}×. '+pick(zh,('阈值','Thresholds'))+f': Mean ≤ {gate["targetMeanMs"]:.3f} ms; P99 ≤ {gate["targetP99Ms"]:.3f} ms.','']
    return lines


def increments_lines(increments,fixed,zh,stages=None):
    lines=['## '+pick(zh,('六个相邻增量：收益与退步','Six adjacent increments: benefits and regressions')),'']
    for number,(a,b) in enumerate(zip(VARIANTS[:6],VARIANTS[1:7])):
        lines += ['### '+pick(zh,CHANGES[number]),'',pick(zh,('| 负载 | Mean 差额 ms | P99 差额 ms | CPU 差额 ms/请求 | 分配差额 KiB/请求 |','| Workload | Mean delta ms | P99 delta ms | CPU delta ms/request | Allocation delta KiB/request |')),'|---|---:|---:|---:|---:|']
        for kind in shared.KINDS[:2]:
            old,new=fixed[kind][a],fixed[kind][b]
            def delta(key):return None if old[key] is None or new[key] is None else new[key]-old[key]
            lines.append(f'| {kind} | {new["latency"]["meanMs"]-old["latency"]["meanMs"]:+.3f} | {new["latency"]["p99Ms"]-old["latency"]["p99Ms"]:+.3f} | {shared.unknown(delta("cpuMsPerRequest"))} | {shared.unknown(delta("allocatedKiBPerRequest"))} |')
        lines+=['',pick(zh,('| 负载 | 轮次 | Mean 差额 ms | P99 差额 ms |','| Workload | Trial | Mean delta ms | P99 delta ms |')),'|---|---:|---:|---:|']
        for change in increments:
            if change['before']!=a:continue
            for row in change['repetitions']:
                lines.append(f'| {change["workload"]} | {row["repetition"]} | {row["meanDeltaMs"]:+.3f} | {row["p99DeltaMs"]:+.3f} |')
        lines+=['']
        if stages is not None:
            lines += [pick(zh,('| 诊断位置 | 前 Mean/P99 ms | 后 Mean/P99 ms | Mean 差额 ms | P99 差额 ms |','| Diagnostic position | Before Mean/P99 ms | After Mean/P99 ms | Mean delta ms | P99 delta ms |')),'|---|---:|---:|---:|---:|']
            for position in (1,5,8,9,10,12):
                key,title,_=shared.STAGES[position-1]
                old,new=stages[a][key],stages[b][key]
                label=shared.ZH[position-1] if zh else title
                lines.append(f'| {position}. {label} | {shared.pair(old)} | {shared.pair(new)} | {new["meanMs"]-old["meanMs"]:+.3f} | {new["p99Ms"]-old["p99Ms"]:+.3f} |')
            lines += ['']
    return lines+[pick(zh,('负数表示减少。相邻阶段保留前面的改动，因此这是该顺序下的增量，不是每个内部子改动的独立效应。D1/D2 分别计时；B 内部缓冲/编码未再做单独消融，交互贡献 UNKNOWN。少分配不等于全程改善，Mean 下降但 P99 上升仍要明确记作尾部退步。','Negative means less. Adjacent stages retain prior changes, so these are ordered increments, not independent effects of every internal subchange. D1/D2 have separate checkpoints; B buffer/encoding lack further internal ablations and interaction shares remain UNKNOWN. Lower allocation does not establish E2E improvement; lower Mean with higher P99 still records a tail regression.')),'']


def position_lines(summary,stages,zh):
    lines=['## '+pick(zh,('分：1～12 的差额、原因与下一步','Details: gaps, causes and next steps for 1–12')),'']
    for number,(key,title,_) in enumerate(shared.STAGES,1):
        before,after,j=(stages[v][key] for v in shared.FOCUS)
        lines += [f'### {number}. '+(shared.ZH[number-1] if zh else title),'',
            pick(zh,('| 改动前 Mean/P99 ms | 改动后 Mean/P99 ms | J Mean/P99 ms | 后 − J Mean | 后 − 前 Mean |','| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |')),'|---:|---:|---:|---:|---:|',
            f'| {shared.pair(before)} | {shared.pair(after)} | {shared.pair(j)} | {shared.gap(after["meanMs"],j["meanMs"] if j else None)} | {shared.gap(after["meanMs"],before["meanMs"])} |','',
            '**'+pick(zh,('在等什么。','What waits.'))+'** '+pick(zh,shared.WORK[number-1]),'',
            '**'+pick(zh,('源码机制与证据边界。','Mechanism and evidence boundary.'))+'** '+pick(zh,CAUSES[number-1])+' '+pick(zh,('机制可由源码确认；它独占解释多少跨引擎差额仍为 UNKNOWN。','Source can confirm the mechanism; its exclusive share of the cross-engine gap remains UNKNOWN.')),'',
            '**'+pick(zh,('下一步。','Next step.'))+'** '+pick(zh,NEXT[number-1]),'',
            '**'+pick(zh,('已尝试及排除范围。','Tried / ruled-out scope.'))+'** '+pick(zh,('本轮 A1→B→C1→A2→D 的逐次结果见相邻阶段表。局部改善只说明这些样本的该指标变好；退步保留原数值，不据此永久排除整个机制。D1/D2 已分开计时；B 内部更小消融、其他顺序、多机及额外低负载计时为 NOT RUN。','See adjacent A1→B→C1→A2→D results. A local improvement applies to that metric in these samples; regressions retain their values without permanently ruling out a mechanism. D1/D2 are timed separately; finer B ablations, other orders, multi-host and additional low-load timing are NOT RUN.')),'',
            f'[{pick(zh,("源码/计时归属","Source / timing owner"))}](https://github.com/smartscity/HyperRaft/blob/{summary["sources"]["r5"]["commit"]}/{shared.SOURCE_OWNERS[number-1]}) · `{key}` · [raw](pooled-stages.json)','']
    return lines


def partition_label(key,zh):
    labels={
        'UNKNOWN_INITIAL_WINDOW_STATE':('⏳ 首次窗口观察前，是否被窗口挡住 UNKNOWN','⏳ Before the first window observation; blocking state UNKNOWN'),
        'UNKNOWN_INITIAL_QUEUE_STATE':('⏳ 首次发送队列观察前，是否已排队 UNKNOWN','⏳ Before the first send-queue observation; queued state UNKNOWN'),
        'MULTIPLE_EARLIER_FLIGHTS':('⏳ 同一对端多批在途；由哪批释放窗口仍 UNKNOWN','⏳ Multiple flights to this peer; releasing dependency UNKNOWN'),
        'UNKNOWN_CUMULATIVE_ACK':('⏳ 后批 ACK 累计释放本批；本批回执路径 UNKNOWN','⏳ Later cumulative ACK retires this flight; its ACK path UNKNOWN'),
        'UNKNOWN_PARTIAL_ACK_RESET':('⏳ 部分 ACK 清空窗口；本批完整路径 UNKNOWN','⏳ Partial ACK clears the window; complete flight path UNKNOWN'),
        'UNKNOWN_REWOUND':('⏳ 复制回退清空窗口；完成路径 UNKNOWN','⏳ Replication rewind clears the window; completion path UNKNOWN'),
        'UNKNOWN_EPOCH_RESET':('⏳ 任期变化使旧窗口失效；完成路径 UNKNOWN','⏳ Epoch change invalidates the old window; completion path UNKNOWN'),
        'UNKNOWN_UNOBSERVED_WINDOW_RESET':('⏳ 窗口已重置，重置时刻未观察（UNKNOWN）','⏳ Window reset occurred; reset instant unobserved (UNKNOWN)'),
        'UNKNOWN_UNOBSERVED_RETIREMENT':('⏳ 未观察到本批退出窗口的准确时刻（UNKNOWN）','⏳ Exact flight-retirement instant unobserved (UNKNOWN)'),
        'UNKNOWN_REUSED_LOG_RANGE':('⏳ 日志区间被重新使用；旧标记不能唯一配对（UNKNOWN）','⏳ Log range reused; old markers cannot uniquely match (UNKNOWN)'),
        'NETWORK_INPUT':('🌐 同一线程接收、解码及接纳网络消息','🌐 Same-thread network receive, decode and admission'),
        'NETWORK_OUTPUT':('🌐 同一线程尝试发布出站帧','🌐 Same-thread outbound frame publication attempts'),
        'READY_SCHEDULE':('🧵 就绪队列及定时任务调度','🧵 Ready-queue and timer scheduling'),
        'OUTSIDE_OWNER':('Raft 推进区间外，原因未观察','Outside observed Raft turn; reason unobserved'),
        'OUTSIDE_OWNER_QUEUED':('发送已排队；Raft 推进区间外，原因未观察','Send queued; outside observed Raft turn; reason unobserved'),
        'OUTSIDE_OWNER_NOT_QUEUED':('发送尚未排队；Raft 推进区间外，原因未观察','Send not queued; outside observed Raft turn; reason unobserved'),
    }
    prefix='PREVIOUS_ACK_INBOX_WAIT_'
    if key.startswith(prefix) and key[len(prefix):] in labels:
        return pick(zh,('上一批 ACK 已入队但未处理；此时：','Previous ACK admitted but unhandled; concurrent work: '))+pick(zh,labels[key[len(prefix):]])
    return pick(zh,labels[key]) if key in labels else shared.partition_label(key,zh)


def persistence_lines(proof,zh):
    lines=['## '+pick(zh,('各 checkpoint 的实际持久化实现（源码证据）','Per-checkpoint persistence implementation (source evidence)')),'',
        pick(zh,('SOURCE_QUALIFIED：从每个固定 commit 的 Git 对象重新读取、匹配方法及格式，并保留文件 SHA/行号。六个相邻阶段均验证祖先关系、SHA 不重复且生产源码 diff 非空；这证明版本与机制，不证明某次实际 force 次数或独占性能收益。','SOURCE_QUALIFIED: reread each pinned Git object, match methods/formats and retain file SHA/line evidence. All six adjacent stages require ancestry, distinct commits and nonempty production-source diffs. This establishes identity and mechanisms, not observed force counts or exclusive performance effects.')),'',
        pick(zh,('| 阶段 | Commit | 普通日志写入 | 元数据编码 |','| Stage | Commit | Ordinary log append | Metadata encoding |')),'|---|---|---|---|']
    for key in experiment.source_evidence.KEYS:
        value=proof['persistence'][key]
        chunks=value['data']['append'].startswith('bounded contiguous')
        scratch=value['metadata']['encoding']=='reused journal scratch'
        append=pick(zh,('有界连续块；短写循环完成','Bounded contiguous chunks; complete short writes')) if chunks else pick(zh,('每条记录调用一次 write','One write invocation per record'))
        encoding=pick(zh,('复用 scratch','Reused scratch')) if scratch else pick(zh,('每次新建 byte[]','New byte[] per update'))
        lines.append(f'| {key} | `{value["commit"][:12]}` | {append} | {encoding} |')
    lines += ['',pick(zh,('所有上述版本均为 journal：普通日志批次写完后 force(false)；52-byte 元数据更新写入已打开的 log.meta.journal，force(true) 成功后才发布恢复边界。**不是每次提交都 replace + directory force。** 已有 4096 条更新时才重建 checkpoint：临时文件 force(true) → atomic replace → directory force(true)；新建 segment 另有文件和目录 force。','All these versions already use a journal: ordinary segment batches finish with force(false); each 52-byte metadata update goes to the retained log.meta.journal and force(true) precedes publication of the recovery boundary. **Ordinary commits do not each replace a file and force its directory.** After 4096 prior updates, checkpoint replacement uses temporary-file force(true) → atomic replace → directory force(true); segment creation separately forces the file and directory.')),'',
        pick(zh,('格式不变：日志/记录 v1，大端、CRC32C，segment header 20 bytes、记录开销 33 bytes；metadata guard v2/60 bytes，checkpoint v1/68 bytes，update v1/52 bytes。范围是普通写入日志及恢复边界，不覆盖 term/vote 或 snapshot 文件。源码中的 write 调用方式不等于已测系统调用次数；本轮无观测固定负载的物理计数仍为 UNKNOWN。','Formats remain: log/record v1, big-endian CRC32C, 20-byte segment header and 33-byte record overhead; metadata guard v2/60 bytes, checkpoint v1/68 bytes and update v1/52 bytes. Scope is normal-write log/recovery-boundary persistence, excluding term/vote and snapshot files. Source write-call structure is not measured syscall counts; physical counters in observer-disabled fixed cases remain UNKNOWN.')),'','[Source / ancestry / format evidence](checkpoint-source.json)','']
    return lines


def physical_lines(physical,zh):
    lines=['## '+pick(zh,('实际工作量与批次','Actual work and batches')),'',pick(zh,('| 负载 | 版本 | Leader 日志批次 | 条目/批 | 三副本数据 force | 元数据 force | 出站复制消息 |','| Workload | Variant | Leader append batches | Entries/batch | Three-node data force | Metadata force | Outbound replication messages |')),'|---|---|---:|---:|---:|---:|---:|']
    for kind in shared.KINDS[:2]:
        for v in VARIANTS:
            row=physical['pooled'][kind][v]['physicalTotal'];lead=row['stableLeader'];all_nodes=row['threeNodes']
            n,entries=lead.get('appendBatches'),lead.get('appendBatchEntries')
            values=(n,entries/n if n and entries is not None else None,all_nodes.get('dataForces'),all_nodes.get('metadataForces'),all_nodes.get('outboundReplicationMessages'))
            lines.append('| '+kind+' | '+v+' | '+' | '.join(shared.unknown(value) for value in values)+' |')
    return lines+['',pick(zh,('本轮固定负载关闭生产观测，因此这张表的物理计数为 UNKNOWN，不能填 0。后面的诊断 DURABLE 批次和复制发送批次来自 observe=true 的另一总体，不用于补齐本表：日志批次不是网络批次，也不等于 force 次数。LogIoObserver 字节观察一次对应一批，不等于 FileChannel.write 次数；writeCalls 仍 UNKNOWN。消息数也不是网卡包数。','Production observation is disabled for these fixed workloads, so physical counters in this table are UNKNOWN, never zero. Later diagnostic DURABLE batches and replication-send batches come from a separate observe=true population and cannot fill this table: log batches are neither network batches nor force counts. LogIoObserver reports bytes once per segment batch, not FileChannel.write calls; writeCalls remain UNKNOWN. Message counts are not NIC packet counts.')),'']


def outbound_lines(outbound,paths,zh):
    lines=['## '+pick(zh,('实际发送：编码搬到了哪里，等在哪里','Actual publication: where encoding moved and waiting remains')),'',
        pick(zh,('旧 SENT/9A/8 完全保留。新事件在真实调用返回后记录，仍可能有观察延后；这不是物理网卡出包时刻。下表用不可变帧身份跨线程关联，从同一请求到各对端中最早观察到的 claim.commit / 成功 offer；它是覆盖旧 1/9A/8 的另一种视图，不能再加到父项。tryClaim 返回正值只表示拿到空间，只有 commit 后才记发布。','Original SENT/9A/8 boundaries remain. New events follow real calls and can be observed late; they are not physical NIC egress timestamps. Immutable frame identities join threads and find the earliest observed claim.commit / successful offer across peers for the same request. This alternative view overlaps old 1/9A/8 and cannot be added to them. A positive tryClaim only reserves space; publication is recorded after commit.')),'',
        pick(zh,('| 版本 | 原 1+9A Mean/P99 ms | 请求→真实发布 Mean/P99 ms | 已接纳→真实发布 Mean/P99 ms | 真实发布早于旧 SENT / 请求 |','| Variant | Original 1+9A Mean/P99 ms | Request→actual publish Mean/P99 ms | Accepted→actual publish Mean/P99 ms | Actual publish before old SENT / requests |')),'|---|---:|---:|---:|---:|']
    for variant in VARIANTS:
        value=outbound[variant]['pooled']
        common=shared.pair(paths[variant].get('admissionAndFirstSend'))
        if value['status']=='N/A':
            lines.append(f'| {variant} | {common} | UNKNOWN | UNKNOWN | N/A |')
        else:
            lines.append(f'| {variant} | {common} | {shared.pair(value["requestToActualPublication"])} | {shared.pair(value["acceptedToActualPublication"])} | {value["actualBeforeOldSentCount"]} / {value["count"]} |')
    lines+=['',pick(zh,('| 版本 | 🧵 请求→出站接纳 Mean/P99 ms | 🧵 出站等待/重试间隙 | 🧠 编码 | 🌐 发布尝试内其余 |','| Variant | 🧵 Request→outbound admission Mean/P99 ms | 🧵 Outbound wait/retry gaps | 🧠 Encoding | 🌐 Other attempt work |')),'|---|---:|---:|---:|---:|']
    for variant in VARIANTS:
        value=outbound[variant]['pooled']
        if value['status']=='N/A':
            lines.append(f'| {variant} | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |')
        else:
            lines.append('| '+variant+' | '+' | '.join(shared.pair(value['parts'][key]) for key in
                ('requestToOutboundAdmission','outboundWaiting','encoding','attemptOther'))+' |')
    return lines+['',pick(zh,('四段逐请求闭合到“请求→真实发布”，不平均 P99、不把重试丢掉。等待/编码/其他可交错，是互斥记账而非四个连续方法。其他尝试内工作包含 claim/offer 调用、探针和线程/JVM 暂停；不是纯网络时间。直接缓冲复用的 offer 重试可能不再编码，不能把缺少本次编码事件当作零拷贝证明。J 没有同口径 Bolt 实际发布标记，保留 UNKNOWN；不能把 H 的真实发布与 J 的旧 SEND 作假对齐。H 专用探针也带来不对称观察成本，跨引擎诊断差额不能独占归因；性能验收只用无 agent 全程。','The four parts close per request to request→actual publication, without averaging P99 or dropping retries. Wait/encode/other work can interleave: this is exclusive accounting, not four consecutive methods. Other attempt work includes claim/offer calls, observers and thread/JVM pauses, not pure network time. A retained-buffer offer retry can omit re-encoding; that is not end-to-end zero-copy proof. J lacks an equivalent actual Bolt publication marker and stays UNKNOWN; do not pretend H actual publication and J old SEND align. H-specific probes also add asymmetric observer cost, so cross-engine diagnostic gaps are not exclusive causal effects; performance acceptance uses agent-free E2E only.')),'','[Raw frame/request identities](outbound-publication.json)','']


def codec_populations(root,summary):
    expected={(kind,v,n) for kind in shared.KINDS[:2] for v in ('H_SBE','J_SBE') for n in (1,2,3)}
    cells=[(c['kind'],c['variant'],c['repetition']) for c in summary['samples']]
    if len(cells)!=12 or set(cells)!=expected:raise ValueError('complete matched SBE population required')
    result={}
    for kind in shared.KINDS[:2]:
        result[kind]={}
        for variant in ('H_SBE','J_SBE'):
            cases=[shared.read(root/c['folder']/'matrix.json') for c in summary['samples'] if c['kind']==kind and c['variant']==variant]
            population=shared.fixed_population(cases)
            if population['requests']!=12288:raise ValueError('incomplete SBE raw requests')
            result[kind][variant]=population
    return result


def codec_lines(fixed,codec,metadata,zh):
    lines=['## '+pick(zh,('单独对照：真正的账户 SBE','Separate control: actual account SBE')),'',
        pick(zh,('两边使用相同 schema 4201/v1，SBE Request 32B、Result 41B。LEGACY Request 29B；表示/长度不同，所以不能把 SBE 结果混进上面的五阶段或 2× 主验收。只有最终 H/J、两种固定负载、各三次、无 agent；SBE 的 1～12 子步骤为 NOT RUN。','Both use schema 4201/v1 with SBE Request 32B/Result 41B. LEGACY Request is 29B: the representation/length differs, so SBE cannot be mixed into the five-stage primary or 2× acceptance. Only final H/J, two fixed workloads, three trials, no agent are compared; SBE positions 1–12 are NOT RUN.')),'',f'Schema SHA-256: `{metadata["schemaSha256"]}`','',
        pick(zh,('| 负载 | 引擎/编码 | Mean/P99 ms | CPU ms/请求 | 堆分配 KiB/请求 |','| Workload | Engine/codec | Mean/P99 ms | CPU ms/request | Heap KiB/request |')),'|---|---|---:|---:|---:|']
    for kind in shared.KINDS[:2]:
        for label,row in [('H LEGACY',fixed[kind]['H_AFTER']),('H SBE',codec[kind]['H_SBE']),('J LEGACY',fixed[kind]['JRAFT']),('J SBE',codec[kind]['J_SBE'])]:
            lines.append(f'| {kind} | {label} | {shared.pair(row["latency"])} | {shared.unknown(row["cpuMsPerRequest"])} | {shared.unknown(row["allocatedKiBPerRequest"])} |')
    results=codec_acceptance(codec)
    for kind in shared.KINDS[:2]:
        p=results['parity']['populations'][kind];gate=results['twoTimes']['populations'][kind]
        lines+=['',f'**SBE {kind}: parity={p["status"]}; 2×={gate["status"]}** — H_SBE/J_SBE Mean {gate["meanRatio"]:.3f}×; P99 {gate["p99Ratio"]:.3f}×.']
    return lines+['',pick(zh,('SBE 与 LEGACY 分组先后执行；差额包含表示变化和运行次序影响，不作为独占编码收益。','SBE and LEGACY run in separate ordered blocks; deltas include representation and ordering effects, not exclusive encoding gains.')),'']


def bind_extra_inputs(root,analysis,output):
    """Preserve staged-only input bytes and extend the portable report manifest."""
    inputs=[(analysis/name,name) for name in experiment.ANALYSIS_FILES]
    inputs += [(experiment.REPOSITORY/'docs/benchmark/analysis/2026-11-14-write-performance-five/publication/fairness'/('README.'+language+'.md'), 'fairness-correction.'+language+'.md') for language in ('zh-CN','en')]
    inputs += [(root.parent/'codec'/name,'codec-'+name)
               for name in ('receipt.json','manifest.json','summary.json')]
    inputs += [(root.parent/'provenance/test-runtime-configuration.json','test-runtime-configuration.json'),
               (root.parent/'provenance/effective-window-test.init.gradle','effective-window-test.init.gradle'),
               (root.parent/'provenance/atomic-retirement-fixture/qualification.json','atomic-retirement-fixture.json'),
               (root.parent/'provenance/checkpoint-qualification.json','checkpoint-source.json'),
               (root.parent/'provenance/normal-publication-fixtures/publication.json','native-publication.json'),
               (root.parent/'provenance/archive-preflight.json','archive-preflight.json')]
    inputs += [(root.parent/'provenance/checkpoint-fixtures'/name,'checkpoint-'+name)
               for name in ('qualification.json','manifest.json')]
    inputs += [(root.parent/'provenance/native-window-qualification'/name,
                name if name == 'jraft-source-review.json' else 'window-'+name)
               for name in ('hyperraft.json','jraft.json','jraft-source-review.json','binding.json')]
    manifest=shared.read(output/'report-inputs.json')
    for source,name in inputs:
        target=output/name
        if source.is_symlink():raise ValueError('linked staged report input')
        shutil.copyfile(source,target)
        manifest['files'][name]=hashlib.sha256(target.read_bytes()).hexdigest()
    (output/'report-inputs.json').write_text(json.dumps(manifest,indent=2)+'\n')
    with (output/'evidence.md').open('a') as evidence:
        evidence.write('\n## Staged experiment inputs / 分阶段实验输入\n\n')
        evidence.write('| File / 文件 | SHA-256 |\n|---|---|\n')
        for _,name in inputs:
            evidence.write(f'| [{name}]({name}) | `{manifest["files"][name]}` |\n')
        evidence.write('\nNative `stages.jfr` remains in the original raw archive; its digest is in '
            '`native-publication.json`. The synthetic archive receipt records transport validation, '
            'not measured requests or a new offline replay.\n\n'
            '真实 native `stages.jfr` 保留在原始归档，摘要见 `native-publication.json`。'
            '合成归档收据记录传输校验，不代表测量请求或本次离线重新恢复。\n')
        evidence.write('\nThe existing final native first-write fixture is retained under raw `provenance/atomic-retirement-fixture`, including original JFR/JSON. Its receipt checks the actual finish descriptor against the pinned source, seven retirement operations, first-write closure and startup evidence. It reuses the build gate request; it adds zero timed cases.\n\n构建门禁已有的最终 H 冷首笔原始 JFR/JSON 保留在 provenance/atomic-retirement-fixture；收据核对 finish 的真实源码签名、七个清理操作、首笔闭合及启动证据，不增加计时格。\n')
        evidence.write('\nSource qualification requires the repository Git history containing all seven pinned commits. Offline validation rereads those immutable objects and recomputes ancestry, production diff SHA and storage evidence; copied PASS fields are insufficient.\n\n源码资格复验需要包含七个固定 commit 的本地 Git 历史；离线重新读取对象、核对祖先、生产 diff SHA 与持久化源码证据，不只信收据状态。\n')
        evidence.write('\nThe held-ACK window gate is a separate final-runtime LEGACY correctness fixture: one setup request, then 128 qualification requests per engine. Two data flights per peer and native rejection of a third eligible batch are required before release and business-result/state checks. Original receipts bind actual loaded agent and JRaft JAR SHA to this measurement. No SBE window or 49,152-byte boundary was separately tested, and the seven checkpoints did not each execute this held-ACK gate. The copied upstream source receipt is SOURCE_REVIEWED evidence from the earlier review, not a new runner download.\n\n有效窗口门禁只实测最终 runtime 的 LEGACY：双方各 1 笔准备请求，再做 128 笔正确性请求；扣住真实 ACK 时每个对端有两条数据在途，原生 sender 拒绝第三条已可发送批次，释放后验证结果和三副本状态。原始收据的实际 agent/JRaft JAR SHA 与本次测量绑定。这不是计时样本，未单独实测 SBE 窗口或 49,152 字节边界，也不是七个 checkpoint 都做了扣 ACK 门禁。上游源码收据是此前 SOURCE_REVIEWED 记录，不代表 runner 本次重新下载核验。\n')
        evidence.write('\nSeven HyperRaft checkpoints and aligned JRaft each retain 128-request '
            'correctness JFR/JSON under raw `provenance/checkpoint-fixtures`; the copied qualification '
            'and manifest bind them to this run, the complete runtime bundles and common harness. '
            'These 1,024 prerequisite requests are not part of the 96 timed cases.\n\n'
            '七个 HyperRaft checkpoint 与对齐的 JRaft 各 128 条正确性请求的 JFR/JSON '
            '保留在原始 provenance/checkpoint-fixtures，资格收据及清单绑定本次运行、完整 runtime '
            '与共同 harness；这 1,024 条前置校验请求不计入 96 个计时用例。\n')


def report(root,cold_file,output):
    steady_receipt=experiment.require_steady_terminal(root)
    source_proof=experiment.require_source_provenance(root.parent,steady_receipt)
    experiment.require_archive_preflight(root.parent/'provenance/archive-preflight.json')
    experiment.test_configuration.require(root.parent/'provenance')
    experiment.window_evidence.require(root.parent/'provenance/native-window-qualification',
        steady_receipt['sources']['r5'], steady_receipt['binaries']['r5'], steady_receipt['harness'])
    experiment.require_checkpoint_fixtures(root.parent/'provenance/checkpoint-fixtures',steady_receipt)
    experiment.retirement_evidence.require(root.parent/'provenance/atomic-retirement-fixture',
        steady_receipt['sources']['r5'], experiment.request()['checkpoints']['r5'],
        steady_receipt['binaries']['r5'][steady_receipt['harness']])
    experiment.require_native_publication_proof(root.parent/'provenance/normal-publication-fixtures',
        steady_receipt['binaries']['r5'][steady_receipt['harness']])
    summary=shared.read(root/'summary.json');analysis=cold_file.parent
    if (summary.get('experiment')!='normal-write-performance-stages'
            or summary.get('stageOrder')!=list(experiment.STAGE_ORDER)
            or summary.get('incrementalOrder')!=list(experiment.INCREMENTAL_ORDER)):
        raise ValueError('wrong staged experiment')
    experiment.require_analysis_digests(analysis,summary)
    cold=shared.read(cold_file);codec_summary=shared.read(analysis/'codec-summary.json')
    with tempfile.TemporaryDirectory(prefix='write-performance-report-') as temporary:
        if experiment.validate_cold(root.parent/'cold',Path(temporary))!=cold:
            raise ValueError('cold summary differs from qualified raw input')
        if experiment.validate_codec(root.parent/'codec',Path(temporary))!=codec_summary:
            raise ValueError('SBE summary differs from qualified raw input')
    outbound=shared.read(analysis/'outbound-publication.json')
    paths=shared.read(analysis/'pipeline-paths.json');deep=shared.read(analysis/'pipeline-deep-summary.json');barriers=shared.read(analysis/'delivery-barriers.json')
    if any(set(view)!=set(VARIANTS) for view in (paths,deep,barriers,outbound)):raise ValueError('all eight variant views required')
    stages,fixed,children=shared.populations(root,summary,VARIANTS,CHECKPOINTS)
    codec=codec_populations(root.parent/'codec',codec_summary)
    pooled,waits={},{}
    for variant in VARIANTS[:-1]:
        cohorts=barriers[variant]
        if len(cohorts)!=3 or any(c['status']!='PASS' or c['count']!=2048 for c in cohorts):raise ValueError('incomplete delivery population')
        pooled[variant]={key:shared.distribution([row['partsNanos'][key] for c in cohorts for row in c['rows']]) for key in PARTS}
        cases=[c for c in summary['samples'] if c['variant']==variant and c['kind']=='diagnostic']
        details=[wait_analysis(root/c['folder'],b) for c,b in zip(cases,cohorts)]
        waits[variant]=dict(cases=details,parts={key:shared.distribution([row['partsNanos'][key] for d in details for row in d['rows']]) for key in details[0]['parts']})
    increments=[shared.trial_increment_summary(summary,a,b,kind) for a,b in zip(VARIANTS[:6],VARIANTS[1:7]) for kind in shared.KINDS[:2]]
    target=acceptance(fixed);physical=physical_extract(root)
    physical['scope']['observer']='Fixed LEGACY/SBE and agent-free cold: observe=false, effective native metrics/export disabled on both engines. Diagnostic: observe=true; H production observability and asymmetric probes are enabled. Diagnostic E2E/CPU are not acceptance populations.'
    physical['scope']['physical']='Fixed populations have production observation disabled: physical write/force/append counters are UNKNOWN. Diagnostic timings remain a separate observer-enabled population.'
    physical['scope']['allocation']='Five ordered phases; whole-JVM heap only. Per-method/direct/native allocation remain UNKNOWN.'
    physical['scope']['delivery']='Arrival, batching, disk submission and notifications change across ordered phases; exclusive causal shares remain UNKNOWN.'
    output.mkdir(parents=True,exist_ok=False)
    shared.evidence_bundle(root,cold_file,output,summary,cold,experiment.validation_stamp)
    identity=provenance(summary['sources']['r5']['commit'])
    for name,value in [('pooled-stages',stages),('pooled-fixed',fixed),('pooled-children',children),('pooled-delivery',pooled),('delivery-barriers',barriers),('delivery-wait-detail',waits),('stage-increments',increments),('acceptance',target),('parity',parity(fixed)),('codec-acceptance',codec_acceptance(codec)),('outbound-publication',outbound),('report-source',identity),('physical-counters',physical),('pooled-codec',codec)]:
        (output/(name+'.json')).write_text(json.dumps(value,indent=2)+'\n')
    bind_extra_inputs(root,analysis,output)
    evidence=output/'evidence.md'
    evidence.write_text(evidence.read_text().replace('63 sustained cases and 12 cold first writes','72 primary sustained cases, 12 separate matched SBE cases and 12 cold first writes').replace('63 组持续负载与 12 组冷首笔','72 组主持续负载、12 组独立 SBE 对照与 12 组冷首笔').replace('normal_structural_review.py','normal_write_performance_stages_report.py').replace('The workflow conclusion is not asserted here while this report is generated inside that workflow.','This offline report does not infer workflow conclusion from numerical qualification.').replace('报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。','本报告离线读取原始证据，不从数值资格检查推断整个工作流成功。'))
    for language,zh in [('zh-CN',True),('en',False)]:
        shared.resource_overview(output,language,stages)
        chart=output/f'overview.{language}.svg';chart.write_text(chart.read_text().replace('S5 融合任务','兼容融合任务').replace('S5 fused work','Compatible fused work'))
        (output/f'flow.{language}.mmd').write_text(shared.flow(stages,zh))
        lines=overview(summary,fixed,target,zh)+localize_shared_labels(shared.resource_lines(stages,language,zh),zh)
        lines += ['',pick(zh,('1→9→12→3→4→5 才是可相加的全程路径；2=9+12，8 在 9 内，6/7 与复制重叠，10/11 只取请求等待内部分才能放进 12。P99 不相加。最小叶子仅是已观察操作，可含内部调用、线程等待和 JVM 暂停，不能称 CPU 指令级原子。','The additive path is 1→9→12→3→4→5. Position 2=9+12, 8 lies within 9, 6/7 overlap replication, and only the request-wait portions of 10/11 belong inside 12. P99s do not add. Smallest leaves are observed operations containing internal work, thread waiting or JVM pauses, not CPU-instruction atomic costs.')),'']
        lines+=increments_lines(increments,fixed,zh,stages)+persistence_lines(source_proof,zh)+physical_lines(physical,zh)+position_lines(summary,stages,zh)
        lines+=localize_shared_labels(shared.children_lines(children,paths,deep,zh,VARIANTS,partition_label),zh)
        lines+=['',pick(zh,('有效 W2 下，两批可以同时占据同一对端的窗口。两批重叠时仅记一次 MULTIPLE_EARLIER_FLIGHTS，不能挑一批当成独占根因；后一批 ACK 可以累计释放前一批，前一批未出现的回执路径保持 UNKNOWN。各批身份、阶段和相交观察保留在 pipeline-deep-summary.json 的 flightAudit，彼此可能重叠，不能相加。第 9 项及其互斥等待分解仍要求逐请求闭合。','With effective W2, two flights can occupy one peer window simultaneously. Their overlap is counted once as MULTIPLE_EARLIER_FLIGHTS; neither is selected as the exclusive cause. A later ACK can cumulatively retire an earlier flight, whose unobserved ACK path stays UNKNOWN. Per-flight identities, phases and overlap observations remain in pipeline-deep-summary.json flightAudit; these observations can overlap and must not be added. Position 9 and its exclusive wait partition still close for every request.')),'']
        lines+=['',pick(zh,('记录开始后、首次实际窗口或发送队列观察之前的时间保留 UNKNOWN，不能拿后来的状态倒填，也不能据此称窗口空闲、阻塞或线程空闲。仅在该对端后续存在真实观察时允许这段初始缺口；整项探针缺失仍失败。pipeline-deep-summary.json 的 observationCoverage 保存逐请求等待交集的已观察/未知纳秒数和首次观察时刻；窗口、队列、对端容量是重叠的观察范围，不是三项可相加的耗时。','Time before the first actual window or send-queue observation stays UNKNOWN: later state is never backfilled, and this does not establish free capacity, blocking or thread idleness. This initial gap is accepted only when later real observations exist for that peer; an entirely missing probe still fails. observationCoverage in pipeline-deep-summary.json retains observed/unknown nanoseconds of request-wait intersections and first-observation timestamps. Window, queue and peer-capacity coverage overlap; they are not three additive costs.')),'']
        lines+=['',pick(zh,('共享协议/网络线程的接收、出站发布、就绪调度现已单列。它们只按请求等待区间内的交集参与互斥记账，不能把整个 owner 循环分配给一条请求。OUTSIDE_OWNER 表示未被这些活动探针覆盖，不能直接说线程空闲；网络调用也可能包含解码、排队、观察和 JVM 暂停，不是纯线缆耗时。','Shared protocol/network receive, outbound publication and ready scheduling are separately observed. Only their intersections with a request wait enter exclusive accounting; an entire owner cycle cannot be assigned to one request. OUTSIDE_OWNER means no covered activity, not proven thread idleness. Network calls can include decoding, queueing, observation and JVM pauses, not pure wire time.')),'']
        lines+=outbound_lines(outbound,paths,zh)
        lines+=delivery_lines(pooled,waits,zh)+codec_lines(fixed,codec,codec_summary['accountCodec'],zh)
        lines+=localize_shared_labels(shared.cold_lines(cold,zh),zh)
        lines+=['',pick(zh,('源码身份：','Source identity:'))+f' measured `{summary["sources"]["r5"]["commit"]}`, report HEAD `{identity["reportHead"]}`, currentProductionMatches={identity["currentProductionMatches"]}.','',pick(zh,('旧报告保留；本轮增加实际发布探针，不能直接相减旧报告诊断数字作归因。未经测量的内部区间、direct/native 分配、独占因果贡献继续标 UNKNOWN；实现完成和 2× 达标是两个独立判定。','Historical reports remain; the new actual-publication observer prevents subtracting old diagnostic numbers as causal effects. Unmeasured internals, direct/native allocation and exclusive causal contributions remain UNKNOWN; implementation completion and meeting 2× are independent decisions.')),'','[Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)','']
        (output/f'README.{language}.md').write_text('\n'.join(lines))
    shared.check_local_links(output)
    return target


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('measurement','cold-summary','output'):parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args()
    print(json.dumps(report(args.measurement,args.cold_summary,args.output),indent=2))
