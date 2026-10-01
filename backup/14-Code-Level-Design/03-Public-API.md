# Public API 与业务执行 SPI

**权威边界：**业务签名见 [StateMachine](../07-Data-Structures/application/16-StateMachine.md)、[Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md)、[Result](../07-Data-Structures/application/15-Result.md)；消息信封见 [api.message](../07-Data-Structures/message/00-README.md)；写入位置及失败见 [api.request](../07-Data-Structures/request/00-README.md)。本文件规定 SDK/Runtime 装配和完成契约，不另造字段定义。SDK facade 属于 `hyperraft-client`。

## 1. 业务契约

```java
public interface StateMachine extends AutoCloseable {
    void initialize();
    void apply(Command<?> command);
    Result<?> query(Query<?> query);
    Snapshot capture();
    void restore(Snapshot snapshot);
    @Override void close();
}
```

业务提供完整 StateMachine 的构造方式；每份本地 Group/Replica 持有一个独立实例及其私有状态。`apply` 无返回值，业务预期分支只写入确定性状态；需要即时业务观察时另做 query。`Result<R>(code, payload)` 只用于 query，不是通信 `Response<T>(header, body)`。查询结果在交给异步 SDK 前转换为调用方有效的 owned value。MVP0 使用同一 SPI，但仅激活 fresh `initialize`、`apply` 与 `close`。

`Command` 的 IdempotencyKey 可空；无键写入在结果 UNKNOWN 后不自动重放。有键命令的 canonical digest 不含 Header、trace、IP、接收时间等非确定性元数据。业务未处理异常使 Group 进入 APPLY_FAILED，不通用回滚可变对象，不跳过失败日志。

## 2. Group 装配与 Runtime 输出

每个本地 Group 直接注册完整状态机的创建方式，不增加事件注入或映射契约：

```java
public record GroupRegistration(
    java.util.function.Supplier<? extends StateMachine> stateMachineFactory,
    ApplicationCodec<?> applicationCodec) { }

Supplier<? extends StateMachine> factory = AccountStateMachine::new;
GroupRegistration registration = new GroupRegistration(factory, codec);
// StateAgent: StateMachine machine = registration.stateMachineFactory().get();
// StateAgent: machine.initialize(); restore verified snapshot if present; replay committed suffix;
// StateAgent: mark state ready only after recovery; on failure or shutdown call machine.close().
```

`AccountStateMachine` 由业务仓库提供。`GroupRegistration` 保存 Supplier，`StateAgent` 为每个本地 Group 调用一次 `get()`，再调用 `initialize()`。NodeRuntime 在激活任何 Group 前按对象**身份**核对本节点所有注册返回值，重复实例拒绝装配；业务也不得让不同实例引用同一可变业务状态。选主或每次 Apply 不重新创建。StateMachine 内部负责状态、capture/restore/close，框架不从任意对象推断可序列化或 COW。`Command<?>` 的具体 typeId/schemaVersion 如何在不同业务 payload 与已冻结 `ApplicationCodecRegistry` 之间唯一绑定仍须在首个编码实现前冻结并提供 golden bytes，不能凭 `ApplicationCodec<?>` 对任意 Object 编码。

StateAgent 在已提交 COMMAND 的 `apply` 正常返回后，按已冻结的 Command 类型、内容、Group 和日志位置形成内部输出并交给异步 finalization。`void` 不提供业务接受/拒绝结果；此处处理结果仅表示调用正常完成。业务无需发布事件、注入输出对象或注册输出映射。Sink、Kafka、网络均不在 `apply` 路径；MVP0 仍不激活 Sink。

需要下游输出的业务只实现 [EventSink SPI](18-Event-Sink-Replay.md)：`commandTypes()` 声明订阅的 Command 类型，`deliver(EventEnvelope)` 接收 Runtime 形成的只读记录。Runtime 将声明冻结到版本化 SinkConfiguration 后执行筛选、顺序、批量、重试、Cursor、Replay 和背压；状态机没有 Sink 依赖。

## 3. SDK facade 与完成语义

