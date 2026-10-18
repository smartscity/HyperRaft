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

The sections through Pattern review describe the current MVP. The R2 proposal
below is unimplemented and does not retroactively change those implementation facts.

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


## R2: 在线 Rebalance 与预览绑定 — IN_REVIEW，未实现

R3 保留本节固定计划方向；人工切主/控制 mutation 的一次尝试规则由[预算文档](12-Operation-Budgets.md)更新。
未来多 AZ 保护需校验每个中间配置，见[多 AZ 架构](../../01-System-Architecture/10-Multi-AZ-And-DR.md)，本阶段不改 3V+2L。
本节依赖 catalog revision 的提案仍待审；如先开发单 Control 的预览绑定，须先审独立 PlanStore/排他与恢复契约，见[审阅顺序 S2](14-Capability-Review-Queue.md)，不能默默跳过目录依赖。

范围：同一 Cluster 内改变某 Group 的副本位置/投票资格；准备和追赶阶段保持原 quorum 服务。
必要切主仍请求目标 Voter 发起合法选举，不任命 Leader。不是跨 Cluster DR；后者见[独立协议](10-Cross-Cluster-Migration.md)。

### 固定计划，不在执行时重新规划

当前 GET placement/preview 和 POST groups/{id}/rebalance 没有计划绑定，POST 会重新计算 target。
新增 `PreparedRebalancePlan`（提议名）保存 planId、schemaVersion、规范摘要、创建/到期时间、author/scope、Group/Cluster/实例、
expected catalog revision、有效 Membership 版本/配置摘要、拓扑/策略摘要、确切目标、资源预算、硬前置条件和预期效果。
同一规划快照的分页必须固定 planId；不能把不同 revision 的页面拼成一份方案。

效果至少列出：每 Group 的新增/移除副本、Learner→Voter/反向变化、可能需要切主的条件；每 Node 前后 total/voter/learner 数；
故障域分布/退化原因、搬迁数量与资源上限。快照字节/时长仅有数据依据才估计，并说明采样/误差，未知显示 UNKNOWN。
当前策略不均衡 Leader/CPU/字节负载；预览必须写明优化指标，不宣称副本数均衡就等于业务负载均衡。

预览只保存有界候选计划，不占用 Group 执行锁；PlanStore 拥有版本、到期与容量。过期未执行候选可清理，执行接受的计划和审计摘要必须保留。
候选计划建议最多 1,000 份、每份 1 MiB，超额拒绝/清理已过期未执行项，不淘汰运行计划。

执行请求必须携带 planId、digest、expected revision 与 Idempotency-Key，复核权限和硬条件，原子 claim 该计划/Group 后返回 operationId。
不同摘要同 key 冲突；同计划同 key 重试找回同一操作。PLAN_STALE/PLAN_EXPIRED 要求用户重新查看方案；不接受“用最新方案继续”的隐含选项。
执行计划是一份不可变目标与动作约束，具体安全下一步仍由当前实际 Membership 决定；不是死板地重放预览步骤序号。

执行后自身导致的 Membership 版本变化作为同操作证据推进，不把自己的正常变化误判为过期。
无关健康采样/正常 leader 变化不是自动换目标的理由；目标不可用时在预算内等待或终结，必须换目标时生成新计划。
外部成员/拓扑变化与本计划冲突时停止新增动作并恢复已接受状态，不能继续假定旧前提。

### API 与审批边界

拟议增加 POST /api/v1/rebalance-plans 与 GET /api/v1/rebalance-plans/{planId}，执行仍使用 Group Rebalance 路径，但必须带上述绑定字段。
现有无 body 执行契约需明确能力版本升级；不能为“兼容”保留另一条能绕过固定计划的执行路径。当前 OpenAPI/客户端代码本轮不变。
新 API 名称/编码在实施前契约审阅中固定，本段不声称已上线。

首版由有执行权限的操作者确认后执行；双人审批工作流后置。计划保留作者/摘要，未来审批绑定该不可变版本与审批者身份；内容变化使原审批失效。
不把 UI 按钮确认伪称双人审批，也不在 Raft quorum 中加入人类审批状态。

### 在线顺序、失败与恢复

延续现行 ensure → add Learner → snapshot/log catch-up → 成员 owner 再核 barrier → Joint/Stable → 必要切主 → 稳定移除/清理。
创建接收者不等于授予投票权；快照/日志具体顺序见[追赶流程](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)。
目标未追上或旧 quorum 不健康就不推进换 Voter。切主失败可保留原合法 Leader，不通过扩大/缩小多数派制造成功。

总 deadline、停滞、退避/次数、操作恢复和锁释放以[执行预算](12-Operation-Budgets.md)为唯一 owner。
R2 将 accepted plan 与恢复意图持久保存；实际 Membership/复制进度仍从 Raft 重新观察，不把 journal 的 step 当真值。
UI 对比 actual vs planned effect，部分完成和 cleanupPending 明确展示；未实现的预测不报零耗时/零成本。
