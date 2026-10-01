# GroupMembership、成员变更与主动切主

**依据：**[GroupMembership](../07-Data-Structures/consensus/14-GroupMembership.md)、[Control](../control-plane/05-Membership-Leadership.md)。**本轮 LLD 决策：**将基线未冻结的配置激活时点明确为“最新已接收配置决定有效规则；对外安全动作仍受持久化门禁约束”的两阶段 Joint 协议。完整生效条款已同步到 [09-Raft-Protocol](../../docs/09-Raft-Protocol.md)。

## 1. 类与状态的职责

`GroupMembership { configuration, configurationLogIndex }` 保持既定结构。

`MembershipTransition` 是 engine 内部的在途过程，保存 operationId、baseIndex、target、jointIndex、finalIndex、phase；它不是第二份可独立修改的 voter 集合。`membershipAt(index)` 从配置日志索引求快照/恢复所需的历史视图，禁止直接拿当前 effective view 填旧 Runtime SnapshotMetadata/manifest。

| 视图 | 用途 |
|---|---|
| effective GroupMembership | 当前选举、ReadIndex、复制/提交计算规则 |
| committed membership observation | Admin 确认、operation reconciliation；不能假定 effective 即已提交 |
| MembershipTransition | 同一次操作所处阶段、并发变更门禁和恢复 |

```java
public MembershipChangeStatus beginMembershipChange(
    OperationId operationId, long expectedConfigurationLogIndex,
    Members target);
public void onConfigurationAccepted(long index, MembershipConfiguration configuration);
public void onConfigurationCommitted(long index);
public void onLogSuffixReplaced(long fromIndex);
```

上述方法属于 ConsensusEngine 的 membership 协作部分；`OperationId` 是 `api.identity` 的持久操作身份，`Members` 是目标名单。Runtime 验证并把 `api.control.MembershipChange` 转成目标 Members；Core 不导入管理 DTO、Principal 或 HTTP 类型，也不把目标名单直接写成有效 GroupMembership。

## 2. 状态转换

```text
IDLE
 → PREPARING_LEARNER (仅需要先补齐目标数据时)
 → JOINT_APPENDED
 → JOINT_COMMITTED
 → FINAL_APPENDED
 → COMPLETED
```

同一 Group 一次只允许一个 membership transition。leader transfer、远端 Snapshot 安装与 membership 变更的相互排斥条件在 admission 检查，不依靠事后互相覆盖状态。

| 阶段 | 有效成员规则 | 提交规则 |
|---|---|---|
| 旧稳定配置 | C_old | old quorum |
| 本地接收 joint 条目 J | C_old,new | joint 条目及该阶段决策满足 old **和** new quorum |
| J 已提交 | C_old,new | 才允许产生 final 条目 F |
| 本地接收 final 条目 F | C_new | 按新配置规则确认 F；不再把此阶段混称为 active joint |
| F 提交 | C_new confirmed | operation 完成；移除节点可退出 |

接收配置条目时先更新逻辑有效 view；依赖该 view 的投票响应/正式参选/成功复制确认，不能越过包含其配置及 HardState 的 durability fence。较低安全级别的“内存可见即成功”不允许。

若未提交配置后缀被合法替换，必须从**保留日志**重建 effective view，不能继续使用旧缓存。只要配置未 confirmed，Admin 的 timeout 都可能是 UNKNOWN/RECONCILING，不能作为强制回滚依据。

## 3. 成员操作

- `addLearner`：新节点先具备合法身份/存储实例，成员条目记录 Learner；不增加投票数。
- `promoteLearner`：目标是现有 Learner，已追至选定 leader fence、响应有效且可接管；再执行 voter 集合的 joint 变更。
- `addVoter`：编排为 addLearner → catch-up → promote；不把注册发现当作成员变更。
- `removeMember`：检查不能产生空 voter 集合；移除 voter 走 joint，Learner-only 变更不改变 quorum 但仍用配置日志。

**LLD 决策：**只改变 Learner 集合、voter 集合完全一致的操作可使用单个 Stable 配置条目；任何 voter 集合变化采用上述 Joint 流程。每次操作都必须在 authoritative state 上验证 expectedConfigurationLogIndex。

## 4. Leadership Transfer

```java
public TransferStatus beginTransfer(NodeId target, long deadlineNanos);
public void onTransferTargetProgress(NodeId target, long matchIndex);
public void onTimeoutNow(TimeoutNow request, ElectionDecision result);
```

```text
validate current leader + stable effective membership + no in-flight member change
choose explicit target OR highest caught-up healthy eligible voter
stop new source-group writes; capture transferFence = final accepted log index
continue pending local durability / replication / protocol timers
wait until target's valid durable matchIndex >= transferFence
send correlated TimeoutNow(term, target, transferFence)
target validates membership, term and caught-up fence
start normal election; controlled transfer may skip PreVote, never skips durable self-vote or quorum
confirm target/new leader in newer term
```

默认优先目标不能保证获胜。观察到另一节点合法当选，操作可记录“已转移但非指定目标”，不能报告指定目标成功。原 Leader 移除后不能继续接收业务。

## 5. 异常路径

Transfer 超时且本节点仍合法 Leader，可解除本次 drain 的 ingress gate；若已退位不得恢复旧 authority。Joint 超时不主动撤销已提交配置，也不继续发第二个不相关变更；由新 Leader 重建和继续既有 transition。Snapshot 安装须携带对应边界的 membership，后缀再重建后续配置。

## 6. 测试

`MEM-01` old={A,B,C}, new={A,D,E}：仅 A/B/D 三个 union 成员响应不满足双 quorum。

`MEM-02` J 接收前后、J commit 前后、F 接收前后、F commit 前后逐点 crash，恢复后配置计算一致。

`MEM-03` 未提交配置被截断，effective view 回到 retained latest；`MEM-04` 旧 expectedIndex/重复 operation 不执行第二次变更；`MEM-05` Learner 不计票；`XFER-01` target 落后、失联、超时、高任期及非目标获胜。
