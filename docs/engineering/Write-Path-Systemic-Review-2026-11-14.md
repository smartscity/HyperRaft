# 普通写入关键路径：设计、实现与两倍目标复审

本文是源码复审和已有数据分析，**不是一次新的 Benchmark**。数值来自 [2026-11-14 旧报告](../benchmark/analysis/2026-11-14-path-optimization/README.zh-CN.md)，Actions run **43479903307**，测量提交 **cc881fb07940fc1566e9311b902b2c4e404bca7a**。复审基线 **def7971754b065af7724c43d8d5b6aa6120ac85b** 与该测量的生产代码相同。以下源码链接固定到该基线，避免正在进行的修复改变行号。首轮推进修复及其新验证归属 [独立实施记录](Write-Owner-Turn-Progress-2026-11-14.md)，其结果不能提前填入本文。

## 先回答问题

**不能承诺改一次就彻底解决，但也没有证据证明 HyperRaft 的设计注定不能超过 JRaft。当前同时存在实现遗漏、没有真正消掉的数据复制，以及不同的持久化依赖。** 把这三种问题混成“线程调度慢”，无法指导修改。

1. **实现确实有问题。** 第一个批次已被接纳，后面的循环却不知道本轮已经做过工作，可能提前交还执行权。外层已收取存储完成回执也存在同类遗漏。以前的测试直接进入内部循环，没有覆盖真实入口，因此没拦住这个问题。本轮只修这一条完整的不变量并单独对比收益。
2. **设计方向有价值，但组件名称不能保证两倍性能。** Aeron、SBE、DirectBuffer 可以减少相应位置的拷贝、编码和分配；它们不能自动消除磁盘同步、等多数派、前面任务占用存储队列、协议线程推进和 Apply 队列。当前普通账户 Benchmark 甚至没有使用 SBE 业务编码，不能把“采用了这些技术”当作这条链路已经全部兑现。
3. **JRaft 本次使用了 RocksDB，并且同步写日志。** 它不是靠去掉 RocksDB、只写内存或者不返回业务结果赢得本次对比。它也有排队、复制、持久化与 Apply；两边内部需要经过的持久化步骤并不完全一样。
4. **Mean ≤ JRaft 一半、P99 不高于 JRaft，目前未达到，也未证明必然可达。** 对旧报告的最终候选来说，还要降低约 80% 的 Mean。修一个入口遗漏值得做，但没有依据说单独这一项能兑现目标。应把整个依赖链上的多余工作一起规划，再逐项提供可证伪的收益证据。

## 一、差距有多大

下表是无探针的完整请求结果：从嵌入式服务端入口提交，到调用方拿到业务结果；每个单元为三次各 4096 个请求合并后的结果。`history` 是旧报告中另一种账户历史策略，不能和 `default` 混在一起。

| 旧报告单元 | H_BEFORE Mean / P99 ms | H_S1 Mean / P99 ms | H_AFTER Mean / P99 ms | JRaft Mean / P99 ms | 目标 Mean ms | H_AFTER 还需降低 Mean |
|---|---:|---:|---:|---:|---:|---:|
| default | 25.042 / 305.877 | 21.929 / 174.669 | 29.777 / 270.288 | 11.606 / 84.937 | ≤ 5.803 | 80.51% |
| history | 15.259 / 135.219 | 17.592 / 153.731 | 22.793 / 201.620 | 8.996 / 84.876 | ≤ 4.498 | 80.27% |

计算只使用同一无探针对照单元：`1 - (J Mean / 2) / H_AFTER Mean`。这些测量是这组机器和负载的结果，不是理论下界或性能 SLA。

以下是**另一组有探针请求**的阶段定位，不能拿它的占比拆分上表的全程耗时。它们也不是四段互不重叠的时间：第 6 项与第 9 项有并行/重叠，第 9 项包含第 8 项。

