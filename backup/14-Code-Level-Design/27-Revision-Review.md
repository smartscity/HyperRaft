# 2026-10-01 Runtime 输出增量复审入口

本页以已完成的 StateMachine 合并版为基线，**本轮仅收敛 Runtime 输出与 Sink 类型订阅**；此前 StateMachine、Snapshot 和 Command Sink 等已确认契约保持不变。仓库尚无生产 Java 源码和可执行测试。字段与算法以 owning 文档为准，本页记录增量变化和待复审选择。MVP0 的同一修订视图是 [可编辑类型树](../uml/12-MVP0-Core-Raft-Review-Tree.md) 与 [PlantUML 源](../uml/12-MVP0-Core-Raft.puml)。

## 此前 Snapshot API 变更（保留）

| 复审点 | 当前版本 |
|---|---|
| 业务方法 | `Snapshot capture()`；`void restore(Snapshot snapshot)`，无 Raft 位置参数或读写器参数；[StateMachine](../07-Data-Structures/application/16-StateMachine.md) |
| 业务值 | [Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md) 仅包含稳定业务状态，通过 `close()` 释放可能的 pin/off-heap 资源；不含 logIndex、term、appliedIndex、snapshotId 或 membership |
| Runtime 元数据 | [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md) 独立保存这些位置、身份及恢复配置；现有 SnapshotManifest 是持久化投影，v1 `appliedIndex == includedIndex`，不改 family ID |
| 捕获顺序 | StateAgent 固定 finalized appliedIndex → StateMachine.capture() → Runtime 绑定 SnapshotMetadata → SnapshotAgent/Codec 编码 → StorageAgent 原子发布 |
| 恢复顺序 | Storage 验证 artifact/manifest → Codec 解码业务 Snapshot → StateAgent 调用 `StateMachine.restore(snapshot)` → 关闭 Snapshot → 已提交后缀重放 → 就绪 |

旧捕获对象与位置/Reader/Writer 公共类型已从活动文档、图、类型目录和文件中清除；[Snapshot LLD](13-Snapshot-Install.md) 保留既有安装安全边界。

## 此前已确认的状态机结论

| 复审点 | 当前版本 |
|---|---|
| 唯一业务接入 | [StateMachine](../07-Data-Structures/application/16-StateMachine.md) `extends AutoCloseable`，内部持有状态，提供 `initialize / apply / query / capture / restore / close`；无公共泛型 S、state 参数或额外父接口 |
| 构造与输出 | [GroupRegistration](03-Public-API.md) 只保存 `Supplier<? extends StateMachine>`；业务使用 `AccountStateMachine::new`，无需输出对象注入 |
| 生命周期 | StateAgent 为每本地 Group 创建独立对象；NodeRuntime 激活前按身份拒绝重复对象；initialize → 可选有效快照 restore → 已提交后缀 replay → 就绪；失败 close 且不开放业务；选主不重建 |
| 快照与关闭 | `capture()` 只在 finalized applied position 返回稳定业务 [Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md)；Runtime 的 [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md) 单独保存 Raft 位置；SnapshotAgent/Codec/Storage 异步编码持久化；最后消费者完成后 StateAgent `Snapshot.close()`，再 `StateMachine.close()` |
| 阶段边界 | MVP0 仅激活 fresh initialize、Apply、close；完整首版 Query/ReadIndex、事件、快照与恢复契约仍保留 |

独立公共状态管理和工厂接口的文件已删除；`StateBinding` 只保存 StateAgent owner 内的引用和进度，不是第二套生命周期管理器。需要业务实现证明其内部状态的 capture/restore/close 语义，不能从任意对象自动推断。

## 命名迁移与权威位置

