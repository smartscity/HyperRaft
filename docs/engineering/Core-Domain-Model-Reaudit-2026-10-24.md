# HyperRaft 核心领域模型复审与一致性检查报告

> **Deprecated as current acceptance evidence**：本报告保留 `f8ac9ae` 的历史验证。
> 后续 Snapshot 生命周期修复与当前门禁见[Snapshot 生命周期复审](Snapshot-Lifecycle-Reaudit-2026-10-24.md)。

复审基线：`d5a99c1`。日期：2026-10-24（Asia/Singapore）。
状态：**代码、测试、设计文档、UML 四项门禁通过**。交付包含本地提交，未授权推送。
本报告接续[历史交付记录](Core-Domain-Model-Consistency-2026-10-24.md)，历史计数不作为本次修复证据。
Benchmark **NOT RUN**。工作区已有 Benchmark 平台与 `Registry.java` 修改不属于本次提交。

## 发现与修复

| 编号 | 级别／分类 | 复现条件与影响 | 修复及证据 |
|---|---|---|---|
| R-01 | P1 / 恢复一致性 | 已校验字节的 Snapshot 缺失或携带错误 Membership，但同位置同任期日志仍保留真实配置；启动先压缩日志，导致核对配置所需的证据被删除，随后可能回退到 bootstrap | `MembershipLog` 在启动压缩前核对保留的配置及其索引；缺失、不一致或指向非配置条目的索引以 `MEMBERSHIP_CORRUPTION` 失败。在线安装在发布之前核对完整已知基线，失败清理临时会话并允许重试 |
| R-02 | P2 / 领域对象不变量缺口 | 单 Voter 或已收到足够正式投票时，直接调用 `ReplicaElection.becomeLeader()` 可以绕过自投票持久化；既有 `ElectionFlow` 回调顺序已有保护，本次未发现该顺序在真实运行中被绕过 | `ReplicaElection` 自身同时要求 durable self-vote 与当前有效配置 quorum；新增单节点和多节点 owner 回归，既有成功选举测试显式模拟持久化完成 |
| R-03 | P2 / 恢复时序缺口 | 新 Leader 继承已提交 Joint，NO_OP 仅已持久化而未提交时即可追加 Stable，与设计要求的本任期提交屏障不符 | `MembershipChangeFlow` 在创建继承配置的 reconcile operation 前检查 durable commit index 的任期；受控 dispatcher／存储完成测试证明先保留 Joint，收到相关复制确认后才追加 Stable |
| R-04 | P1 / 安装生命周期 | Follower 接收部分旧任期 Snapshot 后进入新任期，旧 RECEIVING 会话仍拒绝新 Leader 的普通复制，导致健康多数无法提交 | `FollowerSnapshotFlow` 通过已有 storage worker 关闭过期临时会话；强化三节点故障设置后先复现、再通过整组测试，详见下文 |

修复前五个新增负向测试全部失败，见[原始回归日志](../testing/evidence/2026-10-24-core-model-reaudit/regressions-before.log)。
修复不改变配置条目持久追加即生效的规则，也不改变 Joint 两侧多数、公开协议字段或持久格式。
没有观察到分裂脑结果；上述缺口和修复范围不能等同于完整 Raft 安全性证明。

## R-04 安装会话生命周期缺口

