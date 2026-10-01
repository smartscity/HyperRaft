# HyperRaft — Complete Domain Architecture

> 建议作为 `05-System-Architecture/00-Domain-Architecture.md`。本文定义部署与领域全景；模块依赖、线程所有权和协议字段分别由现有专门文档维护。图中标注“建议/可选”的部分不代表已实现。

## 1. 完整领域架构（逻辑与部署关系）

```mermaid
flowchart TB
  subgraph UP["① 上游：使用者 / 入口"]
    DASH["Dashboard"]
    CLI["HyperRaft CLI"]
    AUTO["自动化 / 运维平台"]
    GW["业务网关 / Trading API"]
    JOB["业务 Worker / Job"]
  end

  subgraph CTRL["② 控制面：hyperraft-control（独立部署）"]
    ADMIN["Admin API · HTTPS REST"]
    IAM["认证 / RBAC / 审计"]
    OPS["Operation Manager · 幂等 / 状态 / 超时"]
    MGMT["Cluster / Node / Group 管理"]
    PLAN["Membership / Leadership / Placement / Drain / Release"]
    DIAG["诊断 / Snapshot 管理 / 路由展示"]
    CSDK["嵌入式 hyperraft-client · Control API"]
    ADMIN --> IAM --> OPS
    OPS --> MGMT & PLAN & DIAG
    MGMT & PLAN & DIAG --> CSDK
  end

  subgraph BUSINESS["③ 业务接入：嵌入式 Client SDK（库，非服务）"]
    BSDK["hyperraft-client · open / connect / submit / query"]
    ROUTE["Group Directory / Leader Route / Refresh"]
    POLICY["Timeout / Backpressure / Retry / Request ID"]
    BSDK --> ROUTE --> POLICY
  end

  subgraph CLUSTER["④ 核心：HyperRaft Cluster（逻辑边界）"]
    DISC["NodeDiscovery · NodeId → Endpoint（默认静态）"]
    CONF["GroupMembership · Stable/Joint 规则 · Members 投票名单"]
    subgraph NODES["物理 Node 层：每个 Node 可托管多个 Group Replica"]
      N1["Node A · NodeRuntime / Transport"]
      N2["Node B · NodeRuntime / Transport"]
      N3["Node C · NodeRuntime / Transport"]
    end
    subgraph GROUP["Group G：独立共识与数据边界（GroupId）"]
      R1["Replica A · Leader"]
      R2["Replica B · Follower"]
      R3["Replica C · Follower"]
      LEARN["Replica D · Learner · 非投票（可选）"]
      R1 <-->|"Aeron UDP · Raft Peer Protocol / Replication"| R2
      R1 <-->|"Aeron UDP · Raft Peer Protocol / Replication"| R3
      R2 <-.->|"Aeron UDP · Raft Peer / Election"| R3
      R1 -->|"Aeron UDP · Log replication"| LEARN
    end
    subgraph ENGINE["单个 Replica 内部执行域（每个 Replica 一套逻辑状态）"]
      INGRESS["Client / Peer Ingress · codec / frame validation"]
      REPL["ReplicaAgent · ConsensusEngine · Term / Vote / Election / Leader Transfer"]
      LOG["Log · LogEntry / Configuration Entry"]
      DUR["DurabilityGate · StorageAgent · WAL / fsync"]
      COMMIT["CommitIndex / quorum gate"]
      APPLY["StateAgent · deterministic StateMachine.apply"]
      STATE["Application State · StateMachine / Query"]
      SNAP["SnapshotAgent · capture / install"]
      REC["Recovery · metadata check / snapshot restore / WAL replay / catch-up"]
      INGRESS --> REPL --> LOG --> DUR --> COMMIT --> APPLY --> STATE
      STATE --> SNAP
      REC -.->|"恢复后启动"| REPL
      SNAP -.-> REC
    end
    N1 -.->|"托管"| R1
    N2 -.->|"托管"| R2
    N3 -.->|"托管"| R3
    CONF -.-> GROUP
    DISC -.-> NODES
    R1 -.->|"Leader 的本地执行示意"| INGRESS
  end

  subgraph DELIVERY["⑤ 下游交付：已提交事件，不参与源 Group quorum"]
    EVT["Recoverable EventEnvelope · EventPosition"]
    RTQ["Realtime queue / cursor / replay"]
    RTAG["RealTimeSinkAgent · runtime"]
    RSPI["RealTimeSink SPI · 业务 MatchPushSink"]
    MATCHSDK["hyperraft-client · Matching Group"]
    MATCH["独立 Matching Cluster · 独立 Raft Group"]
    LR["Learner · replay / publish（可选部署）"]
    AQ["Async queue / cursor / replay"]
    ATAG["AsyncSinkAgent · runtime"]
    KAD["Kafka Sink Adapter"]
    KAFKA["Kafka Broker"]
    CONSUMER["风控 / 清算 / WebSocket / Warehouse"]
    EVT --> RTQ --> RTAG --> RSPI --> MATCHSDK -->|"Aeron UDP · Client Protocol"| MATCH
    EVT --> LR --> AQ --> ATAG --> KAD -->|"Kafka Producer Protocol"| KAFKA --> CONSUMER
  end

  subgraph FOUNDATION["⑥ 横向基础能力（不进入纯 Raft 算法）"]
    CODEC["Codec · Wire/Storage version · LZ4（其他预留）"]
    TRANS["Transport · Aeron UDP / Sessions / Framing / Flow Control"]
    BUF["OwnedBuffer / Zero-copy ownership / Queue handoff"]
    OBS["Observability · Metrics / Trace correlation / Logs / Diagnostic / Health"]
    SAFE["安全 · identity / authorization boundary / audit"]
    CONFIG["Configuration / Feature gates / Compatibility"]
    CLOCK["Time / Retry budgets / ID / lifecycle"]
  end

  subgraph STORAGE["⑦ 存储与外部基础设施"]
    FS["本地文件系统 · WAL / metadata / local snapshot · fsync"]
    OBJ["S3-compatible Object Storage · snapshot / archive（启用时）"]
    PROM["Prometheus · HTTP scrape"]
    GRAF["Grafana / Alertmanager"]
    REG["静态 bootstrap / 可选注册中心"]
  end

  DASH & CLI & AUTO -->|"HTTPS / REST"| ADMIN
  GW & JOB -->|"进程内 Java API"| BSDK
  POLICY -->|"Aeron UDP · Client Protocol"| INGRESS
  CSDK -->|"Aeron UDP · Authorized Client Control Protocol"| INGRESS
  COMMIT -->|"提交后确定性事件 / 内部 handoff"| EVT
  DUR -->|"文件 I/O / fsync"| FS
  SNAP -->|"snapshot local I/O"| FS
  SNAP -.->|"S3-compatible API · adapter"| OBJ
  REC -.->|"local files / optional S3"| FS
  REC -.-> OBJ
  OBS -->|"HTTP · /metrics"| PROM --> GRAF
  DISC -.->|"SPI（可选）"| REG
  CODEC -.-> INGRESS
  TRANS -.-> INGRESS
  BUF -.-> REPL
  OBS -.-> REPL
  CONFIG -.-> NODES
  SAFE -.-> IAM
```

