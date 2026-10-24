# HyperRaft 工程质量审计与优化（2026-10-24）

基线：`c71bf11`，工作区开始时干净。遵守 v1.0 Architecture Freeze；本任务授权连续审计、兼容修复、验证和本地提交。Benchmark **NOT_RUN**，不 push/tag/release/deploy。

## 审计方法和证据边界

结构扫描覆盖 579 个生产 Java 文件、49,527 行（包含仅静态查看的 opt-in Benchmark 源码）。文件大小、字段数和异常捕获只是检查线索，不直接判为缺陷。重点人工追踪 Election、Follower/Leader Replication、ReadIndex、Membership、Snapshot、Recovery、State stripe、WAL、Aeron RPC 和 typed write 生命周期。既有测试与本轮执行证据分开记录；不宣称穷举全部故障组合或协议形式化证明。

## 实现前问题清单

| 优先级 / 类别 | 真实路径与证据 | 决定 |
| --- | --- | --- |
| P0 / G 生命周期与结果语义 | `RpcOutbound.offerNext` 在锁内成功 offer，锁外完成 Future；`ClientSession.close` 可在两者之间 failAll。`WriteExchange` 直到成功回调才记录 SENT_UNRESOLVED，故该窗口错误返回 SERVER_STOPPED。 | 写入交给 channel 后即视为未决，只有明确未 offer 的失败或 NOT_LEADER 才解除；确定性回调交错回归。 |
| P1 / K 队列所有权 | `StateStripe` 容量仅为 Group 数 + Query 配额；`CommittedApply` 的 Snapshot/观测命令也使用该队列。合法辅助任务能挤占 Apply/Query 槽位，触发 invariant exception。 | 分开预留合并 Apply、Query 和有界辅助命令的容量，仍使用同一 FIFO mailbox。 |
| P1 / A 共享执行预算 | `LeaderReplication.committableIndex` 按未提交日志长度倒序扫描并逐索引构建 voter 集合，运行在共享 Replica dispatcher。 | 在单调 quorum predicate 上二分搜索，再严格检查 current-term rule；Stable/Joint/Learner 语义保持。 |
| P1 / M 重复持久发布 | `FileLogStorage.replaceSuffix` 先 append 发布 last，再 commit 发布 commit；新记录已 force 后重复发布同一个 44-byte 元数据文件。 | 保留截断前的 durable fence，合并最终 last/commit 发布；不减少记录 force，也不提前 ACK。 |
| P1 / K Transport 执行预算 | `RpcOutbound.drain` 遍历整条队列，且把未连接/背压重试也算作进展，RPC poller 因此不能 idle。 | 每轮最多 64 次 offer，只有完成/终结计作进展；保留尾部重排、公平轮转与关闭结果。 |
| P2 / 文档不一致 | Replication code-level 文档仍展示旧接口与不存在的 ConflictResolver，与冻结代码不符。 | 对齐实际 owner 与契约，不引入旧设计的接口。 |
| 风险 / 暂非确定缺陷 | 同一 State stripe 内用户 Apply 阻塞会阻塞该 stripe 的其他 Group；Storage executor 全部 worker 阻塞会影响其他 Group。 | 明确共享资源隔离边界；不靠增加每 Group 线程或中断业务 callback 掩盖问题。 |
| 覆盖缺口 | 现有队列深度、force、ReadIndex、apply 和 JVM 指标不能提供全部阶段 queue wait/encoding 时延；现有故障测试不等于独立历史校验。 | 核对现有指标、增加有限历史正确性验证，明确未覆盖项。 |

观测补充沿用 `StateObservation` / `StorageIoObservation` 的预绑定 node histogram：
State work 自带入队时间，ReplicaStorage 仅在观测启用时装饰 Runnable，记录实际 worker
开始时间。新增两个无标签维度的 Tier A histogram；不向 Raft 状态增加指标集合，不增加
per-Group series。排队时长与业务执行/force 分开，关闭丢弃和拒绝不伪造完成样本。

结构分类 A–P 均纳入扫描：B 状态归属、C primitive、D 集合、E 分支、F 依赖、H 错误字符串、I 指标、J 诊断、L 组装、N 错误抽象、O 缺失抽象、P 无用抽象尚无可据此直接删除/重写的确定缺陷。不能将“未发现”写成“没有”。

