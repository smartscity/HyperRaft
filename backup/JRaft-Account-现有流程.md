# JRaft Account 现有流程

> 本文根据提供的实现说明，记录现有 **JRaft Account（账户中心）** 的下单主路径、撮合结果回流路径，以及两者之间的协作关系。本文描述现有系统，不是 HyperRaft 的目标设计，也不代表已完成代码级审计。

## 1. 系统边界与协作模型

现有账户中心的撮合不在账户的状态机里，也不是账户的 Sink。撮合运行在另一个独立的 JRaft 集群中。

账户和撮合之间是两条单向链路：

- **账户 → 撮合：** 账户完成下单处理并提交后，将订单推送给撮合集群。
- **撮合 → 账户：** 撮合提交后，将成交或撤单结果经 Kafka 回流；账户将结果作为新的写命令，再执行一次 Raft 共识和状态机应用。

因此，现有模型是 **两个独立的复制状态机（RSM）之间的异步协作**，而不是在账户状态机内部执行撮合。

## 2. 下单主路径：前置计算 → Raft 提交 → 状态应用 → 推送撮合

下面按**前置计算路径**展示，这是当前的主路径。

```mermaid
sequenceDiagram
    participant C as 网关 / gRPC Client
    participant RPC as RPC 线程<br/>*CmdRpc → RpcRequestDispatcher
    participant D as Disruptor 线程<br/>CmdPreEventDispatcher → PreComputeHandler
    participant J as JRaft<br/>LogManager / Replicator / BallotBox
    participant F as Follower
    participant FSM as 状态机线程<br/>PreComputeEntryHandler → CrudCmdApplier
    participant DB as MemoryDB
    participant Q as ApoUpdateEventQueueMap<br/>RingBuffer
    participant R as responseExecutor<br/>per-group 单线程
    participant M as 撮合集群<br/>独立 JRaft，经 MatchClient
    participant K as Kafka
    participant Z as ZooKeeper

    C->>RPC: PlaceOrder
    RPC->>RPC: convert + validate
    RPC->>D: publish(BizCmd)
    D->>D: 攒批（batchSize 或 endOfBatch）
    D->>DB: MemoryWriterBuffer(memoryDB)<br/>COW 读，记 OCC 版本
    D->>D: PreComputeService.execute()<br/>业务校验、冻结、风控、构建 APO、构建 MatchOrderEvent
    Note over D: ★ Commit 之前完成全部业务计算，<br/>但只改 COW 副本，不改 MemoryDB
    D->>D: collectChanges() → CrudCmd 列表
    D->>J: apply(PreComputeBatchCmd{crudCmdList, apoList, occVersions})
    par 本地持久化
        J->>J: 本地 RocksDB 写 + sync
    and 日志复制
        J->>F: AppendEntries
        F-->>J: ACK
    end
    J->>J: 多数派 → commitIndex 推进
    J->>FSM: onApply(iter)
    FSM->>DB: OCC 版本比对，逐条 map.put / remove
    FSM->>Q: submitUpdateEvent(apo + applyIndex + nodeRole)
    Note over FSM,Q: 队列剩余 < batch 时自旋，<br/>apply 停 → Kafka 挂则账户停写
    FSM->>R: closure.run(OK) → latch.countDown
    D->>D: latch.await() 解除，立即处理下一批
    D->>R: responseExecutor.execute(...)
    R->>M: PreComputeMatchSender → MatchClientSender.asyncPlaceOrder<br/>（Raft RPC 或 gRPC，开关切换）
    R->>DB: order.setSendMatchFlag(true)<br/>★ 仅 Leader 内存，不走 Raft
    R-->>C: rpcClosure.run(response)
    Q->>K: ApoUpdateEventHandler 攒批发 Kafka（仅 Leader）
    K-->>Q: ACK → ackSequence 推进
    Q->>Z: AppliedIndexSyncer 定时写已发送水位
    J->>F: 心跳携带 leaderCommit
    F->>F: 状态机 apply 同一份 CrudCmd（不跑业务逻辑）
    F->>F: 同样入 RingBuffer，awaitFollowerSync 等 ZK 水位后丢弃
    Z-->>F: 每 200 ms 拉水位
```

### 2.1 前置计算与状态应用

RPC 线程完成转换和校验后，将 `BizCmd` 发布到 Disruptor。`PreComputeHandler` 按 `batchSize` 或 `endOfBatch` 攒批，并通过 `MemoryWriterBuffer(memoryDB)` 进行 COW 读取、记录 OCC 版本。

`PreComputeService.execute()` 在 commit 之前完成业务校验、冻结、风控，以及 APO 和 `MatchOrderEvent` 的构建，但只修改 COW 副本，不直接修改 `MemoryDB`。

前置计算通过 `collectChanges()` 生成 `CrudCmd` 列表，再将 `PreComputeBatchCmd{crudCmdList, apoList, occVersions}` 提交给 JRaft。日志提交后，状态机进行 OCC 版本比对，并将 CRUD 变更应用到 `MemoryDB`。Follower 应用同一份 `CrudCmd`，不重新执行前置业务逻辑。

### 2.2 提交后的两条输出路径