**图示解释**：`GROUP` 展示一个逻辑 Group 横跨多个 Node；`ENGINE` 是**单个 Replica 内部的逻辑组件展开图**，并非另一个共享服务，也不是 Group 中只有 Leader 运行状态机。每个 Replica 都有自己的持久化与 StateMachine。实际 Leader 分布可以跨 Group 均衡，不能默认都落在 Node A。

## 2. 核心领域关系（规范图）

```mermaid
classDiagram
  class Cluster { +ClusterId }
  class Node { +NodeId +Endpoint +NodeRuntime }
  class Group { +GroupId +GroupName +GroupMembership }
  class Replica { +GroupId +NodeId +Role +Term +CommitIndex +AppliedIndex }
  class GroupMembership { +configuration +configurationLogIndex }
  class Members { +Voters +Learners }
  class ConsensusEngine { +elect() +replicate() +commit() }
  class StateMachine { +initialize() void +apply(Command) void +query(Query) Result +capture() Snapshot +restore(Snapshot) void +close() void }
  class Snapshot { +close() void }
  class SnapshotMetadata { +snapshotId +logIndex +term +appliedIndex }
  class StorageAgent { +append() +recover() }
  class SnapshotAgent { +capture() +install() }
  class SinkRuntime { +deliver() +replay() }
  Cluster "1" o-- "1..*" Node : runtime membership / deployment
  Cluster "1" o-- "1..*" Group : logical groups
  Group "1" *-- "1" GroupMembership
  GroupMembership --> Members : Stable or both Joint sides
  Group "1" o-- "1..*" Replica : same GroupId
  Node "1" o-- "0..*" Replica : hosts
  Replica "1" *-- "1" ConsensusEngine
  StateAgent "1" o-- "0..*" StateMachine : owns Group-local lifecycle
  StateMachine --> Snapshot : business capture / restore
  StateAgent --> SnapshotMetadata : binds Raft boundary separately
  Replica "1" *-- "1" StorageAgent
  Replica "1" o-- "1" SnapshotAgent
  StateAgent ..> SinkRuntime : derive output from applied Command and notify after finalization
```