## 实现前对象与模式审阅

| 对象 / 不变量 | 模式 | 决定与理由 |
| --- | --- | --- |
| WriteExchange：一次请求的发送不确定性、有限重试与单次释放 | State | 复用集中状态，不增加状态类层级；明确失败证明与未决之间的边界。 |
| StateStripe：队列容量与单消费者；辅助命令拥有一次配额释放 | Command / Decorator | 复用 StateWork，辅助 work 装饰器在执行/丢弃时释放配额；Apply 保留每 Group 最多一个 pending。 |
| LeaderReplication：成员进度到 quorum commit | Policy / Strategy | 保留既有 Quorum policy；只有一种提交算法，无需新增空 Strategy。 |
| FileLogStorage：唯一持久 mutation owner | Adapter / Facade | 复用 LogStorage port；不移动磁盘状态，不引入 WAL manager。 |
| RpcOutbound：有界 admission、offer 和 terminal completion | Command | 复用 Offer/Completion；不新增调度器。 |
| 观察与组装 | Observer / Factory / Builder | 复用预绑定观察与现有工厂；不向协议对象加入指标状态。 |

Abstract Factory、Template Method、Chain of Responsibility、Composite、Specification 和新 Facade/Value Object 没有本批独立变化轴，故不引入。现有接口、wire、磁盘格式版本和线程归属保持；容量修复允许改变内部固定 mailbox 大小，不增公共配置。后续更新 owning 文档中的内部发布顺序，不改变 SYNC_CONFIRMED。

## 实际完成的变更

| 模块 / 类 | 行为变化与证据 |
| --- | --- |
| Client / `WriteExchange` | 在调用 channel 前进入 OFFER_UNRESOLVED；延迟 offer completion 与 shutdown/timeout 交错时保持 UNKNOWN_OUTCOME，不自动重发。明确无成功 offer 的异常仍可有限重试。两条基线回归分别从 SERVER_STOPPED、NOT_LEADER 转为 UNKNOWN_OUTCOME。 |
| Runtime / `StateStripe`、`AuxiliaryStateWork`、`CommittedApply`、`StateQuery`、`ApplyCoordinator` | 同一 FIFO 内分别预留 Apply、Query、辅助 work 的容量。辅助 work 最多为 stripe Group 容量的两倍，执行或丢弃时归还；拒绝入队也归还。阻塞消费者并填满辅助配额后，已提交 Apply 和 Query 仍能入队且有序完成。 |
| Replication / `LeaderReplication` | 在索引域二分查找最高 quorum-replicated index，再检查其 term。原 4096 条尾部场景发生 4096 次 term 查询；新回归限制为最多 16 次。固定种子的 1000 组 Stable/Joint、Learner 和过期 ACK 输入与独立多数派 oracle 一致。未改变 current-term commit rule。 |
| Storage / `FileLogStorage` | 仅合并 replaceSuffix 最后一次 last/commit 发布。无截断、两条记录的测试从物理写入 `[34,44,44]` 变为 `[34,44]` 字节，验证 3 次 force（记录、metadata 文件、目录）及重新打开后的 last/commit。截断的提前 durable fence 仍然独立存在。 |
| Aeron RPC / `RpcOutbound` | 每轮最多 64 次 offer；背压/未连接重试返回零进展，让已有 idle strategy 生效。129 条队列的确定性测试验证预算、尾部轮转、恢复发送及关闭完成。 |
| Observability / `StateObservation`、`StorageIoObservation`、`ReplicaStorage`、Metric catalog | 增加 State 和 Storage queue-wait 两个预绑定 node histogram；禁用时不读取排队时钟，Storage 不创建计时 wrapper。没有新增 Group 标签、池或调度器。 |
| 测试 / `CounterHistory`、`LinearizableHistoryAcceptanceTest`、`ReplicaStateProcessAcceptanceTest`、`LogPublicationCrashTest` | 新增独立历史判定、真实 RPC 故障历史、Leader 强杀重启业务验收、四个真实 force 边界的子进程强杀，以及 metadata 发布失败恢复。测试 JVM classpath 仅进入 Storage 测试配置。 |
| 文档 / Replication 4 篇 owning 文档及 Client、Runtime、Storage、Transport、Observability | 删除过时的接口/ConflictResolver 描述，记录实际 owner 和新的内部行为；更新 7 个既有 Gate 的测试映射，没有降低 Gate 数量或断言。 |

