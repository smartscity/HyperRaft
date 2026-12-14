# Rebalance Executor

This document owns the Rebalance reconciliation contract. The
[Placement design](02-Placement.md) owns target selection; the
[Membership design](../03-Consensus/04-Membership.md) and
[Membership flow](../../06-Core-Flows/11-Membership-Change-Flow.md) own quorum and
configuration transitions. A target is desired state, never a replacement for
the effective log-backed `GroupMembership`.

The [Rebalance convergence flow](../../06-Core-Flows/18-Rebalance-Convergence-Flow.md)
shows the action ordering without redefining those owners.

## Implemented baseline

The original executor remains available outside governed mode. The
[S2 implementation record](22-S1-S2-Implementation.md) supersedes historical
proposal markers below. Three-zone execution requires S2.

## Governed three-zone moves

`RebalanceTargetPreview` checks the observed Stable membership and the
selected target against the same `ThreeZonePolicy`. A violating baseline
creates a blocked draft even when the desired target would be valid.
The [plan identity](19-Rebalance-Plan-API.md) binds the startup inventory.

`VoterTransition` prefers a departing non-Leader, then requires its paired
incoming Voter to preserve one vote per zone. Exactly one target Voter
exists in the departing Voter's zone. Each replacement therefore preserves
both majorities after any single zone loss, provided the survivors are
healthy and connected. This argument applies inductively to all replacement
orders. A Learner-only change keeps both the Voter set and its coverage.
The planner rechecks coverage on each stable observation, including after
catch-up and leadership changes. Joint and uncommitted observations wait.
The existing promotion barrier, single-transfer budget, owner checks,
timeout, cancellation and recovery contracts apply unchanged.

## Object model and ownership

| Object | Responsibility and state owner |
|---|---|
| `GroupPlacementTarget` | Immutable desired 3V+2L placement selected by Placement Planner. |
| `RebalanceObservation` | Short-lived copy of the actual effective Membership, current Leader, commit index, hosted Replica inventory, availability, and Leader match indices. It is rebuilt after each action. |
| `RebalancePlanner` | Pure deterministic current-to-target decision; returns exactly one `RebalanceAction` from one observation. |
| `RebalanceAction` | Typed one-shot administration command, wait reason, or completion result. Mutations delegate through `RebalanceAdministration`. |
| `GroupRebalanceOperation` | One admitted Group target, completion future, and diagnostic phase. Its phase is never a safety authority. |
| `ActiveRebalances` | Bounded same-Group admission, global slots, per-Node pressure, and recent status views. No pending queue. |
| `RebalanceExecutor` | Shared-worker reconcile loop; executes a command, reobserves actual state, and chooses again. |
| `RebalanceAdministration` | Port for actual-state query, Replica Lifecycle, Membership, Leadership Transfer, and replication progress. |
| `RebalanceClientAdministration` | Production adapter that queries the known Node inventory and routes mutations through `ControlClient`. It fails closed if inventory cannot be observed. |

Actual Membership belongs to the Raft log and `MembershipLog`; actual Replica
lifecycle belongs to Server and Runtime; match indices belong to Leader
replication; current leadership belongs to election. `RebalanceObservation`
holds only a momentary immutable view. The Executor persists no workflow step,
Membership copy, catch-up progress, or target override.

## One-action reconciliation

The planner rejects an unknown, unavailable, or cross-Group target. It waits
while the effective Membership is Joint, while a configuration entry is not
committed, or while another Membership operation is in progress. It requires a
known current Leader before issuing administration commands. Selection uses
lexical `NodeId` order after preferring a non-Leader source Voter.

1. For each missing target Voter, ensure its Replica exists, add it as a
   Learner, and wait for the Leader-observed match index to reach the current
   commit-index barrier. The Membership subsystem must independently establish
   and recheck its own barrier before Joint append, because the observation can
   be stale. Replace only one source Voter at a time with Joint then Stable.
   The replacement may retain its source as a target Learner for a role swap.
2. If the source is the current Leader, transfer to a healthy retained target
   Voter, reobserve the actual Leader, and only then replace or remove source.
3. After target Voters are present, ensure and catch up each target Learner.
   Remove surplus Learners only after target Learners are ready.
4. When Stable Membership matches the target, ensure any missing target
   Replica and clean hosted nonmembers only when the Lifecycle owner reports
   cleanup safe. Complete only when the hosted Replica set also matches.

Each command is a request to its existing owner. An RPC response, timeout, or
exception alone does not establish its effect. The next decision always reads
the actual Membership and Replica state. A lost response after promotion or
replacement is therefore harmless to the decision sequence. Joint Membership
cannot be mistaken for final convergence.