实体与边界：`Cluster` 是管理/部署边界；`Node` 是物理进程；`Group` 是独立一致性域；`Replica=(GroupId,NodeId)` 是两者交叉点，角色属于 Replica 而非 Node。一个 Node 可以同时持有不同 Group 的 Leader 和 Follower。

## 3. 协议矩阵（显式区分当前设计与待决）

| 发起方 → 接收方 | 接口 / 协议 | 载荷 / 语义 | 说明 |
|---|---|---|---|
| Dashboard / CLI / 自动化 → Admin API | HTTPS / REST | 管理请求、查询、OperationId | 当前设计 |
| Admin API → Control Service / Client SDK | 进程内 Java API | 鉴权上下文、管理命令 | 当前设计；权限由服务端最终验证 |
| 业务 Gateway / Worker → Client SDK | 进程内 Java API | `open / connect / submit / query` | SDK API 优化建议；并非确认已实现 |
| Client SDK → Node | Aeron UDP / HyperRaft Client Protocol | Command、Query、route refresh、request id | 当前设计；重试必须满足幂等语义 |
| Control SDK → Node | Aeron UDP / 授权控制请求 | Leadership、Membership、Snapshot 等 | 当前设计；不能凭 SDK 类型授权 |
| Node ↔ Node | Aeron UDP / Raft Peer Protocol | PreVote / Vote / Replication 等 | 当前设计；详细字段由 Raft Protocol 定义 |
| Leader → Learner | Aeron UDP / Log Replication | 复制记录和进度 | 当前设计，Learner 不参与多数派 |
| Commit/Apply → Sink Runtime | 进程内事件移交（非网络协议） | 已应用 Command 派生输出、EventPosition、Cursor | 严禁在 apply 中同步依赖下游可用性 |
| RealTimeSink SPI → Matching SDK → Matching Cluster | Java SPI + Aeron UDP Client Protocol | 新 Matching Command | 独立 Group / 独立共识；下游持久化去重 |
| AsyncSinkAdapter → Kafka | Kafka Producer Protocol | 事件、稳定键 / Cursor | Kafka adapter 可选依赖；交付语义见 Sink 设计 |
| StorageAgent → 本地文件系统 | 文件 I/O + fsync | WAL、元数据、快照 | 本地正确性依赖持久化协议 |
| Archive / Snapshot adapter → Object Storage | S3-compatible API（启用时） | snapshot / archived log | S3 不是正常 Raft 提交的同步多数派存储 |
| Prometheus → Metrics Endpoint | HTTP / Prometheus exposition | metrics | 当前设计；生产部署建议认证与网络隔离 |
| NodeDiscovery → registry | Discovery SPI / 具体适配器协议 | NodeId → Endpoint | 默认静态；注册中心协议不应写死 |

协议安全细节（Aeron 网络身份认证、加密/隔离、客户端发现握手）目前文档未充分锁定，**标记为待决**，不要直接在总图承诺 TLS-over-Aeron 等未选技术。

## 4. 核心执行路径（独立于线程实现）

1. **业务写**：`Gateway → SDK → route Leader → Leader Replica → WAL durable gate → quorum commit → deterministic void apply → LogPosition`；Follower 复制自己的 WAL，不是只有 Leader 执行 StateMachine。
2. **业务读**：`SDK → Group route → Read policy / read barrier → replica State`。线性一致性读、Follower 读必须明确隔离条件，不能默认本地读取都线性一致。
3. **主动切主**：`Control Plane → Preflight/target selection → Leadership Transfer → 标准 Raft Election → route refresh`，管理员选择候选目标但不能直接指定结果。
4. **异常恢复**：`verify metadata/WAL → choose verified snapshot → restore → committed replay → rejoin/catch-up → readiness gate`；无可靠恢复证明时隔离。
5. **事件发布**：`committed Command → Apply → Runtime output → cursor/replay → sink runtime → business SPI / Kafka adapter`；不阻塞源 Group 提交，不承诺跨 Group 原子事务。

## 5. 层次责任与不得混淆的边界