| 旧名/假设 | 现名/契约 | 责任与权威文件 |
|---|---|---|
| 旧发布参数及业务返回值 | `void apply(Command<?>)` | 业务确定性写行为；[StateMachine](../07-Data-Structures/application/16-StateMachine.md) |
| 缺少 query / 业务 `api.application.Response` | `Result<?> query(Query<?>)` | 只读业务结果；[Result](../07-Data-Structures/application/15-Result.md)、[StateMachine](../07-Data-Structures/application/16-StateMachine.md) |
| 旧独立工厂与状态管理接口 | 删除；`GroupRegistration` 保存完整 StateMachine 的 Supplier | 对象创建与生命周期分离；[装配](03-Public-API.md)、[StateAgent](11-State-Apply-Query.md) |
| `CommitPosition` / `CommandResult` | `LogPosition` | Commit + Apply 后的 SDK 写完成值，位置本身不是证明；[LogPosition](../07-Data-Structures/request/01-LogPosition.md) |
| `ExecutionOutcome` / `RequestFailure` | `RequestStatus` / `RequestException` | 失败确定性与 SDK 边界异常；[状态](../07-Data-Structures/request/02-RequestStatus.md)、[异常](../07-Data-Structures/request/03-RequestException.md) |
| `NOT_ADMITTED` / `CONFIRMED_REJECTED` | `NOT_ACCEPTED` / `REJECTED` | 仅本次尝试的准入/权威拒绝；[状态](../07-Data-Structures/request/02-RequestStatus.md) |
| `CommandPayload` / `LogEntryPayload` | `Bytes` | JDK-only 只读借用视图；[Bytes](../07-Data-Structures/data/01-Bytes.md)、[内存交接](10-Queue-Buffer-Ownership.md) |
| `entriesFrom` / `truncateFrom` | `entries` / `truncate` | 包含起点的有界读取、包含 index 的未提交后缀截断；[Log](../07-Data-Structures/consensus/10-Log.md) |
| `GroupMembershipConfig` | `Members` | 一份不可变 voter/learner 名单；[Members](../07-Data-Structures/consensus/15-Members.md) |
| 重复的 Group membership 字段 | 唯一 `GroupMembership` | 有效规则和配置日志位置；[Group](../07-Data-Structures/identity/08-Group.md)、[GroupMembership](../07-Data-Structures/consensus/14-GroupMembership.md) |
| `ElectionRound` | `Election` | electionId、phase、term 与去重票集；[选举设计](05-Election-Algorithm.md) |
| `AppendEntriesRequest/Response` | `Request<Replication>` / `Response<ReplicationResult>` | 共识体与通信 Header 分离；[复制体](../07-Data-Structures/consensus/17-Replication.md)、[结果体](../07-Data-Structures/consensus/18-ReplicationResult.md) |
| `VoteRequest/Response` | `Request<Vote>` / `Response<VoteResult>` | 请求与授票结果分体，正向回复等待 force；[投票体](../07-Data-Structures/consensus/19-Vote.md) |
| 旧发布占位与门面 | 删除 | 完整首版由 Runtime 自动形成输出；[装配](03-Public-API.md)、[Sink](18-Event-Sink-Replay.md) |

**本轮关联命名调整，供复审：**业务 `api.application.Response<R>` 明确改为 `api.application.Result<R>`，通信 `Request<T>` / `Response<T>` / `Header` 统一归 `api.message`。这是为消除同名异义而新增的收敛选择，并非声称用户此前已逐字批准；[Header](../07-Data-Structures/message/01-Header.md) 和 [Codec](17-Codec-Compression.md) 给出逻辑/物理边界。

**本轮关联归属调整，供复审：**`OperationId` 放在中立的 [api.identity](../07-Data-Structures/identity/10-OperationId.md)；控制面仍负责 mint/reconcile，Core 只把它当不透明操作关联值。Runtime 将管理 `MembershipChange` DTO 转为 `Members` 目标后调用 Core，避免 Core 依赖控制面包。

## 同步范围和阶段边界

