# HyperRaft 代码与设计文档一致性检查报告

> 历史交付记录：对应 `d5a99c1` 当时执行的范围。作为当前完成状态已 **Deprecated**；
> 最新修复和验收见[Snapshot 生命周期复审](Snapshot-Lifecycle-Reaudit-2026-10-24.md)；
> 上一轮问题与证据见[领域模型复审](Core-Domain-Model-Reaudit-2026-10-24.md)。
> 保留原测试计数和证据，不将历史通过冒充后续修复的验证。

日期：2026-10-24（Asia/Singapore）。代码起点：`272c289`。
状态：**代码、测试、设计文档、UML 四项门禁通过**。本报告对应本次实现和执行证据，不借用历史测试结果。

## 1. 需求、授权与兼容边界

用户已确定最终模型并授权直接实现；补充要求将代码、测试、设计文档、UML 作为同一交付门禁。
本次保留五个权威类型：`GroupMembership`、`MembershipConfiguration`、`StableMembership`、
`JointMembership`、`GroupMembershipConfig`；物理 Snapshot 属于本地 Replica；StateMachine 和
ApplicationState 用普通关联；ReplicaRole 补齐 CANDIDATE。

**DESIGN_CHANGE_REQUIRED → USER_APPROVED**：删除 `Member`、`MembershipRole` 及只为它们保留的
旧 `Membership` bootstrap 包装会改变 Java 源码/二进制接口。授权来自本次用户给出的最终模型及
“直接阅读现有代码、分析影响范围并完成实现”；登记于[冻结记录](v1.0-Architecture-Freeze-Review.md)。
不是无感兼容升级；外部应用需同步迁移并重新编译。示例：

```java
var membership = GroupMembership.bootstrap(
        new GroupMembershipConfig(Set.of(nodeA, nodeB, nodeC), Set.of(learner)));
Map<GroupId, GroupMembership> groups = Map.of(groupId, membership);
```

ServerConfig/ReplicaRuntime、静态规则便捷构造及 HostingSeed 改为上述类型；动态协议仍使用已有的
`Supplier<GroupMembership>`。bootstrap 只接受 Stable，不能把 Joint 合并成一份 Stable。
`Quorum.reached(membership, acknowledgements)` 是唯一 quorum 入口，不再提供错误的单分母快捷路径。

没有新增模块、持久字段、磁盘/wire 格式或线程池。Spring voter-list 属性不变。配置日志按 durable
append 生效、Joint 双多数派、Snapshot 先发布后压缩/激活、ACK 与 durability 契约均保持。
新增角色不是落盘/线上 ordinal；既有 Admin CANDIDATE 编码与界面“选举中”不变。
推送、tag、发布、部署、多 AZ/DR、Benchmark 执行不在本次范围。

## 2. 修改前的问题与依赖顺序

| 严重性 / 结构类别 | 已确认问题 | 处理 |
|---|---|---|
| P1 / M 重复协议逻辑 | 旧 Quorum 重载按全部成员数计算分母，3 Voter + 1 Learner 时拒绝两个 Voter 确认；当前动态运行路径已用正确 GroupMembership 规则 | 先复现失败，再删除旧入口；保留同一语义断言在统一入口验证。不把此问题夸大为当前动态 Raft 路径已发生故障 |
| P2 / N 重复模型 | bootstrap 与 effective membership 分别表达同一 NodeId/资格，存在转换链 | 删除旧三个类型，启动、hosting、Spring、测试与 Benchmark 源码调用点改用同一模型 |
| P2 / G 角色语义不一致 | 正式竞选已在 ElectionRound 中，但底层角色只公开两值 | 派生 CANDIDATE，并在持久完成边界发布；不新增候选状态源 |
| P2 / B 文档归属错误 | 类图把 Group 作为物理快照 owner、强制组合 ApplicationState，且旧字段/枚举草图并存 | 修正所有受影响 owning 文档与引用；删除旧模型定义，对保留历史设计明确 Deprecated |
| P2 / 文档验证缺口 | 7 个旧 Mermaid sequence 图无法渲染，分号被解析为语句边界 | 实际 Chromium 渲染复现后修复标签；全仓重新渲染 |

按模型迁移 → 角色投影 → Snapshot/恢复验证 → 文档/UML → 全量构建与复审顺序执行。
未扩大为 Runtime、StateMachine API 或整个架构重写。初始 Benchmark 工作区修改继续由原任务拥有。

## 3. 对象归属与模式复审

| 问题 | 模式 | 决定与理由 |
|---|---|---|
| 成员配置和 quorum | Value Object / sealed polymorphism | 复用五个既有不可变类型；删除重复资格建模和算法 |
| Candidate 生命周期 | 既有显式选举状态机 | ElectionRound 的 durable 正式轮次为唯一候选来源；role() 派生，不新增 State 层级或 flag |
| Snapshot 存储与本地隔离 | Port/Adapter、Factory/Assembler | 复用 FileSnapshotStorage、ReplicaStorageDirectory、Server 装配与 SnapshotGroup，无新 manager |
| 持久恢复 | 既有 MembershipLog、ReplicaRecovery | 保留配置激活、suffix replay、Snapshot baseline 责任与校验 |
| 业务状态 | 既有 StateWork / ApplyGroup | 保留共享 stripe 上的串行回调与逐 Replica 状态隔离；不重写应用生命周期 |

