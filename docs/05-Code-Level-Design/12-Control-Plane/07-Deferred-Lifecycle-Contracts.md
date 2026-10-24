# Group lifecycle 与容灾设计审阅

Revision: **R3 — S1/S2 已批准实施；创建、多 AZ/DR 等仍 IN_REVIEW**。代码基线：`677a4b3`；R2 文档基线：`c5931d4`。R1/R2 受影响部分为 CHANGES_REQUESTED，由 R3 替代；未受影响的原理和部分认可保留。

**当前授权**：用户后续明确认可 S1/S2 详细设计并授权实现、实际验证与本地提交，见 [22](22-S1-S2-Implementation.md)。该授权只覆盖 S1/S2，替代下文历史轮次的 no-code/IN_REVIEW 标记；其他 R3 能力与 Architecture Freeze 不随之批准。

## 授权与历史审阅记录

用户要求：“集群内做在线 Rebalance，跨 Cluster 做主备复制，不引入外部 etcd”，并要求补齐预览/执行绑定、角色、追赶、重试和切换恢复，先审设计。依此将相关领域、契约和流程合并为本轮修订包；不逐项假定批准，不进入实现。

R3 追加反馈：灾难 RPO=0 是原则；随后要求“可按需配置”、推荐同区域保护、必要时更慢地逐 Group 切换；多 AZ 能力以后实现，先确认其他能力。
本版明确 Region 包含 AZ，推荐同 Region 跨 AZ 同步，可选跨 Region 同步或附加异步备份。保护范围按 Group 显式选择，不能将异步备份称为 Region 故障零丢失；具体推荐与部署还待审。
LC-09、LC-11 获明确认可；用户进一步确认 CANDIDATE 保留并显示“选举中”。S1.2 提出状态接口与未知恢复，S1.3 分清已定方向、待审契约和代码差距，补 MGT 展示与进度解释；人工主动切主与 Rebalance 保持独立。S1.4 展开人工任期恢复的取舍。
2026-10-20：S1-REVALIDATE / R3-S1.4 恢复行为获认可，仅最后人工手段、不能自动触发、执行前提示写入影响。
详细契约审阅阶段的决定：“这套规则认可，继续补齐 S2 的 API、计划持久化和服务端版本校验”。**R3-S2.1 行为 APPROVED，当前 R3-S2.2 具体契约 IN_REVIEW**；重点为 Control 重启、未知结果与并发修改。仍不写代码、不做 Benchmark，Architecture Freeze 单独确认。

| 决策 | 已明确的范围 | 本修订状态 |
| --- | --- | --- |
| LC-01 | 不引入外部 etcd | 方向已确认；内置目录 Group 的部署与故障边界仍待审 |
| LC-02 | String GroupId、权威预留、不复用 | 原则已确认；身份细分契约待审 |
| LC-03 | 预留 → 全部准备 → 授权启动 → Raft 验证 → 发布路由 | 顺序已确认；与新目录的具体契约待审 |
| LC-04 | 集群内在线 Rebalance；跨独立 Cluster 持续主备复制 | 方向已确认；R1 停写后搬快照、永久废弃源端的方案撤回 |
| LC-05 | 写权限与路由必须隔离旧授权 | 原则保留；以 ownerEpoch 区分写主，不再混用 Raft 实例代际 |
| LC-06 | B 有自己的 Raft Leader，作为 A 的业务备份 | 容灾方向已明确；不把 B Leader 当成 A 的 Raft Follower，不跨集群投票 |
| LC-07 | 全新设计统一生命周期 | 撤回人为添加的 Legacy Group 产品分支；现有代码缺能力须升级，不能伪称兼容 |
| LC-08 | 预览展示预期效果，执行绑定同一份计划 | S1/S2 API/持久化/服务端校验已批准实施，当前验证见 22；双人审批后置 |
| LC-09 | 对外统一角色，Learner 不投票/不竞选，CANDIDATE 显示“选举中” | 已定方向不重开；状态接口与 MGT 已实现并提交，后续验证见 22 |
| LC-10 | 人工推荐目标只尝试一次，失败说明原因；与 Rebalance 是独立能力 | 已定方向不重开；S1.4 人工恢复行为已批准，仅最后手段、禁止自动触发、执行前提示写入影响；接口/协议已批准并接入，当前验证见 22 |
| LC-11 | 计划切换零丢失；正常条件下停写 < 1 秒 | 用户已认可条件性目标；跨 Region 可采用更宽预算，不能降低数据安全，没有实测承诺 |
| LC-12 | 灾难零丢失，保护范围可按需配置 | R2 异步默认方案撤回；范围内严格保护、不隐式降级，异步备份不授权有损提升 |
| LC-13 | 补齐多 AZ 整体设计，能力以后实现；按 Group 逐个切 | R3 增加 Region/AZ/Host、同实例与独立主备区别、可选拓扑及实施分批；待审 |

Control 多实例 HA 继续暂缓；内置目录的 Raft 复制不等于 Control 自动接管。
服务发布仍手动，容灾切换可供发布前后调用，但不执行服务发布。
早期审阅轮次只形成设计提案；后续 S1/S2 实施授权与实际验证以 22 为准，Benchmark 仍不运行。
设计批准、实现授权、Architecture Freeze、push/tag/release 均需各自授权。

## 单一事实来源与建议阅读顺序

