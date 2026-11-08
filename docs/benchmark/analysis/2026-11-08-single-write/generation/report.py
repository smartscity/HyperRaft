import json,sys
from pathlib import Path

root=Path(sys.argv[1]);data=json.loads((root/'single-summary.json').read_text());run=data['workflow']['runId'];source=data['source']['commit']
samples={(s['profile'],s['trial'],s['engine']):s for s in data['samples']}
H=samples['diagnostic',1,'HYPERRAFT'];J=samples['diagnostic',1,'JRAFT']
if str(run) != '42456870113':
 raise ValueError('This report text is bound to measured run 42456870113')
def ms(v):return 'N/A' if v is None else f'{v/1e6:.3f}'
cn={'Profile':'类型','Trial':'独立次数','probe-free':'无探针','diagnostic':'深度诊断',
    'Gap ms':'差额 ms','Relative gap':'相对差额','H component':'HyperRaft 准入细项',
    'caller':'调用方准备至进入服务','offer':'服务入口至调用入队方法','queue':'入队方法开始至取出结束（含队列操作）','reserve':'消费者取出至预留索引',
    'Leader storage component':'Leader 存储细项','FORCE_DATA':'日志文件同步','FORCE_METADATA':'元数据临时文件同步',
    'FORCE_DIRECTORY':'目录同步','Remaining wall time':'其余文件操作及调用开销','Full synchronous storage call':'完整同步存储调用',
    'H selected ACK path':'H 选中 Follower 的完整确认链路','outboundAndReceive':'首次发送至 Follower 接纳',
    'followerQueue':'Follower 接纳至开始存储','followerPersistence':'Follower 完整持久化',
    'followerCompletion':'Follower 持久化完成至发出 ACK','returnAndLeaderConsumption':'ACK 返回及 Leader 处理',
    'H return / consumption detail':'H 回包及处理细项','returnToDelivery':'发 ACK 至 Leader 收到消息',
    'deliveryToLock':'收到消息至进入收件箱方法','enqueue':'入箱操作','inboxWait':'入箱后等协议线程取出',
    'handle':'协议处理至有效 ACK 标记','Engine / peer':'引擎 / 对端','Acceptance → I/O ms':'接纳至存储开始 ms',
    'Full I/O ms':'完整存储调用 ms','Position 9 component':'第 9 项的顺序细项',
    'beforeSend':'接纳至首次发送','replication':'首次发送至 ACK','ackToDispatch':'ACK 至提交派发',
    'Position 12 component':'第 12 项的顺序细项','storageQueue':'提交任务等待开始',
    'persistence':'提交位置持久化','ownerPickup':'落盘完成至协议线程确认',
    'applyHandoff':'协议确认至业务开始','Full dispatch → business':'提交派发至业务开始合计',
    'Position':'位置','Experiment':'实验','Status / scope':'状态 / 适用范围',
    'INCOMPLETE: 6 probe-free + 1 diagnostic samples preserved; final follower task-state capture race. Not pooled.':
        'INCOMPLETE：保留 6 个无探针和 1 个诊断样本；最终 Follower 任务收尾状态采集过早。不混池。',
    'COMPLETE: 12/12 fresh-JVM single writes; corrected post-result verification; no timed retry inside matrix.':
        'COMPLETE：12/12 个独立 JVM 单请求；修正计时后的收尾检查；矩阵内无重试。',
    'Earlier autonomous storage / T1 / T3 / T6':'旧自主消费 / T1 / T3 / T6',
    'Historical workload-specific evidence only; not repeated or globally ruled out here.':
        '仅保留原负载下的历史结论；本次未重做，也未作全局排除。',
    'New disk publication / notification / ACK strategy':'新的持久化发布 / 通知 / ACK 策略',
    'NOT RUN; no demonstrated performance gain.':'NOT RUN；尚无已验证的性能收益。',
    'beforeEnqueue':'接纳至调用存储入队方法','enqueueToIoOrReturn':'存储入队调用至返回或 I/O 开始',
    'afterEnqueueReturn':'存储入队返回后至 I/O 开始','Storage handoff detail':'H 日志任务交接细项',
    'other':'其余文件操作及调用开销','Commit persistence detail':'H 提交位置持久化细项'}
def table(head,rows):
 def label(v):return cn.get(str(v),str(v)) if globals().get('z') else str(v)
 return '| '+' | '.join(map(label,head))+' |\n|'+'|'.join(['---']*len(head))+'|\n'+''.join('| '+' | '.join(map(label,r))+' |\n' for r in rows)+'\n'
keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
zh=['准入等待','接纳至业务 Apply（9+12）','业务计算','状态安装','结果交付','日志任务准备与排队','Leader 日志持久化','首次发送至 ACK','接纳至提交派发','提交存储任务排队','提交位置持久化','提交派发至业务 Apply']
en=['Admission','Accepted to business Apply (9+12)','Business computation','State installation','Result delivery','Log preparation and queue','Leader log persistence','First send to ACK','Accepted to commit dispatch','Commit storage queue','Commit position persistence','Commit dispatch to business Apply']
texts_zh=[
'''**现在请求在干什么。** 调用方先构造、编码请求并送进入口队列，消费者接手后预留日志索引。本次只有这一条业务，不能再解释为“前一批业务占住了位置”。下表把调用方准备、入队、队列驻留和消费后的预留分开。

**JRaft 的区别及根因状态。** JRaft 也通过 Disruptor 接纳，不过结束标记在进入日志管理器时；H 到索引预留才结束。当前差额包含边界差异、第一笔调用开销和线程交接，不能全部称为队列等待。单请求证明没有前一批业务，不证明所有剩余时间都是调度器造成的。

**怎么改、怎么验。** 先针对下表中最大的部分拆具体方法；只有队列驻留占主导才试唤醒/有界消费。保持容量和任期检查，验收同一段及全程同时下降。已有预接纳和自主存储消费仍在生效，本次没有撤销或重新实现。旧 T1 唤醒会缩小批次的结论不适用于这里只有一条的批次；也不能据此宣布旧策略在持续负载下有效。''',
'''**这不是又一段等待。** 它等于第 9 项加第 12 项：当前日志得到提交资格，再走到业务开始。JRaft 也必须经过复制确认和状态机交接。根因应落实到这两个子区间，不能把父区间整体叫“磁盘慢”。下一步只按子区间做独立改动，验收这个合计和全程；本轮没有做性能改造，收益/退步均为未评估。''',
'''**在执行同一份账户计算。** 两边使用同一业务模型，记录当前转账计算的起止。第一笔调用可能触发类加载、JIT 或分配，但本次没有把它们逐一独占计时；这部分根因为 UNKNOWN，不能看到一个大值就写成 GC。先用隔离的业务方法验证，再决定是否减少初始化/分配；不得少算业务。未尝试新方案，也未排除这些因素。''',
'''**在把结果安装到内存状态。** 这不是持久化文件，也不是客户端已经收到结果。两边采用相同 SHARED 历史策略，线程、首次执行状态和调度不同。差额尚不能归因某种内存结构。若它仍占主要时间，下一步拆状态构建、安装与分配，并保持状态快照不可变；本轮没有更换集合或历史策略。''',
'''**业务已经算完，驱动还没看到成功。** H 的适配器要轮询，确认日志已提交、已 Apply、回执匹配，再编解码结果并完成 Future；J 的适配器由状态机完成 Future。这个不同在源码中已确认，但整段还包含首次结果处理与调度，不能全部叫“轮询睡眠”。应把回执可见、Future 完成、驱动观察逐点对齐，再比较事件通知；必须保留提交及 Apply 后成功的条件。本次没有更换回执方式，未验证其收益。''',
'''**准备这笔日志并交给存储工作线程。** 本项从第 1 项终点到同步存储调用开始，既有准备代码，也有线程交接，不能把整个值说成“存储线程队列满”。本次没有前一笔业务在存储队列中。JRaft 在进入日志管理器后登记内存日志并交给磁盘消费者，这些工作也算在本项。先把提交任务前的准备与提交后等待分开，再改消费者唤醒；旧自主消费已实现，不应再次以同一概念作未实现的解释。新方案 NOT RUN。''',
'''**当前 Leader 自己把日志写稳。** H 的 append 会写日志文件并同步，再写新的日志边界元数据、原子替换并同步目录。JRaft 调用同步 RocksDB WriteBatch。下方给 H 的三类同步调用及其余开销；“其余”包括文件操作、编码、锁或调度，不能全算 CPU。同步调用次数的路径差异已确认，但 J 的 native 内部没有同粒度 fsync 标记，不能声称它物理上只同步一次。

**可能的改法。** 先设计怎样减少每笔元数据发布工作，同时仍能在崩溃后辨别完整、未完整、截断的日志。涉及恢复格式或持久化承诺时须做设计变更评审；不能简单删 force。用故障注入及相同单请求/持续负载验证。旧缩锁、唤醒、放宽容量没有证明可以消除这一笔自己的同步成本；新存储方案 NOT RUN。''',
'''**Leader 已发出这一笔，等待对端确认。** 这不是纯网络：包含 Follower 接收、排队、写稳日志、发送 ACK，以及 Leader 收到后处理。H 的选中 ACK 能关联具体 Follower，下面全部是这一笔 RPC 的完整链路。J 有两台 Follower 的接纳和 I/O 时间，但旧 ACK 标记没有对端身份，不能挑一个较快 Follower 冒充多数派关键路径。

**怎么改。** 按当前完整链路中占比最大的段处理：对端落盘大就查持久化，返回后入箱等待大才查协议消费。不能沿用旧报告“前一批的某个重叠片段最大，所以先改 ACK”的推断。网络传输、解码与线程调度尚未完全分离；对应比例 UNKNOWN。新网络/ACK 策略均 NOT RUN。''',
'''**这里包含第 8 项。** 顺序是“接纳→首次发送”“发送→ACK”“ACK→提交派发”，下面三段精确相加。本次不存在前一笔业务的复制窗口占用；若发送前仍慢，应查当前请求的准备和线程接手。H 当前具备内存前缀复制，必须看实测时间线，不能再套用早期“必须先落盘才能发送”的解释。

**JRaft 怎么做。** 已接纳日志可供复制，ACK 进入复制器处理后推进多数派与状态机通知。两边在做同类工作，调度及持久化依赖不同。下一步按三段实测排序，检查有界处理 ACK/完成结果是否减少本段且不拖慢准入；这只是候选，未做独立干预，不能把单请求相对旧负载的下降算成优化收益。''',
'''**提交位置更新被交给存储线程，等待开始。** 这是当前这一笔自己的提交任务，不是另一笔业务。JRaft 没有相同的独立提交位置存储队列，因此标 N/A，不能用零计算倍数。保留线程交接与有界队列；只有本项本身占主导才优化调度。不能为了省这段把阻塞落盘放到协议线程。本轮未改该路径。''',
'''**日志已获得提交资格，还在把“提交到哪里”写稳。** H 再次原子发布元数据并同步目录。JRaft 的 BallotBox 在多数派满足后通知 FSMCaller，没有同位置的独立 commitIndex 文件持久化；N/A 表示不存在对应阶段，不表示 JRaft 不做持久化。

**根因与方案。** H 多了这一道串行持久化依赖是源码和轨迹均确认的；它解释这段自身的成本，不等于解释全部跨引擎差额。要移除或合并，必须明确恢复后的提交/Apply 边界及成功回执如何保持现有承诺，不能直接照抄并删除同步。需要单独设计评审、崩溃恢复测试与同负载对照；本轮 NOT RUN。''',
'''**提交派发后，到业务真正开始。** H 包含第 10、11 项，还要等协议线程收取完成结果，再交给状态机线程。下面把这四段拆开。JRaft 是提交事件入状态机队列到业务开始，没有 H 的独立提交文件落盘。本次没有前一笔业务 Apply，不能继续说它在等前一次账户计算。

**怎么改。** 若持久化占主导，优先解决第 11 项的设计；若完成确认/Apply 交接占主导，再试有界合并通知与消费。必须保持按索引顺序 Apply、失败结果归属和跨 Group 公平。旧报告的排队推测不是本次根因证明，新调度方案未验证。'''
]
texts_en=[
'''**Work being timed.** The caller constructs/encodes the command, offers it to the ingress queue, and the consumer reserves its log index. There is no preceding business batch in this experiment. The table separates caller preparation, offering, queue residence and post-drain reservation.

**JRaft and causal status.** JRaft also uses Disruptor, but its marker stops on entry to LogManager; H stops after index reservation. The gap includes different boundaries, first-invocation costs and handoffs. It cannot all be called queue wait. Removing previous business does not prove that the scheduler explains everything left.

**Next intervention.** Split the largest component into concrete methods; try wakeup/bounded consumption only if residence dominates. Preserve bounds and term checks and require both that span and E2E to improve. Preadmission and autonomous storage consumption already exist. Earlier T1 batch shrinkage does not apply to a one-entry batch, nor does this experiment validate T1 under sustained load.''',
'''**An enclosing span, not another wait.** Position 2 equals 9 plus 12: obtain commit eligibility, then reach business execution. JRaft also needs replication acknowledgement and an FSM handoff. Attribute the child spans, not this entire parent to disk. Change one child dependency at a time and verify E2E. No performance optimization was applied here; gains/regressions are NOT_EVALUATED.''',
'''**The same account calculation.** Both engines run the same business model. First execution may include class loading, JIT or allocation; this run does not isolate their causal shares. A large value is not GC evidence. Validate the isolated business method before changing initialization or allocation, preserving all calculation semantics. No new candidate was tested or ruled out.''',
'''**Installing the new state in memory.** This is neither file persistence nor client completion. Both use SHARED history; execution threads and first-use state differ. A cross-engine difference does not prove a data-structure cause. If material, split construction, installation and allocation while preserving immutable snapshots. No collection/history strategy changed here.''',
'''**Business has finished but the driver has not observed success.** H polls for committed/applied position and a matching receipt, encodes/decodes the result and completes its Future. J completes from its FSM. This adapter distinction is source-confirmed; the whole span also includes first-result work and scheduling, not just polling sleep. Align receipt visibility, Future completion and observation before trying notifications. Keep success after committed Apply. No delivery replacement was measured.''',
'''**Preparing this log and handing it to storage.** This span begins at the admission endpoint, so it includes preparation as well as scheduling. It is not entirely a full storage queue. There is no previous business write in that queue. JRaft registers memory logs and hands off to its disk consumer after the earlier LogManager marker. Split before-submit preparation from after-submit waiting before changing wakeup. Autonomous consumption already exists; a new scheduling intervention is NOT RUN.''',
'''**The Leader persists this log.** H appends and forces the log, publishes durable logical-bound metadata through atomic replacement, then forces the directory. JRaft invokes synchronous RocksDB WriteBatch. The table separates H force classes and remaining wall time; the remainder includes file operations, encoding, locks or scheduling, not pure CPU. The source path differs, but J native fsync calls are not separately observed: do not claim exactly one physical sync.

**Candidate.** Design less per-write metadata publication while retaining crash identification of complete, incomplete and truncated logs. A recovery-format or durability-contract change requires design review; deleting force is not acceptable. Verify fault injection plus identical single-write and sustained loads. Earlier lock/wakeup/capacity experiments did not remove this request's own sync cost. New storage design: NOT RUN.''',
'''**Waiting for this request's peer acknowledgement.** This includes transport, follower acceptance, storage queue/persistence, ACK send and Leader consumption. The H ACK is tied to its actual peer; the table shows this RPC's complete lifetime. J has both followers' acceptance/I/O spans but lacks ACK peer identity. The fastest observed follower must not be substituted as the quorum path.

**Candidate.** Follow the largest complete component: disk work calls for persistence investigation, inbox residence for owner consumption. Earlier clipped overlaps with a previous RPC do not establish that ACK handling is the first optimization. Transport, decoding and scheduling are not fully separated; their exclusive shares remain UNKNOWN. New network/ACK strategies: NOT RUN.''',
'''**Position 8 is inside this span.** Accepted→first send, send→ACK and ACK→commit dispatch sum exactly below. There is no previous business RPC occupying the window. Remaining pre-send latency belongs to current preparation/handoffs. H now supports accepted-memory-prefix replication; inspect timestamps instead of repeating the obsolete claim that every send waits for local durability.

**JRaft.** Accepted logs can feed replication; the replicator processes ACKs and advances quorum/FSM notification. Both do comparable work with different scheduling and persistence dependencies. Rank these three components, then independently test bounded ACK/completion consumption without harming admission. No intervention was run: a change from an older loaded workload is not an optimization gain.''',
'''**The current commit task waits to start storage.** This is the same business request, not another batch. JRaft has no corresponding independent commit-position storage queue: N/A is not zero and cannot yield a speed ratio. Preserve bounded handoffs and optimize scheduling only if this component matters. Never move blocking persistence onto the protocol thread to hide queue time. No change was tested here.''',
'''**Commit eligibility is established; H still persists the commit position.** H atomically republishes metadata and forces the directory. JRaft BallotBox notifies FSMCaller after quorum; it has no independent commitIndex-file persistence at this position. N/A does not mean JRaft skips log durability.

**Cause and candidate.** H's extra serial persistence dependency is confirmed by source and trace. It explains this component, not the entire engine gap. Removing or coalescing it requires an explicit recovery/Apply/success contract, crash tests and a design review, not deleting a force call by analogy. Such an intervention is NOT RUN.''',
'''**From commit dispatch to actual business execution.** H includes positions 10 and 11, owner pickup of the completion and handoff to the FSM thread. The four components appear below. JRaft queues an FSM commit event and reaches business execution without H's separate commit-file write. There is no earlier business Apply to wait for in this experiment.

**Candidate.** If persistence dominates, address position 11's design. If pickup/handoff dominates, test bounded notification/consumption. Preserve index order, failure ownership and cross-Group fairness. Earlier queue hypotheses are not proof of this experiment's cause. New scheduling strategy: NOT RUN.'''
]
for lang,names,texts in [('zh-CN',zh,texts_zh),('en',en,texts_en)]:
 z=lang=='zh-CN'
 title='只写一条：HyperRaft 与 JRaft 的完整请求报告' if z else 'One business write: complete HyperRaft / JRaft request report'
 s=f'# {title}\n\n'
 s+=f'2026-11-08 · [Actions {run}](https://github.com/smartscity/HyperRaft/actions/runs/{run}) · `{source}`\n\n'
 s+=('**这次确实没有前一笔业务。** 每个样本新开 JVM、新建三副本和文件，选主后等待三副本日志/提交/Apply 一致且稳定 500 ms，确认业务历史和计算次数均为零，再只发一条 29 字节转账。每副本只新增一条日志、执行一次业务。重复三次是三套独立集群各写一条，不是在同一队列连续写三条。\n\n' if z else '**There is no preceding business request.** Every sample starts a fresh JVM, three replicas and files; waits for equal log/commit/Apply positions stable for 500 ms and empty histories/calculation counters; then issues one 29-byte transfer. Each replica adds one entry and performs one calculation. Three trials are three independent fresh clusters, not three queued writes.\n\n')
 s+=('这是第一笔业务延迟，不是预热后的低负载性能。心跳继续运行，首次类加载/JIT/分配仍可影响耗时。三个副本同一 JVM、同机回环通信；H 用 Aeron，J 用原生 TCP。窗口均为 1、批次上限 32 条/49152 字节、堆 1 GiB、SHARED 业务历史；J pipeline/sync/syncMeta 开启、Disruptor 4096。实际每批只有一条。当前生产代码与测量源码一致；报告新增文件不改变运行代码。\n\n' if z else 'This measures the first business write, not warmed low-load latency. Heartbeats remain enabled; class loading/JIT/allocation may affect the first invocation. Replicas share one JVM and host with loopback communication: H uses Aeron and J native TCP. Both use window 1, batch caps 32 entries/49152 bytes, 1 GiB heap and SHARED history; J pipeline/sync/syncMeta are enabled with 4096 Disruptor slots. Actual batches contain one entry. Current production code matches the measured source; report-only files do not change execution.\n\n')
 s+=('## 总：完整请求与核心位置\n\n' if z else '## Overview: E2E and core positions\n\n')
 rows=[]
 for p in ('probe-free','diagnostic'):
  for t in range(1,4):
   h=samples[p,t,'HYPERRAFT']['e2eNanos'];j=samples[p,t,'JRAFT']['e2eNanos']
   rows.append([p,t,ms(h),ms(j),f'{(h-j)/1e6:+.3f}',f'{(h/j-1)*100:+.1f}%'])
 s+=table(['Profile','Trial','H ms','J ms','H−J ms','H/J−1'],rows)
 if z:
  s+='''**这次看清楚了什么。** 无探针的三次单请求，H 都慢于 J，因此“所有差距都是前一批挡住”可以排除。但没有前一笔，仍不等于没有当前请求自己的处理成本。

第 1 次诊断提供了更具体的定位：

| 原先容易误读的地方 | 这次直接测到什么 | 应改成什么结论 |
|---|---|---|
| 第 1 项 19.608 ms 都在排队 | 入队方法开始至取出结束仅 1.994 ms；取出后到索引预留 10.812 ms | 主要差额不能继续归咎前批；要查当前请求准备和取出后的执行 |
| 第 6 项 8.061 ms 都在等存储线程 | 调用存储入队前 6.681 ms；入队调用 1.219 ms；返回后到 I/O 开始 0.161 ms | 这次更大部分在提交任务之前，并非工作线程排了 8 ms |
| 第 9 项主要卡在 ACK 后派发 | 发送前 9.140 ms，复制确认 8.778 ms，ACK 后仅 0.153 ms | 本次优先拆发送前，不能照搬旧负载的优化顺序 |
| 慢都是网络造成的 | 第 1 次复制路径 H 8.778 / J 10.252 ms；第 2 次 H 也更短，第 3 次才更长 | 不能得出 H 网络总是更慢；该区间还含对端 I/O |
| 没有上一笔就没有磁盘成本 | H Leader 日志持久化 6.786 / J 1.264 ms；H 之后还有提交位置持久化 1.922 ms | 自己这一笔的持久化路径是已确认的成本来源 |

第 1 次诊断的全程差额 27.493 ms 中，第 1 项差额为 15.712 ms，约 57.1%。这只是这对诊断请求的分解，**不能套到无探针样本或当作稳定性能占比**。第 3 次诊断则第 9 项差额更大，完整三次数据均保留。

**仍未闭合的根因。** 已定位“取出后到预留”的 10.812 ms 和“调用存储入队前”的 6.681 ms，尚未证明各自主要是哪个方法、类加载、锁或操作系统调度。H 整个业务 Apply 调用另有线程 CPU 证据：墙钟 11.536 ms、线程 CPU 3.452 ms；两者差值也不能直接叫 GC。不能把这些 UNKNOWN 改名“队列等待”就宣称找到了根因。

**下一步的具体顺序。** 先拆 `ReplicaInbox` 取出后的观测更新/工作项创建、`LeaderAppendFlow.append` 的检查与 `LeaderLogReservations.reserve`；同时拆 `prepareAppend` 到实际存储入队的准备。每段记录墙钟和线程 CPU，配合当前请求的类加载/锁事件，再做独立改动。第二条线评审日志元数据与提交位置的重复持久化成本。ACK 后派发在这次三个单请求中只有 0.069–0.153 ms，暂不把它当首要目标；持续负载必须另行验收。

'''
 else:
  s+='''**What this experiment resolves.** H is slower in all three probe-free single-write pairs. Therefore the entire gap cannot be explained by a previous business batch. The current request still performs its own work.

Diagnostic trial 1 makes the distinction concrete:

| Potential misreading | Direct observation | Correct interpretation |
|---|---|---|
| All 19.608 ms of admission is queue wait | Offer-entry to drain-exit is 1.994 ms; drain-exit to reservation is 10.812 ms | Investigate current preparation/execution, not a nonexistent previous batch |
| All 8.061 ms of position 6 is storage-worker queueing | Before actual enqueue call 6.681 ms; enqueue call 1.219 ms; after return to I/O 0.161 ms | Most of this span occurs before handing work to the storage queue |
| Position 9 is dominated by post-ACK dispatch | Before send 9.140 ms; replication 8.778 ms; after ACK only 0.153 ms | Prioritize current pre-send preparation for this workload |
| The gap is network slowness | Replication path H 8.778 / J 10.252 ms in trial 1; H is also shorter in trial 2, longer in trial 3 | No universal network disadvantage; the span includes peer storage |
| With no prior request there is no disk cost | Leader persistence H 6.786 / J 1.264 ms; H additionally persists commit position for 1.922 ms | This request's own persistence path remains a confirmed cost |

Admission accounts for 15.712 ms of the 27.493 ms diagnostic trial-1 E2E gap, about 57.1%. **This is not a stable percentage or a decomposition of the probe-free samples.** Position 9 has the largest gap in diagnostic trial 3; all trials are retained.

**Still unresolved.** The 10.812 ms after extraction and 6.681 ms before storage enqueue are located, but their exact method/class-loading/lock/scheduling shares are not proven. H's full business Apply call has 11.536 ms wall time and 3.452 ms thread CPU; the difference is not automatically GC. Relabeling UNKNOWN as queue wait would not establish causation.

**Next concrete order.** Split post-extraction observation/work-item creation, checks in `LeaderAppendFlow.append`, and `LeaderLogReservations.reserve`; also split `prepareAppend` through actual storage enqueue. Record wall/thread-CPU and request-aligned class/lock events before an independent intervention. In parallel, review the log-metadata/commit-position persistence design. Post-ACK dispatch is only 0.069–0.153 ms in these three single writes, so it is not the first target here. Sustained load needs separate acceptance.

'''
 s+=('P99/P99.9、容量 TPS、优化收益：**N/A**。每格是一条请求的实际耗时。无探针样本评价全程，独立诊断样本解释步骤，不能互相拼接或相减称为探针开销。下面固定画预先指定的第 1 次诊断，并在末尾保留其余两次的十二项。\n\n' if z else 'P99/P99.9, capacity TPS and optimization gain: **N/A**. Every cell is one actual request. Probe-free samples assess E2E; separate diagnostic samples explain stages. Do not splice them or subtract them as measured probe overhead. Figures use predeclared diagnostic trial 1; the remaining two complete stage sets follow below.\n\n')
 s+=f'![Overview](overview.{lang}.svg)\n\n![Timeline](timeline.{lang}.svg)\n\n'
 s+=('图中 9、12 都保留了：顺序为 **1→9→12→3→4→5**，第 2 项=9+12。第 6/7/8 项是第 9 项附近的并行/嵌套观察；第 10/11 项包含在第 12 项。网络路径含对端磁盘，存储调用含系统调用和调度，不能把各行相加当全程，也不能把柱子直接叫纯网络/纯磁盘/纯 CPU。JVM/GC 的独占份额 **UNKNOWN**。\n\n' if z else 'Positions 9 and 12 remain visible: the sequential partition is **1→9→12→3→4→5**, and 2=9+12. Positions 6/7/8 are nested/parallel observations around 9; 10/11 are inside 12. Network-path spans include peer disk work; storage calls include system calls and scheduling. Do not add resource rows or label them pure network/disk/CPU. Exclusive JVM/GC attribution is **UNKNOWN**.\n\n')
 s+='```mermaid\n'+(root/f'flow.{lang}.mmd').read_text()+'```\n\n'
 s+=('## 分：十二个位置\n\n每项表格均为第 1 次独立诊断，单位 ms；差额为 H−J。N/A 不参与差额和倍数计算。\n\n' if z else '## Detail: all twelve positions\n\nTables use diagnostic trial 1, milliseconds; gaps are H−J. N/A is never treated as zero.\n\n')
 for i,key in enumerate(keys):
  h,j=H['stages'].get(key),J['stages'].get(key)
  s+=f'### {i+1}. {names[i]}\n\n'
  if i in (0,7,8,11):
   figure={0:'admission',7:'rpc',8:'commit',11:'apply'}[i]
   s+=f'![{names[i]}]({figure}.{lang}.svg)\n\n'
  s+=table(['H ms','J ms','Gap ms','Relative gap'],[[ms(h),ms(j),f'{(h-j)/1e6:+.3f}' if j is not None else 'N/A',f'{(h/j-1)*100:+.1f}%' if j else 'N/A']])
  s+=texts[i]+'\n\n'
  if i==0:
   s+=table(['H component','ms'],[[k,ms(v)] for k,v in H['phase1'].items()])
   s+=('“队列相关区间”包含 offer 方法和 drain 方法的操作，不是独占等待；其余步骤也可能受首次执行和调度影响。\n\n' if z else 'The queue-related interval includes offer/drain operations, not exclusive waiting. First execution and scheduling can affect the other components too.\n\n')
  if i==5:s+=table(['Storage handoff detail','ms'],[[k,ms(v)] for k,v in json.loads((root/'extra-details.json').read_text())[0]['stage6'].items()])
  if i==6:s+=table(['Leader storage component','H ms','J ms'],[[k,ms(v),'UNKNOWN'] for k,v in H['leaderStorage']['forceNanos'].items()]+[['Remaining wall time',ms(H['leaderStorage']['otherNanos']),'UNKNOWN'],['Full synchronous storage call',ms(H['leaderStorage']['duration']),ms(J['leaderStorage']['duration'])]])
  if i==7:
   s+=table(['H selected ACK path','ms'],[[k,ms(v)] for k,v in H['phase8'].items()])
   s+=table(['H return / consumption detail','ms'],[[k,ms(v)] for k,v in H['ackDetail'].items()])
   s+=table(['Engine / peer','Acceptance → I/O ms','Full I/O ms'],[[e+'/'+node,ms(f['queueNanos']),ms(f['duration'])] for e,v in [('H',H),('J',J)] for node,f in v['followers'].items()])
   s+=('上表每个 Follower 的 I/O 都是自己的完整调用，不是与另一个请求等待区间的交集。J 两台 Follower 的接纳起点在日志管理器，H 在协议处理端，边界不完全相同。\n\n' if z else 'Each follower I/O value is its own complete call, not an intersection with another request. J follower acceptance begins at LogManager; H at protocol handling, so queue endpoints are not identical.\n\n')
  if i==8:s+=table(['Position 9 component','H ms','J ms'],[[k,ms(v),ms(J['phase9'][k])] for k,v in H['phase9'].items()])
  if i==10:s+=table(['Commit persistence detail','ms'],[[k,ms(v)] for k,v in json.loads((root/'extra-details.json').read_text())[0]['commitStorage'].items()])
  if i==11:s+=table(['Position 12 component','H ms','J ms'],[[k,ms(v),'N/A / UNKNOWN'] for k,v in H['phase12'].items()]+[['Full dispatch → business',ms(H['stages']['apply_dispatch']),ms(J['stages']['apply_dispatch'])]])
  s+=('[数值证据](single-summary.json) · [源码路径与边界](source-comparison.md)\n\n' if z else '[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)\n\n')
 s+=('## 全部诊断样本，避免只看一条\n\n' if z else '## Every diagnostic sample\n\n')
 s+=table(['Position','H1','J1','H2','J2','H3','J3'],[[f'{i+1}. {names[i]}',*[ms(samples['diagnostic',t,e]['stages'].get(k)) for t in (1,2,3) for e in ('HYPERRAFT','JRAFT')]] for i,k in enumerate(keys)])
 s+=('## 已尝试、排除与尚未证明\n\n' if z else '## Tried, excluded and still unproven\n\n')
 s+=('本次是诊断实验，没有生产性能改造。**已排除的只有：本组成功样本在等待前一笔业务。** 没有排除当前请求自己的 I/O、心跳、线程交接或首次执行开销；也没有证明持续负载下没有前批影响。旧报告和旧实验保留，不把两台 runner、两种负载的差值当收益。\n\n' if z else 'This is diagnosis, with no production performance change. **The successful cohort excludes waiting for a previous business request.** It does not exclude this request’s own I/O, heartbeats, handoffs or first-use costs, and does not rule out prior-batch effects under sustained load. Older reports/experiments remain intact; differences across runners/workloads are not optimization gains.\n\n')
 s+=table(['Experiment','Status / scope'],[
  ['42456413770','INCOMPLETE: 6 probe-free + 1 diagnostic samples preserved; final follower task-state capture race. Not pooled.'],
  [str(run),'COMPLETE: 12/12 fresh-JVM single writes; corrected post-result verification; no timed retry inside matrix.'],
  ['Earlier autonomous storage / T1 / T3 / T6','Historical workload-specific evidence only; not repeated or globally ruled out here.'],
  ['New disk publication / notification / ACK strategy','NOT RUN; no demonstrated performance gain.']])
 s+=f'[2026-11-08 previous report](../2026-11-08-send-path/final-report.{lang}.md) · [2026-11-07 previous report](../2026-11-07-replication-breakdown/final-report.{lang}.md)\n\n'
 s+=('## 验证与复现\n\n' if z else '## Verification and reproduction\n\n')
 s+=('[证据清单](../../evidence/2026-11-08-single-write/README.md) · [本报告检查](verification.json) · [实验设计](../../../engineering/Normal-Write-Single-Request-2026-11-08.md)。\n\n' if z else '[Evidence](../../evidence/2026-11-08-single-write/README.md) · [Report verification](verification.json) · [Experiment design](../../../engineering/Normal-Write-Single-Request-2026-11-08.md).\n\n')
 s+=('本轮 Actions 新跑 4 个 Java 测试（含 H/J 两个真实三副本用例）、127 个 Python 测试，构建与独立数据校验通过。完整生产门禁继承 42446672268，工作流已核对其成功状态、源码和生产目录未变化；不是本轮重跑 785 个测试。新做冷单请求，不是机器断电、分布式容量或长稳验证。\n\n' if z else 'This Actions run freshly executed 4 Java tests (including both native three-replica cases), 127 Python tests, the build and independent artifact validation. Full production gates are inherited from 42446672268 after checking success, source identity and unchanged production directories; 785 tests were not rerun here. This is a cold single-write experiment, not machine-power-loss, distributed-capacity or soak qualification.\n\n')
 s+='```sh\npython3 -B scripts/benchmark/normal_single_write.py validate \\\n  --output /tmp/extracted/measurement --report /tmp/single-analysis\n```\n'
 (root/f'final-report.{lang}.md').write_text(s)