未向核心类加入可变字段，没有新增通用 Context、长生命周期原始集合或模式分支。Runtime 继续编排，
Core 不依赖基础设施。候选角色的合法转换来自现有 owner；业务状态不因共享线程而共享。
Strategy/Abstract Factory/Decorator 等没有本次新增变化轴，因此不新增抽象层。

## 4. 一致性检查与保留设计

| 要求 | 代码 / 设计依据 | 验证 |
|---|---|---|
| voters/learners 不可变、互斥、非零 voter | GroupMembershipConfig、Stable/Joint；[schema](../05-Code-Level-Design/02-Core/03-Membership.md) | 单元、编码异常输入与启动 seed 重启测试 |
| Joint 双多数派贯穿选举/commit/ReadIndex | MembershipConfiguration、Quorum、ElectionRound、ReadIndexBatch | 新增选举双多数派；既有 commit/ReadIndex 故障集成测试 |
| 配置按 durable append 生效 | MembershipLog、MembershipChangeFlow；[flow](../06-Core-Flows/11-Membership-Change-Flow.md) | uncommitted Joint、冲突截断、Snapshot 压缩后的配置 replay |
| Candidate 唯一来源 | ReplicaElection/ElectionRound、ElectionFlow；[Leadership](../05-Code-Level-Design/03-Consensus/02-Leadership.md) | 持久前后、超时重试、同任期 leader contact、更高 term、Learner 拒绝 |
| Snapshot 本地所有权 | Node/Group 目录、SnapshotGroup/InstallSession；[schema](../05-Code-Level-Design/02-Core/07-Snapshot.md) | 同 Group 不同 Replica 的不同 index、同节点多 Group、资源 close/失败重试 |
| 发布、压缩、恢复边界 | FileSnapshotStorage、FileLogStorage、ReplicaRecovery | 保留匹配 suffix、拒绝 committed conflict、仅 replay committed DATA；恢复 applied 不超过 commit |
| Desired / Actual / Effective 分开 | Control plan、hosting/sample、MembershipLog；[domain](../02-Domain-Model/03-HyperRaft-Detailed-Domain-Model.md) | 沿用治理门禁，不按存活副本数改 quorum |
| StateMachine/ApplicationState 普通关联 | [State contracts](../05-Code-Level-Design/02-Core/06-State.md) | 保留多 Group capture/replay 状态隔离测试；未改 API |

既有 Snapshot Capture/Install/Restore 协议、State stripe/shared storage worker、清理与失败后禁用边界保持。
快照发布与日志变更是有顺序的持久步骤，**不是跨文件原子事务**；重启负责对账。正常 close/失败清理
临时文件，I/O 清理失败可能遗留非权威文件，本任务未声称新增后台垃圾回收。

## 5. 实际执行与新增测试

| 检查 | 本轮结果 |
|---|---|
| Java 21 `./gradlew clean build --offline --no-daemon --console=plain` | PASS，15m 14s，89 个 task 全部执行 |
| Java 测试 | 582 个，包含 184 个集成测试；失败 0、错误 0、跳过 0 |
| 新增测试方法 | 15/15 PASS，逐项列在下表；另增强既有持久边界和多数派断言 |
| 既有门禁 | ACTIVE_GATE 131/131；ARCHITECTURE_GATE 22/22；MISSING_TEST 0 |
| 定向构建/测试 | 统一 API 迁移后 Core、Consensus、Runtime、Storage、Replication PASS；最终结果以上述 clean build 为准 |
| 门禁解析器回归 | `python3 scripts/test_generate_gate_results.py`：5/5 PASS |
| MGT 单元 / 类型检查 | Vitest 6 文件、15/15 PASS；`tsc --noEmit` PASS |
| 可选 Benchmark 源码兼容 | `-PincludeBenchmark=true :hyperraft-benchmark:compileJava` PASS，14s；仅编译 |
| Benchmark 执行 | **NOT_RUN** |

测试总数只统计本次 clean-build 日志中实际执行的 15 个模块 test task；未将其他任务遗留的
16 个 Benchmark XML 用例计入。原始构建日志、逐 suite 统计、新增方法结果及可重跑命令见
[本轮证据目录](../testing/evidence/2026-10-24-core-model/README.md)，
[门禁报告](../testing/gate-results.md)已用本轮 XML 刷新。

旧 quorum 回归先在旧实现上实际失败，再在规范入口通过：3 Voter + 1 Learner 只需两个 Voter；
一个 Voter 加 Learner 不构成 quorum。该失败日志作为修改前证据保留，不计为最终失败。