| 层 | 包含 | 不包含 |
|---|---|---|
| 入口层 | Gateway、Worker、Dashboard、CLI、自动化 | 共识实现 |
| SDK / 接入层 | Java API、Discovery、Group routing、retry/timeout、transport client | 应用状态机、管理员权限本身 |
| 控制面 | RBAC、Operation 状态、Group/Node 管理、Placement、Drain、Release、Diagnostics | Raft 安全投票逻辑 |
| 共识领域层 | Cluster、Node、Group、Replica、Members、ConsensusEngine、Log/Commit | Kafka/S3/Spring 实现依赖 |
| 运行时执行层 | ReplicaAgent、StateAgent、StorageAgent、SnapshotAgent、queues/durability gate | 业务专属 Sink 实现 |
| 应用状态层 | Deterministic StateMachine、私有 State、Query、业务 Snapshot | 外部不可重放副作用 |
| 发布层 | Sink SPI、RealTime/Async Runtime、Cursor/Replay、Kafka Adapter | 源 Group 状态修改、跨 Group 原子承诺 |
| 基础设施 | Aeron Transport、Codec/LZ4、Buffer ownership、Observability、Security、Configuration | 控制面的具体业务操作 |
| 存储 | 本地 WAL/元数据/快照、可选 S3 归档/恢复 | 用 S3 代替本地 WAL fsync 或 quorum |

## 6. 与现有设计文档的分工

- 本文是 **领域关系与系统交互地图**，不负责定义唯一的数据字段或执行时序。
- `04-Domain-Model.md`：领域实体及不可变约束的 Source of Truth。
- `05-System-Architecture/01-Deployment-Data-Plane.md`：部署样例与实际物理布置。
- `05-System-Architecture/02-Client-Architecture.md`：Client SDK 能力、路由与 API。
- `05-System-Architecture/03-Control-Plane-Boundary.md` + `control-plane/`：控制面职责与操作策略。
- `05-System-Architecture/04-Module-Architecture.md`：Gradle 模块与静态依赖（只有一个 `hyperraft-sink`）。
- `05-System-Architecture/05-Protocols-Dependencies.md`：通信协议唯一事实来源；修改协议时先改这里。
- `thread-model/`、`flows/` 和 `uml/`：分别负责线程所有权、端到端业务流程和详细类图/时序。

### 本次识别的建议与待确认项

1. SDK 的 `open/connect` 与 `GroupSession` 是合理的对外 API 设计方向，需同步修改 Client Architecture。
2. RealTimeSink **业务实现 SPI**（例如 `MatchPushSink`），`RealTimeSinkAgent` 必须由框架管理。
3. 发布拓扑：原文实时 Sink 位于 Leader 路径、异步 Sink 可由 Learner 承担；需明确重放交接、Leader 切换后的 cursor ownership / fencing，再承诺实际交付级别。
4. Control Plane 的 placement 建议是目标规划；Group membership 最终仍以 Raft 提交配置为准。
5. 若将 Kafka Adapter 拆为 `hyperraft-sink-kafka`，须经模块设计修订；本图维持当前单 `hyperraft-sink` 模块。

## Normative ownership and consistency notes

- This diagram is a deployment/domain overview, **not** an executable sequence; nodes host replicas, while each Group separately owns membership, term, log, and election. Node discovery never votes or changes Group membership.
- Control Plane authorization is enforced at the server boundary as well as the Admin API; the SDK alone conveys no permission.
- `open()` initializes client resources; `connect(groupId)` obtains a logical Group handle, not a TCP connection. A connect handle may survive leader changes.
- After StateMachine Apply completes, Runtime derives an output from the frozen Command type/content and original Group/log position. `EventEnvelope` is the recoverable delivery unit and its `EventPosition` is assigned by Runtime; Sink subscription filters by Command type.
- Real-time `MatchPushSink` runs outside apply and submits a new, idempotent command to an **independent** Matching Group. Async Kafka delivery uses its own cursor/retry domain; no cross-Group transaction is implied.
- Snapshot/Object Storage uses an S3-compatible adapter; local WAL/Snapshot use filesystem. Prometheus scrapes HTTP. Detailed protocol field schemas live in Raft protocol and codec docs.


**Data-structure ownership:** consult `../07-Data-Structures/00-README.md` for physically grouped authoritative definitions; no parallel field schemas belong in domain diagrams. ReadIndex Batching is required in v1 (`../flows/03-Read-Flow.md`).
