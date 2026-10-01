# 方法级链路追踪

本文件把公共方法、对象、跨Agent记录和终结路径连接起来。不是替代 [flows](../flows/00-README.md) 的第二套协议算法；下列每一段引用其方法设计。

## 1. 核心对象关系

```mermaid
classDiagram
    class NodeRuntime
    class GroupRuntime
    class ReplicaAgent
    class ReplicaBinding
    class ConsensusEngine
    class Replica
    class Log
    class QuorumPolicy
    class StateAgent
    class StateBinding
    class StateMachine
    class StorageAgent
    class WalStore
    NodeRuntime --> ReplicaAgent : owns execution
    NodeRuntime --> StateAgent : owns execution
    NodeRuntime --> StorageAgent : owns execution
    NodeRuntime --> GroupRuntime : lifecycle binding
    ReplicaAgent --> ReplicaBinding : many local replicas
    ReplicaBinding --> ConsensusEngine
    ConsensusEngine --> Replica : sole consensus state
    Replica --> Log
    ConsensusEngine --> QuorumPolicy
    StateAgent --> StateBinding : many groups
    StateBinding --> StateMachine : sole Group-local business instance
    StorageAgent --> WalStore : exclusive IO owner
```

## 2. Write → Commit → Apply

```mermaid
sequenceDiagram
    participant C as HyperRaftGroup
    participant R as ReplicaAgent
    participant E as ConsensusEngine
    participant D as StorageAgent
    participant P as Peer Replica
    participant S as StateAgent
    participant M as StateMachine
    C->>R: submit encoded Command and request correlation
    R->>R: validate and reserve admission resources
    R->>E: admit current term entry
    E-->>R: accepted log position
    R->>D: DurabilityWorkRecord
    R->>P: Request<Replication> with Header.requestId
    Note over D,P: Independent progress sources with no all-peer join
    D-->>R: local durable completion
    R->>E: onLocalDurable and findCommittableIndex
    P-->>R: valid durable ACK when available
    R->>E: validate Response<ReplicationResult>, then onAppendResponse and findCommittableIndex
    alt Current term durable membership quorum reached
        E-->>R: eligible commit index
        R->>R: retain committed apply range and propagate leaderCommit
        R->>S: StateWorkRecord
        S->>S: reserve bounded output finalization credit if enabled
        S->>M: void apply(Command)
        M-->>S: return without business Response
        opt Runtime output enabled
            S->>D: EventFinalizeWork with reserved return
            D-->>S: finalized local event journal boundary
        end
        S-->>R: StateProgress with original LogPosition or failure
        R-->>C: LogPosition only after Commit + Apply/finalization
    else Not yet safe
        R->>R: continue bounded protocol work or report unknown at deadline
    end
```

方法来源：[06](06-Replication-Commit-Algorithm.md)、[11](11-State-Apply-Query.md)。晚到另一Follower响应仍可更新对应进度；client结果不等待Follower Apply或下游Sink。

## 3. ReadIndex → StateAgent Query

```mermaid
sequenceDiagram
    participant C as HyperRaftGroup
    participant R as ReplicaAgent
    participant B as ReadBatcher
    participant P as Voters
    participant S as StateAgent
    R->>R: validate LINEARIZABLE request and reserve read credits
    R->>B: admitRead
    B-->>R: sealed batch with captured readIndex and epoch
    R->>P: fresh context confirmation
    P-->>R: matching voter acknowledgements
    R->>R: validate stable or joint quorum
    R->>S: PendingRead with reserved completion
    S->>S: wait by progress until appliedIndex reaches barrier
    S->>S: validate epoch and execute read-only query
    S-->>R: owned QueryCompletion
    R->>R: recheck terminal state and epoch
    R-->>C: QueryResult or typed failure
```

方法来源：[08](08-ReadIndex-Batching.md)。`C` 请求接入由SDK→ReplicaAgent完成，图重点是内部batcher调用；不是Batcher直接调用网络。

## 4. 事件投递与重放

| 步骤 | 方法/数据 | Owner |
|---|---|---|
| 产生事件 | `StateAgent` 根据已冻结 Command 与原日志位置形成 EventEnvelope | StateAgent |
| 完成可恢复边界 | `EventFinalizeWork` → `EventJournal` | StorageAgent |
| 通知/补扫 | notification或`EventSource.readAfter` | SinkReplayCoordinator |
| 调用业务适配 | `EventSink.deliver(EventEnvelope)` | RealTime/AsyncSinkAgent |
| 外部完成 | attemptId+ownership generation的callback record | adapter → Sink owner |
| 进度保存 | `SinkCursorStore.checkpoint` | Sink owner → Storage |
| Leader变更 | 失效旧ownership，load保守cursor后重放 | Runtime+Sink |

数据字段来源：[EventPosition](../07-Data-Structures/event-delivery/22-EventPosition.md)、[SinkCursor](../07-Data-Structures/event-delivery/24-SinkCursor.md)、[新增record](26-Supporting-Types.md)；算法在 [18](18-Event-Sink-Replay.md)。

## 5. Snapshot / Recovery 的方法连接

`StateAgent` 固定 finalized appliedIndex S → `StateMachine.capture()` 返回业务 Snapshot → Runtime 封存对应 SnapshotMetadata（logIndex/term/appliedIndex/snapshotId）→ SnapshotAgent/Codec 编码 → `SnapshotStore.stage/publishVerified` → 最后消费者退出后 StateAgent 调用 `Snapshot.close()` → 后续关闭时 `StateMachine.close()`。Recovery 则为 `WalStore.recover` 与已验证 manifest/chunks → Codec 解码业务 Snapshot → StateAgent 对本地 Group 创建 StateMachine、`initialize()`、`restore(snapshot)` → 关闭 Snapshot → committed-only Replay → readiness → normal Replication/Election；失败 close 且不开放服务。完整安装 fence 在 [13](13-Snapshot-Install.md)，生命周期在 [14](14-Recovery-Shutdown.md)。