## Failure, retry, and bounded execution

The same Group and target attach to one active operation; a different target
fails with `TARGET_CHANGED`. Global and per-target-Node admission are bounded;
excess requests fail with `BACKPRESSURE`. One shared managed worker lane runs
admitted Groups. Workers use stage-specific limits for Replica operations,
Membership changes, Leadership Transfer, and catch-up waits. A timeout never
rolls back Raft state. Transient leadership and in-progress errors trigger a
new observation. A terminal failure releases admission so an identical target
can be resubmitted after restart or repair. Shutdown stops admission and
reports `SERVER_STOPPED` for accepted work without undoing an in-flight Raft
transition.

The operation owner serializes diagnostic transitions with worker/shutdown
completion. A terminal immutable status is published before notifying its future;
late observations and retries cannot overwrite it. Future callbacks execute outside
the operation monitor to avoid lock inversion with admission/status readers.
Admission reclaims owner-published terminal results before deduplication and
capacity checks, including submissions made from completion callbacks. Cleanup
uses operation identity so an old worker cannot release a replacement operation
or its Node budget. Caller cancellation alone does not reclaim a still-running
worker admission. This ordering does not make diagnostic status a Raft safety authority.

No automatic Placement scheduler, persistent operation journal, per-Group
pool, background target regeneration, snapshot byte transfer, Joint quorum
algorithm, or leader-balancing policy is introduced.

## Integration ownership

`ServerReplicaLifecycle` durably records hosting intent, assembles a new
Replica with the Server's existing transport and shared workers, and tombstones
former hosting only after stable removal. The source may not receive its own
final configuration after removal, so the current Leader supplies a
quorum ReadIndex confirmation before cleanup. The confirmation is an internal
trusted administrative guard, not a cryptographic certificate. The Source
checks its Group and local Node identity and rejects an older configuration.
Deployment must restrict the Admin RPC endpoint to trusted clients.

`ControlClient` owns one Aeron endpoint, one managed poller, a fixed pending
request bound, correlated responses, and timeouts. The Server's Admin request
execution has its own fixed admission bound and shared managed workers. The
Control Plane never constructs a Replica or changes Membership directly.
Snapshot installation and replication remain with the existing Raft owners.

## Pattern review

`RebalanceAction.Mutation` uses Command dispatch to the administration port.
`GroupPlacementTarget`, observations, actions, and statuses are immutable Value
Objects. `GroupRebalanceOperation` centralizes diagnostic phase transitions;
it does not mirror the Raft state machine. `RebalanceExecutionPolicy` owns
bounds and stage timeouts. A separate Factory is unnecessary because one
bounded Executor has simple construction. No existing Core or Runtime class
gains Rebalance state or conditional branches.


## R3-S2.1：预览效果与执行绑定 — 行为 APPROVED，实施及验证见 22

2026-10-20。用户在 [S2.1 审阅卡](18-Rebalance-Preview-Execution-Review.md)之后明确“这套规则认可”；本节行为规则 APPROVED，替代 R2 草案。当前 [S2.2](21-Rebalance-Durability-Recovery-Review.md)补齐接口编码、持久化与服务端并发契约，具体契约仍 IN_REVIEW，不表示可立即施工。

范围是同一 Cluster 内既有 Group 的在线副本调整，保持现行 3V+2L 目标。目标仍由 [Placement](02-Placement.md)计算，Membership/复制/选举仍由各自 Raft owner 决定；多 AZ 保护、跨 Cluster DR、目录、自动均衡调度和双人审批后置。人工主动切主保持独立入口。

### 1. 当前差距与本轮目标

当前 `AdminApiHandler` 的 GET placement/preview 与 POST groups/{id}/rebalance 没有计划绑定：POST 会重新计算 target，`RebalanceControl` 接受后又以新计算结果比对。当前分页也会重新计算整份 Placement；不能把某次 GET 和之后的执行视为一份固定方案。
现有 Placement 已输出确定性的目标、角色数量分布与搬迁计数；现有 Executor 已按固定 target 收敛。本轮设计补的是**将用户查看的具体计划持久保存，执行该计划，并在变化时明确继续、等待还是拒绝**，不更换均衡算法。

### 2. 预览必须告诉用户哪些效果

