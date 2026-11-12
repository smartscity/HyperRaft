# 本轮归因：哪里变好，哪里仍慢，下一步改什么

数据来自 Actions 43258599799 的完整结果包。固定负载、诊断和物理计数的独立验算分别归档在 [publication](publication/qualification.json)；源码机制与未测份额明确区分。以下方案均为下一步候选，尚未实施或计时。差额先由原值计算再取三位，直接相减显示值可能相差 0.001 ms。

[返回完整 1～12 报告](README.zh-CN.md) · [物理次数、CPU 与分配](physical.zh-CN.md)

### 先看全程：有改善，但没有超过 JRaft

无 Java agent 的 default 均值从 20.077 降到 19.379 ms，改善 3.48%；仍比 JRaft 的 12.439 ms 多 6.940 ms（55.79%）。history 均值从 12.829 降到 12.586 ms，改善 1.90%；仍比 JRaft 的 7.453 ms 多 5.133 ms（68.88%）。history P99 从 23.637 升到 26.712 ms（+13.01%），因此不能把最终版写成全面获胜。default P99 改善到 56.489 ms，但仍高于 JRaft 的 30.054 ms。

当前应重新排优化优先级：在带探针的同一批请求中，第 9 项确实比 JRaft 多 6.001 ms，但第 12 项反而少 5.957 ms。两项连起来的“接纳后到业务开始”，H 为 30.664 ms，J 为 30.620 ms，差仅 0.043 ms。不能拿第 9 项单独的差额，证明它就是整个流程慢的主要原因。诊断全程差 26.643 ms，其中返回结果的第 5 项多 22.763 ms，约占净差的 85.44%；准入第 1 项多 3.905 ms，约占 14.66%；业务计算和安装状态小幅抵消了部分差额。

这仍不是无探针全程差额的归因比例。诊断中 H/J 全程为 58.777/32.134 ms，而 default 固定负载为 19.379/12.439 ms；观察方式和请求量不同。现有证据足以把下一轮检查重心移到准入与结果返回，但不能声称生产 6.940 ms 差额里有 85% 来自第 5 项。固定负载也保留 benchmark.observe 生产计数，并非零观察成本。

这里也没有“零 GC 已经达成”的证据。default H/J CPU 为 0.641/0.403 ms/request、堆分配为 19.343/15.717 KiB/request；H 的 CPU 约多 59%，堆分配约多 23%。两边该负载都记录到 6 次 GC。history H/J 为 6/3 次 GC。直接缓冲复用有价值，但并未消除线程协作、任务、业务对象和其他堆分配；这些是进程计数，不能直接归因到某一段。

### 第 5 项：已经主动通知，为什么还慢？

![第5项的源码依赖](delivery.zh-CN.svg)

图中只有第 5 项完整区间有实测 Mean/P99。红框是源码确认的批次门槛，子项份额 UNKNOWN；图形尺寸不代表各门槛耗时。 [Mermaid](delivery.zh-CN.mmd)


**主动通知只解决“没人通知”的问题，没有取消“凑完这一批才通知、清理完这一批才派发”的等待。** 当前源码有两道明确的批次门槛：