| 新增测试类 | 新增方法 | 结果 |
|---|---|---|
| GroupMembershipTest | `inputsAndEveryExposedSetAreImmutableAndZeroVotersAreRejected()` | PASS |
| GroupMembershipTest | `promotionAndDemotionUseBothConfigurationsWithoutDuplicateIdentity()` | PASS |
| SnapshotAcceptanceTest | `sameGroupReplicasCaptureDifferentIndexesAndRecoverTheirOwnCheckpoint(Path)` | PASS |
| MembershipLogTest | `compactedConfigurationRecoversWithUncommittedSuffixAndConflictReplay(Path)` | PASS |
| ReplicaElectionTest | `durableCandidateBecomesLeaderAndHigherTermStepsItDown()` | PASS |
| ReplicaElectionTest | `transferCandidacyCanFollowSameTermLeaderOrRetryPreVote()` | PASS |
| ReplicaElectionTest | `learnerCannotCampaignVoteOrBecomeCandidate()` | PASS |
| ReplicaElectionTest | `jointElectionRequiresBothMajoritiesInPreVoteAndFormalRounds()` | PASS |
| ReplicaElectionTest | `sameTermLeaderContactClearsDurableCandidateWithoutChangingSelfVote()` | PASS |
| FileReplicaHostingCatalogTest | `canonicalSeedPreservesLearnerIdentityAndIndexAcrossRestart(Path)` | PASS |
| FileReplicaHostingCatalogTest | `jointInputCannotBeFlattenedIntoAStableHostingSeed(Path)` | PASS |
| ConfigurationCodecTest | `checksummedDuplicateCrossRoleAndZeroVoterInputsFailClosed()` | PASS |
| FileSnapshotStorageTest | `replicasKeepIndependentPositionsAndGroupsUnderTheSameRoot(Path)` | PASS |
| FileSnapshotStorageTest | `corruptInstallCleansStagingAndRetryKeepsMembership(Path)` | PASS |
| QuorumTest | `learnersCannotRaiseTheVoterMajorityOrSupplyVotes()` | PASS |

本轮还重新执行了既有的 learner 晋升、Voter 替换并降级、移除 Leader、Joint 提交后更换 Leader、
旧多数派不能 commit/ReadIndex、Snapshot 携带 Joint 配置、损坏传输重试、重启丢弃 partial image、
多 Group 独立 capture/recover、线程释放和独立 JVM Replica 状态验收。既有断言未降低；
原多数派数值断言改为“不足确认失败 / 足够确认成功”的行为断言。

新增 Snapshot 用例使用真实本地 Aeron 集群、真实磁盘与业务状态恢复；它与同 JVM harness 的其他
场景不被重新命名为跨主机 E2E。已有独立进程测试按其本身的范围报告，不外推为多物理机验证。

## 6. 文档、UML 与链接验证

`validate_design_docs.py` 扫描仓库所有未被 Git 忽略的 tracked/untracked Markdown，校验本地
路径和 Markdown 标题锚点，并提取所有 Mermaid block。**189 个 Markdown、789 个本地链接**全部通过；计数记录在
[links.json](../testing/evidence/2026-10-24-core-model/links.json)，错误为 0。
`render_design_mermaid.cjs` 使用固定 Mermaid 11.12.0 与真实 Chromium，**42/42 图实际渲染通过**，
每个 SVG 均具有非空尺寸；[逐图结果](../testing/evidence/2026-10-24-core-model/mermaid-results.json)
记录源文件和行号。核心领域图、详细领域图、角色状态图同时保留 SVG/PNG，并进行了可视检查。
外部 HTTP 链接不属于内部链接检查范围。

当前权威定义集中在 Core Membership、Core Snapshot、Leadership 和 Detailed Domain Model；
其他文档引用这些 owner。旧 `io.hyperraft.core.membership.model` 下的 Member/MembershipRole/Membership 已删除，
生产/测试源码没有残余引用；没有创建替代成员身份包装。既有 `AdminStepInput.Membership`、
`AdminStepVersions.Membership`、`AdminStepEffect.Membership` 和 `AdminReplicaState.Membership`
分别是治理命令/版本证据/结果/只读状态 DTO，保留其独立职责；它们不重建 Voter/Learner 身份源。旧 GroupRuntime/CommitPolicy/ReadIndexPolicy 定义已从
owning 文档移除；保留的历史启动/写入草图与历史审计显式标记 **Deprecated** 并链接当前设计。
配置、模块和流程中的字段、参数名、snapshot owner、角色、托管/资格区别均已交叉复查。

## 7. 架构复审、风险与限制

- Architecture Review、Design Pattern Review：PASS。复用不可变值对象、sealed 多态、既有选举
  状态机和装配边界；没有新增可变字段、管理器、隐式角色状态、跨层基础设施依赖或独立线程。
- 外部应用必须迁移旧 Java 成员 API 并重新编译；未检查仓库外调用方，不声明旧二进制兼容。
  用户已授权本次最终模型的直接实现，冻结记录已明确登记该边界。
