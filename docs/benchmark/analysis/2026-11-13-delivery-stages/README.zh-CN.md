# 两步结果返回优化：整体与逐步骤对比

D 是同探针未优化基线；A 逐条 Apply 通知；B 在 A 上分块清理并及时派发。36 组持续负载和 12 组冷首笔。对比 JRaft 1.4.1；参数 W1、32 条/批、同步持久化；三副本同 JVM、共享主机。CPU/堆分配为整个进程成本；不是生产容量或 zero-GC 证明。

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43429919913) · [Evidence](evidence.md) · [Publication audit / 最终验收](publication.md)

## 总：无阶段探针的全程及资源

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 21.350 / 190.038 / 341.497 | 2894.6 | 0.555 | 19.243 |
| fixed-default | H_S1 | 19.614 / 99.506 / 141.333 | 3148.8 | 0.597 | 22.698 |
| fixed-default | H_AFTER | 26.331 / 232.740 / 321.600 | 2376.4 | 0.688 | 22.810 |
| fixed-default | JRAFT | 9.457 / 38.107 / 48.415 | 6351.1 | 0.302 | 15.731 |
| fixed-history | H_BEFORE | 10.771 / 96.105 / 187.702 | 5718.3 | 0.306 | 19.005 |
| fixed-history | H_S1 | 15.009 / 226.920 / 246.308 | 4162.7 | 0.398 | 22.117 |
| fixed-history | H_AFTER | 15.996 / 188.858 / 294.617 | 3886.6 | 0.420 | 22.392 |
| fixed-history | JRAFT | 11.098 / 130.357 / 291.933 | 5612.6 | 0.236 | 15.307 |

**结论：两步改造及验证完成，但性能采用未通过。** B 默认全程和 CPU 比 D 更差，仍慢于 JRaft；具体得失与下一步见第 5 项分析。

测量日期：2026-11-13。当前生产代码与 B 相同；共同 Benchmark 来源 `044d6ce9412a59d603031fadb1d6715c646f6bd3`。测量后的改动仅补充离线分析、报告与证据，不是新一轮计时。

固定负载没有 Java agent/阶段探针，但 benchmark.observe 生产计数开启。512 条预热使用同 JVM 的另一套 fleet，计时 fleet 重建；history 先写入 4096 条历史再记录计数基线。堆分配不含 direct/native/mmap。三次轮换顺序的总位置为 7 或 8，不是完全均衡；不做独立请求显著性推断。生产 RPC 正确性有验证，网络客户端 RPC 性能并非本轮嵌入式计时对象。


累计顺序增量不是单独消融。逐次方向、Mean/P99、CPU/分配的原值见 [相邻增量](stage-increments.json)；不能相加 P99 或重叠阶段。

## 总：核心资源位置的左右对照

![核心资源位置耗时](overview.zh-CN.svg)

上述图来自每个版本 3 × 2048 条诊断请求。每项标出自己的 Mean/P99，不能相加分位数。1～5 是全程的顺序分区，等价路径仍为 1→9→12→3→4→5；2 = 9 + 12；9 包含 8 并与 6/7 重叠。12 只计 10/11 在请求等待内的部分：若 Apply 早于持久化完成标记，完整 11 的尾部会延伸到 12 之后；晚到标记单列，不能算成请求还在等待。完整 10/11 与父 12 的原始计时都保留。最终版融合存储命令时，7 与 11 也可能覆盖同一物理工作，禁止把它们相加当磁盘总耗时。J 的 10/11 是结构性 N/A，不是零。🧵=线程交接/排队，💾=持久化，🌐=传输及对端，🧠=内存，🧮=计算；JVM 尖峰需要具体同线程停顿证据，图标不是归因证明。