未找到具有充分证据、可安全删除的生产兼容代码或依赖。尤其保留旧磁盘格式读取路径；它承担冻结的兼容承诺，不能按“旧实现”删除。未进行纯格式重排或机械拆类。

## 正确性、故障与线程审阅

| 审阅范围 | 实现边界与本轮验证入口 |
| --- | --- |
| Election / Leader Completeness | `ReplicaElection`、`ElectionFlow`、`ElectionRound` 与持久 metadata；既有 ElectionSafety、RaftElection、Recovery 测试纳入全量执行，覆盖同 term 重复投票、过期消息、日志新旧判断及多数派。未改选举规则。 |
| Log Matching / Commit / ACK | `FollowerReplication`、`FollowerAppendFlow`、`LeaderReplication`、`ReplicationProgressTracker`；保留 durable append 后 ACK 和 commit 单调性；新增提交搜索 oracle，复用 ReplicationSafety 与 FaultRaft 故障测试。 |
| ReadIndex / Apply Barrier | `ReadIndexCoordinator`、`ReadIndexBatch`、State query；既有测试覆盖旧/重复 ACK、term 变化、超时和 apply barrier；新历史包含重叠读写及 Leader 更替后的读。 |
| Membership / Leadership Transfer | `MembershipLog`、`MembershipChangeFlow`、`LeadershipProtocol`；既有 Joint 双多数派、Learner 排除、提交 Joint 后换 Leader、Snapshot 携带 membership 与 S1 transfer 测试纳入全量执行。没有修改成员协议或扩大 S1/S2 范围。 |
| Snapshot / Replay | `SnapshotService`、`FollowerSnapshotFlow`、`SnapshotInstallSession`、`ReplicaRecovery`；既有损坏、重复 chunk、失败 capture、install 后增量复制和仅 replay committed prefix 测试继续执行；新增 capture 与真实业务写并发的历史。 |
| Runtime / Shutdown | Replica dispatcher 仍负责协议状态；State stripe 串行 apply/query/snapshot；ReplicaStorage 仍使用已有有界共享 Storage executor；Aeron agent 只传递消息。新工作不引入阻塞到协议 dispatcher，配额在拒绝、消费、丢弃路径归还。 |
| WAL / 发布与恢复 | `FileLogStorage` 仍独占持久 mutation；写入记录 → force → metadata 发布 → 返回的 durability 顺序保持。metadata 发布失败使活跃 adapter poisoned；重新打开裁掉未发布字节。 |

独立 `CounterHistory` 不读取 Raft index、term 或副本内存作为 oracle：它按调用/返回事件探索顺序计数器，成功操作必须满足实时先后约束，UNKNOWN 写可以不生效或在调用后生效一次。单测刻意构造“最终值一致但中间读过时”的非法历史并拒绝。穷举上限是 24 个操作，不是通用或无界线性一致性证明。

真实 RPC 历史种子为 `0x485248495354`：三个节点使用 Aeron，故障适配器对 Replication/ACK 做延迟、重复、丢弃和分区，随后 heal/restart；输出实际调用历史及故障描述。提交搜索种子为 `0x4852434f4d4d4954`。种子固定业务输入和故障选择，OS 调度仍有非确定性，保留实际历史用于失败分析。

进程验收使用同一宿主机上的三个 Voter 和一个 Learner，独立 JVM、UDP endpoint 和磁盘目录，共享测试 MediaDriver。业务经公开 Client API 执行 `+2`、`+3`，强杀 Leader 后多数派读到 5 并提交 `+7`，原 Leader 从原目录重启后追赶到 12；最后再次执行线性一致性读并校验历史。Storage 子进程分别停在第 1、3、4、6 次实际 force 后，被强制终止并从原目录恢复。它们是进程崩溃证据，不等于多机、宿主机掉电或控制器缓存丢失验收。