首轮 clean build 在既有 `leaderChangeInvalidatesOldSnapshotTransfer` 写入提交等待阶段失败。
代码检查发现：接收中的旧任期 Snapshot 会话可在新 Leader 当选后继续阻止普通复制；只有新 Snapshot 到达才清理会话。
原测试延迟首块，未必建立接收会话；离线期间缓存的复制消息也可能绕过 Snapshot 追平。
现先隔离网络再停机，重启后接收首块、延迟后续块，保留原超时和收敛断言，同时补齐显式 Group 视图诊断。
修复归属仍是 `FollowerSnapshotFlow`：dispatcher 在无在途存储操作时检查已有 leaderTerm，仅取消旧任期 RECEIVING，
通过现有 storage worker 关闭临时资源并在完成回调中清空会话。已发布并进入激活阶段的 Snapshot 继续完成，不能中途丢弃冻结状态。
不新增字段、线程或错误码；新增第三个 phase 分支已评估 State 模式：既有 `SnapshotInstallSession` 显式阶段继续集中拥有生命周期，
这里只增加接收期取消守卫，没有新增状态或阶段算法变体，不引入额外多态框架。
强化后的用例已在修复前复现：新 Leader term=2 / last=8 / commit=6，Follower term=2 / last=2 / commit=2；
见[确定性失败日志](../testing/evidence/2026-10-24-core-model-reaudit/stale-session-before.log)及[节点诊断](../testing/evidence/2026-10-24-core-model-reaudit/stale-session-before.xml)。
本问题记为 **R-04 / P1 / 安装会话生命周期**，修复后执行整组 Snapshot 故障测试和完整重验。

## 复审范围与状态归属

| 路径／对象 | 审查结论 |
|---|---|
| `JointMembership` / `GroupMembershipConfig` | 每侧分别计算严格多数后取 AND；Learner 不计票，参与者集合并集不替代 quorum；输入与公开集合保持不可变 |
| `ElectionRound` / `ReplicaElection` / `ElectionFlow` | 选举轮绑定完整配置及索引；PreVote 和未落盘正式自投票保持 FOLLOWER；持久正式轮派生 CANDIDATE；同任期 Leader 联系、高任期、重试、恢复清理选举轮；R-02 补齐最终 owner 守卫 |
| `LeaderReplication` / `ReadIndexCoordinator` | 提交要求本任期条目及有效配置 quorum；ReadIndex 在任期或配置变化时作废旧确认，不复用过期多数 |
| `MembershipChangeFlow` / `MembershipChangeOperation` | 现有有界操作继续负责临时阶段；R-03 增加继承 Joint 的入场条件，不引入第二份持久成员状态 |
| `MembershipLog` / `ReplicaRecovery` | Snapshot checkpoint 与后续配置日志共同恢复有效规则；R-01 在证据被删除之前核验，正确 Joint Snapshot 保留未提交 Stable 后缀，截断和重启可回到 Joint |
| `FollowerSnapshotFlow` / Snapshot Storage | 字节完整性仍归 Storage；Runtime 检查配置语义后才发布，错误元数据不改变旧业务状态、日志边界或 current 指针，正确元数据可以重试 |
| 模型、API 与文档 | Core 保留唯一 `GroupMembership`、Stable/Joint、`Snapshot` 和三态 `ReplicaRole` 定义；行政 DTO 与诊断采样类型是独立投影，不构成旧领域模型复活；扫描见 [model-scan.json](../testing/evidence/2026-10-24-core-model-reaudit/model-scan.json) |

线程所有权保持不变：协议状态由 Replica dispatcher 维护，日志和安装校验由串行 storage operation 执行。
`MembershipLog` 同步基线／checkpoint 访问，协议侧读取不可变 volatile view；此次还修正了其原有线程归属 Javadoc。

## 测试覆盖与证据边界

新增 **9 个测试方法**，并强化既有 `leaderChangeInvalidatesOldSnapshotTransfer` 的部分传输前置条件与故障诊断：

