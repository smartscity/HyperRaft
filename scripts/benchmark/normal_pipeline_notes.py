"""Readable, evidence-qualified causal notes for the pipelined-admission report."""

NOTES = [
(
'''**请求在等什么。** 请求先进入有界 Disruptor 队列，由负责这个副本的协议线程攒批并分配日志索引。旧版在前一批写日志或写提交信息尚未完成时，停止普通请求出队。新版允许最多两批先出队、预留索引，随后到待写队列等实际落盘；容量满了仍然排队。

**JRaft 怎么处理。** 它也使用 Disruptor 攒批，但把逻辑日志位置和已落盘位置分开管理，磁盘队列有容量就可连续接纳。新版采用了这一分离原则，不过实际存储仍需协议线程逐批推进。两边第 1 项的终点不完全相同：JRaft 在进入日志管理器时结束，HyperRaft 在索引预留、请求绑定后结束。

**根因状态与本轮证据。** “旧版被存储忙状态挡住、新版可以有界提前接纳”已由源码和暂停 I/O 测试确认；它解释了等待机制。能节省多少全程时间，必须看本轮第 1+9 项、无探针全程和真实落盘批次，不能把第 1 项下降全算成收益。

**下一步与排除范围。** 本轮 P1 同时包含预接纳和待写小批合并，尚未单独分离二者贡献。历史 T1 单独唤醒没有稳定收益，T3 均值与尾部有取舍，T6 不支持把全部队列驻留归为抢锁；这些旧试验不能与本轮直接相减。下一轮应固定待写容量，单独比较合批策略，并同时验证低负载尾部、跨 Group 公平性和失败回执。''',
'''**What waits.** Requests enter a bounded Disruptor mailbox; the replica protocol owner batches them and assigns indices. Previously, an unfinished append or commit-persistence operation stopped ordinary draining. The candidate can reserve up to two pending batches, which then wait for actual storage. Full capacity still backpressures admission.

**JRaft's path.** JRaft also batches with Disruptor, but tracks logical and durable progress separately and admits further work when the disk queue has capacity. The candidate adopts that separation while retaining owner-driven storage progression. Position 1 ends earlier in JRaft, at log-manager entry; HyperRaft ends after index reservation and request binding.

**Cause status and evidence.** Source and held-I/O tests confirm the old busy barrier and the new bounded admission path. They establish the mechanism, not the entire latency saving. Evaluate same-request 1+9, probe-free E2E and actual disk batches before calling lower position 1 a speedup.

**Next and ruled-out scope.** P1 combines ahead admission and pending-batch coalescing, so their individual contributions remain unisolated. Historical T1 wake-only had no stable gain, T3 traded means against tails, and T6 did not support attributing all residence to locking. Those runs are not causal subtraction controls here. Isolate coalescing at fixed pending capacity and check low-load tails, cross-Group fairness and failure receipts.'''),
(
'''**请求在等什么。** 日志已被接纳，但还没开始执行业务。它先经历第 9 项的复制、提交派发，再经历第 12 项的提交后等待。

**根因状态。** 这个区间等于同一请求的 9+12，属于已确认的计时关系。它没有独立于这两段的“额外工作”。JRaft 的起点仍早于 HyperRaft 的预留结束，跨引擎比较需保留这个边界差异。

**下一步与试验结论。** P1 若让第 9 项下降、却让第 12 项上升，本项能显示净变化。只能从逐请求总和重算尾部，不能把两个 P99 相加。这里不另加线程或单独调参；下一步分别处理 9、12 中已有证据的等待，尚未排除其他调度策略。''',
'''**What waits.** Admission is complete, but business execution has not started. The request traverses position 9's replication/commit-dispatch work and position 12's subsequent wait.

**Cause status.** This is exactly 9+12 for the same request, not additional independent work. JRaft's acceptance boundary remains earlier than HyperRaft's reservation boundary.

**Next and experiment interpretation.** If P1 reduces 9 but increases 12, this interval exposes the net change. Recompute tails from per-request sums; never add two P99s. Optimize measured waits within 9 and 12 instead of adding a separate thread or knob for this aggregate. Other scheduling strategies have not been ruled out.'''),
(
'''**请求在做什么。** 业务线程运行同一账户计算，生成余额、回执等结果。本项是墙钟耗时，线程暂停也会计入，并非纯 CPU 时间。

**JRaft 对照与根因状态。** 两边使用相同账户算法；此次没有改它。源码确认算法相同，现有测量没有独立证明 JIT、分配、GC 或线程调度各自造成多少差额。即使数值有高低，也不能据此宣称某个 Raft 引擎的业务算法更优。

**下一步与排除范围。** P1 测的是接纳改动对整条路径的影响，没有单独测试计算优化。先看本项绝对差额是否值得优先处理；若 CPU 分析发现稳定热点，再以相同输入验证，必须保持账户结果和历史一致。没有测试过的计算方案仍为 NOT RUN。''',
'''**What executes.** A business thread runs the same account calculation and produces balances and receipts. This is wall-clock duration, including pauses, not pure CPU time.

**JRaft and cause status.** Both engines use the same algorithm, unchanged by this patch. Source confirms that equivalence; the measurements do not independently apportion JIT, allocation, GC or scheduling effects. A timing difference does not establish an engine-specific business-algorithm advantage.

**Next and ruled-out scope.** P1 changes admission, not computation. Prioritize the absolute gap before tuning this position. Follow stable CPU evidence with a same-input experiment that preserves account results and history. Untested computation changes remain NOT RUN.'''),
(
'''**请求在做什么。** 把计算好的不可变业务状态安装为后续请求可见的状态，涉及内存对象和状态切换。

**JRaft 对照与根因状态。** 两边复用同一 SHARED 状态模型。结构共享减少历史复制是已有设计事实，但它不是 HyperRaft 独有的能力，也不能直接解释本轮全部时间差。分配、暂停和运行时调度的独占贡献仍未测清。

**下一步与排除范围。** 本轮没有改状态安装。如果这里已快于 JRaft，就保留结果，不为追求每项都改而修改语义。历史 COPY/SHARED 对照属于业务表示试验，不能当作本轮 Raft 接纳收益。仅在历史增长带来稳定热点时继续量化分配，禁止删除历史或修改已发布状态换取好成绩。''',
'''**What executes.** The newly calculated immutable business state becomes the state visible to subsequent requests, involving objects and state publication.

**JRaft and cause status.** Both reuse the same SHARED representation. Structural sharing reduces history copying, but it is not exclusive to HyperRaft and does not explain every timing difference. Exclusive allocation, pause and scheduling contributions remain unmeasured.

**Next and ruled-out scope.** State installation is unchanged. Preserve an existing lead over JRaft rather than changing semantics merely to optimize every row. Historical COPY/SHARED trials concern business representation, not this admission change. Investigate allocation only when history growth exposes a stable hotspot; do not remove history or mutate published states.'''),
(
'''**请求在等什么。** 业务状态已经安装，调用方还没有观察到完成。HyperRaft 的普通压测适配器要等驱动再次轮询，检查日志回执、提交和 Apply 位置以及业务回执身份，再处理结果。

**JRaft 为什么可能更快。** 本次适配器的账户状态机直接编码结果并完成 Future，随后传播完成通知，少了等待驱动再次检查的依赖。这个结构差异由源码确认；它是本次本地压测适配器的区别，不能描述成通用客户端网络性能。

**根因状态与试验。** P1 没有修改这条完成路径，因此该行的变化只能先视为到达批次、执行调度等间接影响。轮询、可见性、查回执和编解码各占差额多少仍为 UNKNOWN；历史唤醒、提交顺序或窗口调整也没有独立排除所有通知方案。

**下一步。** 对齐“结果处理结束、Future 完成、驱动观察完成”三类时刻，找到最长的交接，再试由业务完成主动通知。任何通知都必须保留持久化多数派、业务 Apply 和回执身份检查；只提前标记成功不算优化。''',
'''**What waits.** Business state is installed, but completion has not reached the caller. HyperRaft's normal benchmark adapter waits for the driver to poll again, check append receipt, commit/Apply progress and business receipt identity, then process the result.

**Why JRaft may be faster.** This benchmark's state machine encodes the result and completes its Future directly, avoiding the dependency on another driver check. Source confirms the adapter difference; it is not a claim about universal client-network performance.

**Cause status and trial.** P1 leaves this completion path unchanged. Changes in this row are initially indirect effects of arrival batches or scheduling. The shares of polling, visibility, receipt lookup and codecs remain UNKNOWN. Earlier wakeup/order/window trials did not independently eliminate all notification alternatives.

**Next.** Correlate result-processing end, Future completion and driver observation, then test active notification at the longest handoff. Preserve durable quorum, business Apply and receipt identity. Reporting success earlier without those conditions is not an optimization.'''),
(
'''**请求在等什么。** 从日志索引预留结束，到磁盘工作真正开始。新版中，它先可能在待写队列等前一批完成，再由协议线程准备、派发，最后等共享存储线程开始执行。因此本项不能全部叫“线程池排队”。

**JRaft 怎么处理。** JRaft 从较早的 ACCEPT 点开始计时，之后还有索引分配、内存登记、磁盘入队和磁盘消费者二次合批。两边都包含准备与等待，但分工不同。

**根因状态与本轮证据。** 本文用原有 RESERVED、SUBMITTED、IO_BEGIN 事件把第 6 项精确拆成两段，见后面的逐轮表。若增加主要落在“预留→派发”，更符合等待移入待写阶段；不能因此断言共享执行器变慢。每段仍含准备工作，不是纯队列服务时间。

**下一步与排除范围。** P1 没有增加存储线程或改变执行器配置。先固定批次和待写容量，单独比较有界合批与派发方式；完整独立磁盘消费者本轮未实施。减少这一行必须同时降低 1+9 或全程，且不能引入每 Group 线程、无界队列或乱序写入。''',
'''**What waits.** This spans reservation completion to actual storage execution. The candidate may first wait in the pending-write queue for the previous batch, then undergo owner preparation/submission and shared-worker dispatch. It is not entirely executor queueing.

**JRaft's path.** JRaft starts at its earlier ACCEPT boundary, before index assignment, memory registration, disk enqueueing and consumer-side batching. Both spans contain preparation and waiting, with different responsibilities.

**Cause status and evidence.** Existing RESERVED, SUBMITTED and IO_BEGIN markers exactly partition position 6 into two intervals, shown per round below. Growth mainly before submission is consistent with waiting moving into the pending stage; it does not establish a slower executor. Each interval still includes preparation rather than pure queue service time.

**Next and ruled-out scope.** P1 adds no storage worker and changes no executor configuration. Isolate bounded coalescing and submission at fixed batch/capacity limits. An autonomous disk consumer is NOT RUN. Improvement must also reduce 1+9 or E2E without per-Group threads, unbounded queues or unordered writes.'''),
(
'''**请求在做什么。** Leader 写入这一批日志，并完成这条存储路径要求的同步持久化及元数据发布。它包含存储软件与系统调用耗时，不能全算成设备写入时间。

**JRaft 怎么处理。** JRaft 使用同步 RocksDB WriteBatch，磁盘消费者可以再次合并任务；HyperRaft 使用段文件及自己的持久化元数据路径。新版只在既有条数、字节上限内合并待写请求，没有改变同步要求或文件格式。

**根因状态与试验。** 实际批次数和每批条数来自完整 DURABLE 事件，本轮可以比较是否减少了小批次。但这不等于测出了 force 次数，也不能把全部跨引擎差额归为合批或磁盘设备。P1 联合改变接纳和合批，独立贡献尚未隔离。

**下一步。** 把真实批次与段文件写入、元数据更新、force 次数和时间对应起来，再试安全合并同步工作的方式。必须通过崩溃重启、已确认历史和失败回执验证；关闭同步或减弱持久化不属于可接受的提速方案。''',
'''**What executes.** The leader writes a batch and performs the synchronous durability and metadata publication required by its storage path. This includes storage software and system calls, not only device service time.

**JRaft's path.** JRaft uses synchronous RocksDB WriteBatch and can combine tasks at the disk consumer. HyperRaft uses segments and its durable metadata path. The candidate only combines pending requests within existing count/byte limits; sync requirements and formats are unchanged.

**Cause status and trial.** Complete DURABLE events establish actual batch counts and sizes, allowing a check for fewer small batches. They do not measure force counts or assign the entire engine gap to batching or devices. Admission and coalescing change together in P1, so their individual contributions remain unisolated.

**Next.** Correlate batches with segment writes, metadata updates and force counts/durations before testing safe persistence coalescing. Require crash recovery, acknowledged-history and failure-receipt checks. Disabling sync or weakening durability is not an acceptable speedup.'''),
(
'''**请求在等什么。** Leader 已发送日志，等待首次成功的副本确认被处理。中间有传输、Follower 排队、解析、持久化、返回消息和 Leader 消费确认；它不是纯网络 RTT。

**JRaft 对照。** 两边都能重叠本地落盘与复制，本轮复制窗口、消息条数和字节上限已对齐。底层传输、Follower 存储实现和实际批次仍不同，不能仅凭这个复合区间判断哪一方“网络更好”。

**根因状态与试验。** P1 没有改传输栈，也不提前发送仍在待写队列的预留日志。该行变化可能来自实际发送批次与调度，但独占原因尚未确认。W2 是独立配置对照；扩大窗口不等于已解决网络或 Follower 落盘问题。

**下一步。** 以同一 RPC 身份串起发送队列、Follower 收到、开始/结束持久化、ACK 返回与消费，分别验证最慢的交接。保持请求顺序、内存上限和重试语义，不把 ACK 提前到持久化之前。''',
'''**What waits.** The leader has sent entries and awaits processing of the first successful follower ACK. Transport, follower queueing/parsing/persistence, reply transport and leader consumption all contribute; this is not pure network RTT.

**JRaft comparison.** Both can overlap local persistence and replication. Window, message-entry and byte limits match here, while transport implementations, follower storage and realized batches differ. This composite span cannot establish which network is intrinsically better.

**Cause status and trial.** P1 changes no transport stack and does not send reservations still waiting for storage submission. Timing changes may reflect batches or scheduling, but exclusive causes remain unconfirmed. W2 is a separate configuration control, not proof that increasing the window fixes network or follower persistence.

**Next.** Correlate send queue, follower receipt, persistence start/end, ACK return and leader consumption by RPC identity. Preserve ordering, memory bounds and retry semantics; never acknowledge before required persistence.'''),
(
'''**请求在等什么。** 请求已经预留索引，仍要等自己的存储批次开始、本地持久化和复制推进，最后由协议线程判断可以提交并派发提交持久化任务。新方案仍只有一个实际存储操作；前一操作完成后还需要协议线程收取完成并继续推进。

**JRaft 怎么处理。** JRaft 的本地持久化和副本 ACK 分别向 BallotBox 提供进度；满足持久化多数派后更新内存提交位置，通知 FSMCaller 执行业务。所核对的普通路径没有 HyperRaft 这里的独立 commit 元数据任务。两边都有排队和调度，JRaft 也不是收到任意一个 ACK 就立即成功。

**根因状态与本轮证据。** 单存储操作和协议线程交接是源码确认的依赖。表中的“持久化与 ACK 均已观测→提交派发”量化了剩余推进等待，但还包括其他协议工作，不能全部叫线程唤醒耗时。第 9 项也包含新待写队列，因此必须结合 1+9 判定。

**下一步与排除范围。** P1 实现了有界预接纳，尚未实现自主消费待写队列的磁盘流水线。历史单独唤醒未稳定改善全程，不能据此排除消除交接依赖的方案。下一轮先分离落盘结束、Future 发布、协议线程收取及提交条件满足的时刻，再评估共用工作线程上的顺序消费；必须明确 term、索引和失败回执所有权，不能直接删除 busy 检查。''',
'''**What waits.** After reservation, the request still waits for its storage batch to start, local durability and replication progress, then owner evaluation and commit-persistence dispatch. The candidate retains one actual storage operation and owner collection before subsequent progression.

**JRaft's path.** Local persistence and follower ACKs contribute progress to BallotBox. A durable quorum advances the in-memory committed index and notifies FSMCaller. The inspected ordinary path has no equivalent standalone commit-metadata task at this point. Queueing and scheduling still exist; an arbitrary single ACK is not success.

**Cause status and evidence.** The single storage operation and owner handoff are source-confirmed dependencies. The measured later-of-durability/ACK-to-dispatch interval quantifies remaining progression but includes protocol work, not just wakeup delay. Position 9 also contains the new pending-write queue, so evaluate 1+9 together.

**Next and ruled-out scope.** P1 implements bounded admission, not an autonomous disk consumer. Historical wake-only results did not stably improve E2E and do not rule out removing a handoff dependency. Correlate I/O end, Future publication, owner collection and commit eligibility before assessing ordered consumption on shared workers. Term, index and failure-receipt ownership must be explicit; simply deleting busy checks is unsafe.'''),
(
'''**请求在等什么。** 提交条件已满足，HyperRaft 派发了保存提交位置的任务，但共享存储线程尚未开始执行。它是提交信息的异步交接，不是业务计算。

**JRaft 对照与根因状态。** 当前 JRaft 普通路径没有同义的独立任务和标记，故为 N/A，不能解释成“JRaft 用时 0”。HyperRaft 的这次交接由源码确认，队列积压、准备和线程调度各占多少仍未独立分离。

**下一步与试验范围。** P1 没有改变提交执行器，只可能间接改变提交任务到达节奏。先核对任务频率和排队长度；若试验合并已满足条件的提交目标，必须保持提交位置单调且只发布已持久化的结果。该合并方案本轮未实施，也没有被排除。''',
'''**What waits.** Commit eligibility is established and HyperRaft has submitted a task to persist committed progress, but the shared storage worker has not started. This is a commit-metadata handoff, not business computation.

**JRaft and cause status.** Its inspected ordinary path has no equivalent separate task/marker, so N/A does not mean zero time. Source confirms HyperRaft's handoff; queue backlog, preparation and scheduling shares are not independently isolated.

**Next and trial scope.** P1 leaves the commit executor unchanged and may only alter task arrival patterns indirectly. Check task frequency and queue depth before combining already-eligible commit targets. Preserve monotonic progress and publish only persisted results. That combining experiment is NOT RUN, not ruled out.'''),
(
'''**请求在做什么。** HyperRaft 同步保存提交位置，完成后相关进度才可被业务执行观察。文件操作、元数据保存和同步开销都在这个区间。

**JRaft 对照与根因状态。** 所核对的 JRaft 普通路径通过内存提交位置与 FSMCaller 通知继续推进，没有对应的独立计时区间。这里的结构差异已确认，但 N/A 不能当作可直接删除的全部开销：两边恢复边界不同。

**下一步与排除范围。** 本轮没有删除 commit 持久化、关闭同步或改恢复格式。可以先测每次提交包含多少日志、是否重复保存相近目标，再设计只合并已满足提交条件的目标。必须验证崩溃恢复及已确认写入历史；未经设计审查，不能通过跳过这项来宣称追平 JRaft。''',
'''**What executes.** HyperRaft synchronously persists committed progress before that durable progress can support business execution. File operations, metadata saving and synchronization contribute to the interval.

**JRaft and cause status.** The inspected ordinary JRaft path advances through an in-memory committed index and FSMCaller notification, without an equivalent independent measured span. The structural difference is confirmed, but N/A is not proof that all this work can simply be deleted: recovery boundaries differ.

**Next and ruled-out scope.** This trial removes no commit persistence, disables no sync and changes no recovery format. Measure entries per commit and closely repeated targets before designing coalescing of already-eligible targets. Require crash-recovery and acknowledged-history verification; skipping the operation without design review is not a valid comparison.'''),
(
'''**请求在等什么。** 提交派发之后，还要等提交信息持久化、业务执行线程得到调度、读取日志，以及排在前面的业务执行。已有 Apply 任务可能在观察到持久化进度后继续工作，并不总是等协议线程回调。

**JRaft 怎么处理。** FSMCaller 消费提交通知，并可合并待处理的提交范围；它也可能等前面的业务执行。两边都不是派发就立即执行业务；HyperRaft 的本项额外覆盖自身提交持久化路径。

**根因状态与试验。** 这些依赖由源码确认，但不能把本项 P99 的尖峰直接归因于 GC 或 JVM。P1 改变到达批次，可能让前面更快、后面排队更重；必须同时看本项和全程尾部。历史扩大窗口也没有保证本项改善。

**下一步。** 逐请求拆出提交持久化交集、日志读取、前序业务和尚未解释的等待，再分析最慢请求。若调整 Apply 合批或通知，必须保留每个 Group 的执行顺序和跨 Group 公平性。相关新策略尚未独立测试，不应列为已排除。''',
'''**What waits.** After commit dispatch, work still includes commit persistence, business-worker scheduling, log retrieval and preceding business execution. An already-running Apply task may proceed after observing durable progress without waiting for the protocol callback.

**JRaft's path.** FSMCaller consumes commit notifications and can coalesce committed ranges, but also waits behind prior business work. Dispatch does not mean immediate execution in either engine; HyperRaft's interval additionally covers its commit-persistence path.

**Cause status and trial.** Source confirms these dependencies, not that P99 spikes are GC or JVM pauses. P1 changes batch arrivals and may shorten earlier work while increasing downstream queueing. Check this position and E2E tails together. Historical larger windows did not guarantee improvement here.

**Next.** Split each request into persistence intersection, retrieval, preceding business and unexplained waiting, then inspect the slow requests. Any Apply batching/notification change must retain per-Group order and cross-Group fairness. Those strategies are not independently tested or ruled out.''')
]