## 延迟路径与现有监控覆盖

| 阶段 | 已有或本次补充的信号 | 解释边界 |
| --- | --- | --- |
| Client Admission → Runtime Queue | 既有 Client inflight/backpressure、runtime queue depth/capacity/high-watermark/rejection；本次增加 State queue wait。 | Client request duration 从 Server admission 开始，不含客户端重试和网络往返。State queue wait 不代表所有协议 mailbox 的排队时长。 |
| Encoding → Replication | 既有消息/entry/byte 数、batch、失败、backtrack、lag 和 transport backpressure。 | 没有逐请求 encoding 时间、copy/allocation 或端到端 transit 的独立归因；本次没有添加高基数 trace 标签。 |
| Storage → Force | 既有 durable append duration、物理写入字节、force 次数/时长、rotation、corruption；新增 ReplicaStorage queue wait。 | Force 时间只覆盖实际 FileChannel.force；queue wait 不包含独立 SnapshotService 或启动 replay。 |
| Quorum Commit → Apply → Response | 既有 commit/applied index、apply duration/failure/batch、服务端 response duration；ReadIndex quorum duration 和 apply wait。 | commit-to-apply index 差不是时间；没有把不同请求的 histogram 分位数相减来推断某阶段延迟。 |
| GC / Allocation / Fairness | 既有 Micrometer JVM GC/memory/thread/CPU binder，以及有界 per-Group lag/progress gauges。 | JVM 总量不能直接归因到某 Group、codec 或请求；分配热点和跨 Group 时间公平性仍需独立 profile。 |

指标名称与测量语义继续由 [Data path signals](../observability/04-Data-Path.md) 和 metric catalog 维护。新增 histogram 不扩大 per-Group 标签集合；高频路径使用预绑定 handle，未反复构造标签。

## 执行与证据

最终命令：

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew clean build --offline --no-daemon --console=plain -PincludeBenchmark=false
python3 -B -m unittest discover -s scripts -p test_generate_gate_results.py -v
python3 scripts/generate_gate_results.py --build \
  'PASS: Java 21 clean build --offline --no-daemon --console=plain -PincludeBenchmark=false (20m 32s; 87 executed tasks)'
