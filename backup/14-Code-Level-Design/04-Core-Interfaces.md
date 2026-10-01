# Core：方法级边界与决策输出

**模块/包：**`hyperraft-core/core.consensus`。**线程：**由唯一 ReplicaAgent 调用，Core 自身无线程。依据：[TRD](../../docs/02-TRD.md)、[Core 类设计](../06-Class-Design/01-Core-Topology-Log.md)。

## 1. 类型职责

`ConsensusEngine` 为一个 Replica 组合纯协议算法；`Replica` 是唯一权威可变共识状态，不在 engine 中再复制一份 term/commit。`Log` 表达已接收的逻辑序列与任期索引。`QuorumPolicy` 是预计算成员位图上的纯计算，不拥有线程或配置变更服务。

Runtime 的 `ReplicaBinding` 组合 engine、路由、待持久化动作、Buffer lease；后面这些不进入 Core。

```java
public final class ConsensusEngine {
    public void onPreVoteRequest(PreVote request, PreVoteDecision result);
    public void onPreVoteResponse(NodeId peer, PreVoteResult response, Election election);
    public void onVoteRequest(Vote request, VoteDecision result);
    public void onVoteResponse(NodeId peer, VoteResult response, Election election);
    public void onAppendRequest(Replication request, AppendDecision result);
    public void propose(EntryKind kind, Bytes payload, AppendDecision result);
    public void onAppendResponse(NodeId peer, ReplicationResult response,
                                 ReplicationExchange exchange);
    public void onLocalDurable(DurableLogPosition position);
    public void onHardStateDurable(HardState persisted, long operationSequence);
    public long findCommittableIndex();
    public void advanceCommit(long validatedIndex);
    public void onElectionTimeout(long nowNanos, ElectionDecision result);
}
public final class QuorumPolicy {
    public boolean hasQuorum(MembershipConfiguration configuration, VoteSet votes);
    public long replicatedIndex(MembershipConfiguration configuration,
                                ReplicationProgressView progress);
}
```

这些是本轮冻结的核心入口，不是继承层级。按 05/06/07 的方法划分私有算法；只有独立状态/生命周期出现时才提取类，禁止再套一个通用 `ConsensusPlan`/`Action` 大对象。

## 2. 输入/输出与可重用性

| 输入/输出 | 含义 | 寿命 |
|---|---|---|
| `Replication` / `LogEntryBatch` | 语义只读视图 | 本次调用；异步持有由 Runtime pin/copy |
| `AppendDecision` | 接收/拒绝、需截断范围、已验证匹配边界、是否需持久化 | 调用方预分配，下一调用可复用 |
| `VoteDecision` | 是否准予、需持久化的 Term/Vote、回复 term | 不能直接当成已持久化投票回复 |
| `DurableLogPosition` | Runtime 已验证的具体 generation/操作进度 | 逻辑事实，无 StorageAgent/Buffer 类型 |
| `ReplicationExchange` | 当前 peer 请求上下文，限定响应可确认范围 | Replica owner 的有界在途状态 |

数据含义见 [26](26-Supporting-Types.md)。Core 不接收 `DurabilityWorkRecord` 或 Aeron Buffer；Runtime 翻译为逻辑持久化事实。

## 3. 方法契约

`onAppendRequest` 不做磁盘 I/O；验证 term、日志前缀并输出类型化决策。Runtime 在调用前预留最坏所需工作/返回 credit；调用成功的 ACCEPT 分支由 Core 在同一次 owner 调用中执行逻辑截断/accept 和有效配置更新，输出 firstChangedIndex、lastAcceptedIndex 与持久化需求。Runtime 不再二次调用 Log.accept。REJECT 分支不得改变日志。若需要更高 term 的持久化，立即关闭旧 authority，但相关成功/投票响应等待对应 HardState durability。

`propose` 是当前 Leader 的新条目入口：验证角色与 EntryKind，分配 lastIndex+1/currentTerm，接受一条逻辑日志并填入 AppendDecision；不执行编码、I/O、Apply。所有 owner 调用都完成字段复制后返回，不能保留下一次复用的 decision。

`findCommittableIndex` 只返回候选值，不隐式执行 Apply；`advanceCommit` 检查单调性，由 Runtime 负责通知 StateAgent、传播 leaderCommit、异步存储 recovery checkpoint。

`onAppendResponse` 先检查真正更高 term，再判断请求关联是否仍有效。忽略旧 generation 成功响应，不允许其抬高新日志的 matchIndex；旧冲突响应不回退已经证实的进度。

## 4. Log 与存储的分界

```java
public final class Log {
    public long firstIndex();
    public long lastIndex();
    public long termAt(long index);
    public boolean matches(long index, long term);
    public LogEntryBatch entries(long index, int limit);
    public void accept(LogEntryBatch entries);
    public void truncate(long index);
}
```

Log 维护可供协议计算的元数据，不以 `termAt()` 或 `entries()` 为由隐式读取磁盘。`entries(index,limit)` 包含 index、至多 limit 条，返回受 lease 约束的有界批次视图；热数据缺页/历史 payload 由 Runtime 发起异步读并恢复原操作。`truncate(index)` 删除从 index **开始且包含 index** 的未提交后缀；已提交日志和 snapshot 边界不能截断。snapshot index/term 提供压缩边界的匹配依据。初始恢复构建任期区间索引；索引超过配置预算时拒绝启动/扩容，而不是无界分配。

## 5. Core 与 Runtime 的交接顺序

```mermaid
sequenceDiagram
    participant R as ReplicaAgent
    participant C as ConsensusEngine
    participant S as StorageAgent
    R->>R: reserve bounded work and return credits
    R->>C: onAppendRequest with reusable decision
    C-->>R: typed append or reject decision
    alt Persistence required
        R->>S: DurabilityWorkRecord
        S-->>R: DurabilityCompletionRecord
        R->>C: validated logical durable progress
    else Rejected without append
        R->>R: release unused credits and send rejection
    end
    R->>C: findCommittableIndex
    C-->>R: eligible index or no progress
```

这不是提交屏障：每个有效响应/本地完成均可再次调用提交计算。Core 不等待 Storage，不调用 StateMachine，也不携带Runtime output profile。