1. [ApplyGroup.java:152](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java#L152) 先循环执行这一批日志，把完成条目加入列表；循环结束、发布 Apply 进度后，才逐条 `results.published(entry)`。排在批次前面的请求，业务虽已完成，仍可能等本批后面的业务。
2. [WriteResultStripe.java:145](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java#L145) 先收取、判断、清理收条并把回调加入 `deliveries`；退出该轮收取锁后，才顺序调用回调。[PendingWrites.java:80](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java#L80) 的清理包括 deadline 删除、结果句柄释放、额度和指标处理、交付对象创建。先准备好的响应可能继续等其他收条。

这里已有专用结果线程，Apply 完成会发通知，**不是继续轮询提交状态**。[HyperRaftNormalLane.poll](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java#L71) 已直接返回 false。

JRaft 本次适配器在每条 `account.apply` 返回后，立即编码并完成该条 future；下一条 Apply 在这条同步回调链之后继续。因此它较少把本批后续工作记在当前请求第 5 项，却会把前序请求的业务/回调工作记在后续请求第 12 项。[JraftAccountStateMachine.java:62](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java#L62)

这也解释了为什么必须把 5、12、全程一起看。**这是源码确认的工作位置差异，尚不能把全部 22.763 ms 精确归给这两道门槛。** 本轮没有稳态 5.1～5.6 的完整对应分布；冷首笔不能替代稳态分解。两边都执行了业务、编码/解码并返回结果，不存在“J 没返回结果所以快”。

下一步首选：让已完成条目在自己的 `appliedIndex` 和结果状态可见后，及时发布仅负责入队的 ready 通知；结果线程每处理一小块完成收条就退出锁派发，不必等整轮全部准备完。继续使用有界队列、批量工作和现有共享线程，禁止把任意用户回调移进 State 线程。保留成功前的任期、运行状态、Apply、超时检查，以及 exactly-once 终结。单独比较这两个改动，不能一起上后再猜原因。

### 第 1 项：改善了均值，长尾和准入前等待仍未解决

第 1 项从 5.867 降到 5.099 ms（−13.09%），所以不能说完全没有改进；但 P99 从 44.533 到 44.915 ms，基本没有改善，且 JRaft 为 1.194/7.963 ms。修正后的入队方法开始→整批取出平均 4.003 ms，占本项 78.51%；整批取出→索引预留 0.688 ms；进入运行时及调用入队合计 0.408 ms。主要时间仍在请求进入后、准入真正推进前。旧逐请求出队标记多计的观察偏移仅 0.172 ms，不能解释对 JRaft 的 3.905 ms 差额。

已确认的是位置和源码限制：H 的普通追加已经可以与前批落盘并行，不再是“只有一个 APPEND 槽”。但协议线程仍要处理 ACK、完成回执和控制消息；追加准入要有剩余条数/字节信用，前面有对端或控制消息时 drainAhead 会停下。S3 还把可能 5 批改为总计 4 批，普通混合队列即使只取出一条对端消息，也消耗了一次可能的追加机会。JRaft 的 Apply 消费者与复制器、磁盘消费者分工不同，而且第 1 项在进入日志管理器时就结束，比 H 的索引预留终点更早。不能把全部差额都归为一个原因，也不能称这 4.003 ms 为纯排队。

下一步具体检查每次有 APPEND 等待却未取走时，到底是信用不足、队首消息/控制屏障，还是这一轮的追加机会已消耗。优先验证“混合队列只处理了对端消息，不应直接用掉本轮唯一的实际追加机会”：将实际追加批次计数与对端/控制处理额度分开，但继续保留总轮次、时长和 4 批上限，不绕过任期、快照及控制屏障。若原因是已完成工作仍占信用，则处理信用回收而不是继续增加空唤醒。验收同时看第 1 项和实际批大小，避免用碎批次换来更多磁盘工作。这个原因占 4.003 ms 的比例，现有记录尚不能按阻挡原因分配，需新增轻量原因计数后验证。

### 第 9 项：主要差额在首次发送前，但接纳至业务开始的总区间已经接近 JRaft

第 9 项 H/J 为 20.713/14.712 ms，差 6.001 ms。其中 9A 首次发送前为 7.970/2.939 ms，多 5.032 ms，占本项差额 83.85%；9B 首次发送至 ACK 为 11.958/11.684 ms，只多 0.274 ms；9C ACK 至提交派发为 0.784/0.090 ms，多 0.694 ms。当前不能把主要差距说成网络协议慢：本轮首 ACK 总段非常接近，J 的细分网络/对端持久化指标仍是 UNKNOWN。

在 9A 的 7.970 ms 中，本地存储开始前的重叠窗口为 2.268 ms，与本地 I/O 重叠为 1.840 ms，落盘标记后到首次发送为 3.862 ms。J 对应为 0.733、0.853、1.353 ms，三段差额相加正好 5.032 ms。这只是时间位置，不能把“与 I/O 重叠”全部说成因果上的磁盘等待。H 有 1420/6144 请求在本地持久化标记前已首次发送；源码也确认两边都支持已接纳内存日志复制，旧的持久化前缀发送限制不适用。标记在实际发布之后记录，因此该计数本身不等于物理 force 前发送的证明。

落盘标记后的 3.862 ms 已进一步定位：互斥记账中，上一批占用发送位置相关的工作合计 2.358 ms，其中上一批 ACK 尚未到 Leader 为 0.844 ms，ACK 已进入收件队列却未被协议线程处理为 0.840 ms；当前批取日志/准备与提交传输合计仅 0.301 ms。另一个相互重叠的观察是：协议线程处于执行区间约 3.474 ms（90%），所有对端窗口都占满约 2.362 ms；二者不能相加。这里不是简单地“线程没有被调度”。线程经常正在干其他协议工作，而 W1 必须等上一批 ACK 被处理才能腾出位置。具体 CPU 与探针/暂停仍未被该墙钟分类独占区分。

下一步优先缩短“ACK 已到但还没消费”和“窗口释放后下一批还没发”的链条。现有 progressWhileStoring 在 flushProgress 后先接纳追加，再 scheduleReplication；可以独立验证在收到有效 ACK、窗口已释放后，先有界发送已经准备好的旧批次，再接纳新批次，减少无关准入工作压在下一次发送前。保留任期/快照屏障、W1 与每轮工作上限，不直接扩大窗口。与此同时必须看第 1 项是否变差。第 9 项整体的收益最后要与第 12 项、无 agent 全程合看，因为本轮 9 的额外等待几乎被 12 的优势抵消。S4 编码转到网络 poll 后，部分成本也可能跨 SENT 从 9A 进入 8.1；不能只看一项。

### 第 10 项：已经明显改善，S5 的收益有一部分被较长的执行段抵消

第 10 项均值从 2.181 降到 0.915 ms（−58.04%），P99 从 18.178 降到 4.329 ms；本轮不能再把它写成退步项。S1 单独把均值降到 1.355 ms，与移除空闲 COMMIT 等协议线程结束的源码机制一致，但并未带来稳定的全程改善。

S5 相对 S4 将第 10 项从 1.523 降到 0.915 ms，少 0.608 ms；同时第 11 项从 0.813 升到 1.169 ms，多 0.356 ms。因此真实的 10+11 从 2.336 降到 2.084 ms，净省 0.252 ms，而不是省了 0.608 ms 的全程时间。融合命令会让提交与兼容 APPEND 共用执行区间，是已确认的实现机制；但不能仅由这两个数断言全部 0.356 ms 都由融合导致。S2→S3 另有 COMMIT_IO_BEGIN 前移，将内存任期/本地位置校验从 10 归入 11；10+11 本次为 2.039→2.038 ms，几乎没变，不能称这部分为真实提速。

JRaft 普通路径没有 H 这种独立的“把提交位置同步后再 Apply”的存储任务，因此 10/11 是结构性 N/A，不是漏测零值。H 的剩余 0.915 ms 仍可能包含 FIFO 前序工作与实际消费者交接；不能删除依赖或关闭 force。下一步把 S5 的“多个提交位置合并”和“提交搭载 APPEND”分开验证：按实际执行命令关联 bytes、force 次数及 10/11，而不是按原始回执计数。尤其核查 history 的融合命令是否拖长提交执行及 P99；需要时限制附带 APPEND 的大小/等待年龄，同时保留空闲独立提交。当前只能把这种拖尾解释标为待验证，不能作为已确认根因。

### 第 12 项：已经优于 J，但仍有明确的内部改进空间

| H 第 12 项互斥子区间 | 旧 H Mean / P99 | 当前 H Mean / P99 |
|---|---:|---:|
| 12.1 等 COMMIT 开始执行 | 2.181 / 18.178 | 0.915 / 4.329 |
| 12.2 执行/发布观察窗口 | 0.829 / 3.790 | 1.169 / 5.110 |
| 12.3 Apply 之前出现的 owner 回执分界 | 2.667 / 22.206 | 2.901 / 21.003 |
| 12.4 已发布进度/回执分界→业务开始 | 5.961 / 52.489 | 4.965 / 36.353 |

当前 12.3+12.4 Mean 为 **7.866 ms**，占第 12 项约 **79.05%**。它表示发布之后直到业务开始的等待位置，不能全称操作系统调度成本：还含 owner 正在处理其他工作、State 前面的业务等。另一种重叠视图中，H 第 12 项覆盖其他请求业务计算/安装 **1.631 ms**，J 为 **6.308 ms**；该视图与上表不能重复相加。

当前 **566/6144** 个请求在对应 owner COMMITTED 标记之前已经开始 Apply，且都在持久化完成标记之后。这个回执对这些请求不是前置条件。下一步如要减少“持久化→State”中转，只能在发布已持久化位置后发线程安全 ready 信号，不能把 COMMITTED 标记提前或强制业务等待它来美化时序；也不能绕过提交持久化、任期和失败语义。

### 冷首笔 5.5 / 5.6：不能再把整段都叫“清理慢”或“派发慢”

每个 trial 是一个新进程的一笔业务，下面是三个单点，不报告样本不足的 P99。

| 冷首笔 H 子步骤 | Trial 1 | Trial 2 | Trial 3 |
|---|---:|---:|---:|
| 5 全部结果交付 | 20.301 | 5.045 | 10.252 |
| 5.1 状态安装→Apply 完成标记 | 9.196 | 3.007 | 4.136 |
| 5.2 Apply 完成→发布结果 | 0.936 | 0.391 | 0.140 |
| 5.3 发布结果→结果线程消费 | 1.060 | 0.161 | 0.476 |
| 5.4 消费→响应决定标记 | 0.157 | 0.052 | 0.051 |
| 5.5 响应决定标记→派发开始 | 3.750 | 0.588 | 1.773 |
| 5.6 派发开始→调用方结果时间戳 | 5.203 | 0.845 | 3.675 |
| J 的整个第 5 项（不是 H 的 5.6） | 6.539 | 2.008 | 5.155 |

**5.5 的具体结论。** Trial 1 的 deadline 删除墙钟 1.829 ms，但该操作整段线程 CPU 约 **0.062 ms**；另两次墙钟仅 **0.020/0.112 ms**。当前 [WriteDeadlines.remove:48](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteDeadlines.java#L48) 已是 identity 索引加堆删除，不遍历所有收条；单笔只有一个元素，更没有大堆扫描。这组数据不支持再用“deadline 算法扫描太慢”解释 1.829 ms。墙钟减 CPU 也不能自动叫 GC：具体停顿来源 **UNKNOWN**，该区间没有已记录的 JVM overlay 解释它。

5.5 还包含 `WriteReceipt.outcome` 在响应决定标记之后的剩余工作，三个 trial self wall 为 **1.352/0.120/0.338 ms**；所以 5.5 不是纯清理时间。交付对象创建操作为 **0.324/0.222/0.728 ms**，Trial 3 同线程存在约 **0.193 ms** 的结果 lambda 类加载重叠。可优先研究消除每条交付闭包或提前链接对应纯工厂；不能把这 0.193 ms 再加到创建耗时上。

**5.6 的具体结论。** Trial 1 的 5.203 ms 中，`FixedAccountDriver.lambda$drive$3` 的 self wall 为 **4.661 ms**，同线程首次加载 `FixedAccountDriver$Terminal` 覆盖约 **4.190 ms**。另外两次同类加载分别约 **0.326/0.883 ms**。这是 Benchmark 终点记录对象的首次使用成本，不是网络发送，也不是 Raft 业务计算；不能把 5.6 全归给生产 RPC。

该现象 J 同样有：它的冷首笔结果链中也记录到 `FixedAccountDriver$Terminal` 类加载，三次约 **1.283/0.364/1.173 ms**。两边都应明确分开“框架/Benchmark 初始化”和“真实首笔业务”，保留原始冷首笔对照；不能只预初始化 H 再宣称引擎优势。

5.6 的显式操作分区为 UNOBSERVED，但方法 self 与类加载视图已经提供部分解释；**UNOBSERVED 不等于 CPU 空闲，也不等于整个区间无法观察**。self wall 保留未探测子调用与暂停，不是 CPU 指令原子成本。

### 五阶段：顺序增量，不是单独消融

以下每行是在前一阶段之上继续增加改动；三次重复并非独立请求显著性检验。Mean/P99 差额来自池化原始量的报告值，下降次数来自三个同负载重复编号。相邻阶段也存在批次、JIT、GC 与执行上下文交互。

| 阶段 | 负载 | ΔMean ms | ΔP99 ms | Mean/P99 下降次数 | ΔCPU ms/request | Δheap KiB/request |
|---|---|---:|---:|---:|---:|---:|
| S1 | fixed-default | +0.094 | +14.880 | 1/3 · 2/3 | -0.0033 | +0.013 |
| S1 | fixed-history | +0.347 | +2.101 | 1/3 · 1/3 | +0.0090 | +0.033 |
| S2 | fixed-default | -0.555 | -7.385 | 2/3 · 2/3 | -0.0057 | -0.325 |
| S2 | fixed-history | -0.108 | -2.196 | 2/3 · 3/3 | -0.0024 | +0.047 |
| S3 | fixed-default | +0.518 | -5.409 | 1/3 · 2/3 | +0.0122 | +0.326 |
| S3 | fixed-history | -0.297 | +1.416 | 3/3 · 1/3 | -0.0106 | -0.175 |
| S4 | fixed-default | -0.009 | -2.187 | 1/3 · 2/3 | -0.0057 | -0.359 |
| S4 | fixed-history | -0.340 | -1.464 | 1/3 · 1/3 | -0.0098 | -0.455 |
| S5 | fixed-default | -0.746 | -4.442 | 3/3 · 2/3 | -0.0024 | -0.035 |
| S5 | fixed-history | +0.154 | +3.217 | 2/3 · 1/3 | +0.0057 | +0.049 |

- S1：确认第 10 项局部改善，但两负载池化均值都退步；不能说已证实全程收益。default P99 虽有 2/3 次方向下降，池化 P99 仍上升 14.880 ms，说明不能只报方向多数。
- S2：两负载的池化 Mean/P99 均改善；history P99 3/3 次下降，9C 从 2.594 降到 0.866 ms，是最直接对应“旧提交回执不再挡后续提交”的测量证据。但 default P99.9 上升 13.274 ms，仍不能称所有尾部都改善。
- S3：准入均值 5.720→4.482 ms，修正队列窗口 4.566→3.506 ms；同时实际追加批次 629→713，平均每批 9.768→8.617 条。准入改善与批次变碎同时发生，不能只讲收益。default Mean +0.518 ms，history Mean −0.297 ms（3/3 次下降）但 history P99 +1.416 ms。
- S4：最一致的收益是堆分配：default −0.359、history −0.455 KiB/request，六个同负载对照全部下降。default Mean 几乎不变，history 的池化改善主要由第 2 次重复贡献（−1.424 ms，另外两次 +0.255/+0.150 ms）；不能据此声称延迟稳定降低。诊断 9A 实际 8.322→8.724 ms、8.1 为 2.913→3.087 ms、整个 9 为 20.305→22.160 ms，本轮甚至没有“9A 已下降”的结果。
- S5：default Mean −0.746 ms，3/3 次下降，池化 P99 −4.442 ms；history Mean +0.154 ms、P99 +3.217 ms。history 有两次 Mean 下降，但第 2 次 +1.078 ms 抵消了它们；批次数 648→760，平均批大小 9.481→8.084 也需与物理 force 实录合看。可确认本轮默认负载受益、history 存在回退，不能把最终版称为所有负载的最优组合。

### 下一轮先做什么

1. 先为持续负载第 5 项的两道批次门槛补齐低开销时点和匹配对照；当前持续负载记录没有提供这些门槛各自的独占分布。冷首笔的细分不能替代持续负载。源码上 WriteResultStripe 会先累积一轮待发结果，退出临界区后再 deliver，可独立验证有界分块退休/尽早派发是否减少已就绪结果等待，同时保持业务回调隔离、恰好一次、超时及失败语义。这个改动是候选，并非已证明 22.763 ms 的根因。
2. 再改第 1 项实际准入机会的消耗规则，并定位信用/队首屏障是否真的主导 4.003 ms；不能再复述已解决的单槽限制。
3. 针对第 9 项验证“有效 ACK 消费后先推进已有待发批次”，同时守住准入和跨 Group 公平性。不要从本轮 0.274 ms 的首 ACK 总段差额，优先推导更换网络协议。
4. S5 对 history 的回退做独立合并策略对照，再决定是否限制 APPEND 搭载；不以关闭持久化换数字。

### 固定源码与已排除的旧解释

不是“仍只能有一个 APPEND”：接纳内存日志已能复制。不是“term 查找再读一次磁盘”：它查内存索引。不是“JRaft 不返回业务结果”：本次 J 逐条 Apply 并完成实际结果。H 保留 Leader 本地持久化资格及可恢复提交位置；J 通过副本投票形成多数派，两个 Follower 可以成票，普通路径没有相同的独立 commit-index force。删除 H 的这些约束不在本次优化范围。

[H accepted-memory replication](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/AcceptedLeaderLog.java#L82) · [H owner progress](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L177) · [H inbox barriers](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java#L269) · [H term lookup](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java#L313) · [H Apply publication](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java#L152) · [H result dispatch](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java#L145)

[JRaft 1.4.1 BallotBox](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java#L90) · [Follower vote](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java#L1451) · [Leader disk vote](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/NodeImpl.java#L1292)