| 测试 | 验证内容 |
|---|---|
| `ReplicaElectionTest.singleVoterCannotBecomeLeaderBeforeItsSelfVoteIsDurable` | 单 Voter 也不能绕过自投票持久化 |
| `ReplicaElectionTest.peerQuorumCannotBypassSelfVotePersistence` | 收到 peer 多数不替代 durable 自投票 |
| `ReplicaElectionPersistenceTest.inheritedCommittedJointWaitsForCurrentTermCommitBeforeStable` | 真实 Replica dispatcher、文件日志与可控存储完成顺序；旧任期 Joint 已提交仍需本任期 NO_OP 提交 |
| `ReplicaRecoveryTest.legacySnapshotCannotEraseARetainedConfiguration` | legacy Snapshot 不得先删除已知配置证据 |
| `ReplicaRecoveryTest.snapshotMembershipMustMatchRetainedConfiguration` | 校验通过的 Snapshot 字节不代表配置元数据正确 |
| `ReplicaRecoveryTest.matchingJointSnapshotRetainsUncommittedStableSuffixAndCanRollItBack` | 合法 Joint Snapshot 恢复、未提交 Stable 保留、截断、重新打开一致 |
| `MembershipLogTest.installChecksCompactedMembershipBeforePublicationAndCanRetry` | 已压缩配置基线仍受检查；失败保持旧 current 指针，可用正确数据重试并重新打开 |
| `MembershipLogTest.checkpointCannotClaimDataIndexButUnknownRemoteHistoryRemainsInstallable` | 配置索引不得指向 DATA；未知远端历史不被误判为本地冲突 |
| `SnapshotFaultAcceptanceTest.matchingLogRejectsWrongSnapshotMembershipBeforePublicationThenRetries` | 三个真实 Server 实例与 Aeron 通道；冻结目标提交通知，注入完整错误配置 Snapshot，收到 RETRY、未发布、旧业务值不变；随后正确重试并继续写入收敛 |

最后一个测试使用同一 JVM 内的三个 Server 和实际 Aeron 传输，覆盖完整 Follower 安装路径；不宣称跨机器 E2E。
Joint 屏障测试使用受控消息与手动 I/O 完成，精确观察时序；不冒充真实网络故障试验。
既有 Joint 双多数、失去旧／新侧多数、ReadIndex、Leader 切换、Learner、存储失败、关闭及恢复测试由完整构建重新执行。
九个新增回归及强化后的 Leader 切换回归已补入 [test inventory](../testing/reference-test-inventory.md) 的四个对应门禁，保留原有测试映射，不仅留在本次报告中。

## 本次验证

| 门禁 | 本次结果 | 证据 |
|---|---|---|
| 修复前负向回归 | 5 executed / 5 expected failures | [regressions-before.log](../testing/evidence/2026-10-24-core-model-reaudit/regressions-before.log) |
| 定向 Runtime | 44 passed，0 failed / skipped | [targeted-runtime.log](../testing/evidence/2026-10-24-core-model-reaudit/targeted-runtime.log) |
| 新增 Aeron 安装回归 | 1 passed | [snapshot-aeron.log](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-aeron.log) |
| 首次完整构建 | FAIL：185 integration 中 1 个既有用例失败，触发 R-04 复现和修复 | [first-attempt.log](../testing/evidence/2026-10-24-core-model-reaudit/clean-build-first-attempt.log)、[JUnit](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-fault-first-attempt.xml) |
| R-04 确定性负向回归 | 1 expected failure，补齐真实节点视图 | [stale-session-before.xml](../testing/evidence/2026-10-24-core-model-reaudit/stale-session-before.xml) |
| 修复后 Snapshot 故障类 | 7/7 passed | [snapshot-suite.log](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-suite.log) |
| 完整 clean build | PASS，16m 29s；591 tests，其中 185 integration；0 failed / error / skipped | [clean-build.log](../testing/evidence/2026-10-24-core-model-reaudit/clean-build.log)、[test-results.json](../testing/evidence/2026-10-24-core-model-reaudit/test-results.json) |
| Gate parser | 5 passed | [gate-parser.log](../testing/evidence/2026-10-24-core-model-reaudit/gate-parser.log) |
| ACTIVE / ARCHITECTURE gates | 131/131、22/22 PASS；MISSING_TEST=0 | [gate-results.md](../testing/gate-results.md)、[gate-results.json](../testing/evidence/2026-10-24-core-model-reaudit/gate-results.json) |
| Markdown 内部链接 | 拟提交快照 190 Markdown / 885 links；工作区 191 / 886；错误均为 0 | [拟提交快照](../testing/evidence/2026-10-24-core-model-reaudit/links.json)、[整个工作区](../testing/evidence/2026-10-24-core-model-reaudit/workspace-links.json) |
| Mermaid / UML | 42/42 PASS；三个修改图已逐图检查布局 | [mermaid-results.json](../testing/evidence/2026-10-24-core-model-reaudit/mermaid-results.json) |
| 架构复审／设计模式复审 | PASS；完成状态归属、模式候选及非回归复审 | 状态归属和依赖审查 |
| Benchmark | **NOT RUN** | 未请求 optional Benchmark 编译、测试或执行任务 |

