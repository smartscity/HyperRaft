# 模块、Package 与依赖落点

**依据：**[模块职责](../05-System-Architecture/04-Module-Architecture.md)、[Core 边界](../../docs/02-TRD.md)、[数据领域](../07-Data-Structures/00-README.md)。**LLD 新增：**下列包及内部边界依赖；不新增生产 Gradle 模块。

## 1. 目录落点

以下包前缀均为 `com.smartscity.hyperraft`。

```text
hyperraft-api/src/main/java/com/smartscity/hyperraft/api/
  identity/       ClusterId NodeId GroupId SinkId Endpoint OperationId
  application/    Command Query Result StateMachine
  data/           Bytes
  message/        Header Request Response MessageScope GroupScope ClusterScope
                  MessageParty PeerParty ClientParty ClientSessionId DiagnosticExtension
  event/          EventPosition EventEnvelope (read-only Runtime output for Sink)
  snapshot/       Snapshot SnapshotException
  request/        RequestOptions ReadOptions LogPosition QueryResult RequestStatus AdmissionResult LeaderHint
  exception/      RequestException
  discovery/      NodeDiscovery
  control/        MembershipChange MembershipView

hyperraft-core/.../core/
  topology/       Cluster Node Group Replica Role
  log/            Log LogEntry LogEntryBatch EntryKind
  membership/     GroupMembership MembershipConfiguration StableMembership JointMembership Members MembershipTransition
  replication/    PeerReplicationProgress Replication ReplicationResult
  election/       Vote VoteResult PreVote PreVoteResult Election
  consensus/      ConsensusEngine QuorumPolicy typed decisions

hyperraft-runtime/.../runtime/
  node/           HyperRaftNode NodeRuntime GroupRuntime NodeLifecycle
  replica/        ReplicaAgent ReplicaBinding
  state/          StateAgent StateBinding IdempotencyTable
  read/           ReadBatcher ReadBarrier PendingReadRegistry
  storage/        StorageAgent RuntimeStorageAccess
  snapshot/       SnapshotAgent SnapshotMetadata SnapshotJob SnapshotInstall
  archive/        ArchiveAgent
  handoff/        typed work/completion records HandoffPort CompletionCredits
  buffer/         OwnedBufferArena BufferLease
  resource/       RuntimeThreadFactory RuntimeExecutionRegistry
  delivery/       RuntimeEventSource RuntimeCursorStore
  discovery/      ConfigNodeDiscovery
  security/       ServerControlAuthorizer

hyperraft-client/.../client/
  HyperRaftClient HyperRaftGroup
  routing/        GroupRouter ClusterDiscovery GroupDirectory
  request/        RequestTracker RequestPolicy
  transport/      ClientTransport
  control/        ClientControl
  resource/       ClientExecution (SDK-owned resources only)

hyperraft-storage/.../storage/
  wal/            WalStore SegmentWalStore HardStateStore
  snapshot/       SnapshotStore
  recovery/       RecoveryImage CommitCheckpoint
  event/          EventJournal CursorCheckpointStore

hyperraft-transport/.../transport/
  peer/           PeerTransport
  aeron/          AeronPeerTransport AeronClientChannel FrameAssembler
  buffer/         TransportBufferPool
  security/       TransportAuthenticator

hyperraft-codec/.../codec/
  data/           DirectBufferBytes
  frame/          FrameEncoder FrameDecoder FrameHeader
  raft/           RaftMessageCodec
  application/    ApplicationCodecRegistry
  storage/        WalRecordCodec SnapshotManifestCodec SnapshotManifest EventRecordCodec
  compression/    CompressionCodec NoneCompressionCodec Lz4CompressionCodec

hyperraft-sink/.../sink/
  spi/            EventSink DeliveryResult SinkConfiguration
  runtime/        SinkCursor SinkDeliveryRecord SinkReplayCoordinator
                  EventSource SinkCursorStore DeliveryAttemptRegistry
  realtime/       RealTimeSinkAgent
  async/          AsyncSinkAgent
  adapter/kafka/  KafkaEventSink

hyperraft-control/.../control/
  web/            membership/node/snapshot/operation Controllers
  application/    MembershipService NodeDrainService OperationReconciler
  security/       Principal Permission ControlAuthorizer
  operation/      OperationStore OperationRecord

hyperraft-observability/.../observability/
  recording/      AgentMetrics MetricSnapshot
  registry/       MetricsRegistry
  prometheus/     PrometheusExporter
  diagnostics/    DiagnosticSnapshot HealthAssessment
```