```java
public final class HyperRaftClient implements AutoCloseable {
    public static HyperRaftClient open(ClientConfig config);
    public HyperRaftGroup connect(GroupId groupId);
    public CompletionStage<HyperRaftGroup> connectAsync(GroupId groupId, ConnectOptions options);
    public ClientControl control(ControlCredentials credentials);
    public CompletionStage<Void> closeAsync(Duration timeout);
    @Override public void close();
}
public final class HyperRaftGroup {
    public GroupId groupId();
    public CompletionStage<LogPosition> submit(Command<?> command, RequestOptions options);
    public CompletionStage<QueryResult> query(Query<?> query, ReadOptions options);
}
```

| 方法 | 成功 | 失败/所有权 |
|---|---|---|
| `open` | SDK 本地有限资源已初始化；不启动服务器 | 校验失败逆序释放 |
| `connectAsync` | Group 存在性及初始路由已解析；Leader 可暂缺 | 未知 Group/超时显式失败 |
| `connect` | 调用者线程中的限时便利包装 | 不在 Agent/SDK I/O owner 阻塞 |
| `submit` | 对应命令已 Commit，且 StateAgent 已 Apply/finalize；返回原始 `LogPosition` | 不证明外部 Sink 已消费；未知结果用 RequestException(UNKNOWN) |
| `query` | 满足请求的一致性策略，返回带必要保证的 QueryResult | `result` 是业务 Result；不暴露借用 State/Bytes |
| `closeAsync` | 有界终结请求并释放资源 | 关闭不撤销已提交命令 |

`QueryResult` 只在附带 `observedAppliedIndex` 和实际一致性保证时存在，业务字段为 `result: Result<?>`；否则直接传 Result，不增加空包装。`Query.consistency` 是一致性来源，ReadOptions 不设置第二个可冲突值。完整首版的 LINEARIZABLE 使用 ReadIndex batching；未启用的 BOUNDED_STALENESS 明确 UNSUPPORTED。

`LogPosition` 本身只有 Group/index/term。只有此 API 的正常完成边界保证 Commit + Apply；任意构造的位置不是提交证明。写入成功也不保证业务接受交易；余额不足等预期分支由状态表达，可用查询观察。

## 4. 平台失败、幂等与重试

| 情形 | RequestStatus | SDK 行为 |
|---|---|---|
| 准入前 `NOT_LEADER` / `BUSY` / invalid request | `NOT_ACCEPTED` | 可按政策有限刷新；invalid 不重试 |
| 权威幂等冲突：同 key 不同 canonical 命令 | `REJECTED` | 不覆盖原执行，不自动重试 |
| 发送后断网、超时、领导权变化 | `UNKNOWN` | 无幂等保证不自动重放 |
| Apply/Storage 失败且已准入 | `UNKNOWN` 或有证据支持的精确状态 | 不宣称回滚 |

Future 正常完成只给 `LogPosition`。异常完成使用 `api.exception.RequestException`，携带稳定错误码、RequestStatus、可选 leaderHint 和安全诊断 ID。Agent 热路径传紧凑状态/完成记录；SDK completion 边界才建异常栈。远端传类型化错误数据，不序列化 Java Exception。每个 Future 只终结一次，迟到 I/O 继续释放资源。

幂等表保存 canonical command digest、原始 `LogPosition` 和必要完成状态；同 key 同内容不再次执行效果或生成第二份输出，并返回原始已完成位置。同 key 不同内容为权威冲突，但不证明此前请求未执行。请求关联 `requestId` 只属于通信尝试，不是幂等键。

## 5. 快照 SPI 与阶段边界

`StateMachine`、业务 `Snapshot` 的唯一签名见 [StateMachine](../07-Data-Structures/application/16-StateMachine.md)、[Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md)。StateAgent 在 `capture()` 前固定 appliedIndex；Runtime 将对应 logIndex、term、appliedIndex、snapshotId 等放入 [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md)，不传给业务。SnapshotAgent/Codec 离线编码，StorageAgent 持久化。恢复时 Storage → Codec → 业务 Snapshot → `restore(snapshot)`；失败必须关闭已创建资源并保持 Group 不可服务。MVP0 仅 fresh 启动，不实现 Snapshot 或恢复；完整首版范围不变。
