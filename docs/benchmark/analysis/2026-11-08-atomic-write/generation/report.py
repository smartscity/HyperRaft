"""Report for the immutable atomic diagnostic run, not a production optimization."""
import json,sys,statistics
from pathlib import Path
root=Path(sys.argv[1]);summary=json.loads((root/'single-summary.json').read_text())
assert str(summary['workflow']['runId'])=='42459935949'
pair={s['engine']:s for s in summary['samples'] if s['profile']=='diagnostic' and s['trial']==1}
H,J=pair['HYPERRAFT'],pair['JRAFT']
keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
names={
'zh-CN':['准入','接纳至业务 Apply','业务计算','状态安装','结果返回 / 观察','日志任务准备与排队','Leader 日志持久化','首次发送至 ACK','接纳至提交派发','提交任务准备与排队','提交位置持久化','提交派发至业务 Apply'],
'en':['Admission','Accepted to business Apply','Business computation','State installation','Result delivery / observation','Log task preparation and queue','Leader log persistence','First send to ACK','Accepted to commit dispatch','Commit preparation and queue','Commit position persistence','Commit dispatch to business Apply']}
notes={
1:(
'''请求从调用端出发，进入队列，取出后还要创建处理对象、检查请求、分配索引。H 的四段分别是 6.925、3.334、1.487、40.578 ms。最慢的是取出以后的工作，不是排在队列里的 1.487 ms；后者还包含发布和取出操作，不能全部叫排队。

这次定位到了具体调用：`ReplicaInbox.appendWork` 自身墙钟 38.557 ms；同一线程加载 `ReplicaInboxWork$Appends` 的事件与这里重叠 38.148 ms。创建处理对象第一次触发类加载，而这个类恰好也是本次 Byte Buddy 探针的改写目标。**确认的是这次诊断的类加载位置；普通类加载、探针改写、调度分别占多少仍未知。** 实际分配索引的 `reserve` 自身为 1.113 ms。

J 的发布返回边界以前为 6.088 ms，之后到日志管理器入口为 0.564 ms。它使用 Disruptor 和独立日志/磁盘队列；本版 H 也已经预接纳并自主消费存储。J 没走 H 这个处理对象的首次加载路径，但其第 1 项结束更早，不能把全部差额归因于队列架构。

下一步先对照“空业务、提前加载诊断目标类”和“空业务、不提前加载”，保留无探针对照，验证 38 ms 是否随类初始化移到请求前。此举先验证测量影响，不能当成生产提速。旧 T1 唤醒、T3 组合、T6 锁实验只在原持续负载下成立；没有在本轮重试，也没有排除稳态的队列瓶颈。''',
'''A request enters the queue, is extracted, then creates its handler, passes checks and reserves indexes. H's four intervals are 6.925, 3.334, 1.487 and 40.578 ms. The largest interval is after extraction. Even the 1.487 ms queue interval includes publication and extraction operations.

The new observation identifies `ReplicaInbox.appendWork`: 38.557 ms self wall, overlapping 38.148 ms of same-thread loading of `ReplicaInboxWork$Appends`. Creating the first handler triggers class loading, and that class is an explicit Byte Buddy instrumentation target. **This locates class loading in this diagnostic; ordinary loading, transformation and scheduling shares remain unknown.** Index reservation itself accounts for 1.113 ms self wall.

J spends 6.088 ms before the publication-return boundary and 0.564 ms after it, ending at the log-manager entry. J uses Disruptor plus separate log/disk queues; this H version already has pre-admission and autonomous storage consumption. J avoids this H-specific handler load, but its position 1 ends earlier, so the full gap is not evidence of a queue-architecture disadvantage.

Next compare empty-business runs with and without preloading diagnostic target classes, alongside probe-free controls. Test whether the 38 ms moves before issuance; this first tests measurement effects, not production speed. Historical T1 wakeup, T3 combination and T6 lock experiments apply only to their original sustained-load cases. None was rerun or globally ruled out here.'''),
2:(
'''这里是第 9 项加第 12 项，表示请求接纳后，直到真正开始账户计算。它不是另一份额外耗时。H 为 25.457 ms，J 为 20.381 ms。第 9 项本次 H 略快，差额主要出现在第 12 项。

优化应分别检查发送前准备、复制往返、提交信息落盘、业务解码和执行交接。验证总区间与全程是否下降，不能把成本从 9 挪到 12 就算成功。本轮只有诊断，没有新的生产优化收益；旧报告保留，不跨机器相减。''',
'''This is position 9 plus position 12: acceptance until account computation starts. It is an enclosing span, not extra work. H is 25.457 ms and J 20.381 ms. H is slightly faster in position 9 in trial 1; the excess is mainly in position 12.

Inspect preparation, replication, commit persistence, business decoding and handoff separately. Require both the enclosing span and E2E to improve; moving cost between positions is not a gain. This run changes diagnostics only. Earlier reports remain intact and are not subtracted across runners.'''),
3:(
'''这段不只包含账户算法。H 的 39.345 ms 中，账户入口自身占 35.567 ms；同线程加载 `AccountComputation` 与该段重叠 34.865 ms。进入真正的 `prepare` 后，其自身为 3.772 ms。J 对应入口自身 15.651 ms，类加载重叠 15.328 ms，`prepare` 自身 6.190 ms。

因此不能说“H 的账户算法多算了 17 ms”。本次第 1 条中，更大的差额出现在进入计算方法以前的首次类加载；深探针可能参与放大，两边都有这个影响。H 的其他副本还出现等待类加载锁的事件，但不能把它们并行的时间再加到 Leader 上。

下一步先隔离类加载/探针初始化，再用相同账户输入分析 `prepare` 的分配和 CPU。提前初始化与减少对象分配均 NOT RUN；不能减少业务语义或把预热后的结果冒充冷首笔。''',
'''This span includes more than the account algorithm. Of H's 39.345 ms, the account entry contributes 35.567 ms self wall, overlapping 34.865 ms of same-thread `AccountComputation` loading. Once inside `prepare`, self wall is 3.772 ms. J has 15.651 ms entry self wall, 15.328 ms overlapping class loading and 6.190 ms `prepare` self wall.

It would be wrong to say H's account algorithm performs 17 ms more work. In trial 1, the larger excess precedes entry into the computation method and coincides with first class loading. Deep instrumentation can amplify this in both engines. Other H replicas also show class-loader monitor waits; their parallel time must not be added to the leader's latency.

First isolate class loading / observer initialization, then compare `prepare` allocations and CPU on identical inputs. Pre-initialization and allocation reduction remain NOT RUN. Preserve business semantics and label warmed measurements separately from cold writes.'''),
4:(
'''双方安装同一账户模型的结果，涉及状态、回执和事件历史。第 1 次 H 为 0.053 ms，J 为 2.418 ms；本次不能把这里写成 H 的短板。细分包含 `install`、共享历史策略和回执/事件更新。J 的安装入口、回执添加等更大，但共享类可能被不同副本抢先初始化，不能据一条结果宣布某引擎的内存实现更优。

优先保持现有实现。若独立重复后仍大，再减少不必要复制，验证历史完全一致和内存边界。本轮没有新优化；共享历史策略两边同为 SHARED，不能再次计作新增收益。''',
'''Both install the same account model, receipts and outbox history. Trial 1 is 0.053 ms for H and 2.418 ms for J; this is not an H disadvantage in this sample. Leaves include installation, the shared-history policy, and receipt/event updates. J's entry and receipt additions are larger, but a different replica may initialize shared classes first, so this does not prove a universally superior memory implementation.

Retain the current path first. If repeated isolation confirms excess cost, reduce unnecessary copies while verifying identical history and bounds. No new optimization ran; SHARED history is already enabled on both sides.'''),
5:(
'''业务安装完成后，还要让调用方看见结果。H 的 15.451 ms 分成执行完成标记前 0.051 ms、结果观察 15.400 ms。后者中，`poll` 自身累计 8.824 ms，编码/解码方法另有约 6.280 ms。这里的 `poll` 是多次检查完成状态及取回结果的累计方法时间，不等于一次连续的线程休眠。

J 的 4.483 ms 主要经状态机回调返回，同样包含结果编解码。这是当前比较适配器的交付方式差异，不应宣称所有 HyperRaft 客户端都只能轮询。下一步单独对照完成通知与轮询，以及结果对象直交付与编解码；要求回执、错误、Leader 变更时的归属一致。本轮这些方案 NOT RUN；不能直接删编解码而忽略两边契约。''',
'''After state installation, the caller must observe completion. H's 15.451 ms consists of 0.051 ms to the apply marker and 15.400 ms to observed result. The latter includes 8.824 ms aggregate `poll` self wall and about 6.280 ms across result codec methods. The poll figure sums repeated completion checks and retrieval, not one continuous sleep.

J's 4.483 ms uses a state-machine callback and also contains result codecs. This is a difference in the current benchmark adapters, not proof that all HyperRaft clients require polling. Independently test notifications versus polling and direct result delivery versus codecs, preserving receipts, errors and leadership-change ownership. These changes are NOT RUN; codec removal must preserve matched contracts.'''),
6:(
'''名字虽然有“排队”，但区间从接纳开始，到存储线程开始工作才结束，也包含构建任务。H 为 6.434 ms，J 为 3.361 ms。H 投影到协议线程后，登记复制工作 2.387 ms、存储/复制准备的其余工作 2.044 ms、构建存储任务 1.172 ms；J 主要是日志管理器中的索引、内存登记和磁盘任务发布 3.087 ms。

这些是指定线程上的方法墙钟。生产者的入队方法尚未返回时，消费者就可能开始存储，所以不能把整个入队调用也算成消费者的排队。实际入队入口/返回分界另列在下表。下一步只在关联分界确认后优化任务构造、首次初始化或通知；预接纳/自主消费已在当前代码中，不应再用旧单槽模型解释本次。没有新增调度实验。''',
'''Despite the queue label, this interval starts at acceptance and includes task construction before storage begins. H is 6.434 ms and J 3.361 ms. Projected onto H's owner thread, replication registration is 2.387 ms, remaining preparation 2.044 ms and append-task construction 1.172 ms. J mainly spends 3.087 ms in log-manager indexing, memory registration and disk publication.

These are method wall times on the named thread. The consumer may start while the producer's enqueue call is still returning, so that call is not all consumer queue wait. Actual enqueue entry/return boundaries are listed separately below. Optimize construction, cold initialization or signaling only after correlating these boundaries. Pre-admission and autonomous consumption already exist; the old single-slot explanation does not describe this code. No new scheduling experiment ran.'''),
7:(
'''H 从日志存储开始到持久化完成为 4.346 ms；其中文件 force 调用自身共 1.706 ms，文件打开/替换/关闭等未进一步拆分的工作 1.493 ms，日志段其余工作 0.806 ms。另一个既有探针按数据、元数据和目录标识 force，见下表；两个探针包围边界略有差别，不把其差值当磁盘成本。

J 的 1.727 ms 中，RocksDB 写调用 1.070 ms，组装 WriteBatch 0.549 ms。RocksDB 的 native 内部没有拆成每次物理写与 fsync，不能声称它只写一次盘。H 的路径会持久化日志及元数据，文件操作较多；当前数据解释具体调用耗时，尚不能证明每项跨引擎差额都来自磁盘设备。

可单独验证元数据更新合并、对象/文件准备减少和系统调用拆分；必须保持成功回执后的恢复承诺。删除 force 未尝试，也不作为可直接采用的优化。''',
'''H's log persistence span is 4.346 ms: 1.706 ms of force-call self wall, 1.493 ms of remaining file open/replace/close work, and 0.806 ms of remaining segment work. Existing probes separately label data, metadata and directory force below. Probe boundaries differ slightly; their difference is not disk cost.

J's 1.727 ms includes 1.070 ms in RocksDB write and 0.549 ms building WriteBatch. RocksDB native internals are not decomposed into physical writes and fsyncs; this does not prove one disk write. H persists both logs and metadata, involving more file operations. Measured calls explain local costs, not an exclusive device-level cross-engine cause.

Independently test metadata coalescing, reduced object/file preparation and syscall-level subdivision while retaining acknowledged-write recovery. Removing force was not tested and is not an immediately adoptable optimization.'''),
8:(
'''第 1 次 H 为 9.351 ms，J 为 8.869 ms。H 可以沿实际返回 ACK 的副本拆成：发送至接收 2.432、接收至存储 0.439、持久化 4.235、存储结束至 ACK 0.228、返回至 Leader 确认 2.017 ms。4.235 ms 中 force 调用 1.972 ms，文件替换等其余工作 1.215 ms。

网络图标表示走过传输路径，2.432 / 2.017 ms 还包含消息处理和线程调度，不是纯网卡或链路时间。J 的两个 Follower 存储可分别测量，但当前 ACK 未与对端唯一关联；不能任选较快副本拼成 J 的关键路径。其内部网络分段明确为 UNKNOWN。

H 可先针对返回消息入队、消费以及文件调用做独立对照；J 下一步需要补 RPC 身份、接收和 ACK 发送边界。网络替换、磁盘方案均 NOT RUN。三个样本都可查看，不能把第 1 次的微小差额当稳态网络结论。''',
'''Trial 1 is 9.351 ms for H and 8.869 ms for J. H's ACK-linked follower path is: send-to-receive 2.432, receive-to-storage 0.439, persistence 4.235, persistence-to-ACK 0.228, and return-to-leader-consumption 2.017 ms. Within follower persistence, force calls contribute 1.972 ms self wall and remaining file replacement work 1.215 ms.

The network icon denotes transport participation. The 2.432 / 2.017 ms spans also contain message processing and scheduling, not pure NIC/link time. Both J follower storage paths are observed, but the ACK is not uniquely associated with a peer. Selecting the faster follower would fabricate J's critical path; its network subsegments remain UNKNOWN.

Independently test H response enqueue/consumption and file operations. J needs RPC identity plus receive and ACK-send boundaries. Transport and disk changes are NOT RUN. All trials remain visible; the first sample's small gap is not a steady-state network conclusion.'''),
9:(
'''这里有严格先后顺序：接纳 → 首次发送 → 收到 ACK → 派发提交。第 8 项就是中间那段，不再额外加一次。H 的三段为 7.150 / 9.351 / 0.219 ms；J 为 8.199 / 8.869 / 0.054 ms。因此第 1 次 H 的整个第 9 项反而少 0.402 ms，不能预设它仍是本轮最大的差额。

H 的发送前工作主要落在准备复制、构造存储任务等当前请求的调用里。J 则会切换到复制线程；图中接纳线程未覆盖的 4.965 ms 不等于它空等了 4.965 ms。完整调用表保留了另一线程上的 `Replicator.sendEntries`，但整次方法跨过首次发送边界，不能把整次方法再加进 9.1。

接下来优先核对这些准备工作的冷初始化影响，再验证重复构建/重复调度是否可减少；ACK 后 0.219 ms 可以优化，但不能期待消掉几十毫秒。所有建议 NOT RUN；当前单请求已经排除“上一笔业务仍未完成”，没有排除后台协议/JVM 工作。''',
'''The sequence is acceptance → first send → ACK → commit dispatch. Position 8 is the middle interval, not an additional cost. H is 7.150 / 9.351 / 0.219 ms; J is 8.199 / 8.869 / 0.054 ms. H's full position 9 is 0.402 ms lower in trial 1, so it must not be assumed to remain the largest disadvantage.

H's pre-send work largely consists of this request's replication preparation and storage-task construction. J switches to a replicator thread. The 4.965 ms not covered by admission-thread methods is not proof of idle waiting: `Replicator.sendEntries` on another thread is retained in the complete-call table. Its full call crosses the first-send boundary and cannot be added wholesale to 9.1.

Check cold initialization before reducing repeated construction or scheduling. The 0.219 ms after ACK is a possible target, but eliminating it cannot save tens of milliseconds. Proposals remain NOT RUN. A single first business write excludes an unfinished previous business request, not background protocol/JVM work.'''),
10:(
'''H 提交任务从准备到存储开始为 0.455 ms，方法外未覆盖部分 0.335 ms。这部分包含任务交接，尚未进一步区分消费者被唤醒和操作系统运行它的时刻。J 没有同一份独立提交位置持久化任务，记 N/A 而不是 0 ms，也不能把 J 的整个 Apply 队列塞进这里比较。

若之后负载下它变大，再验证有界通知合并和消费者调度；保持有序提交及跨 Group 公平。旧调度实验不能独占解释此处，本轮新方案 NOT RUN。''',
'''H spends 0.455 ms from commit-task preparation to storage start, including 0.335 ms outside observed methods. Handoff is involved, but wakeup and OS scheduling are not separately measured. J has no equivalent independent commit-position storage task: N/A, not zero. Its whole Apply queue must not be assigned to this slot.

If this grows under load, test bounded notification coalescing and consumer scheduling while retaining commit order and cross-group fairness. Historical scheduling experiments do not exclusively explain this interval; new proposals are NOT RUN.'''),
11:(
'''H 在多数派确认后还把提交位置记录到磁盘，本次 2.138 ms；force 方法自身 1.157 ms，文件替换等其余工作 0.833 ms，写入方法 0.116 ms。J 在当前实现里推进内存提交位置并交给状态机，没有 H 对应的独立提交文件路径。

这是代码和本次轨迹共同确认的额外串行依赖。要改它，应评审提交位置是否能与其他持久化合并、恢复如何推导边界；必须验证崩溃恢复与成功回执。不能只为了对齐 J 的图删除这道持久化。改动 NOT RUN，未宣称能无条件省掉整段。''',
'''After quorum confirmation, H persists the commit position: 2.138 ms here, including 1.157 ms force-call self wall, 0.833 ms remaining file replacement and 0.116 ms write calls. J advances its in-memory commit position and dispatches to the FSM without H's separate commit-file path.

Source and trace confirm this additional serial dependency. Changing it requires reviewing coalesced persistence or recovery-derived boundaries, then validating crash recovery and acknowledged success. Do not remove persistence merely to resemble J's diagram. Changes are NOT RUN; the whole interval is not an unconditional saving.'''),
12:(
'''H 的 8.737 ms 分成：提交任务准备/交接 0.455、提交落盘 2.138、协议线程确认 0.163、确认后到业务计算 5.982 ms。前两段就是第 10、11 项。J 总计 3.259 ms，没有 H 那条独立提交文件写入。

过去把末段叫“Apply 派发等待”太笼统：H 的 5.982 ms 中，解码入口及读取请求字段已占 4.716 ms，方法外未知部分 1.258 ms；不能把这 5.982 ms 全叫等线程。J 同一区间内的解码相关自身约 1.383 ms，状态机推进自身 1.339 ms，未覆盖部分 0.529 ms。两边都包括准备执行所需的实际工作。

下一步分开对照提交元数据设计、业务解码首次初始化与真实线程交接。若只优化唤醒，应看未覆盖交接区间是否下降，不能把已经在执行的解码当成可唤醒消除的等待。全部候选 NOT RUN；按索引顺序 Apply 与提交/回执语义必须保持。''',
'''H's 8.737 ms comprises commit preparation/handoff 0.455, commit persistence 2.138, owner acknowledgement 0.163, and acknowledgement-to-business-computation 5.982 ms. The first two are positions 10 and 11. J totals 3.259 ms and lacks H's separate commit-file write.

Calling the final interval only Apply dispatch wait was too broad. Of H's 5.982 ms, decoding and request-field reading already account for 4.716 ms; 1.258 ms is outside observed methods. This is not 5.982 ms simply waiting for a thread. J includes about 1.383 ms codec self wall, 1.339 ms FSM progression and 0.529 ms unobserved time. Both perform actual execution preparation.

Independently test commit metadata design, decoder cold initialization and real handoff. A wakeup change should reduce the relevant handoff interval; it cannot remove decoding already executing. Candidates are NOT RUN. Retain index-ordered Apply and commit/receipt semantics.''')}