- 保留既有 configuration durable-append 激活、Joint 双多数派、current-term commit、Snapshot
  发布/压缩/恢复顺序及 shared worker；没有格式迁移和跨文件原子事务的新承诺。
- 全量构建开始后出现的无关 `Registry.java` lambda→method-reference 修改晚于该类编译。
  本轮编译类保留原 lambda 方法，故提交快照按 HEAD 的原文件记录；该工作区改动保留且不纳入提交。
  可选 Benchmark 编译在之后单独执行，其日志不代替全量测试。已有 Benchmark 平台修改也保留且排除。
- 本轮未执行 Benchmark、MGT 浏览器业务旅程或多物理机部署验收；没有推送、tag、发布或部署。
  通过测试不是 Raft 形式化证明或全部 crash point 穷举。既有多 AZ/DR、单 Control、durability
  运行环境限制继续有效；没有本任务遗留的代码/测试/文档/UML 阻塞项。

## 8. 逐文件修改与验证结果

以下清单只列本任务文件，删除项以纯文本表示；不包含其他任务的 Benchmark 平台及 Registry 修改。
源码/测试验证指上节最终 clean build；文档验证包含语义复审、内部链接，以及该文件含图时的实际
Mermaid 渲染。机器可读清单为 [task-files.json](../testing/evidence/2026-10-24-core-model/task-files.json)。

