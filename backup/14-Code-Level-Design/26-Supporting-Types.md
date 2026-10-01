# 新增逻辑类型、状态与配置值

**用途：**解释仅在 LLD 出现的支撑类型。公开字段与签名的唯一权威定义分别见 [应用](../07-Data-Structures/application/00-README.md)、[请求结果](../07-Data-Structures/request/00-README.md)、[消息](../07-Data-Structures/message/00-README.md)、[Bytes](../07-Data-Structures/data/01-Bytes.md) 和 [共识](../07-Data-Structures/consensus/00-README.md)。物理前导头在 [17](17-Codec-Compression.md)。

## 1. 身份与公共结果

ClusterId/NodeId/GroupId/SinkId 的 `value` 冻结为String，1..128 UTF-8 bytes；不对大小写进行隐式归一。Node/GroupId在Cluster内唯一；重新创建同名Group必须产生新的不可混淆实例标识或禁止名称复用，首版选择**同Cluster不复用已使用GroupId**。展示名不是身份。日志index/term是non-negative long，普通日志从1开始，genesis index/term为0；eventSequence固定为0。

| 类型 | 字段/值 | 约束与使用 |
|---|---|---|
| IdempotencyKey | namespace:String, value:String | 受注册大小限制；同Group下标识相同业务写 |
| OperationId | [字段权威定义](../07-Data-Structures/identity/10-OperationId.md) | `api.identity` 中的持久控制操作身份；不是 transport requestId，Core 只作不透明关联 |
| LogPosition | [字段定义](../07-Data-Structures/request/01-LogPosition.md) | 正常写入完成值；无业务响应包装 |
| QueryResult | result:Result<?>, observedAppliedIndex:long, consistency:ReadConsistency | 仅当附加查询保证时保留；不返回 live State 引用 |
| ReadConsistency | LINEARIZABLE, STALE, BOUNDED_STALENESS | 第三个默认不启用，无证明返回UNSUPPORTED |
| RequestStatus | [三个值](../07-Data-Structures/request/02-RequestStatus.md) | 平台失败中的执行确定性；成功由正常结果表达 |
| RequestException | [字段与构造边界](../07-Data-Structures/request/03-RequestException.md) | `api.exception` 的 SDK 边界异常；不在 Core 热路径构造栈 |
| RequestOptions | timeout:Duration, retryPolicy:RetryPolicy | timeout正数且有上限，不另复制Command幂等键 |
| ReadOptions | timeout:Duration, retryPolicy:RetryPolicy | consistency只来自Query |
| ConnectOptions | timeout:Duration | noLeader可以返回有效logical handle |
| AdmissionResult | ACCEPTED, BUSY, INVALID, CLOSED | ACCEPTED≠业务成功 |
| RequestAttempt | logicalRequestId, attemptId, phase, remainingBudget, idempotencyIdentity | RequestPolicy输入 |
| RetryDecision | RETRY_ROUTE, RETRY_BACKOFF, DO_NOT_RETRY | 附remaining budget/下一次调度点 |
| RetryPolicy | maxAttempts, initialBackoff, maxBackoff | 有界；同key/同内容才能重试未知写 |
| ClientConfig | clusterId, bootstrap, codecRegistry, limits, executionProfile | client.config冷路径不可变配置 |
| ClientResponse | correlation, sessionGeneration, GroupId, result/failure | 网络回包已解码的SDK内部值 |
| PendingRequest | correlation, attempt, deadlineNanos, payloadLease, completionToken | RequestTracker有界状态 |

## 2. Core协议与决策

