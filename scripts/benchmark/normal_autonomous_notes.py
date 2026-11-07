"""Readable, evidence-qualified bilingual explanations for all twelve positions."""
NOTES = [
(
'''**在等什么。** 从进入入口队列到协议线程预留索引、绑定请求。入口仍使用有界 Disruptor；它负责收集请求，不负责磁盘消费。

**这次真正改变了什么。** 旧版允许提前预留，但下一批实际写入仍等协议线程收取上一批结果。新版把不可变存储命令交给独立的有界队列；共享存储线程连续取出、合批、写入，不再逐批等协议线程。只要还有条数和字节容量额度，协议线程可以继续接纳。完成但尚未收取的请求仍占容量额度，防止回执积压无限增长。

**JRaft 的对应处理。** 它也把接纳和落盘分开：入口消费者把批次交给日志管理器，后者登记内存日志并发布到磁盘队列，磁盘消费者自己推进。两者现在具有这个共同结构，但线程调度、容量额度释放、实际批次和计时终点仍不同：JRaft 第 1 项在进入日志管理器结束，HyperRaft 包含预留与绑定。

**怎样判定和继续优化。** 先看本项是否下降，再看同请求 1+9 和无探针全程，防止只是把等待搬到第 6 项。WIDE 检查单纯扩容的效果；它没有自主消费。若本项仍高，继续关联入口驻留、容量额度耗尽和 协议线程消费时刻，分别试验调度与容量额度回收。历史 T1 单独唤醒曾使批次缩小，不能把“更频繁唤醒”直接当成有效方案。''',
'''**What waits.** Ingress publication to owner-side index reservation and request binding. The bounded ingress Disruptor collects requests; it does not consume disk work.

**What changed.** The previous implementation reserved ahead but required owner collection before dispatching the next write. Immutable commands now enter a separate bounded queue. A shared storage worker consumes, coalesces and persists consecutive commands without per-batch owner collection. Admission can continue with entry/byte credits. Completed, uncollected receipts retain credits to bound backlog.

**JRaft’s corresponding path.** Its ingress consumer also hands batches to a log manager, which registers memory logs and publishes disk events; the disk consumer advances independently. That structure is now shared, but scheduling, credit release, realized batches and timing endpoints differ. JRaft position 1 ends at log-manager entry; HyperRaft includes reservation and binding.

**Decision and next experiment.** Compare this span, same-request 1+9 and probe-free E2E to detect waiting moved into position 6. WIDE tests capacity alone and has no autonomous consumption. Remaining delays need correlated ingress residence, exhausted credits and owner-consumption timestamps. Historical T1 wakeups shrank batches; more wakeups are not an established improvement.'''
),(
'''**在等什么。** 接纳完成到业务计算开始，包含复制、提交和业务派发，是第 9+12 项的总区间。它不是某个线程或设备的独占耗时。

**如何归因。** JRaft 把持久化票数汇总后通知状态机；HyperRaft 还要持久化提交位置。新版存储队列能省掉逐批交接，但不能省掉多数派和提交语义。若本项下降，结合 9、12 判断收益来自哪段；若 1 下降而 2 上升，先检查等待迁移。WIDE 只能排查容量影响。下一步分别验证复制可发送时机、提交排队和 Apply 调度，不能把这个总区间另加到各子项。''',
'''**What waits.** Admission completion to business start: positions 9+12, including replication, commit and execution dispatch. This is not exclusive CPU or device time.

**Cause and action.** JRaft aggregates persistence ballots and notifies its state machine; HyperRaft also persists commit metadata. Autonomous consumption removes per-batch handoffs, not quorum or commit semantics. Use positions 9 and 12 to locate changes. A lower position 1 with a higher position 2 can mean displaced waiting. WIDE controls capacity only. Separately test replication eligibility, commit queueing and Apply scheduling; never add this parent span to its children.'''
),(
'''**执行什么。** 本项是账户业务计算，主要访问内存状态。两边使用同一业务负载，但批次、缓存状态和前序调度不同，因此短区间仍会受 JVM 抢占或 GC 放大。

**证据和改进。** 本轮没有更改账户算法，本项变化不能独归于存储队列。JRaft 使用自己的状态机消费路径；要解释差额，需要把实际计算、日志取值和调度边界对齐。只有出现可重复的 CPU/分配证据才优化账户热点；本轮没有实施或排除业务算法优化。''',
'''**What executes.** Account computation, primarily in-memory state access. The business workload is shared, but batching, cache state and preceding scheduling differ. JVM preemption or GC can inflate short spans.

**Evidence and action.** No account algorithm changed, so changes here cannot be attributed exclusively to the storage queue. JRaft uses its own state-machine consumer. Align computation, log retrieval and scheduling boundaries before attributing a gap. Optimize business hotspots only with repeatable CPU/allocation evidence; no business-algorithm alternative was tested or ruled out here.'''
),(
'''**执行什么。** 不可变业务状态安装，即把计算得到的新状态安装为可见状态；不代表结果已到客户端。

**为什么有差额。** 这通常是很短的内存操作，线程抢占、对象分配和缓存状态都可能影响观察值。两边使用同一账户状态模型，本轮未改变安装算法，不能把差额独归存储队列。先检查第 3、4、5 项的边界，再用请求关联的分配和调度证据定位。状态安装优化尚未独立试验。''',
'''**What executes.** Immutable business-state installation: publishing the newly computed state, not client delivery.

**Why a gap may remain.** This is normally a short memory operation; preemption, allocations and cache state can affect observations. Both engines use the shared account state model, and its installation algorithm did not change. The gap cannot be attributed exclusively to the storage queue. Check boundaries across positions 3, 4 and 5, then correlate allocation and scheduling evidence per request. State-installation optimization has not been isolated here.'''
),(
'''**在等什么。** 服务端结果完成后，到驱动观察到结果。这是适配器、Future/回调和客户端调度路径，不能统称网络耗时；本轮三副本与驱动在同 JVM。

**JRaft 的区别。** JRaft 的回调交付路径与 HyperRaft 的客户端完成路径不同。即使本项更低，也不能据此宣称 Raft 复制网络更快。存储自主消费没有直接改这里。若仍是主要差额，拆开结果发布、客户端消费与驱动唤醒，在同一交付接口下验证；不能通过提前返回成功换取数字改善。''',
'''**What waits.** Server result completion to driver observation: adapters, futures/callbacks and client scheduling. This is not purely network latency; driver and replicas share one JVM.

**JRaft difference.** Its callback delivery differs from HyperRaft client completion. A smaller span does not prove faster Raft networking. Autonomous storage did not directly change this path. Split result publication, client consumption and driver wakeup under a common delivery interface if this remains material. Earlier success semantics are not an acceptable optimization.'''
),(
'''**在等什么。** 预留索引到日志 I/O 开始。旧版包含等协议线程逐批派发；新版主要可以在已提交的存储命令队列里等前序任务。

**本轮如何拆清楚。** 下表把 RESERVED→SUBMITTED 与 SUBMITTED→IO_BEGIN 分开。前段缩短、后段增长，说明等待位置改变；是否提速要看二者总和、1+9 与全程。后段还包含前序 I/O、存储消费者合批与共享线程调度，不能全叫线程池排队。

**JRaft 怎样合批。** 其磁盘消费者也独立批处理，并可把多个入口事件合为实际落盘批次。新版已加入同类消费端合批，但现有条数/字节上限和提交任务会限制合并。WIDE 排查扩容；下一步按实际批次、前序命令类型和 I/O 起止分开验证，不以无限放大队列掩盖等待。''',
'''**What waits.** Index reservation to append I/O start. Older controls wait for owner-driven dispatch; the candidate can wait inside its already-submitted command queue.

**How to distinguish it.** The partition table separates RESERVED→SUBMITTED and SUBMITTED→IO_BEGIN. A shorter first part and longer second part can simply relocate waiting. Judge their total, 1+9 and E2E. The second part includes preceding I/O, consumer batching and shared-worker scheduling, not exclusively executor queueing.

**JRaft difference and action.** Its independent disk consumer can coalesce multiple ingress events. The candidate now does likewise, bounded by existing entry/byte limits and intervening commit commands. WIDE controls capacity. Correlate realized batches, preceding command types and I/O intervals; unbounded queues would only hide pressure.'''
),(
'''**执行什么。** 从日志 I/O 开始到 append 完成标记，含存储编码、写入和同步，以及期间线程被抢占的时间；不是纯设备服务时间。

**已确认的路径差异。** HyperRaft 先同步日志段数据，再写并同步元数据临时文件，原子替换元数据文件后还要同步目录。JRaft 在这里执行同步的 RocksDB WriteBatch。双方做的持久化动作并不相同；把队列改为自主消费不会自动减少这些动作。上述顺序由源码确认，但本轮没有分别测出数据、元数据、目录同步各自占了多少差额。

**批次不能靠猜。** JRaft 磁盘消费者可合并多个入口批次，HyperRaft 物理 append 仍限 32 条。实际谁的批次更大要看下方两边的实测批次表；不能仅据合批结构就认定 JRaft 一定更大。同步开关相同也不代表 force 次数相同。

**怎样更优。** 若本项主导退步，先检查每批条数、字节和写入调用，再隔离消费者合批策略。不能靠关闭同步持久化或改成功语义获得对比优势。WIDE 不会单独证明某个存储后端更快。''',
'''**What executes.** Append I/O entry to its completion marker: encoding, writes, synchronization and any intervening preemption, not pure device service.

**Confirmed path difference.** HyperRaft synchronizes segment data, writes and synchronizes a temporary metadata file, atomically replaces metadata, then synchronizes the directory. JRaft executes a synchronous RocksDB WriteBatch here. Autonomous queue consumption does not remove these persistence operations. Source confirms the sequence, but this run does not separately quantify data, metadata and directory synchronization contributions.

**Do not infer realized batches.** JRaft can coalesce ingress batches; HyperRaft physical appends remain capped at 32 entries. Use the measured batch table for both engines to determine which actually produced larger batches. The structure alone does not establish a JRaft batching advantage, and matching sync flags does not match force counts.

**Action.** If this dominates regressions, correlate entries/bytes per write and isolate consumer batching policy. Disabling durable synchronization or weakening success semantics is excluded. WIDE does not isolate storage-backend performance.'''
),(
'''**在等什么。** 首次发送到首次成功 ACK，包括传输、Follower 排队和落盘、返回 ACK，以及 Leader 处理 ACK。它不是任意规模集群的完整多数派耗时，也不能把整个数值叫网络 RTT。

**JRaft 的区别。** 两边复制窗口与消息上限对齐，但内存日志可见性、实际消息批次和 Follower 消费路径不同。HyperRaft 本轮没有引入任意未落盘前缀的复制；前缀尚未持久化时仍走已有安全回退，可能推迟发送。JRaft 可从受管理的内存日志取条目。

**怎样验证。** 对齐窗口 W1/W2 后看实际在途数、每包条数、Follower I/O 和 ACK 消费时间。把已接纳内存日志供复制读取是后续候选，需另验 term、截断、失败和回收，当前 NOT RUN；不能把它说成此次已经完成。''',
'''**What waits.** First send to first successful ACK, including transport, follower queueing/persistence, returning ACKs and leader processing. This is neither a complete quorum span for arbitrary cluster sizes nor pure network RTT.

**JRaft difference.** Windows and message limits match, but memory-log visibility, realized message batches and follower consumption differ. HyperRaft did not add arbitrary replication from unpersisted prefixes: an undurable prefix still invokes the existing safe fallback and may delay sending. JRaft can read its managed memory logs.

**Action.** Compare W1/W2 with actual inflight messages, entries per message, follower I/O and ACK-consumption times. Exposing admitted memory logs to replication is a separate candidate requiring term, truncation, failure and reclamation tests; it is NOT RUN here.'''
),(
'''**在等什么。** 索引预留后，等本地持久化、足够副本确认，以及协议线程决定并派发提交任务。第 6、7、8 项会交叠在这里，不能相加。

**这次取消了哪道等待。** 旧版提交必须等唯一存储槽空闲；新版在满足提交条件、且没有另一个未收取提交回执时，就能把提交任务排到有序存储队列。实际提交 I/O 仍按顺序执行。因此部分等待可能从第 9 项搬到第 10/12 项，必须一起看。

**JRaft 的对应处理。** 它在持久化多数派满足后，由 BallotBox 推进内存提交位置并通知状态机；没有本报告第 10/11 项对应的独立提交位置持久化任务。它的内存日志还可更早支持复制。新版解除了逐批存储消费依赖，但没有删除这些协议与持久化差异。

**下一步。** 关联本地落盘、ACK、协议线程消费和提交排队的同一索引，区分“条件未满足”与“条件已满足但未派发”。本轮 WIDE 仅隔离容量因素；提交排队、合批和消费循环的份额尚未分别计时。不要把观测标记竞态当负等待，也不要删除提交持久化绕过现有保证。''',
'''**What waits.** Reservation to commit dispatch, covering local persistence, sufficient peer ACKs and owner-side commit decisions. Positions 6, 7 and 8 overlap inside it and cannot be added.

**Which dependency changed.** Previously commit dispatch required a free storage slot. Now an eligible commit can enter the ordered queue when no prior commit receipt remains outstanding. Actual commit I/O still executes in order. Waiting can move from position 9 into 10/12, so inspect both.

**JRaft’s different dependencies.** After a durable quorum, BallotBox advances in-memory commit progress and notifies the state machine. It has no separate commit-metadata task equivalent to positions 10/11 here. Its memory logs can also support earlier replication. Autonomous consumption removes a per-batch dependency but does not erase these persistence and protocol differences.

**Next step.** Correlate local durability, ACK, owner consumption and commit enqueue for the same index to distinguish unmet eligibility from delayed dispatch. WIDE isolates capacity only; contributions from queued commits, coalescing and the consumer loop remain unseparated. Preserve marker races as observation skew, and do not remove commit durability to improve timing.'''
),(
'''**在等什么。** 提交任务入队到提交 I/O 开始。新版允许提前入队，因此它可以包含队列中前序 append 的实际执行时间；数值增长不一定是线程池更差。

**JRaft 为什么是 N/A。** 这套对照没有等价的单独提交元数据任务，不能填 0 ms 或宣称它执行该操作更快。结合第 9+12 项和全程判断提前派发是否有价值。

**下一步。** 按前序 append/commit、工作配额让出和线程调度拆分。可研究已满足条件的提交如何减少后方积压，但不能越过必须持久化的日志、破坏顺序或导致其他 Group 饥饿。当前未独立验证提交优先策略。''',
'''**What waits.** Commit enqueue to commit I/O start. Earlier enqueue can now include actual preceding append execution; growth does not necessarily mean a worse thread pool.

**Why JRaft is N/A.** No equivalent separate commit-metadata task is measured. N/A is neither zero milliseconds nor proof of faster execution of that task. Judge earlier dispatch with positions 9/12 and E2E.

**Next step.** Separate preceding commands, quantum yields and scheduling. Investigate reducing eligible commit backlog while preserving required log durability, ordering and cross-Group fairness. A commit-priority strategy has not been independently validated.'''
),(
'''**执行什么。** 把已提交位置写入存储，包含编码、写入、同步及期间抢占。JRaft 本项 N/A，不能与 0 比差额。

**证据和改进。** 本轮没有更改持久化格式或取消同步。自主消费可能改变提交频率及与 append 的交错，但本项均值不能单独说明频率变化。下一步统计每次提交覆盖索引数、实际元数据写入次数，再验证有界提交合并；必须保留恢复与客户端成功保证。该合并方案本轮 NOT RUN。''',
'''**What executes.** Persistence of commit progress, including encoding, write/sync and preemption. JRaft is N/A, not a zero-cost equivalent.

**Evidence and action.** Persistent format and synchronization were unchanged. Autonomous consumption may change commit frequency and interleaving with appends; this mean alone cannot establish frequency. Measure indices covered per commit and actual metadata writes before testing bounded commit coalescing. Recovery and client-success guarantees must remain. That coalescing experiment is NOT RUN here.'''
),(
'''**在等什么。** 提交派发到业务开始。HyperRaft 包含提交排队、提交元数据持久化、协议线程收取与 Apply 调度；JRaft 是通知后的状态机队列、日志获取和前序业务推进。两边终点相同，但路径不是同一件事。

**为什么新方案仍可能慢。** 存储线程自主消费不等于协议和 Apply 线程立即运行；提前排入提交任务还会把原来第 9 项的等待移到这里。JRaft 没有同等独立元数据任务，却仍可能受状态机队列、JVM 调度和 GC 影响。

**怎样优化。** 先按同一请求的时间窗，拆出提交排队、元数据持久化和剩余派发等待；结束标记跨过业务启动时取交集。再关联提交完成发布、协议线程收取和业务调度。只有剩余等待被确认后，才独立试验通知或 Apply 调度；历史组合方案 P99 退步说明不能只验均值。不得将重叠均值或不同请求的 P99 相减作为根因证据。''',
'''**What waits.** Commit dispatch to business start. HyperRaft includes commit queueing, metadata persistence, owner collection and Apply scheduling. JRaft includes state-machine queueing, log retrieval and preceding work after notification. The endpoint matches, but the paths differ.

**Why it may remain slow.** Autonomous storage does not make owner or Apply threads run immediately. Earlier commit enqueue can move waiting here from position 9. JRaft lacks the equivalent metadata task but still faces state-machine queueing, JVM scheduling and GC.

**Action.** Partition positions 10/11 per request, then correlate commit completion publication, owner collection and business dispatch. Isolate notification or Apply scheduling only after confirming the remaining wait. Historical combined changes regressed P99; means alone are insufficient. Do not subtract overlapping means or unrelated P99 values as causal proof.'''
)]