| 顺序 | 设计事实 owner |
| --- | --- |
| 1 | [领域与角色](../../02-Domain-Model/05-Replica-Roles-And-DR.md)：术语、合法组合、主备含义 |
| 1a | [拓扑与保护](../../02-Domain-Model/06-Topology-And-Protection.md)、[多 AZ 架构](../../01-System-Architecture/10-Multi-AZ-And-DR.md)：Region/AZ、提交保护范围与拓扑比较 |
| 2 | [调研与取舍](11-Raft-Reference-Comparison.md)：JRaft/Aeron/TiKV 事实与本项目推断 |
| 3 | [Rebalance](03-Rebalance.md)：现状与 S2.1 预览/执行契约 |
| 4 | [Catch-up](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)：先准备接收者、再快照或日志 |
| 5 | [目录](08-Group-Catalog.md)与[新 Group 创建](09-Group-Bootstrap.md) |
| 6 | [主备复制、切换与灾难恢复](10-Cross-Cluster-Migration.md)：复制协议、零丢失条件、恢复矩阵 |
| 7 | [执行预算](12-Operation-Budgets.md)、[验收与待决项](13-Lifecycle-Acceptance.md) |
| 8 | [能力审阅顺序](14-Capability-Review-Queue.md)：先审单 Cluster 控制能力，多 AZ/DR 后置 |
| 8a | [S1.4 审阅卡](15-Learner-And-Single-Transfer-Review.md)：保留已定角色与恢复行为批准记录，接口/格式细节与实现状态分开 |
| 8b | [S2.1 已批准行为](18-Rebalance-Preview-Execution-Review.md)：预览效果、执行绑定与状态变化 |
| 8c | [S2.2 当前审阅卡](21-Rebalance-Durability-Recovery-Review.md)：API、原子持久化、重启/未知/并发处理；链接各 owning 契约 |

标题/文件名保留 10-Cross-Cluster-Migration.md 以稳定既有链接；其内容已替换为持续容灾复制。
现有实现段与 R3 提案明确区分。当前代码仍无跨 Cluster DR、内置目录、固定预览执行契约或完整多 AZ 保护策略。

## 职责与架构复审

| 对象（提议名，非已存在 API） | 状态与不变量 owner | 模式与取舍 |
| --- | --- | --- |
| PreparedRebalancePlan / PlanStore | 不可变目标、前置版本、审阅内容与执行摘要 | Value Object、Command；运行观察不能改写批准目标 |
| ReplicaParticipationView | 从 Membership 和选举快照派生统一角色 | 只读投影；拒绝另存一个可变总角色制造第二事实 |
| GroupCatalogStateMachine | ID、实例登记、ownerEpoch、排他意图与幂等决策 | 状态机 + 类型化命令；复用自身 Raft，不引入外部协调系统 |
| BootstrapOperation / SwitchoverOperation | 各自持久阶段、证据和允许恢复动作 | State；拒绝通用工作流引擎掩盖两种不同取消语义 |
| BusinessServingAuthority | 当前实例的业务写门、freeze/activate 与 epoch | Runtime 的独立状态 owner；不把字段塞进 ReplicaRuntime |
| ReplicationStream / ImportCursor | 连续已提交业务流、去重与业务应用边界 | 有界领域集合、Value Object；不复制源 Membership/投票状态 |
| ReplicationTransport / Storage image | 有界流、磁盘准备区、持久化完成 | Adapter；Control 不搬字节、不读 Server 文件 |
| OperationBudget / RetryPolicy | 总时限、次数、退避、容量 | Policy/Strategy；不改变 Raft 自身选举和复制的安全规则 |
| TopologyLocation / ProtectionPolicy / ProtectionAssessment | 物理故障域、Group 保护契约及确定性验证结果 | Value Object、Policy/Specification；不新建 RegionManager，不让 Control 改 quorum |
| ReplicaFactory / ServerAssembler | 新实例与系统目录 Group 的装配 | 复用 Factory；不新增通用 Context/全能 Coordinator |

Core 继续基础设施无关；Consensus 只维护组内共识；跨集群输入经 Runtime 转为 B 自己的已提交日志。
Control 只编排。Storage/Transport 不依赖 Client；StateMachine.apply 保持干净的业务命令接口。
[模块归属](../../04-Module-Architecture/12-Control-Plane.md)与[依赖方向](../../04-Module-Architecture/13-Package-Map.md)同步记录提案。

本次没有生产类、字段、条件分支或线程变化。架构/模式复审是文档层检查，不是协议正确性证明。

## 审阅卡与停点

当前为 S5 已有生命周期设计内的 **S2.2 / R3-S2.2 详细契约审阅**，见[当前审阅卡](21-Rebalance-Durability-Recovery-Review.md)。S2.1 行为已认可；本轮给出 API/摘要、PlanStore 原子性与容量、服务端步骤/退休证明、版本检查及升级矩阵，具体方案仍 IN_REVIEW。
S1.4 人工恢复行为已按上文范围批准，既定角色/单次尝试方向保留；本地超时不授予解锁权限，Rebalance 不自动执行人工恢复。S1 的具体 API/格式细节保持原状态，用户允许先进入 S2 审阅，不推定整个 S5 已批准。
S2.2 确认后进行 S1/S2 一致性复审与实施范围交接，不自动开工。S3 创建需要目录契约落定；多 AZ/DR 后续单独审阅和授权，图保持不变。
[验收文档](13-Lifecycle-Acceptance.md)列出实施前阻塞与未运行用例。本轮仅设计文档更新和本地提交，不开启开发或 Architecture Freeze。