| 类型 | 字段 | 行为 |
|---|---|---|
| HardState | currentTerm:long, votedFor:NodeId? | term/vote同代次原子持久化 |
| DurableLogPosition | groupId, throughIndex, logGeneration, storageSequence | 只能由成功持久化事实产生 |
| Vote / VoteResult | [字段定义](../07-Data-Structures/consensus/19-Vote.md) | 通过 Request/Response 传输；正向投票受 term/vote force 门禁 |
| PreVote / PreVoteResult | proposedTerm, candidateId, lastLogIndex, lastLogTerm, electionId, phase / responderCurrentTerm, granted, electionId, phase | 不更新本地 term；Header.requestId 只关联单个 peer 请求 |
| TimeoutNow | term, targetNodeId, transferFence, transferId | 只触发合规选举，不任命Leader |
| Election | electionId, phase, currentOrProposedTerm, deadline, votes | ReplicaAgent owner-local 有界状态；MVP0 无 PreVote 但身份规则相同 |
| VoteSet | voter bitset + membershipGeneration | 去重，不依赖每消息Set分配 |
| ReplicationProgressView | voters的confirmed progress只读视图 | QuorumPolicy输入 |
| ReplicationExchange | requestId, peer, groupId, term, logGeneration, prevIndex, lastSentIndex, sessionGeneration | ACK 需匹配完整 pending 上下文；不能超出其匹配范围 |
| AppendDecision | disposition, responseTerm, firstConflictIndex, firstChangedIndex, lastAcceptedIndex, matchedThrough, requiresHardState, requiresLogDurability | caller-owned重用输出，不存物理handle |
| VoteDecision | granted, responseTerm, hardStateUpdate?, mustPersist | positive reply受durability gate |
| PreVoteDecision | granted, responderCurrentTerm, proposedTerm, electionId | 无durable更新 |
| ElectionDecision | phaseTransition, targetTerm, hardStateUpdate?, electionId | 不装任意业务Action |
| MembershipTransition | operationId, baseIndex, targetConfig, jointIndex?, finalIndex?, phase | 只保存一个目标和过程，不重复维护mutable voter lists |
| MembershipChangeStatus | ACCEPTED, STALE_VERSION, IN_PROGRESS, INVALID_TARGET, REJECTED | 终结另经operation result |
| TransferStatus | PREPARING, CATCHING_UP, TRIGGERED, CONFIRMED, TIMED_OUT, INVALIDATED | owner-local过程 |
| LogEntryBatch | firstIndex, count, indexed read-only entries | 语义borrowed view；Runtime负责lease |
| Bytes | [中立只读视图](../07-Data-Structures/data/01-Bytes.md) | `api.data`；Core 不解码业务 schema；配置条目另有验证后的逻辑投影 |

**EntryKind：**稳定编号与含义只在 [Raft Protocol](../../docs/09-Raft-Protocol.md) 维护。profile/idempotency 数据在对应 Command/Group metadata schema，不凭空添加 GROUP_SEAL 或业务 Timer 协议；编码禁止使用 enum.ordinal。

## 3. Read与跨Agent记录

| 类型 | 字段 | 终结/所有权 |
|---|---|---|
| QueryRequest | requestId, GroupId, Query<?>, deadlineNanos, completionToken | 本地deadline，不传远端nanoTime |
| ReadBarrier | barrierId, groupId, term, membershipGeneration, leadershipEpoch, readIndex, voteBitmap, sealedRequestRange | ReplicaAgent-only |
| ReadProbe | groupId, barrierId, term, membershipGeneration, leadershipEpoch | core.replication 逻辑请求体；fresh barrier 的一次 Peer 确认，不是普通 Replication 心跳 |
| ReadConfirmation | groupId, barrierId, requestedTerm, membershipGeneration, leadershipEpoch, responderCurrentTerm, acknowledged | core.replication 逻辑结果体；context 必须匹配 sealed batch |
| PendingRead | requestId, GroupId, Query handle, barrier refs, deadline, completionToken | 转交StateAgent后由它释放使用权 |
| ReadEpoch | GroupId, term, membershipGeneration, leadershipEpoch, valid | 发布只读失效快照 |
| QueryCompletion | requestId, epoch, observedAppliedIndex, resultHandle/error, completionToken | 独立 owned Result；不是通信 Response |
| CreditReservation | ownerBudget, count, generation, released | 一次性回收，不代表ring slot |
| CompletionToken | ownerId, slot, generation, operationId, terminalFlag | 结果竞争winner与物理资源释放分离 |
| EventFinalizeWork | groupId, logIndex, executionProfileId, outputHandle, outputCount (0 or 1), operationSequence, generation, returnToken | State→Storage，保留原 Command 派生输出字节直到finalize完成 |
| EventFinalizeCompletion | groupId, finalizedIndex, operationSequence, generation, result, returnToken | Storage→State，恰好一次 |
| HardStateWork | groupId, HardState, operationSequence, generation, returnToken | 复用受管storage budget |
| SnapshotInstallWork | installId, groupId, verifiedArtifactHandle, boundary, generation, returnToken | 安装fence之后执行；handle 指持久化 artifact，不是业务 Snapshot |