完整构建在 `git archive d5a99c1` 的隔离副本上覆盖本次源代码和测试后执行，排除无关 `Registry.java` 与 Benchmark 工作区修改。
[源码指纹](../testing/evidence/2026-10-24-core-model-reaudit/source-snapshot.json)记录 849 个模块／资源／构建文件。
已核对隔离构建副本及本次待提交源代码的指纹一致。该清单包含未改变的 MGT 资源；本次未额外执行 MGT/Vitest 或浏览器业务旅程。

## Architecture Review / Design Pattern Review

| 检查 | 结论 |
|---|---|
| 对象与职责 | 状态和约束留在既有 owner；`ReplicaElection` 管选举晋升，`MembershipChangeFlow` 管变更入场，`MembershipLog` 管配置重建和对比 |
| 可变状态／生命周期 | 生产代码无新增字段、队列、线程、资源池或隐式布尔状态；删除 `MembershipLog` 的无状态 codec 实例字段，扫描局部持有 codec |
| 依赖方向 | Core 不依赖基础设施；Runtime 调用 Core 值对象和 Storage 端口；未增加模块或跨层依赖 |
| State / Policy | 复用现有 ElectionRound 与 MembershipChangeOperation 的状态所有权，只收紧守卫；无需引入新的状态框架 |
| Value Object / sealed polymorphism | 保持 Stable/Joint 不可变值对象，双多数不被集合合并替代 |
| Adapter / Factory / Assembler | 保持现有 Storage、Aeron adapter 与 Server 装配边界 |
| 其他模式候选 | Strategy、Abstract Factory、Builder、Facade、Command、Template Method、Chain of Responsibility、Decorator、Composite、Observer、Specification 均未出现需要新增抽象的变体、构造或横切问题；现有应用保持不变 |
| 非回归约束 | 无新增 God Object、共享可变袋、非有界资源或协议热路径磁盘 I/O；恢复扫描和旧会话清理只在启动／storage worker；不是为通过测试放宽协议要求 |

## 修改文件与验证结果

下面逐项列出本次代码和设计文件。所有证据文件也列入末尾清单；无关工作区文件不纳入提交。