`hyperraft-simulator`、`hyperraft-integration-tests`、`hyperraft-benchmarks` 已在阶段计划列为验证模块，不成为生产运行依赖。业务 `MatchPushSink`、账户/撮合状态类仍在业务仓库，不建进 Core。

## 2. 内部编译依赖

| 模块 | 允许依赖 | 关键说明 |
|---|---|---|
| api | JDK | 不导入 Core、Aeron、Spring、Kafka；SPI 只使用其自身逻辑类型 |
| core | api 的 identity 与不可变逻辑值 | 不能借此使用 Client/线程/业务 schema |
| codec | api、core 的只读协议类型 | 只编解码，不驱动共识；**Core 不反向依赖 Codec** |
| storage | codec、api/core 的逻辑元数据 | 物理 I/O，不回调 Runtime 具体类 |
| transport | codec、api | 网络 I/O 边界，不拥有 Replica |
| sink | api、codec；可选 Kafka 适配依赖 | 不依赖 runtime/client/storage 具体实现 |
| observability | JDK、选择的 exporter 库 | 不遍历 Runtime 可变对象 |
| runtime | 上述基础模块 | 唯一服务端 composition root |
| client | api、transport、codec | 不依赖 runtime/core；不经 codec 导出 Core 类型到 SDK |
| control | client、api、Spring/HTTP 组件 | 不依赖 runtime；状态存储在控制面边界内 |

此表补齐基线概览图省略的类型级依赖，不引入双向依赖。`api` 的 `MembershipView` 是管理接口只读 DTO，Core 的 `GroupMembership` 才是有效共识配置；转换在 Runtime/Codec 边界完成。

```mermaid
flowchart TB
    CP[hyperraft-control] --> CL[hyperraft-client]
    CL --> API[hyperraft-api]
    CL --> TR[hyperraft-transport]
    CL --> CD[hyperraft-codec]
    RT[hyperraft-runtime] --> CO[hyperraft-core]
    RT --> ST[hyperraft-storage]
    RT --> TR
    RT --> CD
    RT --> SK[hyperraft-sink]
    RT --> OB[hyperraft-observability]
    CO --> API
    CD --> CO
    CD --> API
    ST --> CD
    ST --> CO
    ST --> API
    TR --> CD
    TR --> API
    SK --> CD
    SK --> API
```

## 3. 反向调用如何避免循环依赖

`EventSource` / `SinkCursorStore` 接口由 sink 声明，`RuntimeEventSource` / `RuntimeCursorStore` 在 runtime 实现，并通过 Runtime 的异步存储通道访问 storage。Sink 不为了扫描事件而 import StorageAgent。

`RuntimeThreadFactory` 只在服务端 Runtime 内拥有全部资源；装配时向 Sink/Archive 注入 JDK `Executor`、`ThreadFactory` 或已经启动的执行资源，不让 sink 反向 import runtime。SDK 独立进程使用 `ClientExecution` 集中创建其自身资源；它不是服务端 Runtime，也不会新建 ReadIndex 线程。

跨包需要 `public` 的内部类型，不因此成为受支持 SDK。`api`、明确的 SPI，以及业务必须构造的 `runtime.node.GroupRegistration` 注册值是外部契约；其余类型在发布说明中属于 internal。`GroupRegistration` 只暴露接入字段，不开放 NodeRuntime/Agent 可变状态。是否启用 JPMS 由真实构建配置决定，本轮不杜撰 `module-info.java`。

## 4. 公共值与内部投影

`AdmissionResult` 与 `LeaderHint` 放在 api.request，供SDK/Runtime使用；它们不依赖任何Agent实现。SnapshotManifest等物理schema放在Codec，Storage不反向被Codec依赖。管理MembershipView与传输TransportRoute均为边界投影，不是复制一份可写领域状态。每次新增参数类型必须沿本表检查其真实所属模块，不能只检查调用方方法名。
