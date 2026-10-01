# 核心类型目录与唯一落点

**用途：**把每个核心类型落到模块/Package，并链接具体方法算法；不是为每个类新增一份管理契约。完整类名为 `com.smartscity.hyperraft.` + Package + 类型名。

“已有名称”只表示基线出现过该名称，不代表已实现或已有精确签名；Package和新增支撑值均为本轮LLD。公开API/SPI与内部类型区分，record/view不需要一律接口+实现+工厂三件套。

## hyperraft-api

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `ClusterId` | `api.identity` | 不可变身份/地址；字段在07 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `NodeId` | `api.identity` | 不可变身份/地址；字段在07 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `GroupId` | `api.identity` | 不可变身份/地址；字段在07 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `SinkId` | `api.identity` | 不可变身份/地址；字段在07 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `Endpoint` | `api.identity` | 不可变身份/地址；字段在07 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `Command` | `api.application` | 业务输入、行为与状态生命周期SPI | 已有名称；公开契约 | [03](03-Public-API.md) |
| `Query` | `api.application` | 业务输入、行为与状态生命周期SPI | 已有名称；公开契约 | [03](03-Public-API.md) |
| `Result` | `api.application` | 业务查询结果 code/payload | 本轮关联命名调整；公开契约 | [07](../07-Data-Structures/application/15-Result.md) |
| `StateMachine` | `api.application` | 唯一业务对象；私有状态、初始化、void apply、只读 query、capture/restore/close | 已有名称；公开契约 | [07](../07-Data-Structures/application/16-StateMachine.md) |
| `EventPosition` | `api.event` | Runtime 输出只读位置/投递契约；字段在07 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `EventEnvelope` | `api.event` | Runtime 派生 Command 输出记录；字段在07 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `Snapshot` | `api.snapshot` | 稳定业务状态快照，不含 Raft/持久化元数据 | 已有名称，边界收敛；公开契约 | [07](../07-Data-Structures/snapshot/20-Snapshot.md) |
| `SnapshotException` | `api.snapshot` | capture/restore/codec 失败的非受检异常 | 已有名称；公开契约 | [13](13-Snapshot-Install.md) |
| `IdempotencyKey` | `api.request` | 用户请求/结果/错误的明确值 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `RequestOptions` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `ReadOptions` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `QueryResult` | `api.request` | 用户请求/结果/错误的明确值 | 已有名称；公开契约 | [03](03-Public-API.md) |
| `LogPosition` | `api.request` | Commit + Apply 后的原始日志位置 | 本轮改名；公开契约 | [07](../07-Data-Structures/request/01-LogPosition.md) |
| `ReadConsistency` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `RequestException` | `api.exception` | 失败时 SDK 边界异常 | 本轮归属调整；公开契约 | [07](../07-Data-Structures/request/03-RequestException.md) |
| `RequestStatus` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `RetryPolicy` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `AdmissionResult` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `LeaderHint` | `api.request` | 用户请求/结果/错误的明确值 | LLD新增；公开契约 | [03](03-Public-API.md) |
| `Bytes` | `api.data` | 有界只读借用 payload 视图 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/data/01-Bytes.md) |
| `Header` | `api.message` | 通信路由、身份和关联 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `Request` | `api.message` | 通信请求信封 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/02-Request.md) |
| `Response` | `api.message` | 通信响应信封，不是业务 Result | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/03-Response.md) |
| `MessageScope` | `api.message` | Header 的 Group/Cluster 范围接口 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `GroupScope` | `api.message` | ClusterId + GroupId 范围值 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `ClusterScope` | `api.message` | 无合成 GroupId 的集群范围值 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `MessageParty` | `api.message` | Header 参与方接口 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `PeerParty` | `api.message` | NodeId Peer 参与方 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `ClientParty` | `api.message` | ClientSessionId 参与方 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `ClientSessionId` | `api.message` | Client 会话身份值 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `DiagnosticExtension` | `api.message` | 有界可选诊断视图 | 本轮统一；公开逻辑契约 | [07](../07-Data-Structures/message/01-Header.md) |
| `NodeDiscovery` | `api.discovery` | NodeId到Endpoint的单一解析SPI | 已有名称；公开契约 | [15](15-Client-SDK.md) |
| `OperationId` | `api.identity` | 跨重试/重启的持久控制操作身份；Core 仅用作不透明关联值 | 本轮归属调整；公开契约 | [07](../07-Data-Structures/identity/10-OperationId.md) |
| `MembershipChange` | `api.control` | 管理边界DTO，不持有Core可变对象 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
| `MembershipView` | `api.control` | 管理边界DTO，不持有Core可变对象 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
| `ControlOperationResult` | `api.control` | 管理边界DTO，不持有Core可变对象 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
| `GroupInspection` | `api.control` | 管理边界DTO，不持有Core可变对象 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
## hyperraft-core

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `Cluster` | `core.topology` | 既有拓扑及Replica权威状态 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `Node` | `core.topology` | 既有拓扑及Replica权威状态 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `Group` | `core.topology` | 既有拓扑及Replica权威状态 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `Replica` | `core.topology` | 既有拓扑及Replica权威状态 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `Role` | `core.topology` | 既有拓扑及Replica权威状态 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `Log` | `core.log` | 逻辑有序日志/语义视图 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `LogEntry` | `core.log` | 逻辑有序日志/语义视图 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `LogEntryBatch` | `core.log` | 逻辑有序日志/语义视图 | LLD新增；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `EntryKind` | `core.log` | 逻辑有序日志/语义视图 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `GroupMembership` | `core.membership` | 唯一权威有效规则和配置日志位置 | 已有名称；内部/受控扩展 | [07](../07-Data-Structures/consensus/14-GroupMembership.md) |
| `MembershipConfiguration` | `core.membership` | 有效配置与在途变更 | 已有名称；内部/受控扩展 | [07](07-Membership-Transfer-Algorithm.md) |
| `StableMembership` | `core.membership` | 有效配置与在途变更 | 已有名称；内部/受控扩展 | [07](07-Membership-Transfer-Algorithm.md) |
| `JointMembership` | `core.membership` | 有效配置与在途变更 | 已有名称；内部/受控扩展 | [07](07-Membership-Transfer-Algorithm.md) |
| `Members` | `core.membership` | 一份不可变投票/学习成员名单 | 本轮改名；内部/受控扩展 | [07](../07-Data-Structures/consensus/15-Members.md) |
| `MembershipTransition` | `core.membership` | 有效配置与在途变更 | LLD新增；内部/受控扩展 | [07](07-Membership-Transfer-Algorithm.md) |
| `MembershipChangeStatus` | `core.membership` | 有效配置与在途变更 | LLD新增；内部/受控扩展 | [07](07-Membership-Transfer-Algorithm.md) |
| `PeerReplicationProgress` | `core.replication` | peer级复制状态及关联上下文 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `Replication` | `core.replication` | peer级复制状态及关联上下文 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `ReplicationResult` | `core.replication` | peer级复制状态及关联上下文 | 已有名称；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `ReplicationExchange` | `core.replication` | peer级复制状态及关联上下文 | LLD新增；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `ReplicationProgressView` | `core.replication` | peer级复制状态及关联上下文 | LLD新增；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `InstallSnapshotRequest` | `core.replication` | peer级复制状态及关联上下文 | LLD新增；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `InstallId` | `core.replication` | peer级复制状态及关联上下文 | LLD新增；内部/受控扩展 | [06](06-Replication-Commit-Algorithm.md) |
| `ReadProbe` | `core.replication` | ReadIndex 新鲜确认请求体，不是普通复制心跳 | 本轮明确；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `ReadConfirmation` | `core.replication` | 读取屏障的逻辑关联响应，无 Runtime/Buffer 依赖 | LLD新增；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `Vote` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `VoteResult` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `PreVote` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `PreVoteResult` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `Election` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `ElectionPhase` | `core.election` | 一次选举的 PRE_VOTE/VOTE 阶段 | MVP0 阶段投影；内部 | [详细设计](05-Election-Algorithm.md) |
| `VoteSet` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `TimeoutNow` | `core.election` | 选举和受控转移的逻辑消息/状态 | 已有名称；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `TransferStatus` | `core.election` | 选举和受控转移的逻辑消息/状态 | LLD新增；内部/受控扩展 | [05](05-Election-Algorithm.md) |
| `ConsensusEngine` | `core.consensus` | 无IO决策与caller-owned类型化结果 | 已有名称；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `QuorumPolicy` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `HardState` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `DurableLogPosition` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `ConsensusParameters` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `AppendDecision` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `VoteDecision` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `PreVoteDecision` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
| `ElectionDecision` | `core.consensus` | 无IO决策与caller-owned类型化结果 | LLD新增；内部/受控扩展 | [04](04-Core-Interfaces.md) |
## hyperraft-runtime

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `HyperRaftNode` | `runtime.node` | 节点装配、生命周期与只读观察 | 已有名称；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `NodeRuntime` | `runtime.node` | 节点装配、生命周期与只读观察 | 已有名称；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `SubmissionWaiter` | `runtime.node` | MVP0 外部调用线程的唯一终结等待者 | MVP0 阶段投影；内部 | [详细设计](03-Public-API.md) |
| `ReplicaView` | `runtime.node` | 本地只读 role/term/commit/applied 观察值 | MVP0 阶段投影；内部 | [详细设计](09-Runtime-Agent-Design.md) |
| `NodeLifecycle` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `GroupRuntime` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `GroupRegistration` | `runtime.node` | 保存每本地 Group 创建完整 StateMachine 的 Supplier 与 codec | LLD新增；业务可见注册契约 | [03](03-Public-API.md) |
| `NodeReadiness` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `ReplicaReadiness` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `ShutdownOptions` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `ShutdownResult` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `ShutdownStatus` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `DrainObservation` | `runtime.node` | 节点装配、生命周期与只读观察 | LLD新增；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `NodeConfig` | `runtime.config` | 服务端配置/预算验证 | LLD新增；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `RuntimeQueueProfile` | `runtime.config` | MVP0 有界队列与成对完成信用配置 | MVP0 阶段投影；内部 | [详细设计](10-Queue-Buffer-Ownership.md) |
| `NodeConfigValidator` | `runtime.config` | 服务端配置/预算验证 | LLD新增；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `ReplicaAgent` | `runtime.replica` | 共识执行owner与运行时绑定 | 已有名称；内部/受控扩展 | [09](09-Runtime-Agent-Design.md) |
| `ReplicaBinding` | `runtime.replica` | 共识执行owner与运行时绑定 | LLD新增；内部/受控扩展 | [09](09-Runtime-Agent-Design.md) |
| `StateAgent` | `runtime.state` | 唯一业务状态写者 | 已有名称；内部/受控扩展 | [11](11-State-Apply-Query.md) |
| `StateBinding` | `runtime.state` | 唯一业务状态写者 | LLD新增；内部/受控扩展 | [11](11-State-Apply-Query.md) |
| `IdempotencyTable` | `runtime.state` | 唯一业务状态写者 | LLD新增；内部/受控扩展 | [11](11-State-Apply-Query.md) |
| `ReadBatcher` | `runtime.read` | 无额外线程的批量屏障/等待 | 已有名称；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `ReadBarrier` | `runtime.read` | 无额外线程的批量屏障/等待 | 已有名称；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `PendingRead` | `runtime.read` | 无额外线程的批量屏障/等待 | 已有名称；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `PendingReadRegistry` | `runtime.read` | 无额外线程的批量屏障/等待 | LLD新增；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `ReadEpoch` | `runtime.read` | 无额外线程的批量屏障/等待 | LLD新增；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `QueryRequest` | `runtime.read` | 无额外线程的批量屏障/等待 | 已有名称；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `QueryCompletion` | `runtime.read` | 无额外线程的批量屏障/等待 | 已有名称；内部/受控扩展 | [08](08-ReadIndex-Batching.md) |
| `StorageAgent` | `runtime.storage` | IO执行和异步storage bridge | 已有名称；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `RuntimeStorageAccess` | `runtime.storage` | IO执行和异步storage bridge | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `SnapshotAgent` | `runtime.snapshot` | 快照任务状态与安装编排 | 已有名称；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `SnapshotMetadata` | `runtime.snapshot` | 业务快照对应的 Raft/恢复位置；不暴露给业务 | 本轮边界收敛；内部 | [07](../07-Data-Structures/snapshot/22-SnapshotMetadata.md) |
| `SnapshotJob` | `runtime.snapshot` | 快照任务状态与安装编排 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `SnapshotInstall` | `runtime.snapshot` | 快照任务状态与安装编排 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `SnapshotWorkRecord` | `runtime.snapshot` | 快照任务状态与安装编排 | 已有名称；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `InstallAdmission` | `runtime.snapshot` | 快照任务状态与安装编排 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `ChunkReceipt` | `runtime.snapshot` | 快照任务状态与安装编排 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `ArchiveAgent` | `runtime.archive` | 可选远端artifact归档owner | 已有名称；内部/受控扩展 | [14](14-Recovery-Shutdown.md) |
| `HandoffPort` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `BoundedMailbox` | `runtime.handoff` | 有界 Agent 交接端口 | MVP0 阶段投影；内部 | [详细设计](10-Queue-Buffer-Ownership.md) |
| `MpscRingMailbox` | `runtime.handoff` | 外部多生产者输入的有界实现 | MVP0 阶段投影；内部 | [详细设计](10-Queue-Buffer-Ownership.md) |
| `SpscRingMailbox` | `runtime.handoff` | Agent 间单生产者交接的有界实现 | MVP0 阶段投影；内部 | [详细设计](10-Queue-Buffer-Ownership.md) |
| `CompletionCredits` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `CompletionToken` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `CreditReservation` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `DurabilityWorkRecord` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | 已有名称；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `DurabilityCompletionRecord` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | 已有名称；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `StateWorkRecord` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | 已有名称；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `StateProgressRecord` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | 已有名称；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `HardStateWork` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `HardStateCompletion` | `runtime.handoff` | term/vote force 后的 owner-safe 回执 | MVP0 阶段投影；内部 | [详细设计](10-Queue-Buffer-Ownership.md) |
| `EventFinalizeWork` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `EventFinalizeCompletion` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `SnapshotInstallWork` | `runtime.handoff` | 有界record/credit协议，不是通用消息大对象 | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `OwnedBufferArena` | `runtime.buffer` | 显式内存预算、引用和generation | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `BufferLease` | `runtime.buffer` | 显式内存预算、引用和generation | LLD新增；内部/受控扩展 | [10](10-Queue-Buffer-Ownership.md) |
| `RuntimeThreadFactory` | `runtime.resource` | 统一创建与生命周期，默认值在08 | 已有名称；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `RuntimeExecutionRegistry` | `runtime.resource` | 统一创建与生命周期，默认值在08 | 已有名称；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `ExecutorProfile` | `runtime.resource` | 统一创建与生命周期，默认值在08 | 已有名称；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `AgentIdentity` | `runtime.resource` | 统一创建与生命周期，默认值在08 | LLD新增；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `AgentKind` | `runtime.resource` | 统一创建与生命周期，默认值在08 | 已有名称；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
| `ConfigNodeDiscovery` | `runtime.discovery` | 静态配置目录实现 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RuntimeEventSource` | `runtime.delivery` | 实现Sink端口，异步连接Storage | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `RuntimeCursorStore` | `runtime.delivery` | 实现Sink端口，异步连接Storage | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `ServerControlAuthorizer` | `runtime.security` | 服务端管理操作授权 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
## hyperraft-client

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `HyperRaftClient` | `client` | 业务侧SDK facade | 已有名称；公开契约 | [03](03-Public-API.md) |
| `HyperRaftGroup` | `client` | 业务侧SDK facade | 已有名称；公开契约 | [03](03-Public-API.md) |
| `ClientConfig` | `client.config` | 客户端冷路径配置 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ConnectOptions` | `client.config` | 客户端冷路径配置 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ClusterDiscovery` | `client.routing` | 非权威路由发现和缓存 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `GroupDirectory` | `client.routing` | 非权威路由发现和缓存 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `GroupRouter` | `client.routing` | 非权威路由发现和缓存 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RouteResolution` | `client.routing` | 非权威路由发现和缓存 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ClientRoute` | `client.routing` | 非权威路由发现和缓存 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RequestTracker` | `client.request` | 有界在途请求及结果语义 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RequestPolicy` | `client.request` | 有界在途请求及结果语义 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `PendingRequest` | `client.request` | 有界在途请求及结果语义 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RequestAttempt` | `client.request` | 有界在途请求及结果语义 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `RetryDecision` | `client.request` | 有界在途请求及结果语义 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ClientResponse` | `client.request` | 有界在途请求及结果语义 | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ClientTransport` | `client.transport` | SDK到Aeron channel的调用边界 | 已有名称；内部/受控扩展 | [15](15-Client-SDK.md) |
| `ClientControl` | `client.control` | 授权管理接口 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
| `ControlCredentials` | `client.control` | 授权管理接口 | LLD新增；公开契约 | [19](19-Control-Plane.md) |
| `ClientExecution` | `client.resource` | SDK独立资源owner，非服务端Runtime | LLD新增；内部/受控扩展 | [15](15-Client-SDK.md) |
## hyperraft-storage

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `WalStore` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `SegmentWalStore` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `HardStateStore` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `FileHardStateStore` | `storage.wal` | MVP0 fresh 文件持久化适配 | MVP0 阶段投影；内部 | [详细设计](12-Storage-WAL.md) |
| `AppendReceipt` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `ReadReceipt` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `StorageReadTarget` | `storage.wal` | 存储实现和物理操作结果 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `SnapshotStore` | `storage.snapshot` | 完整恢复artifact及原子发布 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `SnapshotChunks` | `storage.snapshot` | 完整恢复artifact及原子发布 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `SnapshotWriteReceipt` | `storage.snapshot` | 完整恢复artifact及原子发布 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `VerifiedSnapshot` | `storage.snapshot` | 完整恢复artifact及原子发布 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `PublishedSnapshot` | `storage.snapshot` | 完整恢复artifact及原子发布 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `RecoveryImage` | `storage.recovery` | 校验后的恢复事实 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `CommitCheckpoint` | `storage.recovery` | 校验后的恢复事实 | LLD新增；内部/受控扩展 | [12](12-Storage-WAL.md) |
| `EventJournal` | `storage.event` | 事件和cursor物理持久化 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `CursorCheckpointStore` | `storage.event` | 事件和cursor物理持久化 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `StorageProfile` | `storage` | 数据盘/日志策略配置 | LLD新增；内部/受控扩展 | [21](21-Configuration-Assembly.md) |
## hyperraft-transport

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `PeerTransport` | `transport.peer` | peer发送/poll接口 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `PeerFrameConsumer` | `transport.peer` | peer发送/poll接口 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `ClientChannel` | `transport.client` | client物理channel接口 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `ClientFrameConsumer` | `transport.client` | client物理channel接口 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `AeronPeerTransport` | `transport.aeron` | Aeron实现/有界重组 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `AeronClientChannel` | `transport.aeron` | Aeron实现/有界重组 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `FrameAssembler` | `transport.aeron` | Aeron实现/有界重组 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `TransportBufferPool` | `transport.buffer` | transport独占lease池 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `TransportAuthenticator` | `transport.security` | 会话身份校验，非共识authority | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `SendStatus` | `transport` | 物理发送结果 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `TransportRoute` | `transport` | 物理发送结果 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
| `TransportRouteStatus` | `transport` | 物理发送结果 | LLD新增；内部/受控扩展 | [16](16-Transport-Aeron.md) |
## hyperraft-codec

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `FrameEncoder` | `codec.frame` | 物理frame，绝不在Core泄露 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `FrameDecoder` | `codec.frame` | 物理frame，绝不在Core泄露 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `FrameHeader` | `codec.frame` | 物理frame，绝不在Core泄露 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EncodedFrame` | `codec.frame` | 物理frame，绝不在Core泄露 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `DirectBufferBytes` | `codec.data` | Agrona-backed Bytes 物理适配；受 Runtime lease 约束 | 本轮明确；内部 | [07](../07-Data-Structures/data/01-Bytes.md) |
| `RaftMessageCodec` | `codec.raft` | 协议编码/快照传输值 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `BinaryRaftMessageCodec` | `codec.raft` | MVP0 固定 wire 版本编码适配 | MVP0 阶段投影；内部 | [详细设计](17-Codec-Compression.md) |
| `SnapshotChunk` | `codec.raft` | 协议编码/快照传输值 | LLD新增；内部/受控扩展 | [13](13-Snapshot-Install.md) |
| `ApplicationCodecRegistry` | `codec.application` | 类型/schema绑定和历史兼容 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `ApplicationCodec` | `codec.application` | 业务提供的类型/schema 编解码 SPI | LLD新增；业务可见 SPI | [17](17-Codec-Compression.md) |
| `ExecutionProfile` | `codec.application` | 类型/schema绑定和历史兼容 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EventProfile` | `codec.application` | Runtime 自动输出的持久化版本/兼容性；不定义业务映射 | 已有名称；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `WalRecordCodec` | `codec.storage` | 持久化record编码 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `SnapshotManifestCodec` | `codec.storage` | 持久化record编码 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `SnapshotManifest` | `codec.storage` | 持久化record编码 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EventRecordCodec` | `codec.storage` | 持久化record编码 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EncodedEntryBatch` | `codec.storage` | 持久化record编码 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EntryCodec` | `codec.storage` | 日志批次到物理编码批次的边界 | MVP0 阶段投影；内部 | [详细设计](17-Codec-Compression.md) |
| `BinaryEntryCodec` | `codec.storage` | MVP0 编码适配 | MVP0 阶段投影；内部 | [详细设计](17-Codec-Compression.md) |
| `CompressionCodec` | `codec.compression` | NONE/LZ4物理变换 | 已有名称；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `CompressionType` | `codec.compression` | NONE/LZ4物理变换 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `NoneCompressionCodec` | `codec.compression` | NONE/LZ4物理变换 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `Lz4CompressionCodec` | `codec.compression` | NONE/LZ4物理变换 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `CodecLimits` | `codec` | 边界验证/有限读写 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `EncodingOutput` | `codec` | 边界验证/有限读写 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
| `DecodingInput` | `codec` | 边界验证/有限读写 | LLD新增；内部/受控扩展 | [17](17-Codec-Compression.md) |
## hyperraft-sink

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `EventSink` | `sink.spi` | Sink 自声明 commandTypes 与输出投递 SPI | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `DeliveryResult` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `SinkConfiguration` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `SinkMode` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `SinkTarget` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `GroupSinkTarget` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `KafkaSinkTarget` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `PartitioningPolicy` | `sink.spi` | 业务投递SPI和类型化配置 | 已有名称；公开契约 | [18](18-Event-Sink-Replay.md) |
| `SinkCursor` | `sink.runtime` | 内部投递/恢复/所有权 | 已有名称；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `SinkDeliveryRecord` | `sink.runtime` | 内部投递/恢复/所有权 | 已有名称；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `SinkReplayCoordinator` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `EventSource` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `EventPage` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `SinkCursorStore` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `CheckpointResult` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `DeliveryOwnership` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `DeliveryAttempt` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `DeliveryAttemptRegistry` | `sink.runtime` | 内部投递/恢复/所有权 | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `RealTimeSinkAgent` | `sink.realtime` | 低延迟投递owner | 已有名称；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `AsyncSinkAgent` | `sink.async` | 异步吞吐/重试owner | 已有名称；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
| `KafkaEventSink` | `sink.adapter.kafka` | 可选Kafka生产者adapter | LLD新增；内部/受控扩展 | [18](18-Event-Sink-Replay.md) |
## hyperraft-control

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `MembershipController` | `control.web` | HTTP DTO/状态码映射 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `NodeController` | `control.web` | HTTP DTO/状态码映射 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `SnapshotController` | `control.web` | HTTP DTO/状态码映射 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `OperationController` | `control.web` | HTTP DTO/状态码映射 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `MembershipService` | `control.application` | 管理编排而非Raft决策 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `NodeDrainService` | `control.application` | 管理编排而非Raft决策 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `OperationReconciler` | `control.application` | 管理编排而非Raft决策 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `Principal` | `control.security` | 管理身份/权限，非Raft角色 | 已有名称；内部/受控扩展 | [19](19-Control-Plane.md) |
| `Permission` | `control.security` | 管理身份/权限，非Raft角色 | 已有名称；内部/受控扩展 | [19](19-Control-Plane.md) |
| `ControlAuthorizer` | `control.security` | 管理身份/权限，非Raft角色 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `OperationStore` | `control.operation` | 持久化端口/状态；开发内存适配另行标记 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `OperationRecord` | `control.operation` | 持久化端口/状态；开发内存适配另行标记 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
| `OperationRequest` | `control.operation` | 持久化端口/状态；开发内存适配另行标记 | LLD新增；内部/受控扩展 | [19](19-Control-Plane.md) |
## hyperraft-observability

| 类型 | Package | 责任/使用 | 来源/可见性 | 详细设计 |
|---|---|---|---|---|
| `AgentMetrics` | `observability.recording` | 有界owner-local记录和published snapshot | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `MetricId` | `observability.recording` | 有界owner-local记录和published snapshot | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `MetricOwner` | `observability.recording` | 有界owner-local记录和published snapshot | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `MetricSnapshot` | `observability.recording` | 有界owner-local记录和published snapshot | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `MetricSnapshotSource` | `observability.recording` | 有界owner-local记录和published snapshot | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `MetricsRegistry` | `observability.registry` | 冷路径注册、读取已发布数据 | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `PrometheusExporter` | `observability.prometheus` | 隔离的HTTP exporter | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `ExporterConfig` | `observability.prometheus` | 隔离的HTTP exporter | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `DiagnosticSnapshot` | `observability.diagnostics` | 有界诊断只读视图 | LLD新增；内部/受控扩展 | [20](20-Observability.md) |
| `HealthAssessment` | `observability.diagnostics` | 有界诊断只读视图 | LLD新增；内部/受控扩展 | [20](20-Observability.md) |

## 创建原则

数据值、类型化决策和在途状态具有独立字段/寿命，因此可有独立类型；无状态且只供一个类使用的算法保留为私有方法。`ConsensusEngine` 不为Election/Heartbeat/Commit每个动词再建立一套Service。跨包需要public的internal类型不属于承诺稳定的SDK。

所有方法参数的新增逻辑含义见 [26](26-Supporting-Types.md)。本表同时作为包级review与依赖自动检查的输入。
