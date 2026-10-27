# Quick TPS 与 849 ms 长尾分析

## 后续实测：瓶颈已分段，历史 849 ms 未复现

2026-10-27 的一次授权短诊断已经完成：
[Actions 40511174314](https://github.com/smartscity/HyperRaft/actions/runs/40511174314)，
源提交 `0a2d232eda648287c1bfe500ba232209844aae32`，总执行 **3 分 3 秒**，
预热 10 秒、测量 20 秒。3 副本同 JVM、1 Group、32 B Counter、4 提交线程、
8 个总 inflight；AMD EPYC 7763 / 2 vCPU / 8.32 GB / ext4，共享虚拟机与磁盘。
开启 JFR 分段和物理观测，原始数据完整关联 **11,812 / 11,812** 次成功请求。
本节是新诊断证据；后面的旧分析保留原来的证据边界。

**主要等待在持久化、复制和 ACK 处理路径，Counter 业务执行不是主要耗时。**
本次 590.026 TPS，P50 12.452 ms、P95 20.578 ms、P99 31.982 ms、
P99.9 55.312 ms，外层 Benchmark 精确最大值 **83.699315 ms**，零失败。
之前 1011.993 TPS 的 CPU 型号和采集配置不同，两次 **NOT_COMPARABLE**；
不能据此宣称回退，也不能把差值当成 JFR 开销。

### 一眼看慢点：每段实测耗时

![本次实测写链路：均值、P99 与同一最慢请求](analysis/2026-10-27-diagnostic/diagnostic-path.png)

[可缩放 SVG](analysis/2026-10-27-diagnostic/diagnostic-path.svg) ·
[全部 16 段数据](analysis/2026-10-27-diagnostic/diagnostic-analysis.md) ·
[原始分析 JSON](analysis/2026-10-27-diagnostic/diagnostic-analysis.json)。
图中每个串行节点均标注均值 / P99 / 同一最慢请求耗时；并行分支单列。
均值来自所有完整请求，最慢列来自请求 ID 13651，不能把各段 P99 相加。

| 串行阶段 | 均值 ms | 占内层请求均值 | 最慢请求 ms |
|---|---:|---:|---:|
| Leader append 与 durable force | 1.833797 | 13.75% | 4.734083 |
| 本地 durable 后等待 quorum / Dispatcher 处理 | **6.353154** | **47.62%** | **75.631175** |
| Commit worker 开始到 State read 开始 | 2.080885 | 15.60% | 1.335251 |
| State log read（含 monitor 等待） | 0.111204 | 0.83% | 0.183495 |
| 业务 Apply 与结果编码 | **0.006653** | **0.05%** | **0.001933** |
| 内层 CLIENT_EXECUTE 总计 | **13.341053** | 100% | **83.692021** |

前三段约占均值 **76.97%**，是端到端依赖上的等待区间，**不是纯磁盘占比**。
quorum 区间还包含发送资格、Follower 队列/存储、ACK 传输与 Leader 处理。
独立的 Commit I/O 均值 1.036915 ms、P99 2.555245 ms；其 Dispatcher
完成回调可以与 State 读/Apply 并行，不能强行串起来或再次相加。

8 个闭环名额除以 13.341 ms 约为 600 TPS，与 590 TPS 相符。它描述此负载点的
响应反馈约束，不是容量上限。Leader 3,934 个已预约批次的实测平均填充为
**3.003 条、最大 8 条**；配置 cap 32 不代表实际每批 32 条。本次没有梯度或
关闭诊断的对照，不能量化加大 inflight 或组批的收益。

### 83.7 ms 请求到底在哪里等

最慢内层请求：ID **13651**，`node-1/group-1`，log index **13652**，
开始于 **13:22:45.832680 UTC**。以下偏移均相对这个请求，来自原始阶段事件，
不是其他请求的 P99 拼接。[邻近批次时间线](analysis/2026-10-27-diagnostic/slowest-timeline.json)。

| 相对时间 ms | 实际发生的动作 | 可确认的等待 |
|---:|---|---|
| 0.974 → 5.708 | Leader 持久化本批 13652–13654 | 4.734 ms |
| 5.844 → 8.061 | Leader 处理前批 ACK，持久化前批 commit 并完成回调 | 当前复制仍受每 peer 单 inflight 和本地 I/O 推进约束 |
| 8.698 / 8.969 | 本批分别发给两名 Follower | 不是在请求开始时立即发送 |
| 10.624 → 79.152 | Follower node-3 append | **68.527 ms** |
| 11.243 → 79.113 | Follower node-2 append | **67.870 ms**，与上一路重叠 |
| 10.885 → 79.090 | Leader 持久化下一批 13655–13656 | **68.204 ms**，也同时变慢 |
| 79.291 / 79.352 | 两名 Follower 发出 ACK | 均在各自 durable 后 |
| 79.517 → 81.126 | Leader 再持久化批次 13657–13659 | 1.609 ms；busy 时 ReplicaAgent 暂不正常 drain ACK |
| 81.334 | Leader 消费 ACK | 不把没有 peer 字段的事件冒充某个指定 Follower 的 ACK |
| 81.380 → 82.221 | 当前请求所属 commit 持久化 | 0.841 ms |
| 82.911 → 83.692 | 当前请求 Apply 完成 → Client 完成 | 0.781 ms |

75.631 ms 的 quorum 区间占这个请求 **90.37%**。三份日志的慢 append 同时出现：
Leader/node-2/node-3 的 DATA force 墙钟时长分别为 **23.011 / 22.349 / 23.110 ms**，
紧随的 METADATA force 为 **44.752 / 44.906 / 44.868 ms**。因此可以确认
该请求等待期间出现了共同的持久化墙钟停顿。三者共享同 VM `/dev/root`；
这些是包含 OS/VM 调度影响的调用墙钟时长，不能进一步断言物理设备服务时间
或宿主机抢占各占多少。force 事件的起点由 observer 回调减实测耗时定位，
存在回调定位误差，append 起止则直接采集。

代码与时间线一致：
[LeaderReplicationSession](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java)
每个 peer 保持一个 inflight；
[LeaderAppendFlow](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java)
只在已有发送条件满足时重叠复制；
[ReplicaAgent](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java)
在 Storage busy 时先推进完成，暂不正常 drain inbox；
[FileLogStorage](../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
保持数据、元数据、目录持久化与同步访问边界。本轮没有修改这些协议/持久化约束。

进程 CPU 为两核总能力的 **89.68%（约 1.794 核）**，说明诊断环境也有明显
CPU 压力；不能排除调度影响，更不能把全部等待当成纯磁盘耗时。测量窗口 GC
计数/时间为零；JFR 的两次暂停（18.676 ms、0.179 ms）分别在首个测量请求前
约 322.572 ms、37.851 ms，均不覆盖此长尾。原始 JFR 保留 CPU/native stacks、
锁/park/文件事件；采样数量不是精确 CPU 时间占比。

### 849 ms 与剩余边界

历史 **849.582162 ms：NOT_REPRODUCED / NOT_ATTRIBUTABLE**。旧原始数据仅有
聚合直方图，没有请求 ID/阶段时间；本次 83.7 ms 的持久化等待证据不能倒填到旧请求。
没有再次追加计时测量。本轮已完成分段采集、Multi-Group 有界正确性/故障验证、
真实 Actions 与短诊断；专用机器上的正式 baseline、JRaft ABBA、持续容量/隔离、
多机故障和长稳仍 **NOT_RUN**，见 [专用 Runner 清单](DEDICATED-RUNNER-REMAINING.md)。

## 历史分析：原 1011.993 TPS / 849 ms 样本

分析日期：2026-10-27。范围：只复核已保存的原始数据和对应代码，**没有运行新 Benchmark，也没有修改生产代码**。

当前结论：**持久化及其串行等待是第一排查对象，Apply 读回/锁等待与轮询唤醒是第二排查对象；各阶段耗时占比和 849 ms 的具体根因仍为 NOT_VERIFIED。** 不是已定位的性能修复，也不是正式容量结论。

依据为 [Actions run 40450313597](https://github.com/smartscity/HyperRaft/actions/runs/40450313597)、[原始 ZIP](evidence/2026-10-27/quick-raw.zip)、代码 `f6ecd132c130118c6af38c0f47a9f38c36614871`。分析时 HEAD `3315585` 的 Java 源码与测量提交无差异。完整环境与验收见 [远程验收](GITHUB-ACTIONS-ACCEPTANCE.md)。不把本地正确性测试的 JFR 混入远程性能分析。

## 带耗时证据的链路

![写入链路与耗时证据](analysis/2026-10-27/write-path.png)

[可缩放 SVG](analysis/2026-10-27/write-path.svg)。蓝色是实测或注明方法的反算；橙色是代码支持的排查优先级，不表示已测得该处最慢。**未采集不等于 0 ms**。节点的 `park` 是空闲退避配置，实际等待可提前结束或超过配置值；不能直接把配置相加当作请求耗时。

| 节点 | 本次阶段耗时 | 代码已确认的工作或等待 | 调查意义 |
|---|---|---|---|
| Client admission / encode | 未采集 | 4 个提交线程、单个共享异步 Client、最多 8 个闭环请求 | 4 clients 不是 4 个独立进程/连接；8 不是每个 client 各 8 |
| Aeron RPC 发出/接收 | 未采集 | 有界发送队列；RPC 空闲 park 0.1 ms；同机 UDP | 包括排队、offer、轮询及调度，不能当成纯网络 RTT |
| Leader Dispatcher / append mailbox | 未采集 | 空闲 park 0.2 ms；batch cap 32；主动组批等待 0 ns | 本轮正常写最多 8 个在途，无法填满 32；实际批次大小未采集 |
| Leader local append | 未采集 | 同段正常 append：数据 force → 元数据临时文件 force → 原子 rename → 目录 force | 首查；每批摊销，不是每条请求固定三次 |
| Follower durable ACK | 未采集 | 复制/接收/排队 → 持久化 suffix → ACK | 可与 Leader append 重叠；稳定三节点多数派通常需要一个远端 ACK |
| Leader commitIndex publication | 未采集 | 多数派推进后，另一次元数据文件 force + 目录 force | 首查；属于 append/ACK 之后的串行持久化阶段 |
| State queue / read-back / apply | 未采集 | 空闲 park 1 ms；逐条读取日志并执行 Counter；读取与 append/commit 共用存储 monitor | 次查；业务计算轻不代表整个 Apply 阶段轻 |
| Response / Client callback | 未采集 | 等 appliedIndex 和匹配结果就绪；RPC 回包/解码/完成回调 | 此处才停止 E2E 计时；返回后重新入队的等待不在单请求延迟里 |
| Client E2E 总体 | P50 7.340032 ms；P99 13.172736 ms；Max 849.582162 ms | 从 execute 前到成功回调；包含上述依赖和等待 | 目前唯一有完整延迟分布的请求跨度 |

Leader/Follower 持久化仅在符合发送条件时重叠。应分析依赖上的关键路径，不把两路耗时直接相加，更不能相加或相减不同阶段的 P99。单个 Group 的状态按一个 stripe 顺序执行；配置 2 stripes 不会使同一 Group 的命令并行 Apply。

## 为什么只有约 1000 TPS

### 已确认：这个负载点被 8 个闭环名额和毫秒级响应时间约束

本次 20,286 次请求全部成功，分母是 **20.045583859 s**（包含 drain），TPS 为 **1011.993471614**。`BenchmarkRunner.closedTask` 在一次请求成功/失败回调后，才安排该条链路的下一次请求。没有开放式的无限发压。

对原始直方图按每个桶的上下界加权，可得到以下严格区间（右界不含；不是以 P50 冒充均值）：

| 从原始桶反算 | 结果 |
|---|---:|
| 平均成功请求延迟 | 7.848208–7.886961 ms |
| 平均处于计时跨度内的请求数：Σ请求耗时 / 测量总时长 | 7.942335–7.981553 |
| 8 个名额 / 实测 TPS，作为闭环周期参考 | 7.905189 ms |
| 去除 12 条超过 25 ms 的长尾后，其余请求的平均延迟 | 7.515224–7.552344 ms |

因此，名额基本占满，`约 8 / 7.9 ms ≈ 1000 TPS` 与测量相符。这说明该负载点的吞吐被响应等待反馈限制；**并不能证明系统容量只有 1000，也不能保证提高 inflight 会线性提升 TPS**。更大 inflight 可能改善 force 摊销，也可能增加排队；本轮没有做梯度测量。

### 第一排查对象：多次 durable force + 每副本串行 I/O + 小批次摊销

代码证据很明确：

- [LeaderAppendFlow](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) 第 56–90 行，提交本地 append 并允许复制重叠。
- [LogSegment](../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java) 第 160–180 行，每批写 segment 后 force；[FileLogStorage](../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) 第 122–131 行再发布 durable metadata。
- [AtomicStorageFile](../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java) 第 75–106 行，临时文件 force、rename、目录 force。
- [LeaderReplicationFlow](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) 的 `advanceCommit` 再调用 `log.commit(candidate)`，持久化完成后才触发 Apply。
- [ReplicaStorage](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) 只允许一个 pending I/O；[ReplicaAgent](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) 在 storage busy 时先等待完成，不能继续正常 drain 新 append/ACK。

正常同段 Leader 批次经历三次 append force，再经历两次 commit force；Follower 正常追加还需自己的 durable publication。三份存储都落在同一个 hosted VM 的 `/dev/root`，共享底层资源。不能将其解释成三块独立物理盘，也不能把各副本 force 次数直接相加为一次请求的串行时延。批次实际填充率、force 时长、设备队列长度均未采集。

以上使 durable path 成为**最有代码依据的候选**，但没有足够证据给出“磁盘占 80%”之类占比。不能通过删除 force、提前返回成功或放松 commit/apply 条件来验证性能；持久化顺序由 [写批处理设计](../engineering/Write-Batching-Implementation-2026-10-25.md) 约束。

### 第二排查对象：Apply 读回/存储锁，以及多层轮询调度

[ApplyGroup.nextCommittedEntry](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) 第 159–175 行逐条 `log.entry(next)`；`FileLogStorage.entry` 与 `append/commit` 都是 synchronized；`LogSegment.readRange` 每次打开 channel、分配缓冲区并读回记录。因此 Apply 可能等待正在 force 的存储锁，读取也有成本。页缓存可能命中，不能把每次 read 都说成物理磁盘读取。

[StateStripe](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) 第 198–207 行的空闲 park 是 1 ms；[ReplicaDispatcher](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaDispatcher.java) 第 69–80 行为 0.2 ms；[AeronWriteClient](../../hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/rpc/AeronWriteClient.java) 第 159–167 行及 [AeronWriteServer](../../hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/rpc/AeronWriteServer.java) 第 138–146 行为 0.1 ms。这些多次交接可能影响毫秒级延迟，但没有调度/锁 profile 证明各自占比。

环境只有 2 vCPU，实测进程峰值 39 线程。平均 CPU 为可用核总量的 36.713%，即约 **0.734 核**：不支持“整个进程持续用满两个核”的判断，但仍不能排除单线程瓶颈、短时调度抢占或虚拟机停顿。三个进程等价副本、Client 与共享 Aeron Driver 同 JVM，不能归因为真实跨机网络带宽不足。业务只有 Counter increment，当前没有证据把业务计算列为第一瓶颈。

## 849 ms 到底是什么

### 已确认：真实成功请求的精确 Max，不是桶宽误差或超时默认值

`LatencyHistogram.record` 用 `maximum.accumulateAndGet(value, Math::max)` 保存精确最大值；分位数才返回桶下界。`BenchmarkRunner` 用 `System.nanoTime()` 的差记录 execute 到回调，预热不记入正式直方图，启动选举、priming 和最终一致性验证不在该请求计时范围。30 s 请求超时不会自动生成 849 ms。测量后的 drain 影响 TPS 分母，但不是所有请求统一增加 45.58 ms。

原始尾部只有以下三个非空桶；25 ms 到 331 ms 之间无样本：

| 原始桶范围（左闭右开） | 请求数 | 能确认的事实 |
|---|---:|---|
| [331.350016, 333.447168) ms | 4 | 四条成功请求落在同一个桶 |
| [532.676608, 534.773760) ms | 4 | 四条成功请求落在同一个桶 |
| [847.249408, 851.443712) ms | 4 | 其中全局精确最大值为 849.582162 ms；四条都不超过此值 |

总共 12 条，占请求数 **0.059154%**，累计请求延迟约 6.845–6.879 s，占所有请求累计延迟 **4.279–4.320%**。这是多个并发请求的耗时之和，**不是系统停顿了 6.8 秒**。删除这些请求后的均值只是描述统计，不能据此宣称 TPS 会提升某个百分比。

每档恰好 4 条是值得追踪的线索：可能是同批等待，也可能是共享轮询/存储/调度停顿。但直方图没有请求 ID、开始时刻、日志 index 或批次 ID；**不能断言这是三个事件，不能因为配置有 4 个提交线程就断言一人一条，也不能定位发生在哪一秒**。

### 证据对各类解释的约束

| 候选 | 已有证据 | 当前判断 |
|---|---|---|
| GC 暂停 | 1 次 young GC，总计/最大 5 ms，old GC 0 | 记录到的 GC 不足以直接解释 849 ms；其他 safepoint/调度停顿未采集 |
| Leader 切换/选举 | elections 0、leaderTermChanges 0，失败/UNKNOWN_OUTCOME 0 | 不支持本次由选举恢复造成长尾 |
| 慢 force/文件系统或存储锁阻塞 | 关键路径存在多次 force 和共享 monitor | 优先候选；缺逐次 I/O/锁事件，无法确认 |
| JVM/VM 调度、Aeron/回包停顿 | 2 vCPU、共享 JVM、多个 poller；尾部成组 | 同样需排查；平均 CPU 无法排除此类短时停顿 |
| Raft/Aeron 重传 | [LeaderReplicationSession](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java) 由 100 ms heartbeat 算出 300 ms 请求重试阈值 | 332 ms 桶接近阈值只是线索；没有重传记录，534/849 ms 也不构成固定倍数证据 |
| 跨整个窗口持续积压 | 前/后半 P99 13.173/13.369 ms；pending 峰值均为 8，backlog 峰值 14/12 | 没有持续扩大证据；100 ms 采样可能遗漏短暂停顿 |

原始三个窗口的“TPS”按**请求开始窗口**归属成功样本，值为 1044.15 / 1077.15 / 921.60，P99 为 13.697 / 12.583 / 13.828 ms。它们不是按完成时间统计的每秒吞吐曲线，且没有 window Max；不能把第三窗较低的数直接当成 849 ms 就发生在第三窗的证据。CLOSED 模式没有采集生产者调度滞后，`maxScheduleLagNanos=0` / `scheduleMisses=0` 也不能证明无调度停顿。

## 如何补齐真正的逐点耗时（本次未执行）

当前原始包明确 `physicalObservation=false`，JVM 参数无录制配置，ZIP 中无 JFR、Prometheus 原始采样或逐请求 trace。靠聚合直方图无法逆推出各段耗时，也无法还原已经过去的那条 849 ms 请求。

如后续继续定位，应先补一个**短诊断采样**，保留现有 10 s 预热 + 20 s 测量以及任务不超过 10 min 的约束，而不是长时间容量矩阵。本次只提出采集要求，未触发执行：

1. 复用 [WriteTimeline](../../hyperraft-observability/src/main/java/io/hyperraft/observability/WriteTimeline.java) 的 RESERVED/SUBMITTED/DURABLE/SENT/ACK/COMMITTED/APPLIED/RESPONSE 与 [StorageIoObservation](../../hyperraft-observability/src/main/java/io/hyperraft/observability/metric/StorageIoObservation.java) 的队列、DATA/METADATA/DIRECTORY force；保存实际批次大小。
2. 确认 JFR 事件与对应源码版本绑定，采集 monitor wait/enter、park、GC/safepoint、CPU/调度和 I/O；标准文件写事件不等于 force 计时，必须保留真实 force 的跨度。现有 trace 的 APPLIED 标记位于 applier 返回处，不应混同所有回包条件已满足。
3. 为有限数量慢请求补齐 Client 开始/结束与 `(node, group, term, logIndex/batch)` 的关联，保留时间戳和跨线程交接；日志 index 只作 trace 关联，不能变成无界指标标签。仅节点级 histogram 不能还原请求关键路径。
4. 把正常样本与慢样本分别画成实测 waterfall，保留并行分支和未覆盖间隙；附同配置无诊断对照，不能把有诊断开销的样本当正式基线。

已有 ByteBuddy 工具针对更早的 `b49ff26`，见 [诊断工具说明](../../scripts/benchmark/diagnostics/README.md)，不能直接当成本次 `f6ecd13` 的有效埋点覆盖。若 20 s 内没有再出现长尾，结果必须写“未复现”，不能延长压测或宣称修复。

## 可复算材料与验证

[离线计算脚本](analysis/2026-10-27/analyze.py) 只读取归档 ZIP，校验 SHA-256、源码版本、请求数、全部分位数、精确 Max 所属桶和 TPS，再输出 [派生 JSON](analysis/2026-10-27/quick-analysis.json)：

```sh
python3 docs/benchmark/analysis/2026-10-27/analyze.py
```

本次该离线计算实际通过；链路图已经渲染检查。没有改动生产对象、状态归属、线程池、durability、wire/API 或成功条件；没有引入新运行时设计模式。此文是分析证据，不是新 Benchmark、故障复现或性能修复的验证。