| 类别 | 必须展示的内容 | 证据与限制 |
| --- | --- | --- |
| 范围与基线 | Cluster、确切 Group 列表、受影响 Node、采样时间/覆盖、策略和约束版本、到期时间 | 必需的身份/成员/库存证据不完整时只能给不可执行草稿；不把多节点样本说成同时采集 |
| 副本前后变化 | 每 Group 当前/目标 Voter、Learner；新增、移除、保留、晋升/降级；已有非成员副本及是否待清理 | 每条变更明确 Node 和角色；“移除副本”与“立刻删除数据”分开，清理仍需安全证明 |
| 均衡效果 | 每 Node 当前与预计的 total/voter/learner 数；最大值、最小值、平均值、差值；本次搬迁数/角色变化数 | 预计值包含未选择 Group 的基线负载，但仅所选 Group 被执行；不执行整份计划时不能声称全局效果已达成 |
| 选主与服务影响 | 当前是否需要切主、哪些条件下可能需要、允许的目标候选、最多尝试次数；准备/追赶与切主阶段分开 | 不预测最终当选者，不承诺零中断或 <1 秒；仅本计划内必要的普通 transfer 可随执行推进 |
| 搬迁与临时资源 | 复制目标数、可能的快照/日志路径、临时 hosted Replica 数上限、并发/预算/资源硬条件 | 峰值按当前 hosted 与目标节点并集及允许步骤保守计算；快照字节/耗时/带宽只有可靠数据才估计，并标误差/来源；否则 UNKNOWN |
| 分布与阻塞 | 已有 failure-domain 标签的前后分布、约束造成的不均衡、目标离线/资源不足/冲突操作等原因 | 标签缺失显示未知；本阶段只展示现有标签事实，不宣称具备尚未实现的多 AZ/RPO 保护 |

优化目标明确写为**副本数量与 Voter/Learner 数量的分布**；不能承诺 TPS、CPU、磁盘字节或 Leader 数量更均衡。估计成本未知可以保留执行资格；安全/容量硬条件未知则不能执行。读完预览不会预留目标容量，也不会冻结业务写入或 Group。
UI 沿用 Apple 风格，默认显示“变化摘要 → Group 前后对照 → Node 数量变化 → 服务影响/阻塞”；未知不补零，计划编号/到期时间可见，技术摘要可展开。

### 3. 保存什么，执行绑定什么

`PreparedRebalancePlan` 是不可变 Control 领域值，保存以下语义；其规范编码在后续接口契约审阅固定：

- planId、planRevision、schemaVersion、digest、创建者、创建/首次执行到期时间。
- 确切 Cluster/Group 范围、Group 顺序、规划器/策略版本、allowed/excluded 等约束、相关 Node 库存与标签依赖。
- 各 Group 的有效 Stable Membership 版本/摘要、hosting 基线、用于预计分布的角色数量基线及采样依据；身份不符或疑似历史回滚不能继续。
- 不可变目标 Voter/Learner、预览效果、硬前置条件、允许的中间变化、必要切主约束和执行预算。

digest 覆盖会影响用户授权内容的全部字段，服务端依据已保存计划核对，不信任浏览器上传的 target/digest 自证。执行时不再次调用 Placement 生成替代目标。运行实际值独立覆盖显示，不修改已保存预览或 digest。
分页只读同一 planId/revision；筛选页面不缩小执行范围。要执行预览的一部分，须对所选 Group 重新生成一份计划、重新展示预计效果，不能将整批的效果套在单 Group 执行上。

首次执行绑定 `planId + planRevision + digest + Idempotency-Key` 的行为已认可；planRevision 是计划自身版本，不是全 Cluster catalog revision。单 Control 本地 PlanStore 保存候选和已接受计划，配合共享 Group admission；**S2 不依赖未实现的目录，也不引入 etcd**。此 R2 依赖调整已在 S2.1 获认可；具体 schema/格式见 S2.2 提案。
复核权限、能力、硬前提后，原子登记 plan→operation、执行意图和当前 Group 排他，持久成功后才允许发 mutation。一个计划只接受一个执行 operation；同 key 或换 key 的重复提交都不能再执行一遍，返回原操作或权限/输入冲突。已有操作的查询不因预览到期而丢失。发起独立的新 operation 必须新建计划；后文的显式 Resume 只续办原 operation 的未完成部分，不是再次执行整份计划。
未执行计划的有效期建议 5 分钟，最大 30 分钟；容量沿用 1,000 份、每份 1 MiB 的有界候选建议。超额拒绝或清理过期候选，不能淘汰已接受的未决计划。过大计划提示缩小范围，不暗中拆成未审阅的独立任务。

### 4. 点击执行前，状态已经变了怎么办