| 文件 | 修改／验证结果 |
|---|---|
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java) | 晋升 Leader 要求 durable self-vote；Runtime 回归与 full build PASS |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/MembershipChangeFlow.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/MembershipChangeFlow.java) | 继承 Joint 先等本任期提交；时序及集成回归 PASS |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/membership/MembershipLog.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/membership/MembershipLog.java) | 统一 checkpoint 配置比对与日志重建；恢复、截断、安装回归 PASS |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/recovery/ReplicaRecovery.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/recovery/ReplicaRecovery.java) | 压缩前验证，保留类型化失败；文件恢复测试 PASS |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/FollowerSnapshotFlow.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/FollowerSnapshotFlow.java) | 发布前语义验证；高任期清理旧 RECEIVING 会话；三节点 Aeron 拒绝／重试／Leader 切换 PASS |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/election/ReplicaElectionTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/election/ReplicaElectionTest.java) | 新增 2 个持久化守卫测试，修正 2 个成功选举测试的持久化前提；PASS |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaElectionPersistenceTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaElectionPersistenceTest.java) | 新增已提交 Joint 的本任期屏障测试；PASS |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/recovery/ReplicaRecoveryTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/recovery/ReplicaRecoveryTest.java) | 新增 2 个负向恢复及 1 个合法 Joint 后缀回滚测试；PASS |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/membership/MembershipLogTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/membership/MembershipLogTest.java) | 新增已压缩基线拒绝／重试、伪造配置索引与未知历史测试；PASS |
| [hyperraft-integration-test/src/test/java/io/hyperraft/integration/SnapshotFaultAcceptanceTest.java](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/SnapshotFaultAcceptanceTest.java) | 新增错误 Membership 拒绝／重试测试，强化部分 Snapshot 的 Leader 切换及超时诊断；7 个故障测试 PASS |
| [docs/04-Module-Architecture/16-Membership-Ownership.md](../../docs/04-Module-Architecture/16-Membership-Ownership.md) | 明确 Runtime 的配置语义验证归属；模型／链接检查 PASS |
| [docs/05-Code-Level-Design/02-Core/03-Membership.md](../../docs/05-Code-Level-Design/02-Core/03-Membership.md) | 补齐继承 Joint 屏障和 Snapshot 对比约束；模型／链接检查 PASS |
| [docs/05-Code-Level-Design/02-Core/07-Snapshot.md](../../docs/05-Code-Level-Design/02-Core/07-Snapshot.md) | 发布前配置校验与 legacy 禁止丢失配置；模型／链接检查 PASS |
| [docs/05-Code-Level-Design/03-Consensus/01-Election.md](../../docs/05-Code-Level-Design/03-Consensus/01-Election.md) | 明确 owner durable 自投票守卫；模型／链接／Mermaid PASS |
| [docs/05-Code-Level-Design/03-Consensus/02-Leadership.md](../../docs/05-Code-Level-Design/03-Consensus/02-Leadership.md) | 同步三态转换约束，修正图标签重叠；模型／链接／渲染／视觉检查 PASS |
| [docs/05-Code-Level-Design/05-Storage/03-Snapshot.md](../../docs/05-Code-Level-Design/05-Storage/03-Snapshot.md) | 区分字节完整性与 Runtime 语义校验，说明 legacy 边界；PASS |
| [docs/05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md](../../docs/05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md) | 同步启动压缩前及安装发布前验证；PASS |
| [docs/06-Core-Flows/02-Local-Recovery-Flow.md](../../docs/06-Core-Flows/02-Local-Recovery-Flow.md) | 修正恢复时序和 MEMBERSHIP_CORRUPTION 失败表；链接／渲染／视觉检查 PASS |
| [docs/06-Core-Flows/11-Membership-Change-Flow.md](../../docs/06-Core-Flows/11-Membership-Change-Flow.md) | 已提交 Joint 也必须等本任期提交；链接／渲染 PASS |
| [docs/06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md](../../docs/06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md) | 时序图加入 MembershipLog 发布前校验；链接／渲染／视觉检查 PASS |
| [docs/engineering/Core-Domain-Model-Consistency-2026-10-24.md](../../docs/engineering/Core-Domain-Model-Consistency-2026-10-24.md) | 历史报告标记 Deprecated 并指向本报告；链接 PASS |
| [docs/engineering/Core-Domain-Model-Reaudit-2026-10-24.md](../../docs/engineering/Core-Domain-Model-Reaudit-2026-10-24.md) | 本次发现、验证、文件清单和证据边界；一致性／链接 PASS |
| [docs/testing/reference-test-inventory.md](../../docs/testing/reference-test-inventory.md) | 9 个新增及 1 个强化回归接入 4 个现有门禁，保留原映射；153 个门禁 PASS |
| [docs/testing/gate-results.md](../../docs/testing/gate-results.md) | 使用隔离 clean build XML 重生成；131 ACTIVE + 22 ARCHITECTURE PASS |

证据文件（目录 `docs/testing/evidence/2026-10-24-core-model-reaudit/`）：