| 文件 | 修改原因 | 验证结果 |
|---|---|---|
| [docs/02-Domain-Model/02-HyperRaft-Core-Domain-Model.md](../02-Domain-Model/02-HyperRaft-Core-Domain-Model.md) | 统一 Group/Replica 基数、Replica-local Snapshot 与业务状态普通关联 | PASS：语义/链接 / Mermaid |
| [docs/02-Domain-Model/03-HyperRaft-Detailed-Domain-Model.md](../02-Domain-Model/03-HyperRaft-Detailed-Domain-Model.md) | 重绘最终领域 UML，统一五个成员类型、角色、归属和生命周期 | PASS：语义/链接 / Mermaid |
| [docs/02-Domain-Model/05-Replica-Roles-And-DR.md](../02-Domain-Model/05-Replica-Roles-And-DR.md) | 区分投票资格、三态 ReplicaRole 与尚未实施的 DR 角色 | PASS：语义/链接 |
| [docs/02-Domain-Model/06-Topology-And-Protection.md](../02-Domain-Model/06-Topology-And-Protection.md) | 更正 Snapshot 的本地物理归属 | PASS：语义/链接 |
| [docs/03-Configuration/01-Configuration-Principles.md](../03-Configuration/01-Configuration-Principles.md) | 统一 bootstrap 类型，分开 desired、hosting、admission 与 effective membership | PASS：语义/链接 |
| [docs/03-Configuration/04-Group-Placement.md](../03-Configuration/04-Group-Placement.md) | 删除重复成员包装草图，明确配置与 Raft 权威边界 | PASS：语义/链接 |
| [docs/03-Configuration/09-Spring-Boot-Starter.md](../03-Configuration/09-Spring-Boot-Starter.md) | 修正实际托管与已取得协议资格的区别 | PASS：语义/链接 |
| [docs/04-Module-Architecture/02-Core.md](../04-Module-Architecture/02-Core.md) | 删除旧类型目录，指向唯一 Core 成员模型与 Snapshot schema | PASS：语义/链接 |
| [docs/04-Module-Architecture/08-Runtime.md](../04-Module-Architecture/08-Runtime.md) | 删除失效包/API 草图，明确本地 Snapshot 和业务状态归属 | PASS：语义/链接 |
| [docs/04-Module-Architecture/10-Server.md](../04-Module-Architecture/10-Server.md) | 删除重复启动设计，统一 Stable seed 与 prepared Replica 边界 | PASS：语义/链接 |
| [docs/04-Module-Architecture/14-Discovery.md](../04-Module-Architecture/14-Discovery.md) | 将拓扑查询与有效成员身份分离 | PASS：语义/链接 |
| [docs/04-Module-Architecture/16-Membership-Ownership.md](../04-Module-Architecture/16-Membership-Ownership.md) | 统一五类模型及模块职责，删除旧重复描述 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/02-Core/03-Membership.md](../05-Code-Level-Design/02-Core/03-Membership.md) | 给出 Purpose/Ownership/Usage/Lifecycle/Related Flow/Invariants 和唯一数据结构 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/02-Core/06-State.md](../05-Code-Level-Design/02-Core/06-State.md) | 普通关联，明确隔离、串行回调及应用资源生命周期 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/02-Core/07-Snapshot.md](../05-Code-Level-Design/02-Core/07-Snapshot.md) | 给出六项数据结构说明，区分逻辑检查点与物理本地生命周期 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/03-Consensus/01-Election.md](../05-Code-Level-Design/03-Consensus/01-Election.md) | 统一 GroupMembership API 与 durable Candidate 语义 | PASS：语义/链接 / Mermaid |
| [docs/05-Code-Level-Design/03-Consensus/02-Leadership.md](../05-Code-Level-Design/03-Consensus/02-Leadership.md) | 三态角色图，既有选举轮次单一状态源及管理投影 | PASS：语义/链接 / Mermaid |
| [docs/05-Code-Level-Design/03-Consensus/03-Commit.md](../05-Code-Level-Design/03-Consensus/03-Commit.md) | 统一 Quorum 委托，移除 Deprecated CommitPolicy 草图 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/03-Consensus/05-Read.md](../05-Code-Level-Design/03-Consensus/05-Read.md) | 统一 ReadIndex 当前 owner 与双多数派，移除旧草图 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/05-Storage/03-Snapshot.md](../05-Code-Level-Design/05-Storage/03-Snapshot.md) | 明确 Node/Group 路径、现有格式和发布/清理边界 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/05-Storage/06-Replica-Hosting-Catalog.md](../05-Code-Level-Design/05-Storage/06-Replica-Hosting-Catalog.md) | Stable seed 采用 GroupMembership，禁止 Joint 扁平化 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/08-Runtime/01-Group.md](../05-Code-Level-Design/08-Runtime/01-Group.md) | 废弃未实现 GroupRuntime，指向现有 Replica/Server owner | PASS：语义/链接 |
| [docs/05-Code-Level-Design/08-Runtime/02-Replica.md](../05-Code-Level-Design/08-Runtime/02-Replica.md) | 删除旧角色转换草图，统一成员与角色所有权 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md](../05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md) | 本地快照、配置 baseline 与保留日志恢复边界 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/10-Server/01-Server.md](../05-Code-Level-Design/10-Server/01-Server.md) | 公开 API 改为 GroupMembership，删除矛盾旧接口 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/12-Control-Plane/16-Replica-State-API.md](../05-Code-Level-Design/12-Control-Plane/16-Replica-State-API.md) | 管理状态从同一角色 owner 派生，现有 wire 不变 | PASS：语义/链接 |
| [docs/05-Code-Level-Design/13-Type-Catalog.md](../05-Code-Level-Design/13-Type-Catalog.md) | 删除冗余旧类型定义，集中引用当前 owning schema | PASS：语义/链接 |
| [docs/05-Code-Level-Design/14-Discovery/01-HyperRaft-Discovery.md](../05-Code-Level-Design/14-Discovery/01-HyperRaft-Discovery.md) | 发现仅解析 NodeId/Endpoint，不持有成员角色 | PASS：语义/链接 |
| [docs/06-Core-Flows/01-Server-Startup-Flow.md](../06-Core-Flows/01-Server-Startup-Flow.md) | 澄清 hosting/admission，历史草图 Deprecated 并指向当前设计 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/03-Discovery-And-Group-Join-Flow.md](../06-Core-Flows/03-Discovery-And-Group-Join-Flow.md) | 统一当前成员引用并修复 sequence 标签渲染 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/04-Election-Flow.md](../06-Core-Flows/04-Election-Flow.md) | 统一 GroupMembership 参数与持久后 Candidate 发布顺序 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/05-Heartbeat-And-Leadership-Flow.md](../06-Core-Flows/05-Heartbeat-And-Leadership-Flow.md) | 修复 sequence 标签渲染 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/06-Log-Replication-And-Durability-Flow.md](../06-Core-Flows/06-Log-Replication-And-Durability-Flow.md) | 统一有效配置/提交归属并修复 sequence 标签 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/07-Write-Flow.md](../06-Core-Flows/07-Write-Flow.md) | 历史 commit 草图 Deprecated 并指向当前 owner，参数名一致 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/08-Read-Flow.md](../06-Core-Flows/08-Read-Flow.md) | 统一双多数派语义和当前 owner，修复 sequence 标签 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/11-Membership-Change-Flow.md](../06-Core-Flows/11-Membership-Change-Flow.md) | 使用最终配置术语并修复 sequence 标签 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/12-Snapshot-Capture-Flow.md](../06-Core-Flows/12-Snapshot-Capture-Flow.md) | Replica-local capture，区分现有 reader 与未来保留机制 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md](../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md) | 本地安装、配置 baseline、日志与 applied/commit 恢复边界 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/15-Control-Plane-Operation-Flow.md](../06-Core-Flows/15-Control-Plane-Operation-Flow.md) | 治理调用统一有效配置语义 | PASS：语义/链接 / Mermaid |
| [docs/06-Core-Flows/17-Client-Startup-And-Routing-Flow.md](../06-Core-Flows/17-Client-Startup-And-Routing-Flow.md) | 路由与成员权威分离，修复 sequence 标签 | PASS：语义/链接 / Mermaid |
| [docs/engineering/Core-Domain-Model-Consistency-2026-10-24.md](Core-Domain-Model-Consistency-2026-10-24.md) | 本次四项一致性门禁、逐文件结果、API 迁移与限制 | PASS：语义/链接 |
| [docs/engineering/v1.0-Architecture-Audit.md](v1.0-Architecture-Audit.md) | 标记旧审计作为当前设计依据已 Deprecated，保留历史证据 | PASS：语义/链接 |
| [docs/engineering/v1.0-Architecture-Freeze-Review.md](v1.0-Architecture-Freeze-Review.md) | 登记用户已明确授权的 Java 成员 API 破坏性迁移 | PASS：语义/链接 |
| [docs/testing/evidence/2026-10-24-core-model/README.md](../testing/evidence/2026-10-24-core-model/README.md) | 证据来源、重跑命令和未执行范围 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/benchmark-compile-only.log](../testing/evidence/2026-10-24-core-model/benchmark-compile-only.log) | 可选 Benchmark 源码兼容编译日志 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/clean-build.log](../testing/evidence/2026-10-24-core-model/clean-build.log) | 最终完整构建日志 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/core-domain.png](../testing/evidence/2026-10-24-core-model/core-domain.png) | 核心领域关系可视检查截图 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/core-domain.svg](../testing/evidence/2026-10-24-core-model/core-domain.svg) | 核心领域关系实际渲染 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/detailed-domain.png](../testing/evidence/2026-10-24-core-model/detailed-domain.png) | 最终领域模型可视检查截图 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/detailed-domain.svg](../testing/evidence/2026-10-24-core-model/detailed-domain.svg) | 最终领域模型实际渲染 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/gate-parser.log](../testing/evidence/2026-10-24-core-model/gate-parser.log) | 门禁解析器 5 个回归测试结果 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/gate-results.json](../testing/evidence/2026-10-24-core-model/gate-results.json) | 本轮门禁统计 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/links.json](../testing/evidence/2026-10-24-core-model/links.json) | 最终全仓内部链接校验结果 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/mermaid-results.json](../testing/evidence/2026-10-24-core-model/mermaid-results.json) | 42 个实际渲染逐图结果 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/mgt-tests.log](../testing/evidence/2026-10-24-core-model/mgt-tests.log) | MGT 15 个单元测试结果 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/mgt-typecheck.log](../testing/evidence/2026-10-24-core-model/mgt-typecheck.log) | MGT TypeScript 检查 stdout（成功为空） | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/model-scan.json](../testing/evidence/2026-10-24-core-model/model-scan.json) | 旧 Java 类型/文档定义残留检查 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/quorum-before.log](../testing/evidence/2026-10-24-core-model/quorum-before.log) | 旧错误 quorum 入口的失败复现证据 | 预期 RED；最终规范入口 PASS |
| [docs/testing/evidence/2026-10-24-core-model/replica-role.png](../testing/evidence/2026-10-24-core-model/replica-role.png) | 角色状态图可视检查截图 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/replica-role.svg](../testing/evidence/2026-10-24-core-model/replica-role.svg) | 角色状态图实际渲染 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/source-snapshot.json](../testing/evidence/2026-10-24-core-model/source-snapshot.json) | 已验证 Java/Gradle 源码摘要及无关变更边界 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/targeted-tests.log](../testing/evidence/2026-10-24-core-model/targeted-tests.log) | 迁移后定向测试构建日志 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/task-files.json](../testing/evidence/2026-10-24-core-model/task-files.json) | 逐文件任务所有权清单 | PASS；与本轮执行证据一致 |
| [docs/testing/evidence/2026-10-24-core-model/test-results.json](../testing/evidence/2026-10-24-core-model/test-results.json) | 最终 582 个测试分模块/suite 统计与 15 个新增方法结果 | PASS；与本轮执行证据一致 |
| [docs/testing/gate-results.md](../testing/gate-results.md) | 根据最终本轮 XML 重新生成门禁结果 | PASS：语义/链接 |
| [hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkCluster.java](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkCluster.java) | 仅迁移构造调用以保持可编译，不执行 Benchmark | PASS：仅 compileJava；执行 NOT_RUN |
| [hyperraft-consensus/build.gradle.kts](../../hyperraft-consensus/build.gradle.kts) | 启用 JUnit 5，执行新增 quorum 回归测试 | PASS：clean build / 相关测试 |
| [hyperraft-consensus/src/main/java/io/hyperraft/consensus/commit/Quorum.java](../../hyperraft-consensus/src/main/java/io/hyperraft/consensus/commit/Quorum.java) | 删除按旧成员总数计分母的入口，统一委托 Core quorum | PASS：clean build / 相关测试 |
| [hyperraft-consensus/src/main/java/io/hyperraft/consensus/election/ElectionPolicy.java](../../hyperraft-consensus/src/main/java/io/hyperraft/consensus/election/ElectionPolicy.java) | 删除旧成员包装重载 | PASS：clean build / 相关测试 |
| [hyperraft-consensus/src/main/java/io/hyperraft/consensus/leadership/ReplicaRole.java](../../hyperraft-consensus/src/main/java/io/hyperraft/consensus/leadership/ReplicaRole.java) | 补齐 CANDIDATE，不引入生命周期值 | PASS：clean build / 相关测试 |
| [hyperraft-consensus/src/test/java/io/hyperraft/consensus/commit/QuorumTest.java](../../hyperraft-consensus/src/test/java/io/hyperraft/consensus/commit/QuorumTest.java) | 回归 Learner 不抬高多数派且不能充当选票 | PASS：clean build / 相关测试 |
| [hyperraft-core/src/main/java/io/hyperraft/core/membership/model/GroupMembership.java](../../hyperraft-core/src/main/java/io/hyperraft/core/membership/model/GroupMembership.java) | 增加 isLearner/contains 只读查询并明确本地 owner | PASS：clean build / 相关测试 |
| `hyperraft-core/src/main/java/io/hyperraft/core/membership/model/Member.java`（删除） | 删除重复 NodeId/投票资格模型 | PASS：残留扫描、全部调用方编译 |
| `hyperraft-core/src/main/java/io/hyperraft/core/membership/model/Membership.java`（删除） | 删除冗余 bootstrap 包装及转换链 | PASS：残留扫描、全部调用方编译 |
| `hyperraft-core/src/main/java/io/hyperraft/core/membership/model/MembershipRole.java`（删除） | 删除重复 VOTER/LEARNER 枚举 | PASS：残留扫描、全部调用方编译 |
| [hyperraft-core/src/test/java/io/hyperraft/core/membership/model/GroupMembershipTest.java](../../hyperraft-core/src/test/java/io/hyperraft/core/membership/model/GroupMembershipTest.java) | 新增不可变/零 voter/晋升降级和 Joint 资格测试 | PASS：clean build / 相关测试 |
| [hyperraft-integration-test/src/test/java/io/hyperraft/integration/ClusterHarness.java](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/ClusterHarness.java) | 测试装配迁移至统一 GroupMembership | PASS：clean build / 相关测试 |
| [hyperraft-integration-test/src/test/java/io/hyperraft/integration/RaftElectionIntegrationTest.java](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/RaftElectionIntegrationTest.java) | 多数派数值断言改为不足/足够确认行为断言 | PASS：clean build / 相关测试 |
| [hyperraft-integration-test/src/test/java/io/hyperraft/integration/ReplicaStateProcessAcceptanceTest.java](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/ReplicaStateProcessAcceptanceTest.java) | 独立进程验收装配迁移，保留状态断言 | PASS：clean build / 相关测试 |
| [hyperraft-integration-test/src/test/java/io/hyperraft/integration/SnapshotAcceptanceTest.java](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/SnapshotAcceptanceTest.java) | 新增同 Group 不同 Replica 快照位置、恢复及后续复制验收 | PASS：clean build / 相关测试 |
| [hyperraft-replication/src/main/java/io/hyperraft/replication/leader/LeaderReplication.java](../../hyperraft-replication/src/main/java/io/hyperraft/replication/leader/LeaderReplication.java) | 静态便捷构造统一成员类型，动态规则不变 | PASS：clean build / 相关测试 |
| [hyperraft-replication/src/test/java/io/hyperraft/replication/ReplicationSafetyTest.java](../../hyperraft-replication/src/test/java/io/hyperraft/replication/ReplicationSafetyTest.java) | 迁移统一构造，保留复制安全断言 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ElectionFlow.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ElectionFlow.java) | 正式自投票持久完成后发布派生 CANDIDATE | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAssembler.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAssembler.java) | 移除旧成员转换步骤 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java) | 直接提供统一成员视图 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaRuntime.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaRuntime.java) | 构造 API 统一成员类型 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStateSampler.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStateSampler.java) | 管理投影复用统一角色查询 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTopology.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTopology.java) | 保存唯一不可变成员类型的启动 seed | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java) | Candidate 从既有 durable ElectionRound 派生；静态 API 迁移 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexBatch.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexBatch.java) | 删除失效导入，无行为变化 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexBatches.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexBatches.java) | 删除失效导入，无行为变化 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexCoordinator.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/readindex/ReadIndexCoordinator.java) | 静态便捷构造统一成员类型 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/snapshot/SnapshotGroup.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/snapshot/SnapshotGroup.java) | Javadoc 明确 Node 上一个 Replica 的 capture owner | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/snapshot/SnapshotService.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/snapshot/SnapshotService.java) | Javadoc 明确共享 facade 与本地副本生命周期 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/membership/MembershipLogTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/membership/MembershipLogTest.java) | 新增配置压缩后未提交 Joint、冲突截断和重启恢复 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaElectionPersistenceTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaElectionPersistenceTest.java) | 验证持久前 FOLLOWER、完成后 CANDIDATE、胜选 LEADER | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaInboxBackpressureTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/ReplicaInboxBackpressureTest.java) | 迁移构造，保留背压与关闭断言 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/election/ReplicaElectionTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/election/ReplicaElectionTest.java) | 新增角色转换、term、Learner 排除和 Joint 双多数派 | PASS：clean build / 相关测试 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/readindex/ReadIndexCoordinatorTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/readindex/ReadIndexCoordinatorTest.java) | 迁移构造，保留批处理、超时及背压断言 | PASS：clean build / 相关测试 |
| [hyperraft-server/src/main/java/io/hyperraft/server/ServerAssembler.java](../../hyperraft-server/src/main/java/io/hyperraft/server/ServerAssembler.java) | 装配直接消费 GroupMembership seed | PASS：clean build / 相关测试 |
| [hyperraft-server/src/main/java/io/hyperraft/server/ServerReplicaFactory.java](../../hyperraft-server/src/main/java/io/hyperraft/server/ServerReplicaFactory.java) | 本地副本工厂统一 seed 类型 | PASS：clean build / 相关测试 |
| [hyperraft-server/src/main/java/io/hyperraft/server/ServerReplicaLifecycle.java](../../hyperraft-server/src/main/java/io/hyperraft/server/ServerReplicaLifecycle.java) | 已有 prepared/recovery 生命周期统一 seed 类型 | PASS：clean build / 相关测试 |
| [hyperraft-server/src/main/java/io/hyperraft/server/config/ServerConfig.java](../../hyperraft-server/src/main/java/io/hyperraft/server/config/ServerConfig.java) | 公开 Map/构造/访问器迁移，拒绝非 Stable bootstrap | PASS：clean build / 相关测试 |
| [hyperraft-server/src/test/java/io/hyperraft/server/ServerReplicaFactoryTest.java](../../hyperraft-server/src/test/java/io/hyperraft/server/ServerReplicaFactoryTest.java) | 迁移工厂测试输入，保留隔离/生命周期断言 | PASS：clean build / 相关测试 |
| [hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/GroupPropertiesMapper.java](../../hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/GroupPropertiesMapper.java) | Spring voter-list 直接映射统一不可变配置 | PASS：clean build / 相关测试 |
| [hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/HyperRaftAutoConfiguration.java](../../hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/HyperRaftAutoConfiguration.java) | 适配统一 map 类型 | PASS：clean build / 相关测试 |
| [hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/ServerConfigurationMapper.java](../../hyperraft-spring-boot-starter/src/main/java/io/hyperraft/spring/boot/ServerConfigurationMapper.java) | 适配统一 map 类型 | PASS：clean build / 相关测试 |
| [hyperraft-spring-boot-starter/src/test/java/io/hyperraft/spring/boot/HyperRaftStarterSmokeTest.java](../../hyperraft-spring-boot-starter/src/test/java/io/hyperraft/spring/boot/HyperRaftStarterSmokeTest.java) | 按规范模型检查原 Spring 映射行为 | PASS：clean build / 相关测试 |
| [hyperraft-storage/src/main/java/io/hyperraft/storage/file/FileReplicaHostingCatalog.java](../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/FileReplicaHostingCatalog.java) | seed 直接保存资格集合，拒绝 Joint 扁平化，磁盘格式不变 | PASS：clean build / 相关测试 |
| [hyperraft-storage/src/main/java/io/hyperraft/storage/snapshot/FileSnapshotStorage.java](../../hyperraft-storage/src/main/java/io/hyperraft/storage/snapshot/FileSnapshotStorage.java) | Javadoc 明确 Node/Group 本地存储所有权 | PASS：clean build / 相关测试 |
| [hyperraft-storage/src/test/java/io/hyperraft/storage/file/FileReplicaHostingCatalogTest.java](../../hyperraft-storage/src/test/java/io/hyperraft/storage/file/FileReplicaHostingCatalogTest.java) | 验证 learner/index 重启保留及非法 Joint seed 拒绝 | PASS：clean build / 相关测试 |
| [hyperraft-storage/src/test/java/io/hyperraft/storage/log/ConfigurationCodecTest.java](../../hyperraft-storage/src/test/java/io/hyperraft/storage/log/ConfigurationCodecTest.java) | 新增校验和有效但身份重复、交叉、零 voter 的拒绝测试 | PASS：clean build / 相关测试 |
| [hyperraft-storage/src/test/java/io/hyperraft/storage/snapshot/FileSnapshotStorageTest.java](../../hyperraft-storage/src/test/java/io/hyperraft/storage/snapshot/FileSnapshotStorageTest.java) | 新增 Replica/Group 隔离、reader 生命周期和损坏安装重试 | PASS：clean build / 相关测试 |
| [scripts/render_design_mermaid.cjs](../../scripts/render_design_mermaid.cjs) | 实际 Chromium 渲染所有 Mermaid，保存逐图结果 | PASS：全仓实际执行 |
| [scripts/validate_design_docs.py](../../scripts/validate_design_docs.py) | 全仓 Markdown 内部链接/锚点校验及 Mermaid 提取 | PASS：全仓实际执行 |