```

| 检查 | 本轮实际结果 |
| --- | --- |
| Java clean build | **PASS**；20m 32s，87 个 task 实际执行。 |
| JUnit | **567 tests，0 failure，0 error，0 skipped**；其中 **183 integration tests**。 |
| 新增测试 | 16 个 JUnit 方法，已计入上面的 567：Client 2、Runtime 1、Replication 2、Storage 3、Aeron RPC 1、Observability 2、Integration 5。1000 次 seeded oracle 和 4 个 force crash 边界均是方法内部案例，不额外灌大测试计数。 |
| Gate | **131/131 ACTIVE_GATE、22/22 ARCHITECTURE_GATE**；FAIL、MISSING_TEST、MISCLASSIFIED 均为 0。 |
| Gate parser | Python **5/5 PASS**，不混入 JUnit 计数。 |
| 源码一致性 | 构建前后 759 个输入 SHA-256 一致，没有源码漂移；后续仅整理文档和证据。 |
| Diff / 结构复审 | `git diff --check` 通过；Architecture / Design Pattern Review 完成。 |
| Benchmark / Web frontend | **NOT_RUN**；Benchmark 未授权，MGT 前端未修改且未执行前端测试。 |

完整结果见 [Gate 报告](../testing/gate-results.md) 和 [证据目录](../testing/evidence/2026-10-24/README.md)：保存 clean-build 日志（仅去掉行末空格）、逐方法结果、10 个相关测试类的原始 XML、输入 SHA-256、故障历史与分模块计数。当前完整运行的进程测试记录 Leader `n2` 被强杀（exit 137），继任 `n3`，重启后业务值为 12；RPC 故障历史包含 13 个操作，记录 16 次 drop、131 次 duplicate、1 次 delayed release，并通过独立校验。这些是本次运行记录，不是每次运行必须相同的调度结果。

所有性能数字仅为确定性工作量/IO 次数断言，Benchmark **NOT_RUN**。以上测试与 Gate 结果不是协议形式化证明。

基线先加入回归测试、生产代码未改时获得 6 个失败，保存在 [regressions-before.json](../testing/evidence/2026-10-24/regressions-before.json)。针对性修复验证随后通过。测试开发阶段另有两个 fixture 问题：故障 transport 的发现信息不能直接作为未包装 RPC 的 provider；LOCAL read 可能落后于已提交值。分别修正测试 RPC provider 和对 LOCAL 追赶的有界等待，保留最终 12、UNKNOWN_OUTCOME 以及历史校验断言，没有放宽生产正确性约束。

工作区中的 `.gitignore`、`.github/`、Benchmark 平台源码/配置/文档和 `scripts/benchmark/` 属于并行工作的改动，保留且不纳入本次提交。此次范围不含 push、tag、release 或部署。

## 结构复审与未解决风险

Architecture Review / Design Pattern Review：保留 Core → port → adapter 方向；协议状态、磁盘状态和 apply 状态没有迁移到 observation；没有新 module、持久格式版本、wire 类型、外部配置、专用线程或全新调度框架。新增 `AuxiliaryStateWork` 负责一个明确的配额生命周期，避免把释放逻辑复制到多个 Snapshot/progress command。其余复用既有 owner，无需为单一算法增加 Strategy 层。构造沿用已有组装，不增加通用 Context/Manager。

| 优先级 | 剩余风险 / 技术债 | 下一步与边界 |
| --- | --- | --- |
| P1 | 同一 State stripe 上不可抢占的业务 apply/query 可以阻塞其他 Group；Storage worker 全部被慢盘占用时也没有硬隔离。 | 先测 queue wait 和热点分布；评估现有 stripe 分配与有界 batch/time budget。中断用户 callback 或增加每 Group 池会改变语义，本轮未做。 |
| P1 | 同步 Storage 读取/锁竞争和恢复期间的大批量读取仍可能增加共享资源等待。 | 在独立 profiling 中定位具体持锁/阻塞调用；只有观察到热点后再设计并验证非阻塞读取/有界交接。 |
| P1 | 真实磁盘 ENOSPC、宿主机掉电、跨机器资源竞争未本轮验收。部分写入/损坏的既有测试与新增 metadata 发布失败不能替代这些环境。 | 在受控故障磁盘/VM、多机环境做独立验收，保留故障时机、版本、原始历史、恢复输出和清理记录。 |
| P1 | 新历史集中在单 Group；既有 Multi-Group 和 Membership/Snapshot 故障场景是有限场景，未穷举三者任意并发组合。 | 扩展多 Group 固定种子 schedule 与独立分 Group 历史校验，覆盖 Hot Group、成员变化、Snapshot install 和资源饱和的组合。 |
| P2 | 尚无完整的 Encoding、网络 transit、每请求 quorum-commit 用时及 per-Group elapsed fairness。已有 lag gauge 是 index 差，不能直接解释为时间。 | 复用已有 observation，先界定测量边界；不拼接互不关联 histogram 的分位数，也不增加 requestId 等高基数标签。 |
| P2 | 编码前 admission、payload copy、临时 voter set 等仍可能存在分配成本；没有实测证据支持对象池/Unsafe 改造。 | 用 JFR/分配 profile 验证热点，保留 payload 所有权和异步生命周期；不以静态代码量推断性能收益。 |

## 后续 Benchmark 验证方法（未执行）

在获得独立授权后，以基线 `c71bf11` 和本次提交作 A/B；固定 JDK、Aeron、硬件、磁盘/filesystem、codec、payload、Group 数、持久化策略和随机输入。分别覆盖短/长未提交尾部、Follower batch append、持续 RPC 背压、单 Hot Group 与多 Group。记录吞吐、端到端 p50/p95/p99/p99.9、CPU、allocation/GC、queue wait/depth、force 次数/延迟、reject 和各 Group 进展；多次运行并报告离散度。

预期可减少长日志尾部的提交搜索工作量、Follower 重复 metadata 发布及纯背压时的空转。64 次 offer 预算和额外有界辅助容量存在吞吐/延迟/内存取舍，必须实际测量。当前没有任何延迟或吞吐提升百分比，也不把正确性故障测试当作性能结果。