![Flow](flow.zh-CN.svg)

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 接纳与排队<br/>4.621 ms Mean / 34.245 ms P99"]
    H3["3. 🧮 业务计算<br/>0.069 ms Mean / 1.031 ms P99"]
    H4["4. 🧠 安装状态<br/>0.042 ms Mean / 0.781 ms P99"]
    H5["5. 🧵 返回业务结果<br/>3.586 ms Mean / 35.501 ms P99"]
    H6["6. 🧵 日志存储排队<br/>10.036 ms Mean / 160.041 ms P99"]
    H7["7. 💾 日志持久化<br/>4.973 ms Mean / 135.780 ms P99"]
    H8["8. 🌐 对端排队、落盘与 ACK<br/>16.907 ms Mean / 156.803 ms P99"]
    H9["9. 🧵 发送与持久化多数派<br/>35.826 ms Mean / 198.058 ms P99"]
    H10["10. 🧵 提交存储排队<br/>3.033 ms Mean / 57.420 ms P99"]
    H11["11. 💾 提交持久化<br/>3.380 ms Mean / 131.593 ms P99<br/>完整11；晚标记尾部可超出12"]
    H12["12. 🧵 提交派发至业务开始<br/>23.892 ms Mean / 168.787 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "包含" .-> H8
    H9 -. "重叠" .-> H6 --> H7
    H12 -. "仅请求等待内的部分" .-> H10 --> H11
    H7 -. "融合任务可重叠；不可相加" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 接纳与排队<br/>0.801 ms Mean / 8.451 ms P99"]
    J3["3. 🧮 业务计算<br/>0.050 ms Mean / 1.326 ms P99"]
    J4["4. 🧠 安装状态<br/>0.040 ms Mean / 1.173 ms P99"]
    J5["5. 🧵 返回业务结果<br/>0.067 ms Mean / 1.641 ms P99"]
    J6["6. 🧵 日志存储排队<br/>1.995 ms Mean / 32.540 ms P99"]
    J7["7. 💾 日志持久化<br/>2.008 ms Mean / 27.850 ms P99"]
    J8["8. 🌐 对端排队、落盘与 ACK<br/>10.341 ms Mean / 79.451 ms P99"]
    J9["9. 🧵 发送与持久化多数派<br/>13.754 ms Mean / 96.884 ms P99"]
    J10["10. 🧵 提交存储排队<br/>N/A"]
    J11["11. 💾 提交持久化<br/>N/A"]
    J12["12. 🧵 提交派发至业务开始<br/>6.713 ms Mean / 36.942 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "包含" .-> J8
    J9 -. "重叠" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.zh-CN.mmd)

![Stage 5](barriers.zh-CN.svg)

## 第 5 项：互斥子区间

| Span | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |
|---|---:|---:|---:|---|
| 5.N1 🧠 状态安装结束→索引可见 | 0.090 / 1.198 | 0.165 / 2.481 | 0.183 / 2.677 | N/A |
| 5.N2 🧵 索引可见→通知开始（含后续 Apply/进度发布） | 5.184 / 52.072 | 0.282 / 2.737 | 0.288 / 2.767 | N/A |
| 5.N3 🧵 通知开始→响应决定 | 3.371 / 28.651 | 1.169 / 6.016 | 2.358 / 29.983 | N/A |
| 5.N4 🧠 响应决定→本收条清理入队完成 | 0.133 / 1.427 | 0.144 / 1.539 | 0.168 / 2.078 | N/A |
| 5.N5 🧵 清理入队完成→实际派发 | 4.952 / 28.816 | 0.941 / 10.693 | 0.535 / 6.650 | N/A |
| 5.N6 🧵 派发开始→调用方收到结果 | 0.034 / 0.663 | 0.060 / 1.048 | 0.054 / 0.906 | N/A |

5.N1～5.N6 是新增互斥视图，原有 5.1～5.6 细节保留，不能将两套视图相加。每条请求六段严格闭合到第 5 项。“通知开始→响应决定”从通知调用开始计时，包含通知调用本身与 worker 接手，不能全部叫队列等待。清理完成到派发包含其他收条清理、先前回调及线程停顿，不是纯清理 CPU。J 无这两道 H 批次门槛，用完整第 5 项及全程比较，不伪造零耗时。

### 等待窗口内实际观察到的工作（重叠视图，不再相加）

| Overlay | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |
|---|---:|---:|---:|
| 通知之前的后续业务 | 1.102 / 14.611 | 0.000 / 0.000 | 0.000 / 0.000 |
| 清理后到派发之间的其他收条清理 | 0.477 / 3.987 | 0.063 / 1.148 | 0.033 / 0.662 |
| 清理后到派发之间的先前回调 | 0.780 / 5.045 | 0.184 / 2.742 | 0.074 / 1.361 |

### 将两道门槛中的工作继续分开（各自互斥）

| Parent / child | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |
|---|---:|---:|---:|
| 通知前：后续完整 Apply（含结果编码） | 2.039 / 26.416 | 0.000 / 0.000 | 0.000 / 0.000 |
| 通知前：前面请求的通知调用（墙钟） | 0.410 / 3.921 | 0.000 / 0.000 | 0.000 / 0.000 |
| 通知前：剩余时间（进度发布、探针及暂停等） | 2.735 / 24.070 | 0.282 / 2.737 | 0.288 / 2.767 |
| 通知到决定：同 worker 的其他清理 | 0.452 / 4.729 | 0.047 / 0.628 | 0.101 / 1.477 |
| 通知到决定：同 worker 的先前回调 | 0.061 / 1.469 | 0.053 / 1.210 | 0.205 / 4.445 |
| 通知到决定：剩余未归因时间 | 2.858 / 26.649 | 1.069 / 5.490 | 2.052 / 25.478 |
| 本收条清理：七个已测操作 | 0.027 / 0.453 | 0.025 / 0.426 | 0.031 / 0.517 |
| 本收条清理：决定及操作间剩余时间 | 0.105 / 1.280 | 0.120 / 1.470 | 0.136 / 1.823 |
| 派发前：其他收条清理 | 0.477 / 3.987 | 0.063 / 1.148 | 0.033 / 0.662 |
| 派发前：前面回调（扣除嵌套清理） | 0.780 / 5.045 | 0.184 / 2.742 | 0.074 / 1.361 |
| 派发前：上述操作之外的剩余时间 | 3.695 / 24.084 | 0.694 / 8.217 | 0.428 / 6.076 |

前三行合成“索引可见→通知”；接着三行合成“通知→响应决定”；再两行合成“响应决定→清理完成”；最后三行合成“清理完成→派发”。逐请求纳秒闭合，P99 不相加。剩余时间是未归因，不等于空闲或操作系统调度。APPLY_EXECUTE 是墙钟，仍可含暂停；不应解释成纯业务 CPU。

### 先说结论：两道门槛缩短了，但整条路径没有优化成功

正确性门禁与 Benchmark 数据资格 PASS；性能采用结论是 **未通过**。B 是当前试验分支的已测实现，不是推荐替换基线的发布版本。A 只有默认负载收益，history 三次均退步；B 不能因局部清理后等待降低而宣称成功。旧代码和旧报告保留，本轮不自动追加改造或计时。

| 相邻改动 / 负载 | Mean Δ | P99 Δ | CPU/request Δ | Heap/request Δ | 重复方向（Mean / P99） |
|---|---:|---:|---:|---:|---|
| H_BEFORE → H_S1 / fixed-default | -8.13% | -47.64% | +7.62% | +17.96% | 2降1升 / 2降1升 |
| H_BEFORE → H_S1 / fixed-history | +39.35% | +136.12% | +30.05% | +16.38% | 3升 / 3升 |
| H_S1 → H_AFTER / fixed-default | +34.25% | +133.90% | +15.12% | +0.49% | 1降2升 / 1降2升 |
| H_S1 → H_AFTER / fixed-history | +6.57% | -16.77% | +5.52% | +1.24% | 1降2升 / 1降2升 |

history 的 B 合并 P99 下降，仍有 2/3 次单独 P99 上升；合并原始请求的分位数不是三次分位数的平均。少量重复和共享主机不支持永久排除某种设计。

**第一步做对了什么。** 索引已可见到通知开始从 5.184 → 0.282 ms。窗口里的“后续完整 Apply”从 2.039 ms 变成 0，已测 6144 条请求都不再等后面的业务 Apply；通知也不再排在前面请求的批尾通知之后。这直接验证了第一道门槛已经解除。

**为什么全程没有跟着降。** 在同一诊断总体中，第 5 项省了 11.002 ms，第 12 项却增加 11.497 ms，其中提交已通知 State、等待本笔业务开始的时间从 3.801 增至 15.716 ms。也就是说，许多请求从“自己做完后等别人”变成“还没轮到自己做，就在前面等”。A 把进度发布和通知放进逐条 Apply 的串行循环；每笔发布都会构造管理快照并格式化时间。这是源码确认的新逐条成本，不能说只是调度慢；但尚未独立量出它对全部 11.497 ms 的贡献。

**第二步做对了什么、又损失在哪里。** 清理完到派发从 0.941 降至 0.535 ms，省 0.406 ms；但通知到响应决定从 1.169 增至 2.358 ms，多等 1.189 ms，导致第 5 项反而从 2.761 增至 3.586 ms。清理 worker 仍负责执行回调：它提前派发一小批时，后面的收条还没被处理。新增等待中，同 worker 的其他清理和先前回调合计多约 0.206 ms，剩余增加约 0.983 ms 仍未归因，不能全归为回调或抢锁。

### 额外代价：不是同样的工作更早返回那么简单

| Workload | Variant | Leader entries | 实际追加批数 | 平均条/批 | DATA forces | METADATA forces |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 12288 | 938 | 13.100 | 938 | 1347 |
| fixed-default | H_S1 | 12288 | 1549 | 7.933 | 1549 | 1928 |
| fixed-default | H_AFTER | 12288 | 1489 | 8.253 | 1489 | 1864 |
| fixed-history | H_BEFORE | 12288 | 887 | 13.853 | 887 | 1274 |
| fixed-history | H_S1 | 12288 | 1390 | 8.840 | 1390 | 1746 |
| fixed-history | H_AFTER | 12288 | 1311 | 9.373 | 1311 | 1634 |

同样 12288 笔默认请求，A 的 Leader 追加批数从 938 增至 1549，平均批量从 13.100 降到 7.933；history 也从 887 增至 1390 批。更早逐条回包会改变闭环驱动补充请求的节奏，真实小批次变多已经测到；“具体多少差额由此引起”仍不是独占归因。B 比 A 的批数略少，但 CPU 和默认全程反而更差，不能再用“批数多”解释所有退步。

这些数来自独立节点的前后采样差，Leader 的记录覆盖恰为 12288 条。三节点采样不是同时进行：B/default 有一个 Follower 多统计 1 条，故不声称三节点数据精确等于请求总体。force 是日志层成功调用计数，不是全主机 fsync 或物理磁盘独占时间。J 没有等价原生计数，N/A；堆分配不含 direct/native。

[Physical counters](physical-counters.json) · [Trial directions](stage-increments.json) · [Exclusive wait details](delivery-wait-detail.json)

### JRaft 为什么仍快，下一步具体改什么

本轮 JRaft 适配器在当前请求业务 Apply 和结果编码完成后，直接完成该请求的 Future，再进入下一条。它确实返回同一个账户结果；没有 H 的逐笔管理快照发布、独立收条清理和跨线程结果派发链。H 保留回调隔离有正确性和资源隔离价值，但这部分功能成本仍在；不能通过“让任意用户回调在 State 上执行”来偷掉比较中的成本。J 的完整第 5 项为 0.067 ms，B 为 3.586 ms，二者差额不是磁盘或网络优化能直接解决的。

1. **先减逐条发布的成本，保留逐条完成语义。** 把管理显示所需的时间字符串格式化移到读取快照时；发布保留不可变索引、状态、版本和原始时间，保证回调看到的 appliedIndex 仍已发布。单独验证 State 串行工作、12.4、CPU/分配与 history 全程；这一步尚未实施。
2. **解决提前回包后的小批次。** 在接纳/存储已有有界机制内合并可一起写的日志，不重新把已 Apply 的请求扣到整批结束。按同样成功请求数看实际批量、force 次数及低负载 P99，保持索引、term 和同步持久化；尚未运行。
3. **B 暂不作为性能改进采用。** 不再靠把 8 改成另一个数字解决。先补齐 ready 信号产生、stripe 已调度、worker 开始、Group 被选中、收条被取走五个关联点，拆掉剩余约 2.052 ms 的“通知到决定”未归因时间。若证实回调阻塞收条决定，再评审使用已有共享执行资源的有界派发分离，保留回调顺序、关闭/失败和 exactly-once；不新建每 Group 线程。

以上是下一轮候选方案，不是本轮已经实现或已验证的收益。

## 分：1～12 项逐步骤对照

### 1. 准入等待

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 2.609 / 18.737 | 4.172 / 24.329 | 4.621 / 34.245 | 0.801 / 8.451 | +3.820 ms / +476.92% |

请求从调用方进入有界队列，再等协议线程取走这一批、检查请求并预留日志索引。

请求先入有界队列，再由唯一协议线程 检查并预留索引。这个线程 还负责 ACK、存储回执和提交检查，接纳机会要与这些工作共享。J 的 Apply 消费者也攒批，但复制器和磁盘消费者独立推进；它仍有锁、队列容量和调度等待。J 第 1 项结束在日志管理器入口，比 H 的索引预留终点更早，因此不能把全部差额归为协议线程忙。H 已能在前批落盘期间接纳后批，旧的“只能有一个 APPEND”解释不适用。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 本轮未改接纳。若仍慢，按子段区分请求已经排队但 owner 未取走、owner 正在处理其他工作、索引预留本身；下一次只优化最大的已测区间。保留有界队列、索引顺序和任期检查，用同口径第 1+9 项及全程验收，避免把等待后移。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. 接纳至 Apply（9+12）

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 37.351 / 402.516 | 48.700 / 201.111 | 59.718 / 211.739 | 20.467 / 98.518 | +39.251 ms / +191.77% |

日志已经接纳，业务还没开始；请求在等复制、持久化以及业务执行线程接手。

这不是单独干活的步骤，而是从接纳到 Apply 的总等待；它恰好被第 9 和第 12 项分开。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 第 2 项是总等待，不应另加线程或单独优化；先用第 9/12 项定位到底是提交前还是 Apply 前。用两段逐请求闭合检查排除重复计时。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. 业务计算

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 0.037 / 0.595 | 0.058 / 0.914 | 0.069 / 1.031 | 0.050 / 1.326 | +0.019 ms / +39.09% |

状态机线程正在执行这笔账户业务的计算。

两边执行同一账户算法；墙钟差额没有独立区分 CPU、缓存、JIT、分配和暂停。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 若计算仍占主要差额，先关联账户计算的分配、编码和同线程暂停；只减少重复计算或分配，不改变账户业务结果。固定业务输入验证结果和无探针全程，本轮未测试新的算法。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. 状态安装

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 0.030 / 0.560 | 0.041 / 0.753 | 0.042 / 0.781 | 0.040 / 1.173 | +0.001 ms / +3.45% |

计算已经完成，状态机正在把结果安装为新的内存业务状态。

两边安装相同业务状态。短方法里出现长尾不等于业务变复杂，需要同线程与具体分配证据。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 保持状态安装顺序与计算结果一致。若尾部突出，核对状态复制、对象分配及暂停证据，再决定是否复用不可变结果；不凭短方法的长尾认定锁竞争。本轮未改状态安装。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. 结果交付

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 13.763 / 88.973 | 2.761 / 17.741 | 3.586 / 35.501 | 0.067 / 1.641 | +3.520 ms / +5290.86% |

业务已经 Apply 完成，但调用方还没收到结果；这里等通知、收条清理和结果派发。

两边都返回真实计算结果。H 在 Apply 后通知结果分区，再做收条清理与派发；J 在 FSM 回调里完成 Future。H 多了有意隔离业务回调的线程交接，已不轮询提交/Apply。

已尝试：A 提前逐条通知，B 分块退休后派发；相邻结果和子段见上。真实收益必须同时体现在无阶段探针全程、P99 和资源，不能只凭局部等待下降。

**下一步与验证。** A 与 B 分别检验两道批次门槛。后续只针对仍大的互斥子段：通知前剩余时间看进度发布，通知到决定看结果 worker 接手，派发前看其他清理/回调与剩余。不能把回调放回 State 线程，也不能在 Apply 前成功。进一步方案尚未运行。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

[Apply notification](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) · [Exclusive evidence](delivery-wait-detail.json)

### 6. 存储任务排队

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 8.925 / 230.514 | 5.930 / 137.027 | 10.036 / 160.041 | 1.995 / 32.540 | +8.041 ms / +403.03% |

日志已经接纳，但存储线程还没开始这批写入；这里等存储任务准备和队列里的前序工作。

接纳后还可能有旧存储任务在前面；自主消费者按 FIFO 执行，不能越过依赖。J 也有日志落盘队列。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 若存储排队增加，先对照实际批次和在途任务，判断是否更早返回结果使下一批更早进入。不能越过 FIFO 依赖；下一次可验证有界合批，但须同时看低负载尾部和跨 Group 公平性。本轮未调存储批次。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader 日志持久化

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 4.157 / 79.215 | 2.938 / 39.339 | 4.973 / 135.780 | 2.008 / 27.850 | +2.965 ms / +147.66% |

存储线程正在写这一批日志，并把恢复所需的信息强制持久化。

H 先同步日志数据，再发布可恢复的元数据；J 同步 RocksDB WriteBatch。零拷贝或换传输不能消除 force。最终兼容融合只共享可共享的元数据发布，不允许业务在持久化前成功。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 先核对日志数据和恢复元数据各自 force 的次数、批次大小与耗时，再判断有界合批是否值得。不能关闭 sync、减少崩溃恢复所需信息，或将同步成功替换成内存入队成功。本轮保留原持久化路径。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. 首次发送至 ACK

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 11.634 / 74.704 | 13.551 / 83.802 | 16.907 / 156.803 | 10.341 / 79.451 | +6.566 ms / +63.50% |

Leader 已经首次发送，正在等对端接收、落盘、返回 ACK，并处理这个 ACK。

这段含网络、对端排队/落盘、ACK 回程和 Leader 消费；不是纯网络 RTT。首 ACK 来自哪个对端必须由身份关联确认，不能拿所有对端均值替代。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 按首次 ACK 对端身份看网络送达、对端排队/落盘和 ACK 返回；只优化最大的已确认部分。保持 W1 与每批 32 条可比。网络时间包含对端工作，不能用换协议解释所有差额；本轮未换传输。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. 接纳至提交派发

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 25.996 / 300.772 | 25.848 / 163.314 | 35.826 / 198.058 | 13.754 / 96.884 | +22.071 ms / +160.47% |

请求已接纳；先等首次发送，再等持久化多数派，最后等提交任务被派发。

H 与 J 都能从已接纳的内存日志发复制。H 提交仍要求 Leader 本地持久化及多数派；J 按各副本持久化投票，三副本中两个 Follower 可构成多数派，不要求每次都含 Leader 本地磁盘票。两边都要执行 Apply 并返回真实结果。慢可以发生在发前、等 ACK 或 ACK 回来后到提交派发三个不同位置；9A/9B/9C 必须分别看。H 的 `SENT` 在复制调用返回后记录，现有实现将外层编码交给网络线程，部分成本可能从 9A 转入 8.1；网络线程可抢先执行，转移量并不固定。因此任何 9A 降低要与 8.1、整个 9 及无 agent 全程、CPU、堆分配一起判断。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 分别看发前、首次发送到 ACK、ACK 到提交派发。若结果返回优化只改变这些区间，先核对实际批次与请求到达节奏，不能当成提交算法改进。下一步只改最大剩余子段，保留本地持久化、term 和多数派条件。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. commit 任务排队

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 3.594 / 53.902 | 1.431 / 19.770 | 3.033 / 57.420 | N/A | N/A |

H 的提交任务已经派发，正在排队等存储线程开始执行；J 没有同口径的独立任务。

H 把提交进度持久化，必须排在所依赖的日志之后；J 普通路径没有对应的独立提交位置写盘任务。H 队列里的等待是真实工作依赖及消费者调度，不是 J 漏测。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 本轮不取消提交持久化任务；J 的 N/A 不能当作可直接删掉 H 任务的依据。若排队仍大，关联前序 append、合并提交和消费者开始时刻，验证减少重复任务，而非绕过日志依赖。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

### 11. commit 元数据持久化

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 2.166 / 28.372 | 2.004 / 19.860 | 3.380 / 131.593 | N/A | N/A |

H 的存储线程正在执行提交任务，把已提交位置变成崩溃后可恢复的信息；J 没有这个独立步骤。

H 在已提交位置可恢复后才允许 Apply，J 无此独立任务。这里还包括存储线程的任期与本地位置校验；任期查询查的是内存索引，不是额外读盘，所以 11 并非纯磁盘服务时间。兼容融合可能让提交同步与后续 APPEND 共用元数据发布，11 仍是该提交的服务区间，可与 7 重叠。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 按子操作核对校验、数据/元数据发布及晚记录标记；完整任务可能延伸到 Apply 后。先分清请求真正等待了多少，再讨论优化。不可用删持久化或改变恢复语义来获得表面收益。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

### 12. 提交派发至 Apply

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 11.355 / 89.983 | 22.852 / 107.164 | 23.892 / 168.787 | 6.713 / 36.942 | +17.179 ms / +255.91% |

提交已派发，但业务还没开始；H 等提交持久化和状态机线程接手，J 等 FSM 执行到这笔请求。

H 包括提交排队、持久化、协议线程收取和 State 开始工作；J 是 FSM 通知/取日志及前序请求。已在运行的 State 能先看见持久化发布，因此不能强行说所有请求都等协议线程收取回执。

本轮未直接改动此步骤。计时差额已测；跨步骤调度、批次变化的独占贡献仍 UNKNOWN，不能用墙钟推断 GC 或唯一根因。保留既有语义，先结合第 5 项和全程判断是否发生等待转移。

**下一步与验证。** 区分提交完成条件、State 排队和前序业务 Apply。A 改的是后续通知位置，可能同时改变 State 每批执行节奏；应结合第 3/4/5 项和全程看收益。不要把已越过 Apply 的第 11 项尾部再次相加。

[源码／计时归属](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## 子步骤：把等待拆到可判断的位置

准入 schema 2 在一整批已取出时先记共同时间，再逐条发原有标记。原 1～12 和旧 1.3/1.4 均保留。新版 1.1+1.2+1.3v2+1.4v2 与旧版四段各自等于第 1 项；不要把两种视图相加。观察偏移是记时边界差异，不能直接当成生产可节省时间。入队标记在 offer 方法开始时记录，共同出队在 drain 返回之后，因此 1.3v2 也包含入队/取出操作、观察成本和线程停顿，不是纯排队。J 无这组 H 专用标记，细项为 UNKNOWN。

### 第 1 项：修正后与旧边界并列

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 驱动→运行时入口 🧵 | 0.133 / 2.109 | 0.241 / 3.984 | UNKNOWN |
| 1.2 入口→入队观察 🧠 | 0.038 / 0.899 | 0.059 / 1.366 | UNKNOWN |
| 1.3v2 入队→整批共同出队 🧵 | 2.010 / 13.335 | 3.621 / 26.307 | UNKNOWN |
| 1.4v2 整批出队→预留索引 🧠 | 0.428 / 4.057 | 0.701 / 8.433 | UNKNOWN |
| 1.3旧 入队→逐条出队标记（另一视图） | 2.129 / 14.282 | 3.797 / 27.738 | UNKNOWN |
| 1.4旧 逐条出队标记→预留（另一视图） | 0.309 / 3.150 | 0.525 / 7.821 | UNKNOWN |
| 观察偏移：共同出队→逐条标记（不可重复相加） | 0.119 / 1.634 | 0.176 / 2.405 | UNKNOWN |

### 实际日志批大小：检查是不是小批次增加了工作

下面按 Leader DURABLE 的真实批次计数，覆盖每个版本全部 6144 条诊断请求。批次数不等于 fsync 次数，不能把这个表和无 agent 物理指标混算；J 没有同口径批次标记，保留 UNKNOWN。

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 595 | 10.326 |
| H_S1 | 6144 | 758 | 8.106 |
| H_AFTER | 6144 | 750 | 8.192 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### 第 12 项：等提交、等落盘、等收取、等 State

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 等提交记录开始执行 🧵 | 3.594 / 53.902 | 3.033 / 57.420 | UNKNOWN |
| 12.2 执行/发布观察窗口 💾🧵 | 2.166 / 28.372 | 3.380 / 131.593 | UNKNOWN |
| 12.3 Apply 之前出现的回执分界 🧵 | 1.794 / 23.661 | 4.514 / 36.820 | UNKNOWN |
| 12.4 已发布进度→状态机开始计算 🧵 | 3.801 / 37.113 | 12.966 / 50.344 | UNKNOWN |

schema 2 明确保留三种实际顺序。回执在 Apply 前：沿用原四段。持久化标记≤Apply<回执：12.3 为 0，12.4 是持久化标记到 Apply，晚到回执单独记录，不能说请求还在等它。若 Apply 甚至早于持久化完成标记：12.2 只表示执行开始到 Apply 的观察窗口，真实 force/发布分界 UNKNOWN。标记在持久化发布之后记录，晚标记不代表提前 Apply。原始时刻、带正负号的偏移与旧交集视图均保留；父 10/11 的完整服务区间不变，父 12 精确闭合。

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 401 / 6144 | 0 / 6144 |
| H_S1 | 339 / 6144 | 1 / 6144 |
| H_AFTER | 261 / 6144 | 0 / 6144 |
| JRAFT | N/A | N/A |

### 第 8/9 项：发前、对端与回执

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A 接纳→首次发送 🧵 | 12.885 / 232.299 | 18.166 / 179.835 | 3.166 / 35.830 |
| 9B 首次发送→ACK（第 8 项）🌐💾 | 11.634 / 74.704 | 16.907 / 156.803 | 10.341 / 79.451 |
| 9C ACK→提交派发 🧵 | 1.476 / 26.387 | 0.752 / 11.336 | 0.248 / 4.357 |
| 8.1 发出→对端入口 🌐 | 2.549 / 8.475 | 3.112 / 9.545 | UNKNOWN |
| 8.2 首 ACK 对端排队 🧵 | 0.336 / 1.867 | 0.519 / 3.977 | UNKNOWN |
| 8.3 首 ACK 对端落盘 💾 | 5.180 / 69.641 | 7.167 / 149.375 | UNKNOWN |
| 8.4 对端落盘→回 ACK 🧵 | 0.158 / 1.925 | 0.295 / 2.751 | UNKNOWN |
| 8.5 ACK 回程→Leader 消费 🌐🧵 | 3.412 / 14.158 | 5.815 / 29.713 | UNKNOWN |
| 8.3.1 首 ACK 对端强制持久化日志数据 💾 | 2.740 / 59.745 | 4.069 / 147.703 | UNKNOWN |
| 8.3.2 首 ACK 对端强制持久化元数据 💾 | 1.261 / 15.467 | 1.138 / 28.171 | UNKNOWN |
| 8.3.3 首 ACK 对端强制持久化目录 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 对端持久化内未单列工作 🧵🧠 | 1.178 / 15.495 | 1.960 / 16.012 | UNKNOWN |
| 所有对端排队（独立样本组） | 0.393 / 2.222 | 0.594 / 4.276 | 1.606 / 24.456 |
| 所有对端持久化（独立样本组） | 5.886 / 109.889 | 8.232 / 158.028 | 2.645 / 38.718 |
| 12 等待内的前序业务重叠 | 1.275 / 15.267 | 2.795 / 13.753 | 2.552 / 17.268 |
| 12 其余等待 | 10.080 / 89.900 | 21.097 / 167.969 | 4.161 / 27.099 |

9A+9B+9C 按同一请求等于 9；9C 仍可能包含等待本地持久化，不全是提交派发调度。所有对端样本不能加入首 ACK 路径。重发后若不能识别具体尝试，相关全量子项为 UNKNOWN，保留父项和已知子集，不能删掉慢请求。

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_S1 | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A：本地持久化标记之后，还在做什么

这里只分解 max(首次发送−本地持久化标记, 0)，不是整个 9A；提前发送的请求贡献 0，全部保留。窗口占用与协议线程工作可能同时发生，按既定优先级分配成互斥区间；分类是观察到的工作，不是独占根因。标记晚于持久化发布，所以“早于标记发送”不能直接证明早于物理 force。

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1698 / 6144 | 3.330 / 17.874 |
| H_S1 | 1146 / 6144 | 4.059 / 15.783 |
| H_AFTER | 1210 / 6144 | 4.642 / 22.049 |
| JRAFT | 3075 / 6144 | 0.917 / 7.335 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.829 / 4.946 |
| H_BEFORE | 复制调度内其余工作 (`PUMP_OTHER`) | 0.231 / 2.256 |
| H_BEFORE | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.230 / 3.977 |
| H_BEFORE | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.202 / 3.088 |
| H_BEFORE | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.189 / 1.793 |
| H_BEFORE | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.185 / 1.922 |
| H_BEFORE | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.171 / 2.053 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.155 / 2.437 |
| H_BEFORE | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.136 / 1.534 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.111 / 1.567 |
| H_BEFORE | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.110 / 1.602 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.102 / 1.780 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.081 / 1.616 |
| H_BEFORE | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.080 / 0.776 |
| H_BEFORE | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.079 / 0.986 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.076 / 1.195 |
| H_BEFORE | 协议线程 处理 ACK (`INBOX_ACK`) | 0.060 / 1.257 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.059 / 0.865 |
| H_BEFORE | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.049 / 0.780 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.043 / 1.223 |
| H_BEFORE | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.035 / 0.551 |
| H_BEFORE | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.030 / 0.299 |
| H_BEFORE | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.017 / 0.377 |
| H_BEFORE | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.013 / 0.251 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.012 / 0.294 |
| H_BEFORE | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.010 / 0.213 |
| H_BEFORE | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.010 / 0.233 |
| H_BEFORE | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.008 / 0.059 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.005 / 0.118 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.085 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.002 / 0.134 |
| H_BEFORE | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.002 / 0.000 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.000 |
| H_BEFORE | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_BEFORE | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.000 |
| H_BEFORE | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.000 |
| H_AFTER | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.109 / 7.030 |
| H_AFTER | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.435 / 4.538 |
| H_AFTER | 复制调度内其余工作 (`PUMP_OTHER`) | 0.370 / 3.332 |
| H_AFTER | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.270 / 2.755 |
| H_AFTER | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.241 / 1.690 |
| H_AFTER | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.196 / 2.146 |
| H_AFTER | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.192 / 4.869 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.162 / 2.279 |
| H_AFTER | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.158 / 1.304 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.155 / 2.749 |
| H_AFTER | 协议线程 处理 ACK (`INBOX_ACK`) | 0.152 / 1.812 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.144 / 2.207 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.142 / 2.111 |
| H_AFTER | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.116 / 1.642 |
| H_AFTER | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.113 / 2.520 |
| H_AFTER | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.110 / 1.914 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.092 / 1.976 |
| H_AFTER | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.086 / 1.623 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.081 / 1.762 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.072 / 1.659 |
| H_AFTER | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.049 / 0.800 |
| H_AFTER | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.044 / 1.178 |
| H_AFTER | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.036 / 0.997 |
| H_AFTER | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.035 / 0.733 |
| H_AFTER | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.028 / 0.735 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.021 / 0.582 |
| H_AFTER | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.014 / 0.075 |
| H_AFTER | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.010 / 0.059 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 / 0.092 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.003 / 0.055 |
| H_AFTER | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.002 / 0.091 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.001 / 0.011 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.000 / 0.000 |
| H_AFTER | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_AFTER | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.001 |
| H_AFTER | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.001 |
| H_AFTER | 处理心跳 (`HEARTBEAT`) | 0.000 / 0.000 |
| JRAFT | J 进入发送准备调用之前 (`J_BEFORE_PREPARATION`) | 0.647 / 5.427 |
| JRAFT | J 当前发送调用内的准备 (`J_SEND_PREPARATION`) | 0.270 / 3.886 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

## 第 5 项三个版本的流程对照

```mermaid
flowchart LR
  subgraph D["D: 改造前"]
    direction TB
    D1["🧠 状态安装结束→索引可见<br/>0.090 / 1.198 ms Mean / P99"]
    D2["🧵 索引可见→通知开始（含后续 Apply/进度发布）<br/>5.184 / 52.072 ms Mean / P99"]
    D3["🧵 通知开始→响应决定<br/>3.371 / 28.651 ms Mean / P99"]
    D4["🧠 响应决定→本收条清理入队完成<br/>0.133 / 1.427 ms Mean / P99"]
    D5["🧵 清理入队完成→实际派发<br/>4.952 / 28.816 ms Mean / P99"]
    D6["🧵 派发开始→调用方收到结果<br/>0.034 / 0.663 ms Mean / P99"]
    D1 --> D2 --> D3 --> D4 --> D5 --> D6
  end
  subgraph A["A: 逐条 Apply 通知"]
    direction TB
    A1["🧠 状态安装结束→索引可见<br/>0.165 / 2.481 ms Mean / P99"]
    A2["🧵 索引可见→通知开始（含后续 Apply/进度发布）<br/>0.282 / 2.737 ms Mean / P99"]
    A3["🧵 通知开始→响应决定<br/>1.169 / 6.016 ms Mean / P99"]
    A4["🧠 响应决定→本收条清理入队完成<br/>0.144 / 1.539 ms Mean / P99"]
    A5["🧵 清理入队完成→实际派发<br/>0.941 / 10.693 ms Mean / P99"]
    A6["🧵 派发开始→调用方收到结果<br/>0.060 / 1.048 ms Mean / P99"]
    A1 --> A2 --> A3 --> A4 --> A5 --> A6
  end
  subgraph B["B: 加上分块派发"]
    direction TB
    B1["🧠 状态安装结束→索引可见<br/>0.183 / 2.677 ms Mean / P99"]
    B2["🧵 索引可见→通知开始（含后续 Apply/进度发布）<br/>0.288 / 2.767 ms Mean / P99"]
    B3["🧵 通知开始→响应决定<br/>2.358 / 29.983 ms Mean / P99"]
    B4["🧠 响应决定→本收条清理入队完成<br/>0.168 / 2.078 ms Mean / P99"]
    B5["🧵 清理入队完成→实际派发<br/>0.535 / 6.650 ms Mean / P99"]
    B6["🧵 派发开始→调用方收到结果<br/>0.054 / 0.906 ms Mean / P99"]
    B1 --> B2 --> B3 --> B4 --> B5 --> B6
  end
  D ~~~ A ~~~ B
```

![Delivery](delivery.zh-CN.svg)

[Mermaid](delivery.zh-CN.mmd)

## 冷首笔与更细子步骤

每个引擎、每个探针配置 3 次新 JVM 首笔；没有前一笔业务，但有选主和 NO_OP。仅 3 次，P99/TPS 为 N/A，不与持续负载混算。表中方法 self 排除了已观测子调用，仍包含未打点调用、observer 和线程停顿，不是 CPU 指令级“原子”。

旧/新内部类只在存在并实际被调用时记录。例如旧 PeerProtocolCodec.encode 与新 Encoding.writeTo 是不同实现路径；缺少某个方法不等于零耗时，不能用方法行的消失作为提速证据。共有的父区间与无 agent 全程仍是比较依据。

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 33.569 |
| probe-free | JRAFT | 1 | 16.789 |
| probe-free | JRAFT | 2 | 11.778 |
| probe-free | HYPERRAFT | 2 | 43.349 |
| probe-free | HYPERRAFT | 3 | 31.358 |
| probe-free | JRAFT | 3 | 16.337 |
| diagnostic | HYPERRAFT | 1 | 77.610 |
| diagnostic | JRAFT | 1 | 23.520 |
| diagnostic | JRAFT | 2 | 23.583 |
| diagnostic | HYPERRAFT | 2 | 76.163 |
| diagnostic | HYPERRAFT | 3 | 112.600 |
| diagnostic | JRAFT | 3 | 25.400 |

### HYPERRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 24.249 | 24.249 | `io.hyperraft.server.write.GroupWrites.accept` 18.640; `io.hyperraft.server.write.GroupWrites.receipt` 2.226; `UNOBSERVED` 1.378; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.098; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.371; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.217; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.167; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.034; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.027; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 24.249 → 24.765 | 0.516 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.356; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.160 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 24.765 → 25.655 | 0.890 | `UNOBSERVED` 0.890 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 25.655 → 26.236 | 0.580 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.294; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.165; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.073; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 67.312 → 69.496 | 2.184 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.132; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 计算完成→状态安装完成 | 69.496 → 72.212 | 2.715 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.624; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.038; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.013; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 72.212 → 73.178 | 0.967 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.397; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.313; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.162; `io.hyperraft.runtime.state.WriteApplication.applied` 0.032; `UNOBSERVED` 0.023; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply完成→结果发布 | 73.178 → 73.354 | 0.176 | `UNOBSERVED` 0.176 |
| 5.3 🧵 结果发布→结果线程消费 | 73.354 → 73.567 | 0.213 | `UNOBSERVED` 0.213 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 73.567 → 73.619 | 0.052 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.044; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 73.619 → 75.276 | 1.657 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.641; `io.hyperraft.server.write.PendingWrites.finish` 0.319; `io.hyperraft.server.write.WriteReceipt.outcome` 0.303; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.220; `io.hyperraft.server.write.WriteDeadlines.remove` 0.038; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.031; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.021; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.021; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.close` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 75.276 → 77.610 | 2.334 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.913; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.654; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.253; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.214; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.190; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.042; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.observability.metric.ClientObservation.completed` 0.018; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014 |
| 6.1 🧵 接纳→日志存储开始 | 26.236 → 57.390 | 31.155 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.282; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.425; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.217; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 2.397; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.792; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.104; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.072; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.938; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.597; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.560; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.519; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.054; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.043; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.013; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 57.390 → 59.663 | 2.273 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.523; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.459; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.059; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.055; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.042; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogSegment.append` 0.028; `io.hyperraft.storage.log.FileLogStorage.append` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 接纳→首次发送 | 26.236 → 51.354 | 25.118 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.282; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.425; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.205; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.104; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.072; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.573; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.334; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.018; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.008; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 51.354 → 61.380 | 10.026 | `UNOBSERVED` 10.026 |
| 9.3 🧵💾 首 ACK→提交派发 | 61.380 → 61.551 | 0.171 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.080; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.042; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.040; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002 |
| 8.1 🌐 首次发送标记→对端处理入口 | 51.354 → 51.976 | 0.622 | `UNOBSERVED` 0.622 |
| 8.2 🧵 对端处理入口→存储开始 | 51.976 → 52.414 | 0.438 | `UNOBSERVED` 0.438 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 52.414 → 56.071 | 3.657 | `io.hyperraft.storage.file.DurableFileIo$1.write` 1.474; `io.hyperraft.storage.file.DurableFileIo$1.force` 1.317; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.551; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.079; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.076; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 56.071 → 56.190 | 0.119 | `UNOBSERVED` 0.119 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 56.190 → 61.380 | 5.189 | `UNOBSERVED` 5.189 |
| 10.1 🧵 提交派发→提交任务执行开始 | 61.551 → 61.778 | 0.227 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.143; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.023; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.010; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 61.778 → 62.449 | 0.672 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.334; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.249; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.016; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 62.449 → 64.209 | 1.759 | `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.647; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.581; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.204; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.078; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.062; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.050; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.033; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.011; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.007; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.server.write.WriteNotice.signal` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 64.209 → 67.312 | 3.103 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.403; `UNOBSERVED` 0.649; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.019; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 54.381 → 57.299 | 2.918 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.655; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.593; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.459; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.053; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.025; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 52.414 → 56.071 | 3.657 | `io.hyperraft.storage.file.DurableFileIo$1.write` 1.474; `io.hyperraft.storage.file.DurableFileIo$1.force` 1.317; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.551; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.079; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.076; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -3.103 ms，持久化标记−Apply = -4.863 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 0.628 |
| driverToRuntime | 24.249 |
| offerToBatchDrain | 0.842 |
| serverToOffer | 0.516 |
| Observer marker lag (not additive) | 0.048 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 23.568 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.681 |
| 5.5 | `UNOBSERVED` | 0.662 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.249 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.055 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.031 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.650 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 2.334 |

### JRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 4.484 | 4.484 | `io.hyperraft.benchmark.account.AccountCodec.encode` 1.689; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.967; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.771; `UNOBSERVED` 0.770; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.118; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.103; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.043; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.016; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 4.484 → 4.650 | 0.166 | `UNOBSERVED` 0.088; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.078 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 19.566 → 20.218 | 0.652 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.554; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.063; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 计算完成→状态安装完成 | 20.218 → 22.122 | 1.904 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.851; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.630; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.365; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.013; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.011 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 22.122 → 23.520 | 1.398 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.386; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.316; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.191; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.159; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.139; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.087; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.028; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.019; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.017; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.012 |
| 6.1 🧵 接纳→日志存储开始 | 4.650 → 8.010 | 3.360 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.280; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.069; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.005 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 8.010 → 10.623 | 2.613 | `org.rocksdb.RocksDB.write` 1.992; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.488; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.043; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 接纳→首次发送 | 4.650 → 9.924 | 5.274 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.961; `UNOBSERVED` 1.201; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.101; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 9.924 → 16.587 | 6.663 | `UNOBSERVED` 6.663 |
| 9.3 🧵💾 首 ACK→提交派发 | 16.587 → 16.654 | 0.067 | `UNOBSERVED` 0.067 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 9.924 → 16.587 | 6.663 | `UNOBSERVED` 6.663 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 16.654 → 19.566 | 2.912 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.151; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.596; `UNOBSERVED` 0.119; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.027; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 14.676 → 15.108 | 0.432 | `org.rocksdb.RocksDB.write` 0.323; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.044; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.028; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.015; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 15.642 → 17.849 | 2.207 | `org.rocksdb.RocksDB.write` 2.111; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.006 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.484 |

### JRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 3.397 | 3.397 | `io.hyperraft.benchmark.JraftAccountReplica.append` 0.956; `UNOBSERVED` 0.765; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.632; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.450; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.268; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.173; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.102; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.045; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.007 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 3.397 → 3.397 | 0.000 |  |
| 3.1 🧮🧠 业务计算开始→计算结束 | 19.109 → 19.763 | 0.655 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.589; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountComputation.result` 0.014 |
| 4.1 🧠 计算完成→状态安装完成 | 19.763 → 21.390 | 1.627 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.759; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.463; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.339; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.019; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.015 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 21.390 → 23.583 | 2.193 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.586; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.564; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.378; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.163; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.159; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.119; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.118; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.020; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.012; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.011 |
| 6.1 🧵 接纳→日志存储开始 | 3.397 → 6.767 | 3.369 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.922; `UNOBSERVED` 0.336; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.099; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 6.767 → 7.346 | 0.579 | `org.rocksdb.RocksDB.write` 0.420; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.059; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 接纳→首次发送 | 3.397 → 9.381 | 5.984 | `UNOBSERVED` 2.951; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.922; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.099; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 9.381 → 15.020 | 5.639 | `UNOBSERVED` 5.639 |
| 9.3 🧵💾 首 ACK→提交派发 | 15.020 → 15.063 | 0.043 | `UNOBSERVED` 0.043 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 9.381 → 15.020 | 5.639 | `UNOBSERVED` 5.639 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 15.063 → 19.109 | 4.046 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.538; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.609; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.428; `UNOBSERVED` 0.328; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.128; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 12.915 → 13.501 | 0.586 | `org.rocksdb.RocksDB.write` 0.455; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.061; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.030; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.019; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `UNOBSERVED` 0.008 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 13.203 → 14.355 | 1.152 | `org.rocksdb.RocksDB.write` 1.073; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.024; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.011; `UNOBSERVED` 0.006 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.397 |

### HYPERRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 14.069 | 14.069 | `io.hyperraft.server.write.GroupWrites.accept` 11.485; `io.hyperraft.server.write.GroupWrites.receipt` 1.085; `UNOBSERVED` 0.626; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.366; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.165; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.158; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.047; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.028; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.023; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.022; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.006; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 14.069 → 14.274 | 0.204 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.186; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.018 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 14.274 → 16.025 | 1.751 | `UNOBSERVED` 1.751 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 16.025 → 20.399 | 4.374 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 2.962; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.199; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.168; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 64.488 → 65.792 | 1.304 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 1.082; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.208; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.010; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005 |
| 4.1 🧠 计算完成→状态安装完成 | 65.792 → 66.760 | 0.968 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.373; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.309; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.253; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.014; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.002 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 66.760 → 69.435 | 2.675 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.346; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.227; `io.hyperraft.runtime.state.WriteApplication.applied` 0.030; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.019; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.018; `UNOBSERVED` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.015; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply完成→结果发布 | 69.435 → 70.070 | 0.635 | `UNOBSERVED` 0.635 |
| 5.3 🧵 结果发布→结果线程消费 | 70.070 → 70.399 | 0.329 | `UNOBSERVED` 0.329 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 70.399 → 70.446 | 0.047 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.037; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 70.446 → 72.724 | 2.278 | `io.hyperraft.server.write.WriteReceipt.delivery` 1.326; `io.hyperraft.server.write.PendingWrites.finish` 0.371; `io.hyperraft.server.write.WriteReceipt.outcome` 0.317; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.150; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.028; `io.hyperraft.server.write.WriteDeadlines.remove` 0.017; `io.hyperraft.runtime.state.WriteApplication.close` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.009; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteReceipt.close` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 72.724 → 76.163 | 3.439 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.656; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.143; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.424; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.073; `io.hyperraft.observability.metric.ClientObservation.completed` 0.040; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.036; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.018; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 20.399 → 51.722 | 31.323 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.530; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 2.360; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.353; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.927; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.735; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.346; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.988; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.651; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.270; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.266; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.214; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.176; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.100; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.059; `UNOBSERVED` 0.054; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.035; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.023; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.011; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.010; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.008; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.008; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 51.722 → 53.197 | 1.475 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.658; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.218; `io.hyperraft.storage.log.FileLogStorage.append` 0.180; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.176; `io.hyperraft.storage.log.LogSegment.append` 0.077; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.065; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.041; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.006; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 接纳→首次发送 | 20.399 → 47.710 | 27.312 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.530; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 2.360; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.353; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.917; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.988; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.651; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.218; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.099; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.056; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.035; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.014; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 47.710 → 56.057 | 8.346 | `UNOBSERVED` 8.346 |
| 9.3 🧵💾 首 ACK→提交派发 | 56.057 → 56.930 | 0.873 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.330; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.326; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.205; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.008; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002 |
| 8.1 🌐 首次发送标记→对端处理入口 | 47.710 → 49.382 | 1.672 | `UNOBSERVED` 1.672 |
| 8.2 🧵 对端处理入口→存储开始 | 49.382 → 49.710 | 0.328 | `UNOBSERVED` 0.328 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 49.710 → 51.242 | 1.532 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.044; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.134; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.082; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.057; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 51.242 → 51.457 | 0.215 | `UNOBSERVED` 0.215 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 51.457 → 56.057 | 4.600 | `UNOBSERVED` 4.600 |
| 10.1 🧵 提交派发→提交任务执行开始 | 56.930 → 57.793 | 0.863 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.196; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.187; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.146; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.129; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.099; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.036; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.014; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 57.793 → 58.626 | 0.834 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.378; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.269; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.114; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 58.626 → 60.411 | 1.785 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.364; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.306; `io.hyperraft.server.write.WriteNotice.signal` 0.296; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.151; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.115; `UNOBSERVED` 0.093; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.089; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.061; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.049; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.048; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.046; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.033; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.022; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.016; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.009; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 60.411 → 64.488 | 4.076 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.753; `UNOBSERVED` 1.309; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.007; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.006; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 50.077 → 52.453 | 2.376 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.938; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.093; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.066; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.049; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.046; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.027; `io.hyperraft.storage.log.LogSegment.append` 0.025; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 49.710 → 51.242 | 1.532 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.044; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.134; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.082; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.057; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -4.076 ms，持久化标记−Apply = -5.861 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 4.704 |
| driverToRuntime | 14.069 |
| offerToBatchDrain | 1.421 |
| serverToOffer | 0.204 |
| Observer marker lag (not additive) | 0.330 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 13.712 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.357 |
| 5.5 | `UNOBSERVED` | 0.695 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.162 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.058 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.022 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 1.332 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 3.439 |

### HYPERRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 31.049 | 31.049 | `io.hyperraft.server.write.GroupWrites.accept` 25.935; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 1.765; `UNOBSERVED` 1.062; `io.hyperraft.server.write.GroupWrites.receipt` 0.872; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.680; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.322; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.257; `io.hyperraft.server.write.WriteResultStripe.accept` 0.043; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.025; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.024; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.019; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.006; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 31.049 → 35.010 | 3.962 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 2.295; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 1.667 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 35.010 → 40.250 | 5.240 | `UNOBSERVED` 5.240 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 40.250 → 47.217 | 6.967 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 3.825; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.973; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.957; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.165; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.027; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.010; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 95.303 → 107.374 | 12.071 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 12.049; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.006; `io.hyperraft.benchmark.account.AccountComputation.result` 0.003 |
| 4.1 🧠 计算完成→状态安装完成 | 107.374 → 109.955 | 2.581 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.735; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.823; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.008; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 109.955 → 110.549 | 0.595 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.339; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.150; `UNOBSERVED` 0.029; `io.hyperraft.runtime.state.WriteApplication.applied` 0.028; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.016; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply完成→结果发布 | 110.549 → 110.627 | 0.077 | `UNOBSERVED` 0.077 |
| 5.3 🧵 结果发布→结果线程消费 | 110.627 → 110.917 | 0.290 | `UNOBSERVED` 0.290 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 110.917 → 110.972 | 0.056 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.047; `io.hyperraft.server.write.PendingWrites.drain` 0.003; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 110.972 → 111.437 | 0.465 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.163; `io.hyperraft.server.write.PendingWrites.finish` 0.099; `io.hyperraft.server.write.WriteReceipt.outcome` 0.085; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.020; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.018; `io.hyperraft.server.write.WriteDeadlines.remove` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.runtime.state.WriteApplication.close` 0.011; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.009; `io.hyperraft.server.write.WriteReceipt.close` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.007; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.004; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 111.437 → 112.600 | 1.163 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.801; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.120; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.115; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.035; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.observability.metric.ClientObservation.completed` 0.017; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.016; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.012; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 47.217 → 82.637 | 35.420 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.608; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.602; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.555; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 3.178; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 2.236; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.525; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.889; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.607; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.322; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.225; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.139; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.128; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.109; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.099; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.044; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.038; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.017; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 82.637 → 84.395 | 1.758 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.815; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.485; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.154; `io.hyperraft.storage.log.FileLogStorage.append` 0.111; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.073; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.041; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 接纳→首次发送 | 47.217 → 79.395 | 32.178 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.608; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.595; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.555; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 3.178; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 2.236; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.574; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.128; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.128; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.099; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.015; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 79.395 → 90.279 | 10.884 | `UNOBSERVED` 10.884 |
| 9.3 🧵💾 首 ACK→提交派发 | 90.279 → 90.485 | 0.206 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.134; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.062; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 79.395 → 84.912 | 5.516 | `UNOBSERVED` 5.516 |
| 8.2 🧵 对端处理入口→存储开始 | 84.912 → 85.195 | 0.283 | `UNOBSERVED` 0.283 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 85.195 → 87.841 | 2.646 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.294; `io.hyperraft.storage.log.LogMetadataJournal.force` 1.053; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.073; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.4 🧵 对端持久化标记→ACK发送 | 87.841 → 88.021 | 0.180 | `UNOBSERVED` 0.180 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 88.021 → 90.279 | 2.259 | `UNOBSERVED` 2.259 |
| 10.1 🧵 提交派发→提交任务执行开始 | 90.485 → 90.637 | 0.152 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.028; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.025; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `UNOBSERVED` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 90.637 → 91.610 | 0.973 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.862; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.025; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 91.610 → 91.914 | 0.303 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.162; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.054; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.038; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.001 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 91.914 → 95.303 | 3.390 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.831; `UNOBSERVED` 0.522; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.016; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 85.556 → 88.308 | 2.752 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.491; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.089; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.040; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.021; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.016; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.013; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.010; `io.hyperraft.storage.log.LogSegment.append` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 85.195 → 87.841 | 2.646 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.294; `io.hyperraft.storage.log.LogMetadataJournal.force` 1.053; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.073; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -3.390 ms，持久化标记−Apply = -3.693 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 7.012 |
| driverToRuntime | 31.049 |
| offerToBatchDrain | 5.195 |
| serverToOffer | 3.962 |
| Observer marker lag (not additive) | 0.045 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 30.774 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.274 |
| 5.5 | `UNOBSERVED` | 0.183 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.032 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.054 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.001 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.019 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.169 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.003 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 1.163 |

### JRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 3.881 | 3.881 | `com.alipay.sofa.jraft.core.NodeImpl.apply` 1.693; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.803; `UNOBSERVED` 0.741; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.373; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.112; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.085; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.048; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.016; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.010 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 3.881 → 4.140 | 0.259 | `UNOBSERVED` 0.180; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.079 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 16.579 → 18.053 | 1.474 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.878; `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.563; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 计算完成→状态安装完成 | 18.053 → 21.822 | 3.769 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.834; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.153; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.715; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.014; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 21.822 → 25.400 | 3.577 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.536; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.352; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.192; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.148; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.137; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.078; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.029; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.028; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.018; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.011 |
| 6.1 🧵 接纳→日志存储开始 | 4.140 → 6.898 | 2.759 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.529; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.217; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.006 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 6.898 → 11.437 | 4.539 | `org.rocksdb.RocksDB.write` 3.856; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.490; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.097; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.057; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.028; `UNOBSERVED` 0.010 |
| 9.1 🧵🧠 接纳→首次发送 | 4.140 → 8.944 | 4.805 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.529; `UNOBSERVED` 1.604; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.659; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.006 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 8.944 → 15.371 | 6.426 | `UNOBSERVED` 6.426 |
| 9.3 🧵💾 首 ACK→提交派发 | 15.371 → 15.405 | 0.034 | `UNOBSERVED` 0.034 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 8.944 → 15.371 | 6.426 | `UNOBSERVED` 6.426 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 15.405 → 16.579 | 1.174 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.511; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.440; `UNOBSERVED` 0.179; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.027; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 14.020 → 14.529 | 0.509 | `org.rocksdb.RocksDB.write` 0.412; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.028; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.014; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 13.971 → 14.834 | 0.863 | `org.rocksdb.RocksDB.write` 0.600; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.204; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.023; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.016; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `UNOBSERVED` 0.008 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.881 |

所有原始调用、CPU 与 JVM 重叠保留在 single-summary.json。JVM 同时发生是相关证据，不可加到总耗时，也不能自动当作根因。


旧报告保留；跨机器、长稳压测和其他改造顺序 NOT_RUN。