| 位置 | H_AFTER Mean / P99 ms | JRaft Mean / P99 ms | Mean 差额 | 它究竟在等什么 |
|---|---:|---:|---:|---|
| 1 准入 | 3.620 / 22.027 | 0.847 / 8.259 | +2.773 ms | 请求已排队，等待协议线程接纳；还受容量和控制消息约束 |
| 6 存储队列 | 10.630 / 239.573 | 1.294 / 28.880 | +9.336 ms | 已接纳，等待对应日志存储任务真正开始 |
| 9 提交就绪 | 38.048 / 304.887 | 12.289 / 43.164 | +25.760 ms | 复制发送、对端持久化、ACK 消费，以及本地持久化和多数派资格满足 |
| 12 Apply 派发 | 16.041 / 132.405 | 7.069 / 43.685 | +8.971 ms | 提交任务排队/持久化、通知边界和前面 Apply 工作 |

数值及请求覆盖率见旧报告 [pooled-stages.json](../benchmark/analysis/2026-11-14-path-optimization/pooled-stages.json)。准入终点跨引擎并不完全一致，因此第 1 项差额不能全部解释为 HyperRaft 的额外排队。第 12 项只包含该请求在提交存储和 owner 边界上**实际等到的部分**，不能把完整第 10、11 项再加进去。

## 二、本次到底用了哪些技术

| 初衷 | 本次真实路径 | 可以得出的结论 |
|---|---|---|
| 避免 RocksDB | H 是自己的分段 WAL、元数据 journal；J 是 RocksDBLogStorage，`sync=true`、`syncMeta=true` | H 避开了 RocksDB 依赖，但没有因此免除同步持久化。不能认为“自研 WAL 必然更快” |
| Aeron 网络 | H 的三个本地节点使用真实 Aeron，地址为 127.0.0.1，嵌入式 MediaDriver 为 SHARED | 用到了 Aeron；这是同机复制测试，不代表真实跨机器网络收益。客户端 RPC 不在本次计时内 |
| SBE 业务编码 | 两边普通账户请求都使用 `AccountCodec`，编码到 `byte[]`；H 此装配路径默认 RECORD 配置，显式提供账户 codec | 这组报告没有验证 SBE 账户编码的收益，不能拿 Counter 的 SBE 支持代替账户路径的事实 |
| DirectBuffer / 少复制 | H 外层发送已用小帧 `tryClaim` 直接写发布区，大帧用有界 direct frame pool；内层复制 payload、接收和账户编解码仍有堆数组与复制 | 部分优化已经兑现，整条路径尚不是零拷贝，更不是 zero allocation / zero GC |
| 业务结果返回一致 | J 将命令提交给 `Node.apply`，Apply 后完成业务结果并解码；H 也使用 Apply 驱动通知 | 不能把 J 快解释为“它没有执行业务或没返回结果” |

源码证据：

