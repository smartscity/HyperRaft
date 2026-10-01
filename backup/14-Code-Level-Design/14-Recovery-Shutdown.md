# Node Lifecycle：Recovery、Readiness 与 Shutdown

**依据：**[Recovery](../08-thread-model/08-Recovery-Execution.md)、[Shutdown](../08-thread-model/09-Lifecycle-Shutdown.md)。**模块：**runtime.node；阶段状态由 `NodeLifecycle` 协调，不新建 RecoveryAgent。

## 1. 启动方法与顺序

```java
public void beginRecovery(GroupId groupId);
public void onRecoveryImage(RecoveryImage image);
public void onStateRecovered(GroupId groupId, long appliedIndex, long generation);
public void onReplicaActivated(GroupId groupId, ReplicaReadiness facts);
public void evaluateReadiness(GroupId groupId);
```

```text
validate NodeConfig and total resource budgets
→ construct single-owner resources, start consumers before producers
→ StorageAgent exclusively verifies WAL/hard state/snapshot/checkpoints
→ choose latest valid published recovery anchor
→ StateAgent invokes Group-local Supplier to create one StateMachine, then initialize exactly once
→ Storage verifies artifact/metadata; Codec decodes business Snapshot if present
→ StateAgent calls restore(snapshot), closes Snapshot, or keeps verified genesis state
→ replay only proven committed suffix, retaining valid uncommitted tail
→ ReplicaAgent rebuilds term/vote/log/effective membership including uncommitted config suffix
→ protocol-active peer connection / catch-up / eligible election
→ evaluate per-Group service readiness
```

`initialize()` also runs on snapshot recovery before `restore(snapshot)`; neither step permits business ingress. NodeRuntime first rejects duplicate StateMachine object identities across local Groups; the originally assigned StateAgent owner closes a rejected shared object **once**, and all affected Groups remain unavailable. If construction, initialize, Codec decode, restore or replay fails, StateAgent marks this Group unavailable, closes any decoded Snapshot and its created StateMachine, and releases their resources; it never serves the initialized empty state as recovery. A leadership change keeps the same instance. Group-local snapshot installation uses the fenced restore path in [13](13-Snapshot-Install.md).

若无可证明的 commit checkpoint，保守从有效的已发布快照 artifact/manifest（或 genesis 0）开始；不把“没有 checkpoint”本身当数据损坏。若存在 checkpoint 但与 WAL 冲突则隔离。比 checkpoint 更新的日志等待协议证明，不能由“数据都在盘上”自行判定提交。

## 2. 就绪不是一个布尔值

| 状态事实 | 允许行为 |
|---|---|
| Node local runtime ready | 管理诊断、必要 peer traffic；不等于全部 Group 可写 |
| Group protocol active | 同步日志、回应符合条件的协议消息、参与合规选举 |
| Group state recovered | 可按策略提供 STALE；仍需状态未失败/安装中 |
| Leader serving ready | 当前 authority、必要 term barrier、资源准入均有效才接收写/线性读 |
| QUARANTINED | 仅诊断及授权重建，不接受普通业务 |

Follower 无需成为 Leader 才完成本地启动。所有节点一起重启也不能互相等待一个“启动完成的远端 Leader”形成死锁。

## 3. 优雅关闭的有限边界

```java
public ShutdownStatus beginShutdown(ShutdownOptions options);
public void onGroupDrained(GroupId groupId, DrainObservation observation);
public void onOwnerStopped(AgentIdentity owner);
```

进入 QUIESCING 后停止新业务 admission，但仍处理 peer、durability 和已接受请求。为每 Group 记录 finalAcceptedIndex、requiredCommittedApplyBoundary、outstanding physical operations；**不要求无限等待所有队列永远为空**。

持有 Leader 的 Group 先发起 [07](07-Membership-Transfer-Algorithm.md) 的独立 Transfer；目标追赶 fence 后参选。已接受却未提交的请求在截止前可能变为 committed，也可能结果 UNKNOWN，不能为了关闭自动报告成功/失败。

## 4. 停止次序

停止新 capture/archive/sink intake → 等待/安全取消已有 job → 处理 State 与 Storage 必需完成 → StateAgent 收到所有 capture 终结回执并关闭业务 Snapshot → StateAgent 逐 Group 调用 StateMachine.close() → 停止 peer 发送和 owner producers → drain 已预留 terminal → 关闭持久化资源 → 关闭 transports/SDK helpers → join tracked threads。

这是依赖约束，不是对共享资源按名字硬编码的顺序。资源引用计数未归零不能释放；超时 force 路径保留崩溃恢复语义，不伪造已完成 checkpoint。每个 stop 都要幂等。

默认 graceful transfer 失败且期限届满时 abort shutdown，并只在仍具合法 authority 时恢复业务准入。显式 FORCE 可以终止，但不等同于保证所有已接受请求完成。

## 5. 验证

`REC-01` 所有节点同时重启能通过独立 election 恢复；`REC-02` committed suffix 缺口拒绝服务；`REC-03` uncommitted tail 不被本地 Apply；`REC-04` 业务 Snapshot + Runtime metadata/配置重建；`STOP-01` 多 Group 逐个转移而不是一个成功就停整节点；`STOP-02` 关闭与 late completion/timeout；`STOP-03` failed transfer 不复活旧 Leader；`STOP-04` 无新快照 artifact 也能安全关闭。
