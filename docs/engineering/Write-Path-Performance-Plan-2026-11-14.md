# HyperRaft 写入性能改造方案：先追平 JRaft，再验收两倍目标

状态：**PROPOSED，技术方案交付；尚未实施，新增测试 / Build / Benchmark 均 NOT RUN。** 本文不修改已有持久化、公开 API 或 wire 契约。持久化格式及公开扩展须先完成对应设计审阅。英文版：[English](Write-Path-Performance-Plan-2026-11-14.en.md)。

## 1. 明确选择

**采用“网络与 Raft 同循环推进 + 一份有界日志数据供落盘和复制使用 + 批量连续写盘 + 就绪结果及时交付”的方案。** 磁盘、业务 Apply 和外部回调继续隔离，避免其中任何一方阻塞协议推进。优先减少每笔请求的工作量和线程间交接，随后再减少必要的物理同步次数。

这条路线支持最初的 Aeron、SBE、Agrona 和避免 RocksDB 的选择；当前实现尚未充分兑现它们的收益。不过，这些组件本身不构成“必然比 JRaft 快”的证明。**“至少不差”是采用新实现的验收门槛；“Mean 不超过 JRaft 一半、P99 不高于 JRaft”是第二道验收门槛。** 两者都要在相同资源、业务、并发和成功条件下实际通过。

最新 H 仍要求本地持久化参与提交资格，并在 Apply 前持久化 commitIndex；JRaft 普通路径的内部依赖不同。保留这些约束意味着两边理论最短路径不完全相同。若最后确实被这些必要 I/O 限制，应报告这个边界，不能删掉安全步骤来宣称达标。

## 2. 当前差距及预算