先检验权限和已存在的幂等操作，再对首次执行核对期限与以下变化。返回类型是拟议语义，HTTP/错误 schema 待后续固定。

| 变化 | 是否沿用原计划 | 处理 |
| --- | --- | --- |
| 只是时间、心跳、日志/commit/applied/lag 前进 | 可以 | 这些值不是必须完全相等的版本锁；用新鲜状态重检健康和追赶条件 |
| Leader/term 变化，成员与目标不变 | 有条件可以 | 核对当前 Leader/quorum；仍在已展示的切主约束内才继续；不复用旧 term/barrier/transfer ticket |
| 目标暂时离线、资源暂不足、存在活跃冲突操作或 Joint 未收敛 | 此刻不受理执行，不换目标 | 返回具体 PRECONDITION_FAILED/BUSY；在计划未过期且硬基线未变时可显式再次提交，受理前没有远端 mutation |
| 成员配置/hosting 被其他操作改变，或相关策略/约束/候选库存/标签改变 | 不可以 | PLAN_STALE，展示旧值与新值，要求重新预览；即使最后节点集合看似相同，也核对配置版本，防止变更后又改回 |
| 其他 Group 改变了本计划用于预计分布的相关 Node 角色数量 | 不可以 | 预计均衡效果的基线已变，要求重算并查看；完全不在本计划依赖范围的变化不作全局失效 |
| 计划过期、摘要不符、权限撤销、所需协议能力缺失 | 不可以 | 明确拒绝；过期需新预览，权限/能力先修复；没有“按最新方案直接执行”选项 |

“已满足最终目标”也不让外部成员变化绕过首次执行的基线校验：重新预览可生成 NO_CHANGES，并明确无需搬迁。执行前验证通过不是后续安全保证；每次远端 mutation 仍需 owner 在受理时校验对应版本/阶段，不能只靠 UI 或一次 GET 消除观察与发送之间的竞态。

### 5. 执行过程中，哪些变化可以继续

最终节点、资格、范围和批准的动作边界不变，**下一步安全动作**可根据当前事实调整；预览不是必须逐条重放的脚本。

| 运行中变化 | 处理 |
| --- | --- |
| 本操作已确认的 add Learner、追赶、Joint→Stable、清理等进展 | 更新本操作期望的基线，继续原目标；不能把自己的成员版本前进误判为过期 |
| 新写入、普通 Leader 切换 | 重查实际状态；保留目标。在必要切主动作尚未发出时，可在已展示的候选/次数限制内选定本次目标；已发送后严格遵守单次结果恢复 |
| 原目标短暂不可用/追赶变慢/容量暂不足 | 按总期限、停滞和观察上限等待；超限结束本次等待并展示原因/部分结果，不换另一个 Node、不无限排队 |
| 外部成员、放置依赖或预计数量基线冲突 | 停止发起新 mutation；先核对/收尾已接受的动作，保留已发生结果。需改变目标/效果时重新预览 |
| 一个必要切主结果未知 | 保留 Group 排他，进入 S1 的只读核对/撤销恢复；Rebalance 不自动启动已批准的“显式重新选举恢复控制” |
| 在途命令超时、Control 重启或丢回复 | 查询原 operation/step 的事实与失效证据，不重放未知命令；未决安全意图不因 Future 结束而删除 |

“是本操作造成的变化”需要可关联的命令/受理/配置完成证据；不能仅因处于 RUNNING 或“实际集合恰好像下一步”就认领外部变更。证据不够按未知处理。成员管理/Drain/嵌入式 Admin 等旁路也必须遵守共享排他与服务端条件校验；未适配时拒绝能力，不能仅靠本地 PlanStore 假装已防住竞态。

### 6. 必要切主、在线顺序与批次

预览绑定每 Group 的切主许可：不允许自动切主（上限 0），或在需要移走/降级当前 Leader 时允许最多 1 次普通 transfer，并展示固定的候选集合与确定性选择顺序。次数属于已接受计划，不因 Resume 或重启清零。候选须属于该 Group 目标 Voter，发出时已是健康有效 Voter；不能为了切主先把未追平 Learner 强行晋升。实际选中后固定该子动作目标，失败/未知不得自动换候选再试。
即使预览时“当前无需切主”，也展示条件性影响：若执行时待移除节点成为 Leader，是否允许上述一次 transfer。未允许、超出次数或没有合格候选时停止新增推进；不能在未展示的情况下追加一次选举。它与独立人工切主是不同意图，与人工恢复的 REVALIDATE_TERM 更不是一回事。