- [HyperRaftAccountTarget:29](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftAccountTarget.java#L29) 显式创建账户 codec；[AccountCodec:228](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountCodec.java#L228) 每次使用 ByteArrayOutputStream/DataOutputStream 并返回字节数组。
- [BenchmarkNodeFleet:73](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkNodeFleet.java#L73) 到 createTyped 装配包含真实 Aeron、独立副本存储和显式传入的业务 codec。
- [JraftAccountReplica:35](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountReplica.java#L35) 使用默认服务工厂，51–52 行打开日志/元数据同步，80–87 行在 Apply 完成后返回解码业务结果。
- 本地真实依赖 `com.alipay.sofa:jraft-core:1.4.1`，jar 缓存摘要 `c0d5731dc0b25aa3d2788eb6afde9a43457482ce`：SPI 文件 `META-INF/services/com.alipay.sofa.jraft.JRaftServiceFactory` 指定 `DefaultJRaftServiceFactory`；只读 `javap -c` 核查其 `createLogStorage` 的指令为 `new RocksDBLogStorage(uri, raftOptions)`。这与旧报告单请求实际栈中的 `RocksDBLogStorage.appendEntries → org.rocksdb.RocksDB.write` 一致，并非仅从环境标签推断。

还剩哪些复制，可以沿一笔复制消息直接追踪：

```mermaid
flowchart LR
  A["🧠 账户命令<br/>AccountCodec → byte[]"] --> B["🧠 LogEntry<br/>构造/读取的防御性复制"]
  B --> C["🧠 RaftPeerCodec<br/>聚合进堆 ByteBuffer"]
  C --> D["🌐 Aeron 外层帧<br/>tryClaim 或 direct pool"]
  D --> E["🧠 接收<br/>new byte[] + getBytes"]
  E --> F["🧠 解码为独立拥有的日志/命令"]
```

实际调用是 [ReplicaPeerChannel.replicate:62](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaPeerChannel.java#L62) → [RaftPeerCodec:90](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/peer/RaftPeerCodec.java#L90)，后者第 98 行读取 `LogEntry.payload()` 再写聚合区。外层直接发布已在 [AeronFrameSender:41](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronFrameSender.java#L41) 实现；接收复制见 [AeronPeerTransport:145](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerTransport.java#L145)。因此上图没有把外层已经消掉的整帧中间数组算回来。

**接口层面也有成本。** [CommandCodec:9](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-transport/src/main/java/io/hyperraft/transport/codec/CommandCodec.java#L9) 用 `byte[]` 交接命令和结果；[PeerMessage:10](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-transport/src/main/java/io/hyperraft/transport/peer/PeerMessage.java#L10) 也拥有独立数组并在构造时复制。当前设计选择了易于保护所有权的数组接口，外层换成 DirectBuffer 后，这些数组边界仍在。因此低分配需要连同接口和生命周期一起优化，例如兼容地增加写入指定目标区的能力，同时保留旧调用方语义；仅切换 SBE 配置不足以完成这项工作。

防御性复制保护的是“消息仍在发送/落盘时，调用方不能改坏它”的所有权约束。优化方向是明确有界只读视图、借用与归还时点，不是直接删除 clone。现有无探针 whole-JVM 计数中，H_AFTER 为 **19.586 / 18.434 KiB/op**，J 为 **15.289 / 15.592 KiB/op**（default / history）；H 的 CPU 为 **0.744 / 0.493 ms/op**，J 为 **0.339 / 0.231 ms/op**。这说明当前实现没有兑现端到端低分配优势，**不能由此认定全部差距是 GC**：这些总量包括后台线程、业务和框架，仍需调用栈和暂停事件确认贡献。

最初希望减少 JRaft 的 GC 尾延迟，这个目标合理；**本次证据还没有证明 JRaft 的尾部主要由 GC 造成，更没有证明去掉 RocksDB 就会消掉它。** 磁盘同步、执行器排队、CPU 抢占与 GC 都可能让请求变慢，要用同一笔慢请求与 GC/safepoint、I/O 和队列事件的时间交集区分。P99 大本身不是 GC 证据，DirectBuffer 也不等于业务对象、日志对象、future 和回执都不再分配。

还要把 RocksDB 的原生存储调用与 Java 堆对象开销分开看。报告中的 `org.rocksdb.RocksDB.write` 是存储调用耗时，不是 Java 分配来源；[MatrixResources:32](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixResources.java#L32) 的分配/GC 统计覆盖整个 JVM，包括业务、驱动与三个副本。因此“去掉 RocksDB”本身不能证明减少了 Java 对象分配或 GC，仍需定位哪条 Java 调用路径在创建哪些对象。

另外，`DirectBuffer` 不能按名字理解为“一定在堆外”。仓库现有 [SbePayload.encode:46](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-transport/src/main/java/io/hyperraft/transport/codec/sbe/SbePayload.java#L46) 仍先 `new byte[]`，再用 `UnsafeBuffer` 包装；即使下一轮启用该 SBE 业务 codec，也不会自动消除这个数组分配。当前复制 payload 本身则由手写 `RaftPeerCodec` 编码，不是生成的 SBE codec。需要逐段确认实际缓冲的存储位置、分配次数、复制次数和所有者，不能只检查配置里是否出现 Aeron / SBE / Agrona。

旧报告的无探针 GC 计数也没有显示当前 H 已取得优势：default 三轮汇总 H/J 为 **6 次 / 126 ms** 与 **6 次 / 68 ms**；history 为 **6 次 / 45 ms** 与 **3 次 / 21 ms**。数据来自 [pooled-fixed.json](../benchmark/analysis/2026-11-14-path-optimization/pooled-fixed.json)，是整个 JVM 的收集次数及累计收集时间，不是某笔请求的暂停时间。它支持“当前尚未兑现降低 GC 负担的目标”，不能证明 GC 独占造成 P99 差额。

## 三、不是四个独立的慢点，而是同一条链上四个排队位置

下图表达依赖关系，不把阶段耗时画成可以相加的柱子。💾 磁盘；🌐 网络；🧠 内存/计算；🧵 队列/执行权。左右采用相同业务成功边界，但内部持久化路径不同。

```mermaid
flowchart LR
  subgraph H["HyperRaft：当前测量基线"]
    direction TB
    H1["1 🧵 请求等协议线程接纳"] --> HA["🧠 已接纳内存日志"]
    HA --> H6["6 🧵 等本地存储任务开始"]
    H6 --> HD["7 💾 日志数据同步<br/>恢复元数据同步"]
    HA --> HW["9A 🧵 等发送推进/窗口"]
    HW --> H8["8 🌐💾 对端收到、落盘、回 ACK"]
    H8 --> HQ["🧵 协议线程消费 ACK"]
    HD --> HJ["9 🧠 本地持久化 + 多数派资格满足"]
    HQ --> HJ
    HJ --> HC["12 🧵💾 提交任务排队<br/>提交元数据同步并发布"]
    HC --> HS["12 🧵 State 获得执行机会<br/>前面日志先 Apply"]
    HS --> HR["🧠 本笔 Apply → 返回业务结果"]
  end
  subgraph J["JRaft 1.4.1：本次适配路径"]
    direction TB
    J1["1 🧵 Disruptor 接纳"] --> JA["🧠 内存日志与磁盘队列"]
    JA --> JD["💾 RocksDB 同步写批次"]
    JA --> JW["🧵 复制窗口与发送"]
    JW --> J8["🌐💾 对端收到、落盘、回 ACK"]
    JD --> JQ["🧠 持久化票达到多数派<br/>不强制等待 Leader 本地票"]
    J8 --> JQ
    JQ --> JS["🧵 FSM 队列/合并提交<br/>前面日志先 Apply"]
    JS --> JR["🧠 本笔 Apply → 返回业务结果"]
  end
  H ~~~ J
```

JRaft 图中本地/对端都向多数派提供完成事件，**不是要求本地和每个对端全完成的 AND 门**。多数派与当前任期资格照常成立。H 图中，本地未持久化时可以提前复制，远端 ACK 可以先释放窗口；但远端匹配进度进入提交计算前，仍被 Leader 本地持久化前缀限制。相关证据是 [LeaderReplicationSession:157](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java#L157) 与 `PendingDurableAcknowledgements.promote`。这项当前契约不能为跑分删除。

JRaft [LogManagerImpl.appendEntries](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java#L305) 将日志登记到内存，再交磁盘队列，允许复制与落盘重叠；[BallotBox.commitAt](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java#L90) 在多数派通过后通知 FSM；[FSMCallerImpl.onCommitted / doCommitted](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/FSMCallerImpl.java#L246) 合并提交通知、按序执行 Apply。这个普通调用链没有 H 那一项独立的“持久化 commitIndex 再允许 Apply”任务。`syncMeta=true` 不能解释成它为每批普通提交额外做了相同的 commitIndex 落盘。

**H 已经实现了接纳和磁盘消费解耦。** [OrderedStorageQueue:257](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L257) 的共享存储消费者会连续执行有界工作，不需每批都等协议线程收取回执后才执行下一批；接受的内存日志可以复制。以前“只有一个 APPEND 槽，前一批不结束就不能接下一批”的解释已经不适用于此基线。

但它仍是每副本有序的存储路径：慢存储会积累第 6 项等待；完成但未被 owner 收取的任务仍占用保留额度；提交元数据也必须经过安全的有序存储边界。因此只扩大接纳能力，可以把第 1 项移成第 6 项。只提前发送，也可能把等待移到本地持久化或第 12 项；这不是全程收益。

**还有一个具体的先后顺序：磁盘任务可能在等复制组包完成后才获得启动机会（SOURCE_CONFIRMED）。** [基线 ReplicaAgent:102–103](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L102) 先执行协议收尾，再收尾存储批次；前者会 [组装并向传输层交付复制请求](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L69)，后者才 [启动仍空闲的存储消费者](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L119)。这只影响本轮 APPEND 仍在等待启动、消费者原本空闲，且没有 COMMIT/独占任务提前启动消费者的情况；消费者已经运行时不成立，也不是磁盘在等网络 ACK。**它贡献了多少实测延迟仍为 UNKNOWN。** 少复制一次能减轻组包工作，却不会自动改变这个先后关系；候选是保留当轮合批与提交意图后，让落盘启动和最终复制组包并行，状态仍为 NOT_RUN，必须先审查合并、任期、独占操作及异常收尾的边界。

## 四、每个慢点，已知到哪一步

| 位置 | 已确认的代码机制 / 实现问题 | 目前还不能断言什么 | 对应修改与判断标准 |
|---|---|---|---|
| 1 | 真实入口先消耗首个 append 机会，进入内部循环时没有带入“已经做过工作”，可能提前退出。完成回执入口有同类缺口。队列受容量、控制消息与公平预算限制 | 不能把全部 2.773 ms 差额归给这个缺口；也不能去掉容量/控制屏障 | 统一首轮已有工作的计数，不重复发放机会。真实入口测试覆盖闲置、已有存储、连续完成、ACK、容量和屏障。无探针全程/P99 改善才算收益 |
| 6 | 后台有序消费者真实存在，任务等待前面的存储工作；credits 到 owner 收取时归还；同一 owner turn 的 APPEND 启动还可推迟至 turn 结束以合批 | 不知道多少等待来自尚在执行的 I/O、多少来自完成但未归还额度、多少来自共享执行器排队 | 给同一批关联入队、开始、force 完成、receipt 发布/收取、额度释放；分别验证。不能仅把存储线程数变大，因为同一日志仍要求有序 |
| 9 | 平均 20.183 ms 在接纳到首次发送；15.990 ms 在首次发送到成功 ACK；1.876 ms 在首次 ACK 到提交派发。对应 J 为 2.611、9.529、0.149 ms。H 要协议推进、窗口允许、本地持久化和多数派条件 | 9A 不是全是网络；9C 不是纯派发。第一个 ACK 到时，本地持久化/多数派未必已就绪。不能从子项长度直接指定责任线程 | 同一请求记录每个资格首次满足的时刻，找最后一个未满足条件。若所有条件已满足却未发送/提交，才优化那次 owner 推进；若本地 durability 最后完成，优先处理存储链 |
| 12 | 旧请求分区为排队 4.889、提交持久化 3.271、owner 边界 2.741、State 剩余 5.140 ms。普通提交需先发布持久化 commitIndex | State 已在运行时，可能先看见持久化后发布的 commitIndex，再于 owner 收回回执前 Apply；不能说每笔都必须完整等待 owner 回调 | 先区分闲置 State 的唤醒等待和正在运行 State 的前序 Apply。若闲置等待占主因，可设计持久化发布后的合并 ready 信号；提交决定仍由 owner 做，Apply 仍只读安全已提交前缀 |

第 9 项的成功 ACK 子项还有覆盖率限制：旧候选 6144 个诊断请求中 17 个不能匹配明确发送尝试。其余 6127 个的细分不能直接当成全样本均值，更不能拿缺失子项填零。第 1/6/9/12 的分区和标记含义以 [Performance Report Contract](Performance-Report-Contract.md) 及原报告为准。

### 两个入口遗漏为什么是一类问题

[基线 ReplicaAgent:129](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L129) 的外层已经能收取完成回执；152 行的外层也能先接纳首批。随后进入内部推进循环时，只用内部新发生的工作决定是否继续。由于 [ReplicaTurnBudget:40](https://github.com/smartscity/HyperRaft/blob/def7971754b065af7724c43d8d5b6aa6120ac85b/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTurnBudget.java#L40) 已扣除首轮额度，内部可能暂时取不到新的工作，于是误认为本轮无进展。首轮工作不能丢失，也不能为了补救重复发放额度。

修复应保留 4 轮、250 µs 的下一轮软截止、32 个完成回执/32 个合格 ACK/4 个 append 机会，以及独占存储屏障。预算不是“每次一定执行四轮”，遇到时间、容量或控制屏障仍应让出。多 Group 公平性与停止行为必须继续验证。

## 五、系统性优化顺序

**这里的“一次性”应当是先把整条链设计清楚，而不是一次混入十个改动，再对结果无法归因。** 当前不追加下面的未来方案到首轮修复中。

| 顺序 | 要解决的具体问题 | 修改边界与不可变条件 | 最少证据 / 可否证标准 |
|---|---|---|---|
| A，本轮 | 有工作却提前结束 owner turn | 统一首轮已有进展；复用预算对象和现有协议 owner；不增加线程、不扩大额度、不改变提交资格 | 真实 `ReplicaAgent.step` 入口复现修复前失败；隔离前后 + J。若均值/P99 无改善，保留正确性价值，不能宣称性能问题已解决 |
| B | 不知道谁是每笔请求最后一个未满足条件 | 诊断由有界 observer 关联请求/批次/owner turn；不把诊断状态塞进共识模型。统计真实物理事务、批大小、每笔经历的 owner 轮数、让出原因 | 同一请求关联“可接纳、存储开始、数据/元数据 force、可发送、窗口、ACK、quorum/local durable、提交发布、State ready/执行”；有缺口就标 UNKNOWN。提供无探针对照 |
| C | 存储与提交等待互相放大 | 在已存在的相邻 APPEND/COMMIT 合并中检查利用率与拒绝原因。保持 FIFO、任期和独占屏障；不能把未持久化的新日志当成已持久化提交目标 | 比较物理写/force 次数、原始批次与合并后批次、队列年龄。若 force 少了但全程/CPU 更差，方案不通过 |
| D | 提交已安全持久化，闲置 State 仍等通知 | 候选：持久化发布后发一个合并的 State-ready 信号；存储线程不决定 quorum、不执行用户结果回调；State 仍按安全 commitIndex 顺序 Apply | 分别测闲置/运行中的 State；验证重复/丢失唤醒、失败、换任期、停止和 snapshot 边界。只有明确减少已就绪等待才继续 |
| E | 数据真正写入/同步的固定依赖已经主导下界 | 若证实必要同步成本阻止目标，评审统一数据与元数据恢复事务，减少物理持久化边界。当前是两个文件，不能直接删 force 或先发布 metadata | 这是持久化格式/恢复契约设计变更，需 DESIGN_CHANGE_REQUIRED 评审；必须有崩溃点恢复、截断、换任期、同步失败及兼容性证据。不是本轮可偷偷实施的优化 |
| F | CPU/分配使可运行任务服务变慢或触发 GC | 对真实热点减少重复 payload 复制、codec 中间数组与包装；采用清晰只读访问/生命周期管理。业务 codec 的 SBE 对比单独做，双方业务结果一致 | 分配调用栈、CPU 栈、GC/safepoint 时间与请求关联；对象逃逸/复用与回压失败测试。只减少分配却全程无变化，不算达成两倍目标 |

**B/C 的具体衔接。** 先关联“存储是否空闲、最终复制组包开始/结束、存储消费者启动、实际 I/O 开始”四组事件，确认有多少请求遇到上述顺序。只有证据支持时，才独立评审“收齐当轮提交意图与合批 → 启动落盘 → 最终复制组包”的候选；同时检查是否把既有 APPEND/COMMIT 融合拆散、增加物理同步次数。该候选不删除持久化屏障，也不改变本轮隔离修复。

**F 的具体候选（仅设计建议，NOT RUN）。** 第一步，保持 `LogEntry` 的数据所有权及外部 `payload()` 防御性复制不变，评估增加“受控复制到调用方目标区”的兼容 API，使 `RaftPeerCodec` 不再通过 `payload()` 创建临时数组；该 API 尚不存在，须先设计审阅目标区边界和源数据不可修改的约束。第二步才评审内层 payload 直接编码到 Aeron claim/direct pool，明确发送重试期间谁保留日志和缓冲区、停止或失败时谁归还，禁止仍在使用时复用；接收 Fragment 不能跨 poll 无限借用。业务 SBE 另做独立对照，不改当前已启动的隔离试验。

顺序 B 的结果决定 C/D/E/F 的投入权重，不是要求所有方案盲目做一遍。已有的 accepted-memory replication、存储连续消费、相邻兼容合并、direct frame 发布、每项 Apply 主动通知都必须在新方案里承认已有，不能反复把它们作为“下一次才实现”的承诺。

兼容性边界：A 是现有预算内的实现修复；B 是可关闭、有界的诊断扩展；C 只在现有可合并契约内改进，不能穿过独占操作。D 的唤醒由明确对象持有，实施前要审查线程、停止与丢失唤醒责任，但不授权存储线程决定提交。F 优先使用保持现有公共 API 与 wire 格式的内部只读访问；若需要改变公开缓冲区所有权、编码格式或 wire 契约，同样先走设计变更评审。E 明确需要持久化设计/兼容性评审。这些未来方案都不混入本轮首轮推进修复。

旧报告也给出一个反例：S1→AFTER，default 的**三副本汇总**数据 force 次数 **2105→2028**，复制消息 **2076→2036**；history 对应 **1975→1904**、**2086→2048**。这些是三个副本分别抓取的计数差值，抓取并非同时，Follower 在抓取窗口外完成的尾部可能漏计；消息数含请求、ACK 与心跳，不是网络包数或单请求精确成本，资格见 [physical-counters.json](../benchmark/analysis/2026-11-14-path-optimization/physical-counters.json)。观察到的合批略大、调用次数更少，Mean 与 CPU 却退步，不能用“只要更大批、更少调用就会更快”解释结果。双方虽对齐窗口 W1、最大 32 条/49152 字节等上限，**实际物理落盘批大小并未证明相同**，J 的相应物理计数仍需补齐。

## 六、如何回答“两倍目标能否达到”

先测真正必须做的工作，再判断有没有空间。对于稳定三副本普通写入，H 当前契约要求本地持久化和足够对端完成，并在 Apply 前发布持久化提交状态。可以用下面的依赖式约束思考，但不能把旧探针均值代入当作下界：

```text
本笔不可绕过的关键路径
  ≥ max(Leader 本地安全持久化完成, 足够对端安全持久化并返回)
    + 当前格式必需的提交发布工作
    + 本笔顺序 Apply / 结果完成工作
```

式中的每项要从同一请求的真实依赖确定；已经重叠的工作只计算一次，排队和探针开销不能伪装成“必需成本”，P99 不能相加。J 的内部路径不完全相同，必须保留它自己的多数派和 Apply 成功条件。

如果在目标硬件/负载上，**测清后的必要关键路径下界**已高于同时测得的 `J Mean / 2`，维持当前物理持久化路径就达不到该目标，需要改变物理实现或重新界定目标；现在还没有这项证据。如果下界明显更低，而多余排队、重复工作占主要时间，就有继续逼近目标的依据。不能用“我们用了 Aeron，所以一定快两倍”，也不能用“这一轮没改善，所以设计不可能”代替这个判断。

本次审查结论是：**方向值得继续，当前实现没有完整兑现；两倍目标保持为验收目标，状态仍为未达到、可达性未证实。** 当前入口修复的产物应是一个可以独立测量的改进，不是系统性问题已经解决的证明。

## English review summary

This is a source review of `def7971754b065af7724c43d8d5b6aa6120ac85b` using the existing qualified run **43479903307** / measured source `cc881fb07940fc1566e9311b902b2c4e404bca7a`. It introduces **no new test or Benchmark results**. The isolated owner-turn fix and its new evidence belong to the linked implementation record.

- **Implementation defect confirmed:** work performed by the real entry path can be absent from the inner continuation decision. This affects both the first admitted append and already collected completion receipts. Fix the shared first-round invariant without reissuing quotas or changing safety barriers. Previous inner-loop tests did not cover the real entry.
- **The measured technology path matters:** JRaft actually uses its default RocksDBLogStorage with synchronous log writes and metadata. Its service-provider resource, dependency bytecode and recorded RocksDB write stack agree. HyperRaft uses real Aeron, but this account workload supplies `AccountCodec`, not the Counter SBE mapping. Client RPC is excluded on both sides.
- **Zero copy is partial:** outbound outer-frame publication already uses Aeron claims or a bounded direct-buffer pool. The actual replication path still builds a heap payload and reads defensive copies; inbound polling copies into a new byte array. Account encoding also allocates. Removing these safely requires explicit immutable ownership and lifetime rules. Allocation totals do not prove GC caused the latency gap.
- **Positions 1, 6, 9 and 12 share one dependency graph.** Faster admission can move waiting into storage. Faster sending can leave local durability or commit publication as the last unmet condition. HyperRaft already has accepted-memory replication and autonomous ordered storage consumption; the historical single APPEND slot explanation no longer applies.
- **An idle-only ordering deserves a separate check:** final replication preparation precedes the normal idle APPEND consumer kick unless another operation starts it earlier; this order is source-confirmed, its measured contribution is UNKNOWN, and overlapping those activities while preserving batching and durability is a NOT_RUN candidate.
- **Allocation is also an interface issue:** `CommandCodec` and `PeerMessage` exchange or own byte arrays. Direct outer buffers do not remove those boundaries; compatible target-buffer operations require explicit ownership and lifetime design.
- **Durability paths differ:** HyperRaft qualifies remote progress against its local durable prefix and publishes durable commit metadata before Apply. JRaft's ordinary BallotBox → FSM path has no equivalent independent per-commit commitIndex persistence task. Neither means JRaft omits durable majority or business results. Current HyperRaft semantics must remain intact.
- **The twofold goal is unproven:** old uninstrumented H_AFTER needs an additional 80.51% / 80.27% Mean reduction in default / history to reach half of the matched JRaft Mean; its P99 must also improve. Diagnostic stage shares cannot be applied to those uninstrumented totals or treated as a lower bound.
- **Next sequence:** isolate the real-entry fix; inventory per-request last unmet prerequisites, owner turns and actual durable transactions; improve the proven bottleneck while preserving bounded fairness; only then consider a reviewed physical durability redesign or ownership-safe copy removal. Each change needs a falsifiable end-to-end, P99, CPU and allocation comparison. Do not bundle them into an unmeasurable patch.
- **Allocation candidates — NOT RUN:** first review a new compatible copy-to-target API preserving `LogEntry` ownership and defensive `payload()` behavior, then review direct inner-payload encoding with bounded retry, log/buffer retention and release lifetimes, prohibit unbounded Fragment borrowing across polls, and compare business SBE separately without changing the current isolated experiment.

## 本文交付边界

仅新增本文，生产代码/测试/历史报告未由本复审修改。已执行源码、依赖 SPI/字节码和已有数据的只读核查；没有执行新测试或计时 Benchmark。本文不改变 Core/Runtime/Storage/State 的状态归属，不引入新接口、线程、格式或协议。未来提议不等于已批准设计变更或已测收益。