依据已完成的 [Actions 43551596129](https://github.com/smartscity/HyperRaft/actions/runs/43551596129)、[中文报告](../benchmark/analysis/2026-11-14-owner-turn-progress/README.zh-CN.md) 和 [原始汇总](../benchmark/analysis/2026-11-14-owner-turn-progress/pooled-fixed.json)。测量代码 `6739eb6`，本方案源码审阅基线 `f334377` 的生产代码与其相同。本节是引用旧测量，不是新跑分。

| 无探针负载 | H Mean / P99 ms | J Mean / P99 ms | 追平的 Mean 上限 | 两倍目标的 Mean 上限 |
|---|---:|---:|---:|---:|
| default | 21.881 / 61.226 | 12.008 / 29.178 | 12.008 ms | 6.004 ms |
| history | 13.062 / 25.139 | 7.927 / 15.990 | 7.927 ms | 3.964 ms |

上限随新一轮同机 JRaft 对照重新计算，不是固定 SLA。两种负载分别验收，不能互相平均。

当前为三副本同 JVM、同机真实网络、2 个逻辑 CPU、并发 64；每 peer 窗口 1，最多 32 条 / 49,152 bytes。资源窗口内 H/J 平均均使用约 1.9 个逻辑 CPU。[计算依据](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/measured-review.json)

| 每请求 CPU 预算 | 当前 H | 当前 J | 先追平 CPU 成本需要降低 | J 的一半作为第二阶段预算 |
|---|---:|---:|---:|---:|
| default | 0.695 ms | 0.393 ms | 约 43% | 约 0.197 ms，较 H 降低约 72% |
| history | 0.407 ms | 0.260 ms | 约 36% | 约 0.130 ms，较 H 降低约 68% |

这是 CPU 接近饱和场景下的工程预算，包括业务、驱动和三个副本；**不是全程延迟的普适必要条件，也不是达标的充分条件。** 它说明不能指望少一次 getter clone 就完成目标。分配量目前 H 为 19.151 / 19.231 KiB/op，J 为 15.771 / 15.724 KiB/op；初步门槛是 H 不高于 J，再逐项兑现低分配预算。

另一个关键证据：有探针请求的 **“请求进入 → 首次发送标记”，即同一请求的 1 + 9A，改动前 18.085 ms、改动后 18.088 ms，J 为 3.635 ms**。第 1 项降了，第 9A 项却相应增加。后续必须以这个连续区间及无探针全程验收，不能只优化第 1 项的数字。此处可相加的是同一 cohort、相邻端点的 Mean；P99 不相加，诊断耗时不套进无探针全程。

发送端点也有差异：H 的 SENT 在复制消息进入 outbound 后记录，J 的 SEND 在 `appendEntries` 调用入口记录，都不是网卡发包时间。1+9A 消除了准入分段差异，没有消除这项端点差异；A2 要保留旧标记并另记真实 publication 成功时刻，不能偷偷移动测量终点。

## 3. 目标执行结构

![当前与目标执行结构](assets/write-performance-plan-2026-11-14/architecture.zh-CN.svg)

图例：🌐 网络，💾 磁盘，🧠 内存与编码，⚙ 线程执行。左图示意尚未启动的普通 APPEND，已运行的存储不受该启动次序阻挡。此图是结构方案，不是测量时间轴；各分支可并行，不可按方框数量推算加速比。[Mermaid 源文件](assets/write-performance-plan-2026-11-14/architecture.zh-CN.mmd)

| 对照点 | 当前 H | JRaft 已有的做法 / 本次边界 | 目标 H |
|---|---|---|---|
| 接纳与持久化 | 已经解耦，也已能复制 accepted-memory 日志 | 内存登记与磁盘消费分开 | 保留；解决后续交接和实际服务速度，不重复实现已有能力 |
| 网络与协议 | 接收转交协议线程；协议输出再排队给网络线程 | 此处不臆测 J 的逐次线程交接数；实测其请求到首次发送明显更短 | 同一共享执行分片完成有界接收、协议推进、发送，去掉 H 这两次跨循环等待 |
| 缓冲与编码 | 外层 direct 发布，内层仍聚合 heap 数组和 clone | J 本次没有 SBE/direct-buffer 专项优势证明 | 内层直接写最终目标；明确所有权，而非删除保护性复制 |
| 存储 | 自研 WAL；逐条 write、批末 force；数据与元数据有独立 durable 边界 | J 本次使用 RocksDB，同步写；并非纯内存模式 | 先按原格式连续批量写，再独立评审统一 WAL |
| 返回结果 | 已有逐条 Apply 通知，但有提前唤醒、队列交接和批内清理等待 | J 也在 Apply 后返回真实业务结果 | 只在结果可能终结时唤醒；本收条清理完即派发 |

## 4. 改造 A：让网络与协议在同一循环前进

**解决 1、9A、8.5 的额外交接，也让第 6 项的落盘更早开始。** 分成两次独立变更，不能把收益混在一起。

### A1. 先启动存储，再做最终复制组包

现在 `ReplicaAgent` 先调用 `protocol.finishTurn()`，其内部最终 pump 会组包和提交发送；之后 `storage.finishTurn()` 才启动仍空闲的 APPEND 消费者。已运行的消费者不受此处阻挡；这不是在等待网络 ACK。

把协议收尾拆为两个内部职责，保留现有 owner 和合批规则：

```java
// 设计伪代码，不是已经存在的新 API。
stepOwnerWithinExistingBudget();
protocol.sealTurnIntentions(); // 确定 commit/send 意图，尚不 pump
storage.finishTurn();         // 保留同轮 APPEND/COMMIT 合并，再启动落盘
protocol.pumpReadyPeers();     // 组包发送与已经启动的 I/O 重叠
```

不能直接互换现有两个 `finishTurn()`，否则可能丢掉同轮合并机会。发送异常也不能假装回滚已经启动的落盘；仍须停止接纳、处理已有任务和失败回执。最终 pump 的真实进展必须计入本轮结果；剩余可运行 peer 工作有界重新排队，避免再次出现“已做工作却判定空闲”。

### A2. 一个共享执行分片完成收包、推进、发包

在 Server 装配层组合一个 `ProtocolShard`：**有界 poll 网络 → 登记就绪副本 → 轮转执行副本 turn → 有界 drain 新输出 → 处理到期任务 / 空闲等待**。不在 Aeron fragment 回调里直接运行 Raft；退出 poll 后再推进协议，避免重入。

- 一个 Subscription 由一个分片轮询。先按 transport endpoint 固定归属；多个 endpoint 可共用固定数量分片，不能任意按 Group 哈希又声称完全没有跨分片交接。
- Runtime 的就绪调度对象持有每副本一个就绪凭据，显式管理 IDLE / QUEUED / RUNNING / RESIGNALLED。工作到达不能丢信号，热 Group 用完额度必须让出。
- Transport 提供 caller-driven 的有界 duty 能力，由 Server 组合；Runtime 不引用 Aeron。原独立 worker 驱动作为兼容策略。新增公开能力先审阅，不能让传输实现反向依赖 Runtime。
- 复用共享受管执行器；不增加每 Group 线程。磁盘、State Apply、用户回调不进入此循环。MediaDriver 仍独立存在，这不是把整个 Aeron 都塞进一条线程。
- 远端 ACK 在本循环释放合法窗口并安排下一批；提交资格仍受本地 durable 前缀限制。高任期、冲突、独占操作不能被普通 ACK 越过。
- 保持当前窗口和批次上限；新增发送工作也必须有界。窗口堵塞不算可运行工作，禁止反复空转。
- UDP 包到达不会直接唤醒当前适配器的应用轮询线程；仍须有界轮询网络。第一版保留当前 100 μs 空闲轮询上限，最多等待到“最近协议计时器、网络轮询截止、发送重试截止”三者的最早时刻；准入和存储信号可提前唤醒。网络与计时器有独立的每轮额度，不能被热 Group 饿死。这里去掉的是额外线程交接，不是网络轮询本身。

当前协议线程已有 unpark；“再加一次唤醒”不是 A2 的价值。A2 要删除的是不同循环之间的交接，并减少空闲 Group 扫描。2 CPU 场景不默认启用全量 busy-spin；否则可能抢走磁盘、Apply 和 MediaDriver 的 CPU。Aeron 官方也明确空闲策略存在响应速度与 CPU 占用的权衡。[官方说明](https://github.com/aeron-io/aeron/wiki/Best-Practices-Guide)

## 5. 改造 B：把低分配兑现到真实账户写入路径

**解决复制组包、磁盘编码和结果编码中的重复工作，降低 CPU/op 与分配/op。** 先保持原字节格式，再扩展编码能力。

| 次序 | 具体修改 | 成本目标 | 所有权约束 |
|---|---|---|---|
| B1 | `LogEntry.copyPayloadTo(ByteBuffer)`；网络和磁盘编码器不再调用会 clone 的 getter | 每条 payload 的 getter 临时数组为 0 | 构造及公开 getter 继续防御复制；Core 仅依赖 JDK；容量不足前不修改目标 |
| B2 | Transport 定义精确长度和写入目标的 `PayloadEncoding` 能力，Runtime 创建不可变复制编码计划；旧 `PeerMessage` 走适配器 | 出站中间完整 Raft payload / envelope heap 数组为 0 | 编码计划引用不可变日志及 term/index/header 快照，由既有 outbound 生命周期拥有；不新增队列 |
| B3 | 在当前账户命令和结果上提供真实 SBE mapping，以及兼容的 caller-target 编码能力 | 业务编码不再必须经过 ByteArrayOutputStream 和中间数组 | 不共享可变 flyweight；现有 `byte[]` API 保留；旧日志不可未经迁移按新 codec 解码 |
| B4 | 只有前述收益确认后，才把保留中的 payload 改为有界池化内存及 lease | 接收端争取只做一次必要的 ownership copy | storage / replication / Apply 最后一个使用者释放前不复用；term 失效和物理回收分开 |

外层小帧 `tryClaim` 和大帧 direct pool **已经存在**，B2 是消除它们之前的中间数组。小帧直接写 claim；大帧复用现有 direct pool，并接受 publication offer 所需的复制，不能声称任意大小消息都零拷贝。`tryClaim` 受 `maxPayloadLength()` 限制，必须 commit 或 abort。[Aeron 官方 API 说明](https://aeron.io/docs/aeron/publications-subscriptions/)

当前 `SbePayload` 仍用 `new byte[]` 再包装 `UnsafeBuffer`；Agrona 类型不证明堆外存储。SBE 提供低延迟二进制编解码机制，但不是存储、线程或 Raft 的替代品。[SBE 官方介绍](https://real-logic.github.io/simple-binary-encoding/)

保留两组对照：共同账户 codec 的引擎比较；双方使用相同账户 SBE 表示的比较。只给 H 改业务编码的结果另行标注，不能混成纯 Raft 引擎收益。整个 JVM 仍有业务对象、future、结果和观测分配，不宣传 end-to-end zero GC。B4 必须给出进程级 direct-memory 总预算和每 Group 配额；C1 staging 从有界池按活动需要借用，不让每个空闲 Group 永久占满最大批次缓冲。

## 6. 改造 C：连续批量写，随后评审统一 WAL

**先减少同一次持久化里做的杂活，再决定是否减少物理同步边界。**

**C1，保持格式。** 当前 `ActiveSegmentWriter` 对每条 record 调用 write，最后统一 force；`LogSegment` 先物化一组编码 buffer。改为 storage owner 独占、容量有界的 staging buffer，按原字节格式编码整批并连续写出；跨 segment 时按 segment 分块，partial write 必须完整续写。元数据编码复用固定 scratch。保持 CRC、索引、force 顺序和 durable 发布不变。不承诺每批永远只有一个系统调用，也不把此项说成减少 fsync。

**C2，独立持久化设计变更，DESIGN_CHANGE_REQUIRED。** 新的自描述 WAL 记录表达 DATA / COMMIT / TRUNCATE / CHECKPOINT；通过可验证记录恢复 durable 尾部，争取消除普通 append 后独立发布 lastIndex 的 journal force。

```text
当前普通尾批：DATA force → lastIndex journal force → quorum → COMMIT journal force → Apply
目标普通尾批：可恢复 DATA force                  → quorum → COMMIT force         → Apply
连续负载：   上一批已合格 COMMIT + 下一批 DATA 可合并一次 force；无下一批也须及时 flush。
```

这是依赖示意：网络复制可与本地 append 并行，quorum 等待不必完整串在本地 I/O 后；COMMIT 必须在既有资格成立之后。**不能保证每笔仅一次 force，也不能提前写入尚未形成多数派的 COMMIT。** 当前相邻 APPEND/已有合格 COMMIT 的融合已经实现，C2 争取的是消除另一道恢复元数据同步，而非重复承诺已有融合。

C2 必须先交付版本号、旧格式读取/迁移、截断分支识别、坏记录处理、快照/检查点和逐崩溃点恢复设计。它不是兼容小修；在该设计被批准前不实施、不替换当前格式。

## 7. 改造 D：结果就绪才唤醒，本张收条完成即交付

第 5 项诊断 Mean 当前 H/J 为 **9.325 / 0.139 ms**。N3 为 7.063 ms，但其中 5.584 ms 尚未归属；不能把整段都说成收条清理。自己的清理操作仅约 0.068 ms。来源：[结果细分](../benchmark/analysis/2026-11-14-owner-turn-progress/delivery-wait-detail.json)。

- **D1：去掉确定的无效检查。** `WriteReceipt.subscribe()` 目前准入时和 append 完成时会 signal；准入并不代表业务结果已完成。初始 signal 改为安装订阅后检查原任期、运行状态和 Apply failure，已失效才通知；append 成功只在 `application.completionPublished()` 为真时 signal（包括已发布的终结失效），append 失败、Apply 发布、失效及独立 deadline 继续触发。保留 `PendingWrites.admit` 更新最近 deadline 的唤醒。不能直接删信号：要覆盖 reserve 前、订阅前、订阅后换任期，以及 publication 早于订阅的竞态。
- **D2：一张可终结收条完成判定和清理后，退出 monitor，立即交给现有结果 lane 调用 sink。** 不让它等待后面几张收条清理完再统一派发；保留当前 `PendingWrites.finish` 的唯一终结仲裁、结果判断优先级、超时和任期语义。就绪处理直接关联收条，重复通知合并，不改成扫描全部请求。
- 不把用户 callback 或 `CompletableFuture.complete` 放进 State / protocol / storage 线程；future 的同步 continuation 也可能阻塞。慢回调仍可能占住结果 lane，不能承诺 D2 消除所有 N3/N5。复用现有共享有界 lane，不默认新建线程池。
- 收条、Apply slot、结果字节和待交付数量均有额度；超过额度在接纳前背压。超时只结束本地等待，不取消已经提交的业务。

D1、D2 分别验收。D2 会改变获取 monitor 的频率；若全程或 CPU 退步，就不采用，不能仅凭单张收条更早交付宣布成功。更重的“INSTALL 队列 + 结果线程独占全部收条状态”暂不选择，它会新增注册交接和关闭复杂度，收益未明。若后续证实回调阻塞占主导，再评审独立有界 callback dispatcher；它会增加一次交接，须在 append 前预留交付额度，不能在 Apply 后因队列满而丢响应。

## 8. 对象、模式与实施顺序

| 对象 / 所在层 | 唯一职责及模式选择 | 不允许扩张的职责 |
|---|---|---|
| `LeaderProgressBatch` / Runtime | 保留当轮意图；拆开 seal 与发送执行 | 不拥有物理存储或网络缓冲 |
| `ProtocolShard` / Server 装配 | Composite 组合 transport duty 与 Runtime 就绪调度；使用共享 ManagedExecutor | 不拥有 term / commit 算法，不执行业务 Apply |
| 就绪调度对象 / Runtime | 显式 State 转移、单 owner、去重和公平轮转；生命周期独立 | 不向 ReplicaAgent 添加散落的队列/布尔状态 |
| `PayloadEncoding` / Transport | Strategy + Adapter 兼容已有消息，按目标写入 | 不改变 Core 到基础设施的依赖方向 |
| staging / lease owner / Storage、Transport | 有界 Buffer Pool / Lease，持有者决定释放 | 不跨线程共享可变 flyweight，不形成全局通用 Context |
| `PendingWrites` / Server | 继续拥有 deadline、终结及额度回收；复用 Observer 通知 | 不把业务成功判定下放给网络或 State 通知者 |

拒绝再增加通用 Manager、每 Group 线程和“全流程一个巨大 event loop”。业务 Apply/回调可执行任意业务代码，不能为了减少一次交接破坏故障隔离。新扩展接口和缓冲所有权必须更新各自 owning design；本方案不是新的 API 或格式 Source of Truth。

建议实施顺序：**A1 → B1/B2/C1 → A2 → D1/D2 → B3 →（必要时 B4、C2）**。每个逻辑变更单独提交和验证，再测组合版。B/C 先降服务工作量，A2 再消除交接；D 独立判断是否真正减少尾部。B4/C2 不作为兼容阶段偷偷混入的内容。

第 12 项当前诊断 Mean H/J 为 **14.629 / 16.281 ms**，P99 为 **61.387 / 78.776 ms**，已经有优势。优先保护这一结果；不要为了改善 1 或 9 把等待移到 10/11/12。

## 9. 怎样判定方案有效

| 门槛 | 必须交付的证据 |
|---|---|
| A1 顺序 | 从真实入口冻结最终复制组包，证明空闲存储已启动；同轮融合、已运行消费者、独占屏障和发送异常均正确 |
| A2 所有权 | park 竞态/执行中重唤醒不丢工作；Subscription 单 poll owner；热 Group、低频 Group、计时器均获服务；慢 Apply/回调不堵协议 |
| B1/B2/C1 字节与资源 | 相同业务 codec 下 wire/disk golden bytes 不变；容量/partial write；背压、重试、旧 term、截断、快照和停止均无提前复用、泄漏或重复释放 |
| B3 业务编码 | SBE 独立 golden fixtures、双方相同 schema/业务结果、重启 replay；旧数据须兼容读取、显式迁移或明确拒绝，不能静默误解码 |
| D 结果 | 注册前后完成、timeout/term/stop 竞态只终结一次；终结决定时不越过原 deadline/term 门槛，决定后的实际派发时刻不新增保证；已提交业务不被本地超时取消；慢 callback 不突破资源上限 |
| C2 恢复 | 每个 write/force/checkpoint/rotation/迁移崩溃点；不得确认不可恢复日志，不得 Apply 未满足旧契约的提交 |
| 性能主门槛 | 无探针，default/history 分别通过 H Mean ≤ J Mean、H P99 ≤ J P99；随后分别通过 Mean ≤ J/2、P99 ≤ J；附 CPU/op、allocation/op |
| 防止搬动等待 | 仍输出中英文 1～12 及子项；连续 1+9A；8.5 分开输入/排队/处理；5 分开排队和本笔执行；10/11/12不重复相加 |
| 适用范围 | 保留当前同机对照，再做相同总资源的多进程/多机、低负载、多 Group 和 GC 压力验证；未执行的范围明确 NOT RUN |

中间阶段可保留有正确性价值但未达性能目标的改动，不把它称作追平。性能采用门槛同时看改动前和 J；单阶段收益不能相加预测最终收益。使用相同轮数、轮换顺序和无探针对照，报告逐轮离散程度，不能用最好一轮或任意增加重复次数“跑到通过”。

若 A/B/C1/D 后 CPU 仍高，按调用栈继续减少真实工作；若 CPU 已低但尾批被必要 durable 边界支配，进入 C2；若最短安全链仍超过 J/2，明确两倍目标在该资源/负载/契约下未达成。**技术方案可以承诺采取哪些措施、守住哪些语义、用什么证据验收，不能提前承诺尚未测量的速度。**

## 10. 源码定位及本次交付状态

源码固定至 `f334377`，便于后续改造复核：

- [ReplicaAgent 收尾](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L106)、[LeaderReplicationFlow](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L69)、[OrderedStorageQueue](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L107)。
- [AeronPeerTransport 收发循环](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerTransport.java#L139)、[AeronPeerOutbound.send](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerOutbound.java#L62)。
- [RaftPeerCodec](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-runtime/src/main/java/io/hyperraft/runtime/peer/RaftPeerCodec.java#L90)。其余缓冲、存储、JRaft 源码证据见 [系统复审](Write-Path-Systemic-Review-2026-11-14.md)；该文的旧测量数值不用于替代本方案第 2 节的新基线。
- [ActiveSegmentWriter 逐条写入](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-storage/src/main/java/io/hyperraft/storage/log/ActiveSegmentWriter.java#L29)、[WriteReceipt 通知注册](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteReceipt.java#L43)、[WriteResultStripe 清理后派发](https://github.com/smartscity/HyperRaft/blob/f334377f2ce449ef7ee131d7c77b1fff4273f6b5/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java#L177)。
- 约束：[写入流程](../06-Core-Flows/07-Write-Flow.md)、[存储格式](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)、[SBE 所有权](../05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md)、[Package Map](../04-Module-Architecture/13-Package-Map.md)、[性能报告契约](Performance-Report-Contract.md)。

本次仅新增中英文技术方案和结构图，保留历史报告。Architecture / Design Pattern：方案层面已审阅，上述兼容性门槛显式保留；实施评审未执行。文档链接、数值和图形检查见 [交付检查记录](assets/write-performance-plan-2026-11-14/verification.json)。生产代码、测试和 Benchmark 未改动；新增 Java tests、build、Benchmark：**NOT RUN**。