**推送撮合与客户端响应：** 状态机完成应用并触发 closure 后，前置处理线程解除等待，将后续工作交给 per-group 单线程的 `responseExecutor`。该执行器通过 `MatchClientSender.asyncPlaceOrder` 推送撮合，更新 Leader 本地的 `sendMatchFlag`，然后返回客户端响应。

**APO 事件投递：** 状态机将 APO、`applyIndex` 和 `nodeRole` 放入 `ApoUpdateEventQueueMap` 的 RingBuffer。Leader 攒批发送 Kafka，收到 ACK 后推进 `ackSequence`，并由 `AppliedIndexSyncer` 定时将已发送水位写入 ZooKeeper。Follower 同样入队，但等待 ZooKeeper 水位同步后丢弃对应事件。

## 3. 成交回流路径：撮合结果 → 新命令 → 再次 Raft 共识

成交回流是另一个方向，不是撮合线程直接修改账户状态。

```mermaid
sequenceDiagram
    participant M as 撮合集群
    participant K as Kafka 撮合结果 topic
    participant KC as KafkaOrderConsumer<br/>→ TaskProcessor
    participant RPC as RpcRequestDispatcher.processCmd
    participant J as JRaft + 状态机
    participant DB as MemoryDB
    participant KO as Kafka 结果 topic

    M->>K: Trade / Cancel 结果
    K->>KC: poll
    KC->>RPC: 反序列化为 RpcRequest，当作新写命令
    RPC->>J: 走前置或 LOG_ENTRY 路径，Raft 共识
    J->>DB: apply：更新订单状态、持仓、余额、解冻
    J-->>KC: CompletableFuture 完成
    KC->>KO: OrderResultCommitter 写结果 + commit offset
```

`KafkaOrderConsumer` 经 `TaskProcessor` 消费撮合结果，将其反序列化为 `RpcRequest`，并通过 `RpcRequestDispatcher.processCmd` 作为新写命令进入账户中心。

该命令走前置路径或 `LOG_ENTRY` 路径，重新经过账户集群的 Raft 共识。状态机应用后，更新订单状态、持仓和余额，并完成解冻。待 `CompletableFuture` 完成，再由 `OrderResultCommitter` 写结果并提交消费 offset。

## 4. 模型对应关系

| 对比项 | JRaft Account 现有实现 |
|---|---|
| Matching 在账户 `StateMachine` 内部 | 否。账户侧执行冻结、风控及 CRUD 状态应用；撮合在独立集群中执行。 |
| Matching 是账户的 Real-time Sink | 否。撮合集群本身不是账户的 Sink；“发撮合”才是 commit 后的实时推送环节。 |
| 实际协作模型 | 两个独立 RSM 之间的异步协作。账户 commit 后将订单推给撮合；撮合 commit 后将结果经 Kafka 推回账户；账户把结果作为新的 Command，再走一遍 Raft。 |
| “发撮合”与 PushSink 的对应关系 | 可以对应到 PushSink 的发送职责：在 commit 后，由独立线程向外部撮合集群推送订单。 |
| 撮合对账户的反向影响 | 通过新命令进入账户集群，不直接回调修改账户状态。 |

## 5. 实现特征与已识别问题

### 5.1 前置 COW 计算属于结果复制模型

业务计算在 commit 之前完成，但只修改 COW 副本，不修改正式的 `MemoryDB`。随后，计算得到的 `CrudCmd` 经过 Raft 复制和提交，再由各副本的状态机应用。

按上述流程，这属于**结果复制模型**，不能仅因“业务计算发生在 commit 之前”就认定其违反 Raft 模型。这里需要区分前置业务计算与正式状态应用。

### 5.2 `sendMatchFlag` 仅修改 Leader 本地内存

当前发送撮合后执行：

```java
order.setSendMatchFlag(true);
```

该修改仅发生在 Leader 的内存中，不经过 Raft。

因此，虽然“发撮合”的执行位置与 PushSink 的发送职责相近，但当前实现还夹带了本地状态标记的修改，不能将整个发送过程概括为“完全不改状态”。**发送进度标记未纳入 Raft 复制，是当前已识别的一个一致性问题。**

### 5.3 APO 入队自旋使 Kafka 故障传导到 apply

当 RingBuffer 剩余容量不足以容纳当前 batch 时，状态机线程自旋等待。Kafka 无法正常发送或确认时，队列积压可能进一步阻塞状态机 apply，最终使账户停止写入。

因此，当前 APO 投递虽然由独立的事件处理环节发送 Kafka，但其背压仍会通过入队等待反向影响账户状态机。

## 6. 总结

**JRaft Account 的现有主流程是：前置计算账户变更 → Raft 复制并提交 CRUD 结果 → 状态机应用 → 异步推送独立撮合集群；撮合结果再经 Kafka 作为新命令回到账户，重新执行 Raft 共识和状态应用。**

账户状态机与撮合状态机彼此独立。“发撮合”可以对应 PushSink 的输出职责，但撮合集群本身不是账户的 Sink。当前需要关注的已识别问题是 Leader 本地 `sendMatchFlag` 未经 Raft 复制，以及 APO 队列背压对状态机 apply 的阻塞。
