# S1/S2 实施交接与验证记录

2026-10-20：用户回复“认可”，批准上一轮明确提出的范围：认可当前 S1/S2 详细设计，完成一致性复审后，依次开发、验收并本地提交。
基线为 `facdb7a`。本记录更新批准状态，不把设计认可当成实现或测试通过。

**后续决定 · 2026-10-23**：用户已单独认可并执行 Architecture Freeze，代码基线为 `f346f0e`，冻结范围、兼容性承诺和已接受限制由[冻结记录](../../engineering/v1.0-Architecture-Freeze-Review.md)拥有。下方历史实施记录中的“Freeze 未执行/未授权”保留当时语境，不代表当前状态；多 AZ/DR 继续后置。

## 有效范围

2026-12-27 的 [Maven 检查](https://github.com/smartscity/HyperRaft/actions/runs/52077391712/job/161025838025)
在模拟丢失回包的用例中先收到 `NO_QUORUM_EVIDENCE`。此时操作为 `NOT_SENT`，
尚未进入丢包步骤。日志未记录当时各副本的采样，无法判定缺失的具体字段。
原用例只要求主节点角色与任期一致，无法保证首次配置已提交。
现在 `LeadershipControlAeronTest` 在原有 20 秒内等待当前任期提交，
固定观察到的主节点，并要求主节点和目标从节点的 Admin 样本同任期、同主、
配置一致且已提交，双方均为运行中的同步持久化投票节点。
这些准备条件仅用于健康集群测试。生产代码仍独立确认多数派，整个流程只准备一次，
重复执行仍只允许发送一次 Start。历史结果见下文。

2026-10-24 CI 用例修正：`LeadershipControlAeronTest` 的健康集群前置条件同时等待
实时 Leader 与同任期的 Admin Leader 采样。两者并非同步发布；只等待实时角色会让
唯一一次 Prepare 落在尚未发布 Leader 样本的窗口，正确返回 `NO_QUORUM_EVIDENCE`。
该等待只读取既有样本，不重试 Prepare/Start、不放宽协议超时或 quorum 门槛。
准备和完成仍由实际 Control → Aeron → Runtime 新鲜 quorum 确认，保留正常回复／
丢回复两种参数、单次 Start、目标 Leader、任期增长和持久 resolution 断言。
采样与 mutation 的边界仍由 [16](16-Replica-State-API.md) 和
[17](17-Leadership-Transfer-Operations.md) 拥有。

| 批次 | 批准的 owning 契约 | 实施 / 验收状态 |
| --- | --- | --- |
| S1 状态展示 | [Control 16](16-Replica-State-API.md)、[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)的本地角色部分、[S1 wire](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)的状态部分 | IMPLEMENTED / 验证通过（下述范围） |
| S1 主动切主 | [Control 17](17-Leadership-Transfer-Operations.md)、[Runtime 07](../08-Runtime/07-Leadership-Transfer-Recovery.md)、S1 wire | IMPLEMENTED / 单次切主、持久恢复与控制台已验证；覆盖和限制见最终交付 |
| S2 Rebalance | [Control 18](18-Rebalance-Preview-Execution-Review.md)、[19](19-Rebalance-Plan-API.md)、[20](20-Rebalance-Plan-Persistence.md)、[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)、[S2 wire](../06-Transport/06-S2-Governed-Admin-Wire.md)、[hosting v2](../05-Storage/06-Replica-Hosting-Catalog.md) | IMPLEMENTED / 固定计划、执行/恢复、API/CLI/MGT 与最终回归通过；覆盖和限制见最终交付 |

下文分批记录保留当时的实施状态；历史“尚未接入/未完成”不代表当前待办，当前进度以上表和最终验证为准。

上述范围的历史 `IN_REVIEW`/“尚未授权实现”说明由本次批准替代；原始设计、讨论和历史测试状态保留，不能据此批准其他 R3 能力。
新 Group 创建、多 AZ/容灾、审批流、Control HA 不在施工范围。无外部 etcd。Benchmark NOT_RUN；Architecture Freeze 已经后续单独批准，push/tag/release 仍未授权。

## 最终交付与实际验证 · 2026-10-23

S1 主动切主与 S2 Rebalance 是独立功能，复用同一个治理排他域。S1 每次人工意图最多触发一次；超时不重发，重启后保留未知结果与排他，显式核对/退休后才允许重新预检。任期恢复只作为提示写入影响后的人工最后手段。S2 执行保存的固定目标、版本和摘要；状态变化时返回具体差异，不偷偷改计划。Control 重启、取消、并发请求和结果未知均依持久事实及 owner 证明恢复，不恢复旧发送预算。

| 本轮最终验证 | 实际结果 / 范围 |
| --- | --- |
| Java 21 `./gradlew clean build --console=plain` | PASS，15m10s，87/87 tasks executed；源代码最终修改后执行，后续只对齐文档和证据 |
| 本次 clean build JUnit XML | **551 tests，含 178 integration；0 failures / 0 errors / 0 skipped**。只统计本次执行模块；Benchmark 模块及其他历史 XML 不计入。逐模块结果见[验证汇总](../../testing/evidence/2026-10-23/final-validation.json) |
| 既有门禁 | **ACTIVE_GATE 131/131 PASS；ARCHITECTURE_GATE 22/22 PASS；MISSING_TEST=0**。从本次报告生成 [gate-results](../../testing/gate-results.md)；这些已有门禁不代表 Control 13 的全部复合场景均已穷举 |
| S1/S2 真实故障与恢复 | 当前整仓运行 ticket/Admin/Control/独立 Control 进程等用例，涵盖旧消息迟到、源重启、同目录重开、丢回复、占用保留、显式恢复、固定目标、版本 ABA、快照/日志追赶、目标及源故障与清理后重启；业务和覆盖边界见下文 |
| 浏览器与跨层验收 | `:hyperraft-control-plane:test :hyperraft-integration-test:rebalanceAcceptance -PmgtNode=…/node -PmgtBrowserSeconds=900` PASS，4m57s 含人工观察；真实 MGT → proxy → TLS Control → Aeron。另行失效计划浏览器验收与强化 ABA 用例 PASS，证据见[附件](../../testing/evidence/2026-10-23/README.md) |
| MGT | OpenAPI 生成、typecheck、lint、format、**15 项 Vitest**、生产 build 全通过；既有 locale.test 的 fragment 提示为 info。`npm run test:e2e` PASS：实际 HTTPS 后端凭据、mutation key、深链与路径拒绝 |
| 架构 / 设计模式复审 | PASS（源码复审）；专属状态 owner、Core 无基础设施依赖、既有有界执行器/邮箱、父子生命周期与安全释放，具体评估见文末 |

关键业务验收通过同一个外部 `HyperRaftClient` 在治理前、Control 重启后的未决期间、迁移后确认写入 5、7、11；所有保留副本最终为 23，历史严格为 `[5, 7, 11]`。六个 Server 实例位于同一 JUnit JVM、各自网络配置和磁盘独立；Control 为单独生产 JVM。不能据此宣称多主机或多机房故障域已经验收，也不承诺秒级切换 SLA。

这是有兼容性边界的治理升级：S2 需要 Admin floor 7 和显式 hosting v2，旧裸 mutation 拒绝，启用 v2 后不支持旧二进制回滚。单 Control、本地持久化可靠性及缺少隔离证明时拒绝治理的限制继续保留。Benchmark **NOT_RUN**；本批交付本身未推定 Freeze，后续独立批准及执行见上方冻结记录。

## 开工一致性复审

- 角色为有效 Membership 与选举 owner 的只读投影；Candidate 必须有持久化自投票依据。采样不改变投票或业务准入。
- S1/S2 都先持久登记 SEND_INTENT 才能发送；历史未知与旧请求是否失效分别记录。有界请求退出不能通过 finally 释放未决治理限制。
- S2 父占用先于 S1 子登记，S1 子证据先于父推进；启动恢复两份未决记录的并集。它们共享一个 Group 治理互斥域，不能互相争抢独立锁。
- S1 保留一次选举触发；S2 保留计划的 0/1 次普通切主许可。S2 不自动调用人工任期恢复。
- Admin v6 是 S1 实施阶段版本，v7 在其上增加 S2；旧不带凭据的治理入口按已批准升级契约拒绝。普通读接口保留原义。
- S2 hosting v2 是独立本地格式升级；不扩展 Raft CONFIGURATION 日志、业务 Snapshot 或 ElectionMetadata 来追踪管理操作。
- 多 AZ、目录及跨 Cluster 的未决项不会进入本次实现。正常 Raft 安全收尾不受 Control 重启或取消中断。

## 对象、模式与线程

| 问题 | 采用 / 复用的模式与 owner | 边界 |
| --- | --- | --- |
| 统一状态和来源依据 | Value Object、只读投影；Runtime 采样，Control 合并，MGT 呈现 | 无持久“总角色”，不合并 Membership/Election owner |
| 单次切主及步骤阶段 | State、Command；专属 intent/slot/gate | Runtime/Server/Coordinator 只编排，不积累步骤状态 |
| 持久意图、RPC | Adapter；既有 AtomicControlFile、Transport codec | Core 保持 JDK-only，磁盘 I/O 不进入协议热路径 |
| 版本和恢复证据 | Policy / Specification | 校验在真正受理 owner 执行；HTTP 布尔值不能解锁 |
| 组装 | 复用 Factory / Assembler | 共享现有受管执行器与有界邮箱，无 per-Group 线程 |

已评估 Strategy、Abstract Factory、Builder、Facade、Template Method、Chain of Responsibility、Decorator、Composite、Observer：复用既有装配/观察边界，按实际变化采用 Builder；本次不增加通用流程引擎、事件总线或空策略层。

## 验证原则与当前证据

验收依据 [13](13-Lifecycle-Acceptance.md) 的 R/P/O/U 对应项。模型和 codec 单测辅助验证边界，实际网络、磁盘、重启与浏览器行为须在对应真实边界运行。
每批记录实际命令、结果及覆盖限制。以下保留各历史批次当时的进度和证据；当前 S1/S2 结果以上方最终交付为准，历史批次的通过不能被单独扩大为其他能力通过。

## S1 状态展示交付 · 2026-10-21

- Runtime 新增 `ReplicaStateSampler` 与 State 的 `ApplyProgressPublication`，分别在已有串行 owner 上发布不可变值；消费端只加本地经过时间，不把旧值刷新成新样本。空闲 State 的有界采样复用 State stripe，最多一个待采样工作。
- `CANDIDATE` 只由正式 round 和已持久自投票派生；成员资格、选举 owner 和业务准入未合并。Lifecycle 与角色独立，缺移除历史时显示 UNKNOWN。
- Control 新增 `/groups/{g}/state` 与 `/capabilities`。权限先于缓存刷新；视图分页绑定 viewId，64-bit 版本/位置使用字符串；缺成员证据时数量为 null，失联保留已观测成员，其他 Group 的不支持节点不计入本 Group coverage。
- 追赶合并按来源 term/configuration 和最老样本年龄核对；缺固定 barrier 不报告 CAUGHT_UP。普通 ACK 尚无目标 incarnation，因此本批还需当前目标自身的 commit 边界确认，缺证据显示 UNKNOWN；applied 始终单列。
- MGT 保持现有 Apple 风格和中英文，单角色列、独立同步状态、展开资格/生命周期/配置/源任期/持久性/采样来源；Leader 无追赶需求显示“—”。生成脚本修正 nullable 类型保留，未把 null 转成 0。
- Admin v6 仅启用状态 kind 9/10 与 result 4/5；旧命令/结果仍用 v5。实际验收发现并修正了 Aeron 分流只识别最新版本导致旧 Observe 超时的问题，两端现在识别完整受支持版本集合。切主新能力明确 UNSUPPORTED，旧管理行为留待下一批受控切换。

### 实际验证

| 验证 | 实际结果 / 边界 |
| --- | --- |
| Java 21 `./gradlew clean build --console=plain` | PASS，11m14s；正常构建不包含 Benchmark。随后新增 HTTP 权限测试和冷启动 coverage 修正，按下行复验 |
| `:hyperraft-control-plane:test :hyperraft-integration-test:operationsAcceptance -PmgtNode=…/node` | 最终修正后 PASS，34s；82 个 Control 测试，另一个显式真实运维验收用例通过 |
| 当前完整 `test` JUnit 报告 | 490 tests / 161 integration / 0 failed / 0 skipped；含全仓 clean build 与上述 Control 复验，显式 operationsAcceptance 另计 1 项 |
| 当前既有门禁 | ACTIVE_GATE + ARCHITECTURE_GATE 共 153/153 PASS，MISSING_TEST=0；报告见 `docs/testing/gate-results.md`。既有门禁不代表新增 S1/S2 全部场景已验收 |
| `ReplicaStateProcessAcceptanceTest` | 4 个独立 JVM、真实 Aeron UDP 和各节点磁盘；3 Voter + 1 Learner、写入后的 apply、kill/restart Learner、incarnation 改变、原磁盘数据继续应用；进程均清理。它验证状态观察/重启，不作为完整业务端到端交付的替代 |
| MGT `openapi / typecheck / test / build` | PASS，9 tests；lint/format PASS，既有 locale.test 的无用 fragment 仅为 info |
| 最终页面人工浏览器验收 | 真实 MGT proxy → TLS Control → Aeron 六节点两 Group；中英文单角色、Learner 无投票/竞选资格、各来源进度及年龄、过期 UNKNOWN 后刷新恢复、Leader 无追赶“—”通过。实际查看桌面与窄视口布局 |
| 协议/边界回归 | v5/v6 round-trip、实际旧读兼容、大于 JS 安全整数、缺字段/数字 long/重复 JSON/损坏/尾随数据、配置摘要方向和 ABA、PreVote/持久自投票、混合任期/过期 apply、viewId、权限先于采样、未知成员保留 |

### 架构与模式复审

PASS（人工源码复审）：新状态分别归 Replica/State 采样 owner；Control 的缓存与合并无治理权限。Runtime/Server/API 只新增装配/转发，未将状态机堆入通用 Coordinator。Core 摘要和持久性值保持 JDK-only；Transport 的有界 JSON adapter 使用既有 Jackson 版本，模块图已对齐。无新线程/线程池、per-Group worker、无界队列或持久格式。
采用不可变 Value Object、只读 Projection、Adapter，复用 Factory/Assembler 与既有有界调度。展示的纯派生分支不引入可变总角色或通用 State 引擎；未为只读接口添加 Strategy/Facade 空层。采样失败保留原值原年龄，不改变 Raft 结果。

### 状态展示批次结束时的范围边界

以下为该历史批次的交付边界，当前进度以上方表格为准。当时 S1 单次切主/恢复和 S2 计划执行尚未实现，本批不得开启对应 capabilities 或修改其验收状态。快照安装阶段只来自真实 Runtime 会话；短暂 Candidate/安装阶段可能跨过五秒 UI 采样，不承诺捕捉每次瞬态。跨机器并非原子快照；当前 CAUGHT_UP 采用上述保守确认。旧 Server 混跑的完整二进制升级/治理隔离验收属于切主批次，不能用本批 v5 普通读兼容测试代替。
Benchmark NOT_RUN；Architecture Freeze 未执行；未 push/tag/release。

## S1 主动切主历史实施记录 · 2026-10-21

状态展示批次已本地提交 `3e2208e`。当前新增 Core 的 Replica lifetime/完整 ticket/只读 quorum 证据/退休证据值；Runtime 的 SourceTransferSlot、State 形式的 SourceTransferAttempt、TargetTransferGate，以及共享固定 ticket codec 和新 TimeoutNow 正文 codec。源最多保留原操作及一次恢复；目标保留当前任期高水位和有界消费/退休记录。相同 ticket 的退休事实可跨恢复尝试合并；每份 nonce 由可信 RPC adapter 分别核对，不强迫两个端点使用同一个 nonce 才认可单调失效事实。

当前已接入 Runtime 主循环、Admin v6 kind 11…19 / result 6…9、Peer v2 TimeoutNow 和 Server adapter。`ReplicaTransfers` 仅使用既有 Replica owner 的有界 mailbox；`TransferQuorumProbe` 在该 owner 轮询新鲜 ReadIndex 完成，原 slot、目标 gate 与状态采样共享一个 incarnation。旧无凭据入口拒绝，旧 Peer v1 普通消息保留。准备及未决发送排斥本地成员变更；正式选举完成回调重检生命周期、term 与 round。旧实例不能原地重启成新的发送者。

Control 新增 State 形式的意图模型、紧凑关联证据、显式初始化的 journal/manifest、共享 `GovernanceReservations` 和一次 RPC adapter。父 Rebalance 与 S1 子动作按同一 owner、不同持久 claim 合并，释放其中一层不能释放另一层。Journal 先发布 PREPARED、再允许 SEND_INTENT，禁止退回 NOT_SENT 或篡改已结束的初始结果；未知记录不淘汰，I/O 不确定时关闭准入。归档 id 最多保留 1,024 条，保留期间 410，超出归档保留窗口后 404；两者都不会重新创建执行。

| 当前切主批次实际验证 | 结果 / 边界 |
| --- | --- |
| `:hyperraft-runtime:test --tests '*TransferGatesTest' --tests '*TransferPeerCodecTest'` | 初始组件验证 PASS；完整 Runtime 复验见下行 |
| `:hyperraft-control-plane:test :hyperraft-runtime:test :hyperraft-transport:test :hyperraft-integration-test:test --tests '*TicketedLeadershipTransferTest'` | PASS，33s；Control 89、Runtime 77、Transport 46、指定 Integration 4，全部 0 failed / 0 skipped。这是选定模块/用例验证，不是当前全仓验收 |
| `TicketedLeadershipTransferTest` | 真实 Aeron / 每节点磁盘：普通切主及切回、撤销后拒绝迟到触发、目标失联时显式恢复、旧源重启后拒绝旧凭据；通过。旧 outcome 未知与高任期隔离分开 |
| `:hyperraft-integration-test:test --tests '*TransferAdminAeronTest'` | PASS，5s；真实 ControlClient → Aeron → Server/Runtime，准备/启动/新鲜 quorum 证据、旧入口类型化拒绝；非法 envelope 返回 pending credit |
| `LeadershipTransferJournalTest` | 4 个实际文件用例 PASS：SEND_INTENT 重开保留、未知结果和证明发布、缺失/损坏/错误 store 拒绝、发布失败后关闭准入；还未证明 Control 进程级恢复流程 |
| `GovernanceReservationsTest` | 3 个用例 PASS：父子占用并集、证明发布失败不解锁、普通 finally 清理不删除持久 claim |

本批已接入 Control 专属 preparation/execution/recovery owners、共用操作 worker、显式配置与启动恢复、HTTP、CLI 和 MGT。Server 启用 S1 protocol capabilities；Control 仅在已打开正确治理 store 后宣告支持。旧 HTTP/CLI/GroupControl/Runtime 裸切主入口拒绝，不再存在 GroupControl 的 NOT_LEADER 隐式重发。

新增恢复边界：REVALIDATE_TERM 绑定 `operationRevision`，过期页面/旧请求不会在后续状态变化后再触发选举；CHECK/RETIRE 保持显式、有界。无发送 intent 的准备取消尝试关闭远端 slot；无响应时仍有原准备截止。共享 worker shutdown 先撤销每个 task 的发送权限，再等所有已进入的 writer 结束，最后才释放目录锁。没有新的线程池。

| 后续实际验证 | 结果 / 边界 |
| --- | --- |
| `LeadershipControlTest` | 4 PASS：并发 execute 的不同 key 只发一次、已是 Leader 不发、准备取消、SEND_INTENT 发布失败不发、对象重开不发 RPC、权限与恢复版本校验；确定性 adapter 测试，不冒充真实网络 |
| `LeadershipControlAeronTest` | 2 PASS：真实三节点 Control → Aeron → Raft；正常成功和 Start 回复丢失均仅一次发送，后一场景保留 UNKNOWN_OUTCOME 并通过新鲜 quorum 解除限制 |
| `LeadershipControlProcessAcceptanceTest` | 1 PASS：生产 ControlLauncher 独立 JVM 被强制终止，原 journal 重启；目标失联且 TimeoutNow 被 test transport 持有，重开不重发，CHECK 不选举，人工恢复后 TERM_FENCED；故障期间和恢复后写入 5/7，旧目标重启及迟到触发后各副本值 12、顺序 [5,7]，子进程均清理。Raft 三节点在测试 JVM 内使用真实 Aeron/独立磁盘 |
| `:hyperraft-control-plane:test :hyperraft-runtime:test :hyperraft-transport:test :hyperraft-control-app:test` 加选定 `ControlAdminAeronAcceptanceTest / MembershipAcceptanceTest / LeadershipControlAeronTest` | PASS，1m14s；真实 TLS API 两段切主及成员验收已适配 |
| 共享证明/最大未来 Leader ID 修正后的 Control、Transport 与上述真实切主/进程测试 | PASS，42s；Control 94、Transport 46、选定 Integration 3。Runtime 最近完整复验 78，Control App 2。新增 journal 实际强制发布/重开最大身份恢复证明通过 |
| MGT `openapi / typecheck / test / build` | PASS，11 tests；有界准备观察、迟到准备不执行、execute 丢响应不重复；浏览器验收进行中 |

### 浏览器与整仓回归补充

真实 MGT → TLS Control → Aeron 验收通过：从 Group 页提交两段切主并确认实际新 Leader；进程故障场景在浏览器保留 UNKNOWN_OUTCOME/BLOCKED，显式 CHECK 不改变任期，REVALIDATE_TERM 中英文确认框明确写入暂停/超时及无 quorum 时恢复无固定上限，人工确认后以新任期解除限制，历史未知不改写。窄视口已改为单列；恢复面板放在时间线之前。测试结束后迟到旧 TimeoutNow 被拒绝，业务 [5,7] 在三副本收敛为 12，进程均清理。`operationsAcceptance`、`leadershipAcceptance` 均 PASS（交互等待计入时长，不作性能证据）。

新增 HTTP 验收覆盖两次并发 execute/不同 key 仅一次 TimeoutNow，拒绝注入 ticket、重复 JSON key、尾随 JSON、数字型 revision、过期 revision 和 Operator 的人工选举请求。CLI 明确恢复版本及 `--accept-write-interruption`；传输失败不自动重发。结果审计记录发起人的权限和最终持久状态；诊断日志只记录 operationId 与异常类型。

人工架构/模式复审：Source/Target gates、quorum probe、Control intent/journal/worker 分别拥有各自状态；执行与恢复共用只读 `LeadershipObservation`，不互相调用 mutation flow。Facade/Runtime adapter 的较多依赖均为不可变协作者，装配与具体状态所有权分开，没有把 slot/持久化/重试状态搬入 Runtime 或 Server；不额外创建只转发的通用 Context。HTTP 的分支仅做路由映射；赋值型构造器使用 Lombok。新增 State、Command、Value Object、Adapter，复用既有有界 worker/mailbox，未创建线程池。

Java 21 `./gradlew build --console=plain` 的整仓回归 **FAILED，9m51s**：Integration 169 tests / 2 failed / 0 skipped。失败为 `RebalanceAeronAcceptanceTest.newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` 和 `ControlAdminAeronAcceptanceTest` 的 NODE_DRAIN 阶段；旧 Rebalance adapter 的裸切主被 S1 拒绝。不能删除原功能验收或恢复不受控旁路来宣称通过，须由 S2 接入解决。该次完整 XML 已保留；后续选定测试不能覆盖此事实。

本批仍 **IN_PROGRESS，未提交**。S1 目标路径复验与 S2 接入继续进行；最终整仓回归尚未通过。Benchmark NOT_RUN，Architecture Freeze 未执行。

## S2 实施模型

S2 先补全不可变步骤身份/版本/证据与 hosting v2，再接入串行 Runtime/Server owner、持久计划与执行、API/CLI/MGT；复用已有 PlacementPlanner 和 RebalancePlanner 的纯规划规则。不会新增共识成员表或改变 CONFIGURATION、业务 Snapshot、ElectionMetadata 格式。

hosting v2 拆出不可变 catalog image 与 codec，由文件 catalog 唯一拥有强制发布；Node 存储排他 lease 与 Server lifecycle 一起释放。成员步骤使用现有 Replica dispatcher；hosting 步骤使用既有 Admin/lifecycle 串行边界。S1 子操作与 S2 父操作共享 reservation owner，保留两份 journal 的不同 claim。

S1 最终定向复验：Control / Runtime / Transport / Control App，加 8 项真实 ticket/Admin/Control/进程验收 PASS，43s。期间模块图检查发现 Integration 新增 Control App 测试依赖未记录，已在 Package Map 补齐并复验；没有新增生产模块依赖。此结果不能代替上述失败的整仓回归。

S2 当前组件：Core 的规范值编码、完整 step identity/ticket、独立 hosting version/attribution；Storage 的 v2 codec、显式 enrollment identity、Node 本地排他 lease 和文件发布。`Core:test` PASS，2s；`Core:test Storage:test Server:compileJava` PASS，34s。已验证固定编码向量、UTF-8 排序/非法值/深度/长度、跨 Group hosting revision 变化、v1 显式迁移、双 owner 拒绝、missing-used-catalog 拒绝、实际文件写入失败关闭准入、tombstone 重开后原归属 CLEANED、旧票据拒绝。尚未接入运行中的受控步骤，也未宣告 S2 capability。

### S2 owner 与 wire 接入进展

后续已接入 `GovernedStepSlot/Window`、Replica 串行 membership owner、Node 串行 hosting owner，及 Admin v7 的 Prepare/Start/Inspect/Retire/Observe。受管 Server 绑定 authority、显式迁移 catalog v2 并拒绝裸成员/hosting；旧 v5/v6 读与 S1 协议保留。配置的全部构造/关闭路径转交或释放 enrollment lease；受管协议 lane 使用既有 DRAIN 策略，没有新线程池。Replica drain completion 汇合实际存储与快照清理，目录删除不再仅依赖 stop 请求已返回。

| 实际验证 | 结果 / 范围 |
| --- | --- |
| Runtime / Server tests | PASS，14s；Slot 单次消费、撤销先赢/Start 先赢、未决窗口洞、过期不续期、未知历史与隔离分别验证 |
| `GovernedStepAeronTest` 3 项 + S1 ticket 4 项 | PASS，21s；实际 Aeron/每 Node 磁盘，hosting 归属跨重启、旧 incarnation 拒绝、成员重复 Start 不重复 index、S1/S2 排他、撤销不取消已接受日志、quorum 恢复后原步骤完成、清理后不因静态配置重建 |
| Transport tests + Server compile | PASS，4s；v7 全部动作/结果、输入摘要篡改、错 envelope、超 JS 安全整数、重复 key/缺字段/未知类型/尾随数据/旧 envelope 拒绝；既有 v6 typed reason 测试扩展新 v7 reason 后复验 |
| Runtime / Server tests + v7 owner/wire 4 项、S1 Admin 1 项 | PASS，31s；实际 ControlClient → Aeron → Node/Replica owner，未托管 Group 的 hosting 观察、Prepare/Start/Retire、带 quorum 的成员结果、v5/v6 普通读兼容 |

上述之后，本地高任期收尾与 Spring 显式 enrollment 配置复验 PASS，32s；Control/Server 父子身份绑定复验 PASS，18s。

### S2 不可变计划与执行进展

`PreparedRebalancePlan` 固化范围、目标、完整负载依赖、条件性一次切主许可、数量前后值、临时副本峰值和未知成本。`RebalancePlanStore` 强制发布 blob 后才发布根引用；根 image 原子绑定 plan→operation 与当前 Group/接收 Node claim。每条步骤有单调的 PREPARE_INTENT、ticket、SEND_INTENT 与关联证明，重开不发送 RPC，不恢复旧 attempt 的发送预算。原子发布失败关闭新治理。S1 子操作在父 worker 内执行，共享剩余期限，不等待同一个线程池的其他 worker。

| 实际验证 | 结果 / 边界 |
| --- | --- |
| S2 文件/身份测试与共享 reservation 测试 | PASS，5s；精确 long/有符号 delta、规范摘要、一次绑定、重开保留 SEND_INTENT、旧 revision 拒绝、未发送意图解除、missing/corrupt/identity mismatch 拒绝、孤儿 blob 无效、发布不确定关闭准入 |
| Control 回归（加入单 worker S1 子操作） | PASS，17s；child 不死锁、重复调用不再发送、父占用继续保留 |
| `RebalancePlanPreviewAeronTest` 与 Control 回归 | PASS，21s；真实六节点/两个 Group、未选 Group 负载计入、节点前后效果、保存/重开不改计划、成员集合改走又改回仍因 index 变化拒绝 |
| `RebalancePlanExecutionAeronTest` | 修正本操作 Prepare 占用被误判为外部冲突后 PASS，17s；真实六节点、单共享 worker、固定计划、追赶、成员变更、一次切主、清理及清理后重启，业务值 7、未选 Group 保留 |
| Control 回归与上述 preview/execution 两项 | PASS，36s；在恢复 owner 初版加入后复验，未覆盖其所有恢复分支 |

**已定位并修正的验收缺陷**：`RebalancePlanRecoveryAeronTest` 已到达丢失真实 Start 回复、对象重开不发 RPC、CHECK 关联结果、RESUME 阶段，但最终 FAILED（22s）。没有预先业务快照的新空副本在历史 Voter 已变化后追赶停滞。源码确认 `Ensure` 当前配置 seed 与日志原始配置不是同一基线；`MembershipLog.validateTransition` 会正确拒绝不连贯的历史转换。保留该安全校验，先补齐下面的 bootstrap 设计与实现，再复验，不以扩大等待时间或强制预先快照隐藏问题。

修正方向由 [Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)拥有：区分历史重放起点和新副本的投票隔离。在取得日志真实配置并越过本次接入的配置边界前，新副本不能因历史身份而投票或竞选。日志完整时应可重放；被压缩时使用已校验快照及后续日志。修正已完成：可信 genesis 与持久 admission floor 分离；投票/竞选/切主受提交配置控制，PREPARED 接收者不篡改历史成员表（复审已按既定角色契约修正为 UNKNOWN，待加入后才显示成员资格）。Runtime 两项隔离/重启/压缩测试、Storage genesis/floor 重开与 v1 不误认验证已通过；日志路径与快照路径两个真实六节点验收复验 PASS，44s。

API/CLI/MGT 的 S2 接线、独立进程故障、取消/恢复并发边界和最终整仓验收仍未完成；旧 Rebalance/Drain 的整仓失败仍须适配受控入口并复验。Benchmark NOT_RUN，Architecture Freeze 未执行。


### S2 HTTP 与进程恢复接入

HTTP 新增计划创建/摘要/Group 与 Node 分页、固定 digest/revision 执行、父操作读取/分页/取消与 CHECK/RETIRE/RESUME/CLOSE。严格 decimal-string 和字段边界；同计划并发预检遇到自身执行引起变化时，返回已有持久 admission。Control floor 7 显式启用 S2，旧即时 Rebalance、裸成员与 Drain 暂停；S2 先于 S1 关闭，元数据锁最后释放。CLI 增加独立预览、读取、执行、恢复和取消命令，无隐式再发送。

- Control / Control App 回归 PASS，19s（此前编译快照）。
- `RebalanceControlProcessAcceptanceTest` PASS，28s：真实六节点/两个 Group、生产 HTTPS launcher、并发 execute 仅一绑定、未知字段/重复 JSON/尾随内容拒绝、固定版本分页、`destroyForcibly` 后同目录重启、不重发旧 TimeoutNow、显式 RETIRE/CLOSE 后新预览完成迁移，迟到旧消息无效，未选 Group 保留。
- 当前 CLI 新用例尚待复验；MGT/OpenAPI、恢复并发容量边界和最终整仓验收仍未完成。上述定向通过不替代此前失败的全量回归。


## S1/S2 收尾过程记录 · 2026-10-23

此前 `/private/tmp` 日志在续接环境中已不存在，历史记录仅作历史证据，下面单独记录本次重新执行的验证。

- MGT 保存预览的 Group/Node 前后对照、临时峰值、0/1 次切主许可、未知成本；确认时绑定原 plan/revision/digest。执行丢回复只查 plan→operation，恢复动作均需显式确认。OpenAPI 生成、typecheck、lint、format、14 项 Vitest 与生产构建已通过；后续小改仍按实际最终结果复验。
- 生产 TLS Control 子进程恢复验收和浏览器已走通：并发 execute、kill/restart、保留 UNKNOWN、RETIRE→RESUME 不增加选举次数、CLOSE 后新计划迁移；浏览器创建并确认另一个固定计划成功。浏览器发现关闭后的部分进展被标为 NOT_STARTED，已修正 INCOMPLETE，补断言待最终复验。
- 存储 receipt 保留扩展到有界的七天/1,024 条并为 CLOSE 留出口；cancel 发布与正在发送的临界段串行。关闭等待整个 S1 委托调用，包含准备/执行之间的间隙；新预览不能在关闭后落盘。
- 启动核对未决父子 journal，孤儿 S1 child 拒绝启动；计划发布不确定也关闭共享治理准入。历史 UNKNOWN 单调保留，完成时保存最终实际成员采样，不以持久记录更新时间冒充采样时间。
- 角色复审遵循原已审领域契约：新接收者的 admission floor 尚未满足时为 PREPARED/UNKNOWN/JOIN_ADMISSION_PENDING，不能因历史 genesis 中的资格而投票、竞选或接受切主；正式加入后才投影实际成员角色。
- 旧 `ControlAdminAeronAcceptanceTest` 与 Rebalance 验收改走保存计划接口，保留快照/业务状态、目标和源故障、重启与清理断言，明确旧裸 mutation 拒绝。断网用例改为隔离预览真正选出的晋升目标，并追加它未收到的新业务边界；不把隔离了无关 Learner 当作晋升安全证据。
- 当时完整 `./gradlew build --console=plain` 仍在运行；随后已补强真实业务 Client 在未知治理期间与迁移后的已确认值/顺序验证，并完成上方最终 clean build。

Benchmark NOT_RUN；Architecture Freeze 未执行。未 push/tag/release；本地提交遵循仓库完成规则。

## 收尾架构与设计模式复审 · 2026-10-23

源码复审 PASS；最终构建和实际用例结果另列，不能用该结论代替协议证明或 Architecture Freeze。

| 归属 | 实现及保护的责任 |
| --- | --- |
| Core | incarnation、ticket、expected version、hosting 版本和证据为 JDK-only 值对象；不引入 HTTP、文件、线程或 Transport 类型 |
| Runtime | Source slot / Target gate / governed step window 拥有单次消费、退休和生命周期；ReplicaAdmission 从持久 floor 与有效提交配置派生加入隔离；投票与成员资格仍归原 Raft owner |
| Server / Storage | 既有 Assembler 装配独立 hosting step owner；catalog image/codec/enrollment/lease 分离；所有权在装配成功后转给 ServerLifecycle，停止且排空已受理 I/O 后才删除或替换副本 |
| Control | Leadership 与 Rebalance 的持久事实各归 journal/store；共享 GovernanceReservations 维护父子 claim 并集；execution/recovery 只编排，Task/Work 拥有有界工作与关闭 join；不将新状态堆入通用 OperationCoordinator |
| API / MGT | 封闭请求 schema、权限、decimal-string 与版本固定分页；展示持久事实和有来源的实际样本，浏览器不提供恢复证明、不重算目标、不因刷新触发 mutation |
| 冲突诊断 | RebalanceConflict 仅为有界、经范围过滤的不可变诊断；owner 校验、ticket 和 safeToClose 仍是安全依据；跨范围不可读的占用操作不暴露 ID |

Design Pattern Review：

- 引入/使用显式 State 与封闭阶段值、一次 Command/ticket、不可变 Value Object、版本/恢复 Policy、协议/存储 Adapter；原始未知结果与当前准入分别表达。
- 复用 Factory/Assembler/Builder 及既有受管执行器、Disruptor mailbox；未增加每 Group 线程或专用线程池。复杂资源装配保留在 Assembler，兼容构造重载只转交装配，不持有新算法。
- 明确拒绝通用工作流引擎、事件总线和无实际变化点的空 Strategy/Abstract Factory；共享预算与执行器不复制进每个步骤。
- Runtime/Server 的新职责为装配、受控 ingress 和停止完成转发；既有核心类没有新增三项相关可变协议字段。新增阶段状态留在专属 owner，原裸切主流程已移除。
- 对生命周期分支评估 State：当前显式阶段具有不同安全证明与合法迁移，封闭联合保证穷举；HTTP/codec 的类型分派属于边界适配，不另造可变总状态。映射、窗口与保留历史均有专属不变量和容量，不暴露原始集合供跨组件修改。
- 收尾复审修正了委托调用关闭间隙、孤儿父子记录、全局准入中毒、历史 UNKNOWN 被折叠、部分关闭显示及计划冲突缺具体依据的问题；相关真实边界或组件回归随当前代码运行。

### 验收覆盖的实际边界

- R 类：真实选举/单次 TimeoutNow、退休/迟到消息、来源重启、加入隔离，以及完整日志和快照两种追赶路径；短暂角色可能跨过 UI 采样，不承诺捕捉全部瞬态。
- P 类：持久计划一次绑定、全 inventory 负载依赖、配置 ABA、owner/hosting 版本、单 worker 父子协作、丢回复、Control 进程 kill/restart、显式恢复与清理后重启。文件破坏/发布失败和容量边界包含组件测试；没有声称对每个磁盘写边界穷举进程崩溃。
- O 类：有界观察/工作、取消与发送竞争、整次委托关闭 join、未知结果不重发、不自动任期恢复；独立业务 Client 在未决治理期间及迁移后得到的确认历史为 [5, 7, 11]。
- U 类：真实构建 MGT → proxy → TLS Control → Aeron，保存计划、前后效果、中文/英文、窄屏/桌面、显式 CHECK/RETIRE、关闭未知与执行完成分开，以及失效字段的预期/观测值。浏览器/进程证据见[验收附件](../../testing/evidence/2026-10-23/README.md)。
- 上述为明确列出的执行路径，不能将 Control 13 的复合场景整行全部升级为 PASS。旧新 codec/拒绝矩阵不等于任意历史二进制滚动升级或回滚验证；当前无多主机/跨故障域部署验收。

### 兼容性和剩余边界

S1 的无票据切主入口与旧 TimeoutNow 拒绝；S2 显式启用后裸成员/hosting、旧即时 Rebalance/Drain 拒绝。普通旧读协议继续解码，但不能自动降级治理。参与部署须维护 Admin floor 7，显式初始化同一治理 authority 与 hosting v2；v2 启用后不支持旧二进制回滚。本轮中的未发布中间存储映像不承诺迁移；业务 CONFIGURATION 日志、Snapshot 和 ElectionMetadata 不因治理扩字段。

本实现仍为单 Control，本地元数据与 Node 存储须具备约定的排他和强制原子持久化。缺少 quorum、必要隔离证明或存储可靠性时继续拒绝治理，不能以等待超时强行解除。v1 导入中无法确认真实 genesis 的记录不能被当作可信新副本种子。
新 Group 创建、多 AZ/DR、双人审批、Control HA 与服务部署不在本批。未运行 Benchmark，不建立吞吐/时延 SLA，也未执行 Architecture Freeze、push、tag 或 release。