在线顺序遵循现有 owner：准备接收 Replica → add Learner → 按需要快照/日志追赶 → Membership owner 再核 barrier → 通过 Joint/Stable 完成一次替换 → 稳定移除后安全清理。**如果本次要移除/降级的是当前 Leader，必要切主必须在该成员变更之前完成并重新核对**；不是无条件将“切主”排在所有 Joint 之后。
追赶与准备不主动关掉原 quorum；实际可用性仍取决于健康、资源和选举。UI 展示已完成、剩余、未知和 cleanupPending；只完成投票集合而仍有待清理 hosted Replica 时不报告整项全部完成。

一个计划可以覆盖明确选择的多个 Group，计划内默认逐 Group、并发 1，顺序在预览中固定。受理时核对整份计划；进入每个 Group 前再次验证和取得该 Group 排他，未开始的 Group 不提前持有长期执行锁。任何失败/未知/冲突停止新 Group；已完成的保留，不作跨 Group 原子性或整体回滚承诺。整个计划拥有一个总执行期限，不能每进入一个 Group 就重新计时。
另一个操作改变了尚未执行 Group 的基线时，即使本计划早已受理，也在该 Group 开始前停止。预期 Node 数量按本计划已有完成证据推进，不能以“批次内部变化”为名忽略外部修改。

### 7. 到期、取消与恢复

预览到期时间只控制**第一次受理执行**。受理成功后使用独立 ExecutionAttempt 总期限，默认 30 分钟；5 分钟的候选过期不会中途砍掉已接受任务，也不能让任务无限执行。
取消/执行超时停止新增步骤和 Group；已进入 Joint 的变更仍由 Membership owner 安全收敛，不立即反向改成员或删除唯一数据副本。已接受意图、原计划和证据持久保留，实际 Raft 状态重新读取。
恢复必须显式发起、给出新的有界 attempt，保持原目标且重检条件；不得自动重启 Rebalance 或重发未知步骤。需要新目标或出现外部硬冲突时，先处理旧在途命令/解除冲突排他，再从实际状态重新预览剩余工作，不能把新计划当作清除旧锁的旁路。
候选计划未受理就过期时不能开始业务 mutation；但已接受任务的必要安全收尾不受候选 TTL 撤销。详细期限/并发由[预算 owner](12-Operation-Budgets.md)统一维护。

### 8. 对象、接口与后续契约门禁

| 拟议 owner | 职责 / 模式 |
| --- | --- |
| PreparedRebalancePlan | Control 内不可变 Value Object；拥有用户看到的范围、目标、效果与动作边界，不复制 Raft 可变状态 |
| RebalancePlanStore | 有界候选、已接受计划与 plan→operation 原子关系；存储 Adapter 复用现有文件发布和 metadata 排他机制，不作为跨 Cluster 仲裁 |
| RebalancePreconditions | 依赖比较与类型化拒绝原因的 Policy/Specification；区别观测变化、暂时不可用、外部硬冲突和本操作进展 |
| RebalanceExecutionIntent | State/Command 生命周期；持久子动作/证据、预算和冲突占用；委托现有 Planner/Executor 选择安全下一步 |

不向通用 OperationCoordinator 堆放计划/成员算法，不建立 per-Group 线程，不新增模块或外部协调系统。HTTP/MGT 不直接修改 Membership；文件 I/O 不进 Raft 协议线程。
提议提供计划创建、固定分页读取和按计划执行三个 API；单 Group 旧执行路径如保留，仅可转接同一完整单 Group 计划，不能切片执行整批预览。无绑定参数的旧 mutation 入口在新能力启用时明确拒绝，GET 的旧临时 placement 结果仍可用于诊断但不能充当执行授权。
双人审批后置：首版由有权限者查看并执行；作者、执行者、摘要及事件可审计。未来审批绑定同一不可变版本，内容变化需重新审批，不进入 Raft quorum。

**S2.2 契约已批准并接入实现**：[19](19-Rebalance-Plan-API.md)拥有 HTTP schema/规范摘要；[20](20-Rebalance-Plan-Persistence.md)拥有 PlanStore/原子受理、发送与重启；[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)拥有 expected-version、步骤凭据/退休证明；[Transport 06](../06-Transport/06-S2-Governed-Admin-Wire.md)和 [Storage 06](../05-Storage/06-Replica-Hosting-Catalog.md)拥有升级/hosting v2。实际实现、OpenAPI、格式及当前验收证据见 [22](22-S1-S2-Implementation.md)，不据此批准多 AZ/DR 或 Architecture Freeze。