- [公共 API](03-Public-API.md)、[Core 接口](04-Core-Interfaces.md)、[读屏障](08-ReadIndex-Batching.md)、[Apply/Query](11-State-Apply-Query.md)、[存储](12-Storage-WAL.md)、[快照](13-Snapshot-Install.md)、[SDK](15-Client-SDK.md)、[Codec](17-Codec-Compression.md) 与相关流程/时序图已联动；[类型目录](02-Type-Catalog.md)给出唯一 package 落点。
- MVP0 仍只激活 fresh 启动、固定三 voter 选举、多数派持久写及 Leader Apply。统一 StateMachine SPI 中保留 query/capture/restore 签名，完整首版的 ReadIndex、事件、快照与恢复设计没有被阶段图删掉。
- 现有 wire family/type ID 与持久记录语义不因 Java 命名迁移改变。公共 Header 的新增物理映射只设计为 message family 的 formatVersion=2；真正互操作需要未来 golden bytes 和旧版本策略验证。
- 当前无业务状态的通用快照实现证明；业务注册提供完整 StateMachine 的 Supplier，并由实现负责稳定捕获与恢复。恢复失败保持不可服务。

## 需要实现前冻结或验证的边界

1. Snapshot 安装已分配网络响应 type ID，但当前设计尚未完整冻结安装终态结果体的字段与旧 wire 映射；必须先定义 golden bytes/版本策略，不能由文件发布 ACK 冒充 State restore 成功。
2. 生产控制面的持久 `OperationStore` 具体部署与 HA 选择仍未决定；不影响核心 Raft 文档修订，但不能宣称生产控制面已可恢复。
3. Bytes 视图、Aeron 接收缓冲、Runtime lease 的复制预算和生命周期已成设计契约；零额外交接复制/稳态分配目标须由实现后的基准与故障测试验证。
4. 当前公共 `Command<?>` 只给出业务 payload 与幂等身份，Codec 设计含 typeId/schemaVersion 与冻结 registry，但多业务 payload 如何唯一选择已注册 codec 尚无可验证规则；在确定命令 schema 标识及持久化兼容策略前，不能实现或宣称通用 Command 编码互操作。GroupRegistration 的 Supplier 类型形状需以本次验证记录为准，这不等于任意 Command payload 已可安全编码。
5. Snapshot 业务具体类型必须在现有冻结 Codec/profile 中有唯一且向后兼容的编码绑定；当前仓库没有生产实现或 golden bytes。此处不新增公开工厂或第二套编解码接口，缺少绑定时恢复必须拒绝服务。

实际检查结果与未执行的源码验证见 [当前验证记录](25-Validation-Report.md)。

## 本轮 Runtime 输出复审

- 删除业务事件标记与发布门面文档；StateMachine 只处理 Command，`apply(Command<?>)` 签名不变。
- 首次成功应用的 Command 对应一条 Runtime 输出，类型/版本/内容来自冻结的 Command 编码，位置来自原始 Group/log index；`void` 只证明调用完成，不能表达业务接受或拒绝。
- `SinkConfiguration.commandTypes` 是版本化订阅集合，例如 MatchSink 订阅 `PLACE_ORDER` 和 `CANCEL_ORDER`。未订阅类型在 Runtime 确定性跳过并推进该 Sink 的连续游标，不进入其投递队列；可恢复源、批量、重试、重放与背压继续由 Sink Runtime 管理。
- [输出记录](../07-Data-Structures/event-delivery/33-EventEnvelope.md)、[StateAgent](11-State-Apply-Query.md)、[投递算法](18-Event-Sink-Replay.md)、[流程](../flows/08-Publish-Sink-Flow.md) 是本次可复审的权威入口。没有业务结果通道时，下游若依赖“业务已接受”而非“Apply 已完成”，需要单独批准新契约，本轮不会猜测。

## 本轮文件清单

以下仅列本轮实际编辑或删除的文件；其余工作树改动属于既有未提交内容。

### `docs/`

- [09-Raft-Protocol.md](../../docs/09-Raft-Protocol.md)
- [13-Delivery-Phases.md](../../docs/13-Delivery-Phases.md)
- [HyperRaft-分阶段实施与验收计划.md](../../docs/HyperRaft-分阶段实施与验收计划.md)

### `docs/05-System-Architecture/`