既有 DurabilityWork/Completion、StateWork/Progress 字段文件仍定义主体。本轮要求它们都关联 operationSequence/generation/returnToken；若采用压缩的 slot token，必须能唯一恢复这三个事实。StateProgress 可合并 applied 高水位，但不可丢 request-specific 的原始 LogPosition 或失败状态；没有 apply Response 字段。

## 4. Snapshot、恢复与物理存储

| 类型 | 字段/方法 | 所属 |
|---|---|---|
| Snapshot | 仅业务状态、close()；不含 Raft 字段 | api.snapshot，唯一签名见 [Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md) |
| SnapshotMetadata | 字段由 [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md) 唯一定义 | runtime.snapshot；不进入业务 Snapshot |
| SnapshotException | code, diagnosticId, cause；非受检异常 | snapshot冷/错误路径 |
| SnapshotManifest | snapshotId, includedIndex/includedTerm, membership, executionProfileId, eventProfileId, dedupSection, chunkDescriptors, checksum, version | codec.storage，Runtime metadata 的持久化投影；v1 的 appliedIndex = includedIndex，不新增物理字段或更改 family ID |
| SnapshotChunk | installId, offset, encodedLength, decodedLength, checksum, owned bytes | codec.raft，Transport/Storage消费 |
| SnapshotChunks | bounded chunk source + ownership | Storage stage参数 |
| InstallSnapshotRequest | term, leaderId, installId, boundary index/term, total encoded bytes, manifest digest | core.replication；只含逻辑值，不含codec/storage manifest类 |
| InstallId | sender incarnation + monotonic sequence | 旧安装completion不得复用 |
| InstallAdmission / ChunkReceipt | ACCEPTED, DUPLICATE, STALE, INVALID, BUSY | DUPLICATE内容必须相同 |
| VerifiedSnapshot | manifest + verified owned artifact reference | 尚未成为published anchor |
| SnapshotWriteReceipt | candidateId, manifest, storageGeneration, durable flag | publish前输入 |
| PublishedSnapshot | manifest + publishedAnchorGeneration | 可用于恢复的artifact |
| CommitCheckpoint | groupId, committedIndex, termAtIndex, logGeneration, storageSequence, generation, checksum | 本地恢复证据 |
| RecoveryImage | hardState, verified snapshot?, valid WAL range, safeCommitBoundary, config history, event profile, checks | 由Storage恢复输出 |
| AppendReceipt / ReadReceipt | groupId, operationSequence, covered range, status | 物理完成，不自动等于共识提交 |
| StorageReadTarget | bounded destination lease and capacity | Storage IO内部 |
| EncodedEntryBatch | range + versioned encoded payload lease | codec/storage，非Core字段 |

## 5. Sink与控制接口类型

| 类型 | 字段 | 使用 |
|---|---|---|
| EventPage | events, scannedThroughLogIndex, hasMore, retainedFrom | 能表达零事件日志区间 |
| DeliveryOwnership | sourceClusterId, groupId, leadershipEpoch, registrationVersion | 本地fencing，不是任意下游的全局锁 |
| DeliveryResult | ACKNOWLEDGED / RETRYABLE / UNKNOWN / PERMANENT_FAILURE + stable code | adapter返回 |
| CheckpointResult | cursor, generation, persisted / rejected / failed | Cursor写入完成 |
| DeliveryAttempt | attemptId, ownership, position, payloadLease, completionToken, status | 内部in-flight |
| MembershipChange | ADD_LEARNER / PROMOTE_LEARNER / ADD_VOTER / REMOVE_MEMBER + target NodeId | API输入，不携带可变Core对象 |
| MembershipView | configurationIndex, committedObservation, stable/joint member DTO, observedTerm | 只读API投影，不是第二个配置authority |
| ControlCredentials | credential reference / provider，不记录明文secret | client.control |
| ControlOperationResult | operationId, status, authoritative observation?, outcome | SDK管理结果 |
| GroupInspection | groupId, node/replica readonly views, observed progress/readiness | 管理查询 |
| OperationRequest | operationId/idempotencyKey, principal scope, target, normalized change, expectedIndex, digest | 幂等注册 |
| OperationRecord | request, revision, status, result/observations, audit timestamps | OperationStore单条不可变版本 |
| Principal / Permission | authenticated identity / scoped operation identifier | control.security，不进入Core |