def ms(n):return 'N/A' if n is None else f'{n/1e6:.3f}'
def parentrow(i):
 h,j=H['stages'].get(keys[i]),J['stages'].get(keys[i]);gap='N/A' if j is None else f'{(h-j)/1e6:+.3f} / {(h-j)/j*100:+.2f}%'
 return f'| {i+1} | {ms(h)} | {ms(j)} | {gap} |'
def trialrows(profile):
 return [f'| {trial} | '+ ' | '.join(ms(next(s for s in summary['samples'] if s['profile']==profile and s['trial']==trial and s['engine']==e)['e2eNanos']) for e in ('HYPERRAFT','JRAFT'))+' |' for trial in range(1,4)]
extra=json.loads((root/'extra-details.json').read_text())[0]
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN'; ix=not zh
 out=['# '+('普通写入：保留 1～12，向下拆到方法与操作' if zh else 'Normal writes: stable positions 1–12 with method and operation leaves'),'',
  '**'+('本轮是更细的诊断，不是新一轮生产提速。** 旧报告全部保留。真实无探针首笔仍是 H 慢；深诊断把第 1、3、12 项中混在“等待”里的具体工作拆了出来，也测到了明显的探针影响。' if zh else 'This is deeper diagnosis, not a production speedup.** All earlier reports remain intact. H is still slower in probe-free first writes. Deep diagnostics expose work previously grouped as waiting in positions 1, 3 and 12, and substantial observer effects.'),'',
  ('测量：2026-11-08 UTC；[Actions 42459935949](https://github.com/smartscity/HyperRaft/actions/runs/42459935949)，源码 `e1c5c8b7f5d69e4fcc61cb6f75dfe3c8f4284a2a`。本报告后续只增加离线图表；生产源文件与完整门禁 `c3dd7f1` 一致。' if zh else 'Measured 2026-11-08 UTC in [Actions 42459935949](https://github.com/smartscity/HyperRaft/actions/runs/42459935949), source `e1c5c8b7f5d69e4fcc61cb6f75dfe3c8f4284a2a`. Subsequent report work adds offline artifacts only; production sources match full-gate source `c3dd7f1`.'),'',
  '## '+('总：先看全程，再看资源位置' if zh else 'Overview: E2E first, then core positions'),'',
  ('每次新 JVM、三个副本、一个 Group、空业务历史，只发一条普通写入；无业务预热。不是连续发三条，而是三个独立试验。H/J 请求窗口同为 1，批次上限 32 条 / 48 KiB，SHARED 账户历史。JRaft 1.4.1：sync/syncMeta/pipeline 开启、Disruptor 4096。H 使用 Aeron，J 使用 native TCP；都在同一 hosted 机器/JVM 内。客户端从嵌入式入口调用，不含客户端网络 RPC。' if zh else 'Each fresh JVM contains three replicas, one group, empty business history and one normal write, with no business warmup. Three trials are independent fleets, not three consecutive requests. H/J request windows are 1, batch caps 32 entries / 48 KiB, account history SHARED. JRaft 1.4.1 uses sync/syncMeta/pipeline and Disruptor capacity 4096. H uses Aeron and J native TCP, on one hosted machine/JVM. Embedded client ingress excludes client network RPC.'),'',
  '### '+('无探针全程：用于看真实首笔表现' if zh else 'Probe-free E2E: first-write behavior'),'',
  '| '+('独立次序' if zh else 'Trial')+' | HyperRaft ms | JRaft ms |','|---:|---:|---:|',*trialrows('probe-free'),'',
  ('P99 / P99.9 / 吞吐容量：N/A。只有三次冷首笔，不能给稳态或尾延迟结论。' if zh else 'P99 / P99.9 / throughput capacity: N/A. Three cold first writes do not establish steady-state or tail behavior.'),'',
  '### '+('深诊断全程：用于定位，不能冒充无探针性能' if zh else 'Deep diagnostic E2E: localization, not uninstrumented performance'),'',
  '| '+('独立次序' if zh else 'Trial')+' | HyperRaft ms | JRaft ms |','|---:|---:|---:|',*trialrows('diagnostic'),'',
  ('诊断第 1 次是 132.629 / 55.851 ms；对应无探针独立样本为 40.426 / 18.138 ms。两组不是同一请求，不能逐段相减得到精确探针成本，但诊断明显改变了首笔表现。以下图固定展示第 1 次，不挑最好看的一次。探针自身也会触发改写、类加载与 CPU 竞争；因此没有“本轮优化收益”。' if zh else 'Diagnostic trial 1 is 132.629 / 55.851 ms; independent probe-free trial 1 is 40.426 / 18.138 ms. These are different requests, so subtraction cannot yield exact per-stage observer cost. Deep observation clearly changes first-write behavior. All diagrams consistently show trial 1. Instrumentation can trigger transformation, loading and CPU competition; no production optimization gain is claimed.'),'',
  f'![legend](legend.{lang}.svg)','',f'![overview](overview.{lang}.svg)','',f'![timeline](timeline.{lang}.svg)','',
  ('图标表示这一步涉及什么：磁盘图标不表示整段都是硬盘服务，网络图标不表示整段都是链路传输。锁 / JVM 只有关联事件才单独展示；未知时间不涂成 GC。各资源行可能重叠，不能相加。' if zh else 'Icons identify participating work: disk does not mean all time is device service, and network does not mean all time is link transit. Lock/JVM evidence requires aligned events; unknown time is not colored as GC. Resource rows overlap and must not be summed.'),'',
  '```mermaid', (root/f'flow.{lang}.mmd').read_text().rstrip(),'```','',
  '**'+('编号保持不变：** 全程 = 1 → 9 → 12 → 3 → 4 → 5；2 = 9 + 12；9 包含 8，6/7 是可能并行的存储视图；12 包含 10/11。' if zh else 'Stable numbering:** E2E = 1 → 9 → 12 → 3 → 4 → 5; 2 = 9 + 12; 9 includes 8 while 6/7 are potentially parallel storage views; 12 includes 10/11.'),'',
  '## '+('分：十二个父步骤及其子步骤' if zh else 'Detail: all twelve parent positions'),'',
  ('“自身墙钟”是方法起止时间扣除已测子方法，不是纯 CPU；还可能包含未测函数、类加载、等待和探针。跨线程区间按指定线程投影，不能因此断定该线程工作全在关键路径上。两列独立分解，同名子编号不保证边界相同。图展示最大的六个叶子，其余完整列于[原子明细](leaf-index.zh-CN.md)；[完整调用表](complete-calls.tsv)另列 inclusive/self/CPU。方法之外的空白保留为 UNKNOWN，尚未拆到 native/syscall 或 CPU 指令。' if zh else 'Self wall subtracts observed child methods from an invocation; it is not pure CPU and may include unobserved calls, loading, waits and observer cost. Cross-thread spans are projected onto the named thread, not proof that all its work determines the critical path. Columns decompose independently; equal child IDs do not guarantee matched boundaries. Charts show the six largest leaves; the [complete leaf index](leaf-index.en.md) and [complete call table](complete-calls.tsv) retain all methods and inclusive/self/CPU values. Unobserved residue stays UNKNOWN. Native/syscall and instruction-level decomposition is not complete.'),'']
 for i in range(12):
  pos=i+1
  out += [f'### {pos}. {names[lang][i]}','', '| # | H ms | J ms | '+('差额 / 相对差额' if zh else 'Gap / relative gap')+' |','|---:|---:|---:|---:|',parentrow(i),'',notes[pos][ix],'']
  if pos!=2:out += [f'![{pos}](leaves-{pos}.{lang}.svg)','']
  if pos==6:
   out += ['| '+('实际分界' if zh else 'Actual boundary')+' | H ms |','|---|---:|']
   labels=[('接纳至实际入队入口','Acceptance to actual enqueue entry'),('入队入口至返回或 I/O 开始（较早者）','Enqueue entry to return or I/O start, whichever is earlier'),('入队返回后至 I/O 开始','Enqueue return to I/O start')]
   for lab,(_,v) in zip(labels,extra['stage6'].items()):out.append(f'| {lab[ix]} | {ms(v)} |')
   out += ['',('入队返回与 I/O 已重叠：' if zh else 'Enqueue return overlaps I/O: ')+str(extra['enqueueReturnOverlapsIo']), '']
  if pos==7:
   out += ['| force | H ms |','|---|---:|']+[f'| {k} | {ms(v)} |' for k,v in H['leaderStorage']['forceNanos'].items()]+['']
  if pos==8:
   out += ['| '+('引擎 / 对端' if zh else 'Engine / follower')+' | '+('存储调用 ms（并行旁路，不相加）' if zh else 'Storage call ms (parallel, not additive)')+' |','|---|---:|']
   for engine,s in pair.items():
    for peer,v in s['followers'].items():out.append(f'| {engine} {peer} | {ms(v["duration"])} |')
   out.append('')
 out += ['## '+('完整样本：每项都保留三次' if zh else 'All three diagnostic trials per position'),'',
  '| # | H 1 / 2 / 3 ms | J 1 / 2 / 3 ms |','|---:|---|---|']
 for i,key in enumerate(keys):
  cells=[' / '.join(ms(next(s for s in summary['samples'] if s['profile']=='diagnostic' and s['trial']==t and s['engine']==e)['stages'].get(key)) for t in (1,2,3)) for e in ('HYPERRAFT','JRAFT')]
  out.append(f'| {i+1} | '+' | '.join(cells)+' |')
 out += ['', '## '+('归因证据：方法时间、CPU、JVM 不混加' if zh else 'Attribution evidence: method wall, CPU and JVM are not additive'),'',
  '| '+('引擎 / 方法' if zh else 'Engine / method')+' | inclusive ms | self ms | CPU ms |','|---|---:|---:|---:|']
 for engine,s in pair.items():
  allowed={r['thread'] for r in s['atomic']['regions'] if r['id'] in ('1.1','1.2','1.4','3.1','7.1','12.1','12.4')}
  for c in sorted([c for c in s['atomic']['calls'] if c['thread'] in allowed],key=lambda c:-c['selfNanos'])[:5]:
   out.append(f'| {engine} `{c["method"].split(".")[-2]+"."+c["method"].split(".")[-1]}` | {ms(c["inclusiveNanos"])} | {ms(c["selfNanos"])} | {ms(c["cpuNanos"]) if c["cpuNanos"]>=0 else "UNKNOWN"} |')
 out += ['',('CPU 属于整次方法调用，可能跨父步骤；不能当成该父步骤的独占 CPU，也不能用 wall−CPU 直接写成 GC/调度。JVM 事件以同 JVM 的时钟偏移对齐；第 1 次 H/J 的偏移离散 P95 为 0.059 / 0.140 μs，不代表端到端时间精度保证。背景编译、空闲线程的 park 不算请求等待。' if zh else 'CPU belongs to the complete invocation, which may cross parent positions. It is not exclusive CPU for a position, and wall-minus-CPU is not automatically GC/scheduling. JVM events use a same-JVM clock offset; trial-1 offset-deviation P95 is 0.059 / 0.140 microseconds for H/J, not a global accuracy guarantee. Background compilation and idle-thread parks are not request waits.'),'',
  '| '+('次序 / 引擎' if zh else 'Trial / engine')+' | '+('目标类' if zh else 'Class')+' | '+('主路径同线程类加载重叠 ms' if zh else 'Same-thread main-path class-load overlap ms')+' |','|---|---|---:|']
 for s in summary['samples']:
  if s['profile']!='diagnostic':continue
  r=next(r for r in s['atomic']['regions'] if r['id']=='3.1')
  es=[e for e in s['atomic']['jvmOverlaps'] if e['thread']==r['thread'] and (e.get('loadedClass') or '').endswith('AccountComputation')]
  for e in es:out.append(f'| {s["trial"]} / {s["engine"]} | AccountComputation | {ms(min(e["end"],r["end"])-max(e["begin"],r["begin"]))} |')
 out += ['', '## '+('下一步顺序与已尝试范围' if zh else 'Next priorities and experiment scope'),'',
  ('''1. **先控制测量影响。** 不写业务，只提前加载诊断目标类；与不加载、无探针独立对照。验证类加载是否移出第 1/3 项，仍保留原始冷首笔。
2. **拆第 5 / 12 项适配器工作。** 单独验证结果通知、请求/结果编解码初始化，禁止把正在执行的方法都称为线程排队。
3. **再评审第 7 / 11 项存储。** 已看到文件调用和独立提交持久化，先做 syscall/恢复语义分析，再谈合并，不能删 durability。
4. **补齐第 8 项跨引擎身份关联。** 尤其 J ACK 对端与 RPC 接收/发送；未知网络段保持未知。

以上候选均 **NOT RUN**。本轮新增的是可复核诊断能力，没有实施生产优化。已有预接纳、自主存储消费、COMMIT_ONLY 保留；旧 T1/T3/T6 的收益/退步不被新冷首笔覆盖或改写。历史报告：[单请求](../2026-11-08-single-write/final-report.zh-CN.md)、[自主消费](../2026-11-07-autonomous-storage/final-report.zh-CN.md)、[原总分报告](../2026-11-07-current-overview/final-report.zh-CN.md)。无探针 H 本轮 40.426～82.472 ms，旧单请求 39.235～49.213 ms；运行不同、无生产变更，不能称为本次代码退步。''' if zh else '''1. **Control observer effects first.** Load diagnostic target classes without business writes; compare with no preload and probe-free independent controls. Test whether class loading moves out of positions 1/3 while retaining the original cold-first-write profile.
2. **Isolate adapter work in 5 / 12.** Test result notification and request/result codec initialization separately. Executing methods are not all queue waits.
3. **Review storage in 7 / 11.** File-call and independent commit-persistence costs are observed; examine syscalls and recovery semantics before coalescing. Do not remove durability.
4. **Complete cross-engine identity in 8.** Especially J ACK peer and RPC receive/send boundaries; keep unknown network intervals explicit.

All candidates are **NOT RUN**. This run adds auditable diagnostics, not production optimization. Existing pre-admission, autonomous storage and COMMIT_ONLY remain. Historical T1/T3/T6 gains/regressions are not overwritten by cold writes. Preserved reports: [single write](../2026-11-08-single-write/final-report.en.md), [autonomous storage](../2026-11-07-autonomous-storage/final-report.en.md), [overview](../2026-11-07-current-overview/final-report.en.md). Current probe-free H is 40.426–82.472 ms versus 39.235–49.213 ms previously. Different runs with unchanged production do not establish a code regression.'''),'',
  '## '+('验证与复现' if zh else 'Validation and reproduction'),'',
  ('Actions 新跑 5 个 Java 测试（含 H/J 各一个真实三副本用例）、130 个 Python 测试、distribution build；全部通过，0 失败、0 跳过。12/12 独立请求成功，6/6 诊断父子区间闭合，计时矩阵 132.206 秒，无重试。完整生产门禁继承成功 run 42446672268，工作流核对源码一致；没有把继承的 785 个测试冒充本轮重跑。原始 ZIP SHA-256、manifest 和本地独立重算与 Actions summary 完全一致。' if zh else 'Actions freshly ran 5 Java tests (including one real three-replica fixture per engine), 130 Python tests and the distribution build: all passed, zero failures/skips. All 12 requests succeeded and all 6 diagnostic hierarchies closed. The timed matrix took 132.206 seconds without retries. Full production gates are inherited from successful run 42446672268 after source equality checks; its 785 tests were not rerun here. ZIP SHA-256, raw manifest and independent local reduction match the Actions summary.'),'',
  '[Evidence / validation](../../evidence/2026-11-08-atomic-write/validation.json) · [Raw manifest](../../evidence/2026-11-08-atomic-write/manifest.json) · [Receipt](../../evidence/2026-11-08-atomic-write/receipt.json) · [Full summary](single-summary.json) · [Source map](source-map.md) · [Artifact](https://github.com/smartscity/HyperRaft/actions/runs/42459935949/artifacts/13609600595)','',
  ('原始 artifact 38,681,181 字节；SHA-256 `4eb612720af7a87d372e29c57f577405cae7b8048463ede7143429f3e36ce834`。每个探针、线程 ID、原始时间戳在下载包中；本地保存摘要与校验材料。' if zh else 'Raw artifact: 38,681,181 bytes; SHA-256 `4eb612720af7a87d372e29c57f577405cae7b8048463ede7143429f3e36ce834`. The archive retains probes, thread IDs and raw timestamps; summaries and verification are retained locally.'),'',
  '```bash','./gradlew -PincludeBenchmark=true :hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist',
  'python3 -B scripts/benchmark/normal_single_write.py validate \\','  --output <artifact>/measurement --report <new-output-directory>',
  'python3 -B scripts/benchmark/normal_single_write.py run --atomic \\','  --output <new-raw-directory> --data-root <new-data-directory> --report <new-report-directory>','```','',
  ('run 命令会新做有界计时，要求干净源码、Java 21 和已构建 distribution；validate 只重算已有数据。普通无探针单例可直接使用 distribution 的 Java classpath 运行 `io.hyperraft.benchmark.NormalSingleWriteCase HYPERRAFT <output> <data>`，完整实参以 receipt 为准。此报告不授权新的自动重复、合并或发布。' if zh else 'run performs a new bounded measurement and requires clean source, Java 21 and a built distribution; validate only reduces existing data. A probe-free case can directly run `io.hyperraft.benchmark.NormalSingleWriteCase HYPERRAFT <output> <data>` using the distribution classpath; the receipt retains exact JVM arguments. This report grants no automatic repeat, merge or release.'),'',
  ('设计与方法：[诊断设计](../../../engineering/Normal-Write-Atomic-Diagnostics-2026-11-08.md)、[报告契约](../../../engineering/Performance-Report-Contract.md)。探针属于 Benchmark 的 Observer/Interceptor，生产协议状态、队列容量、线程池、持久化和回执语义均未改变。剩余局限：冷态和探针影响、单机传输、J ACK 关联缺失、native/syscall 内部及未知间隙；本报告不宣称已穷尽所有根因。' if zh else 'Design and method: [diagnostic design](../../../engineering/Normal-Write-Atomic-Diagnostics-2026-11-08.md), [report contract](../../../engineering/Performance-Report-Contract.md). Benchmark-owned Observer/Interceptor state leaves production protocol state, bounds, pools, durability and receipts unchanged. Remaining limits: cold/observer effects, same-host transport, missing J ACK identity, native/syscall internals and unobserved gaps. This report does not claim exhaustive root-cause attribution.'),'']
 (root/f'final-report.{lang}.md').write_text('\n'.join(out).rstrip()+'\n')