- [(done)00-Domain-Architecture.md](../05-System-Architecture/%28done%2900-Domain-Architecture.md)
- [(done)01-HyperRaft-Core-Domain-Model.md](../05-System-Architecture/%28done%2901-HyperRaft-Core-Domain-Model.md)
- [00-Domain-Architecture.md](../05-System-Architecture/00-Domain-Architecture.md)
- [01-Deployment-Data-Plane.md](../05-System-Architecture/01-Deployment-Data-Plane.md)
- [05-Protocols-Dependencies.md](../05-System-Architecture/05-Protocols-Dependencies.md)

### `docs/06-Class-Design/`

- [04-Sink-Classes.md](../06-Class-Design/04-Sink-Classes.md)

### `docs/07-Data-Structures/`

- [00-README.md](../07-Data-Structures/00-README.md)

### `docs/07-Data-Structures/application/`

- [00-README.md](../07-Data-Structures/application/00-README.md)
- [16-StateMachine.md](../07-Data-Structures/application/16-StateMachine.md)
- 旧业务事件标记接口文档（已删除）
- 旧业务发布接口文档（已删除）

### `docs/07-Data-Structures/event-delivery/`

- [00-README.md](../07-Data-Structures/event-delivery/00-README.md)
- [22-EventPosition.md](../07-Data-Structures/event-delivery/22-EventPosition.md)
- [23-SinkConfiguration.md](../07-Data-Structures/event-delivery/23-SinkConfiguration.md)
- [25-SinkDeliveryRecord.md](../07-Data-Structures/event-delivery/25-SinkDeliveryRecord.md)
- [33-EventEnvelope.md](../07-Data-Structures/event-delivery/33-EventEnvelope.md)

### `docs/07-Data-Structures/message/`

- [01-Header.md](../07-Data-Structures/message/01-Header.md)

### `docs/07-Data-Structures/snapshot/`

- [22-SnapshotMetadata.md](../07-Data-Structures/snapshot/22-SnapshotMetadata.md)

### `docs/08-thread-model/`

- [02-StateAgent.md](../08-thread-model/02-StateAgent.md)
- [05-RealTimeSinkAgent.md](../08-thread-model/05-RealTimeSinkAgent.md)
- [06-AsyncSinkAgent.md](../08-thread-model/06-AsyncSinkAgent.md)
- [10-Compression-Threading.md](../08-thread-model/10-Compression-Threading.md)

### `docs/14-Code-Level-Design/`

- [00-README.md](00-README.md)
- [01-Module-Package-Map.md](01-Module-Package-Map.md)
- [02-Type-Catalog.md](02-Type-Catalog.md)
- [03-Public-API.md](03-Public-API.md)
- [04-Core-Interfaces.md](04-Core-Interfaces.md)
- [06-Replication-Commit-Algorithm.md](06-Replication-Commit-Algorithm.md)
- [11-State-Apply-Query.md](11-State-Apply-Query.md)
- [17-Codec-Compression.md](17-Codec-Compression.md)
- [18-Event-Sink-Replay.md](18-Event-Sink-Replay.md)
- [21-Configuration-Assembly.md](21-Configuration-Assembly.md)
- [22-End-to-End-Code-Trace.md](22-End-to-End-Code-Trace.md)
- [23-Implementation-Order-Tests.md](23-Implementation-Order-Tests.md)
- [24-Design-Decisions-Source-Alignment.md](24-Design-Decisions-Source-Alignment.md)
- [25-Validation-Report.md](25-Validation-Report.md)
- [26-Supporting-Types.md](26-Supporting-Types.md)
- `27-Revision-Review.md`（本复审页）

### `docs/flows/`

- [00-README.md](../flows/00-README.md)
- [02-Write-Commit-Apply-Flow.md](../flows/02-Write-Commit-Apply-Flow.md)
- [04-Node-Startup-Flow.md](../flows/04-Node-Startup-Flow.md)
- [07-Recovery-Flow.md](../flows/07-Recovery-Flow.md)
- [08-Publish-Sink-Flow.md](../flows/08-Publish-Sink-Flow.md)

### `docs/uml/`

- [07-Recovery-Sequence.md](../uml/07-Recovery-Sequence.md)
- [10-Sink.md](../uml/10-Sink.md)
- [11-Sink-Runtime-Classes.md](../uml/11-Sink-Runtime-Classes.md)