| 文件 | 验证结果 |
|---|---|
| [README.md](../testing/evidence/2026-10-24-core-model-reaudit/README.md) | 执行命令、环境、证据边界与图像索引；链接 PASS |
| [clean-build-first-attempt.log](../testing/evidence/2026-10-24-core-model-reaudit/clean-build-first-attempt.log) | 首轮完整构建 FAIL；保留触发 R-04 的失败，不作为最终通过证据 |
| [snapshot-fault-first-attempt.xml](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-fault-first-attempt.xml) | 首轮原用例超时堆栈；后续补齐明确 Group 视图诊断 |
| [stale-session-before.log](../testing/evidence/2026-10-24-core-model-reaudit/stale-session-before.log) | 强化部分传输条件后、R-04 修复前确定性失败；预期 RED |
| [stale-session-before.xml](../testing/evidence/2026-10-24-core-model-reaudit/stale-session-before.xml) | R-04 失败时的真实节点状态及堆栈；已核验 |
| [snapshot-suite.log](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-suite.log) | R-04 修复后完整 Snapshot 故障类 7/7 PASS |
| [regressions-before.log](../testing/evidence/2026-10-24-core-model-reaudit/regressions-before.log) | 5 个负向回归在修复前全部失败；预期 RED 证据 |
| [targeted-runtime.log](../testing/evidence/2026-10-24-core-model-reaudit/targeted-runtime.log) | 44 个定向 Runtime 测试 PASS |
| [snapshot-aeron.log](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-aeron.log) | 新增 Aeron 安装回归 PASS |
| [clean-build.log](../testing/evidence/2026-10-24-core-model-reaudit/clean-build.log) | 本次完整 clean build PASS，16m 29s |
| [test-results.json](../testing/evidence/2026-10-24-core-model-reaudit/test-results.json) | 591 个 JUnit 结果、模块计数及 9 个新增测试均核对 PASS |
| [gate-parser.log](../testing/evidence/2026-10-24-core-model-reaudit/gate-parser.log) | Gate parser 5 tests PASS |
| [gate-results.json](../testing/evidence/2026-10-24-core-model-reaudit/gate-results.json) | 153 gates PASS，缺失映射 0 |
| [links.json](../testing/evidence/2026-10-24-core-model-reaudit/links.json) | 拟提交快照的 Markdown 内部目标／锚点检查 PASS |
| [workspace-links.json](../testing/evidence/2026-10-24-core-model-reaudit/workspace-links.json) | 整个工作区（含无关未提交 Markdown）的内部链接检查 PASS |
| [mermaid-results.json](../testing/evidence/2026-10-24-core-model-reaudit/mermaid-results.json) | 42/42 Mermaid 图实际渲染 PASS |
| [model-scan.json](../testing/evidence/2026-10-24-core-model-reaudit/model-scan.json) | 旧领域类型／定义扫描和独立 DTO 分类 PASS |
| [source-snapshot.json](../testing/evidence/2026-10-24-core-model-reaudit/source-snapshot.json) | 849 个源／资源／构建文件 SHA-256，构建副本和待提交源代码核对 PASS |
| [task-files.json](../testing/evidence/2026-10-24-core-model-reaudit/task-files.json) | 所有本次修改文件逐项列出，不含无关工作区修改 |
| [replica-role.svg](../testing/evidence/2026-10-24-core-model-reaudit/replica-role.svg) | 最终角色图 SVG，渲染／视觉 PASS |
| [replica-role.png](../testing/evidence/2026-10-24-core-model-reaudit/replica-role.png) | 最终角色图 PNG，标签无重叠 |
| [local-recovery.svg](../testing/evidence/2026-10-24-core-model-reaudit/local-recovery.svg) | 恢复时序 SVG，渲染／视觉 PASS |
| [local-recovery.png](../testing/evidence/2026-10-24-core-model-reaudit/local-recovery.png) | 恢复时序 PNG，视觉 PASS |
| [snapshot-install.svg](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-install.svg) | 安装时序 SVG，渲染／视觉 PASS |
| [snapshot-install.png](../testing/evidence/2026-10-24-core-model-reaudit/snapshot-install.png) | 安装时序 PNG，视觉 PASS |

## 剩余边界

- Snapshot 只与本地可证明的相同索引／任期历史比较；已不可恢复的远端历史不能靠拓扑或 bootstrap 猜测。此校验不是 Byzantine 身份认证。
- legacy v1 在没有已知配置证据时继续兼容；已知配置会被丢弃的恢复路径失败关闭，不新增磁盘格式升级。
- 本次未发现上述已审查路径的其他待修复问题；有限测试与代码审查不等同于协议形式化证明，也不构成性能结论。
- 推送、打标签、发布、部署和 Benchmark 均不属于本次交付。