## 6. 其他边界类型

| 类型 | 含义与位置 |
|---|---|
| GroupDirectory | client.routing：groupId、观察版本、节点endpoint目录与leaderHint；只读，不授权投票 |
| LeaderHint | api.request 的只读Leader提示，API异常和SDK路由共享；不是投票authority |
| RouteResolution / ClientRoute | client.routing 的已验证Group路由；翻译后才交给Transport |
| TransportRoute / TransportRouteStatus | transport 的 endpoint/sessionGeneration/channel 与 READY/CONNECTING/UNAVAILABLE；不依赖client |
| EncodedFrame / FrameHeader | codec.frame有界物理视图/头 |
| SendStatus | 16中列出的transport结果 |
| PeerFrameConsumer / ClientFrameConsumer | 在poll owner运行的同步借用frame回调 |
| EncodingOutput / DecodingInput | codec的有界物理读写视图，携带remaining和overflow检查 |
| CompressionType | NONE=0, LZ4=1, GZIP=2(reserved/unimplemented) |
| ExecutionProfile / EventProfile | 稳定profileId、Command schema及 Runtime 输出编码版本、应用构建/兼容标识；Group持久化；无业务事件映射 |
| AgentIdentity / AgentKind | runtime资源身份；不作为业务类型 |
| NodeReadiness / ReplicaReadiness | 分离node-local、protocol-active、state-ready、leader-serving观察 |
| ShutdownOptions / ShutdownResult / ShutdownStatus | mode、deadline、逐Group状态和未确认请求摘要 |
| DrainObservation | groupId、观察Leader、transfer结果和剩余安全边界 |
| NodeConfig / GroupRegistration | 21中 GroupId 配置映射与完整 StateMachine 的 Supplier 绑定 |
| ConsensusParameters / StorageProfile / CodecLimits | 分别属于core/storage/codec的冻结配置 |
| MetricId / MetricOwner / MetricSnapshot / MetricSnapshotSource | observability 内部预注册枚举、ownerType/ownerName 的无Runtime依赖标识、稳定快照和读取端口 |
| ExporterConfig / DiagnosticSnapshot / HealthAssessment | 有界导出配置、诊断只读值、服务能力评估 |
| ExecutorProfile / RuntimeExecutionRegistry | 复用08-thread-model现有定义，不新增另一套线程配置 |

## 7. 新增初始上限（仅本轮新增类型）

既有线程/ring/read batch大小仍以08目录为准。以下避免新接口留下无限制空间；均为**待压测的起始值**，不是生产推荐。

| 配置 | 初始值 | 范围 |
|---|---:|---|
| SDK in-flight / completion total | 1024 | 每ClientExecution，共享，不按Group复制 |
| SDK completion threads | 1 | 每ClientExecution，集中创建 |
| SDK I/O owner threads | 1 | 每ClientExecution |
| maximum client encoded frame | 1 MiB | 单请求，另受具体payload limits限制 |
| maximum peer encoded frame | 4 MiB | 包括批量复制，受Aeron大小验证 |
| maximum decoded payload | 4 MiB | 超过即拒绝，不先申请内存 |
| snapshot chunk encoded/decoded limit | 1 MiB / 4 MiB | 每chunk |
| default capture/restore memory budget | 64 MiB | 每节点snapshot in-flight总量；大状态明确扩展 |
| maximum automatic outputs per newly applied Command | 1 | 协议/重复日志产生0条，新命令成功Apply产生1条 |
| encoded Runtime output bytes per Command | 256 KiB | Apply前须有可兑现资源预算 |
| owned buffer arena initial cap | 64 MiB | 每Runtime节点总池初始cap，按拓扑/业务压测调整 |

有限arena意味着即使ring还有槽位，也可能先因payload credit不足而BUSY。预留空间/对应completion必须一起核算。未列出的值由明确的必填configuration提供，不得默认无界。

## 8. 来源与零分配约束

本文件说明逻辑字段，不要求把每条热消息都物化为不可变record。caller-owned decision、batch view、progress snapshot 可以复用，但必须在下一次写入前由接收方完成复制/所有权转移。不存在字段定义的任意Context/Action不属于本设计。Codec/message ID表唯一来源为 [17](17-Codec-Compression.md)，现有领域数据字段唯一来源仍为07。
