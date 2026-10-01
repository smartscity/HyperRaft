# Event Delivery：来源、调度、确认与重放

**依据：**[Sink Classes](../06-Class-Design/04-Sink-Classes.md)、[事件字段](../07-Data-Structures/event-delivery/00-README.md)、[Publish Flow](../flows/08-Publish-Sink-Flow.md)。

## 1. Sink 按 Command 类型订阅 Runtime 输出

业务 StateMachine 仅处理 Command。Sink 实现通过 `commandTypes()` 声明稳定 Command 类型名称，例如 MatchSink 订阅 `PLACE_ORDER`、`CANCEL_ORDER`。Runtime 在注册时验证并将该声明冻结为版本化的 `SinkConfiguration.commandTypes`，重放按当时生效的版本过滤；其他类型不会进入 MatchSink 的有界投递队列。类型名称必须由已冻结、持久化的 Command codec/profile 解析，禁止按 Java 类名猜测或每次重启重新编号。业务无需另注册输出映射，也不在 Apply 后调用 Query。Sink 的适配实现仍是业务可提供的 SPI，接收只读输出记录：

```java
public interface EventSink {
    Set<String> commandTypes();
    CompletionStage<DeliveryResult> deliver(EventEnvelope output);
}

// MatchSink.commandTypes() returns Set.of("PLACE_ORDER", "CANCEL_ORDER").
public interface EventSource {
    CompletionStage<EventPage> readAfter(
        GroupId groupId, EventPosition exclusivePosition, int limit);
}
public interface SinkCursorStore {
    CompletionStage<SinkCursor> load(GroupId groupId, SinkId sinkId);
    CompletionStage<CheckpointResult> checkpoint(
        SinkCursor candidate, DeliveryOwnership ownership);
}
```

EventSource / SinkCursorStore 属于 sink.runtime 端口；Runtime 通过自身异步 storage channel 实现。线程回调只将结果放入已预留 completion mailbox，不直接变更 Sink owner 或 StateAgent。

## 2. 来源和所有权

`EventJournal` 是 [11](11-State-Apply-Query.md) 选择的本地持久化输出；全部节点以同一已冻结 Command 编码和 execution profile 重建输出。协议/重复日志不产生输出时也记录完成范围，EventPage 返回 scan-through watermark，不能把“这一页没有输出”当作“后面再也没有数据”。

**首版投递 owner：**源 Group 当前 Leader 对应的 Sink runtime。Learner/Follower 可以生成本地 recoverable output，但默认不主动向同一注册 Sink 发布；以后独立 publisher 需要单独的 fencing 协议。

`DeliveryOwnership` 绑定 source cluster/group、leadership epoch 和 registration version。Runtime 在切主时失效本地旧 ownership；旧 callback 不得推进新 Cursor。**本地 fencing 不能撤回已经发往下游的数据**，所以仍必须处理重复及外部 adapter 的实际 fencing 能力。

## 3. 投递算法

```text
activate source Group and versioned SinkConfiguration after validating EventSink.commandTypes()
→ load latest available verified cursor (null position means beginning)
→ read EventPage strictly after cursor, respecting source namespace
→ filter against the configuration version effective at each output position
→ mark unselected outputs SKIPPED in the contiguous cursor sequence without queueing them
→ reserve attempt / payload / callback completion budgets for selected outputs
→ produce internal SinkDeliveryRecord; pin/copy payload independently of ring slot
→ EventSink.deliver(EventEnvelope)
→ callback enqueues DeliveryResult with attemptId and ownership generation
→ owner checks generation and confirms endpoint-specific durable success
→ mark event terminal ACK
→ advance only contiguous ACK prefix
→ persist candidate Cursor
→ after checkpoint success, mark durable Cursor and release checkpoint reservation
```

投递可以有多个并行 attempt，但 cursor 只跨过连续已确认前缀。Sink 对未订阅的 Command 类型，需要版本化配置下确定性的 SKIPPED 结果，不能无记录地越过。首次 version 从哪个 position 生效要入配置，不能按重启时的本地过滤器重解释旧历史。

## 4. DeliveryResult

| 结果 | 含义 | Cursor |
|---|---|---|
| ACKNOWLEDGED | 已满足该下游的 durable acceptance 契约 | 可计入连续确认前缀 |
| RETRYABLE | 明确未成功/可重试 | 不推进 |
| UNKNOWN | 下游可能已成功但 ACK 不可确认 | 相同 position 重试或 reconcile |
| PERMANENT_FAILURE | schema/业务映射不可恢复等 | 停该 Sink 并告警，不跳过 |

source commit、socket write、Kafka send future 的不同配置承诺不能混为同一个 ACK。adapter 配置必须写明何时返回 ACKNOWLEDGED。

## 5. 重启、切主与 Cursor

最新本地 cursor 可能没有迁移到新 Leader。首版不实现源 Raft 内的 cursor 共识事务：新 owner 从自身可验证的较旧 cursor 开始，必要时从起点重放；因此是 **至少一次投递 + 下游幂等**，不是跨 Group exactly-once。

前提是旧事件和必要 replay anchor 仍保留。首版关闭生产自动 GC；来源缺失不能把 cursor 强行跳到当前，必须报 REPLAY_GAP。将来若要根据 cursor 回收源数据，必须先增加跨 owner 可恢复 checkpoint 与 retention 证明。

Matching 使用 `(sourceClusterId, EventPosition)` 去重，并与业务状态变更原子提交；单独的 GroupId 在两个 Cluster 中可能重名。sourceClusterId 来自固定注册/session命名空间，不由业务 Command payload 伪造。

Kafka 的事务生产者 fencing、event+cursor 一起提交、消费者 read_committed 必须作为 Kafka adapter 专门模式实现与验证；仅开启幂等 producer 不等于应用重试 exactly-once。本基础 SPI 不自动承诺这些更强语义。

## 6. 资源与保留

Sink 队列仅通知。满时 DEFER_AND_RESCAN，EventJournal 不丢；重试时间使用 Runtime monotonic clock，输出内容不随重试改变。下游长期不可用导致本地 durable source 增长，达到磁盘预留门限后 source 新写 admission 受限；不能阻塞已经在 StateAgent 内执行的网络调用，因为根本不允许这种网络调用。

## 7. 核心类关系

```mermaid
classDiagram
    class EventSink {
        <<interface>>
        commandTypes() Set~String~
        deliver(EventEnvelope)
    }
    class EventSource {
        <<interface>>
        readAfter(GroupId, EventPosition, limit)
    }
    class SinkCursorStore {
        <<interface>>
        load(GroupId, SinkId)
        checkpoint(SinkCursor, DeliveryOwnership)
    }
    class SinkReplayCoordinator
    class DeliveryAttemptRegistry
    class RealTimeSinkAgent
    class AsyncSinkAgent
    class SinkDeliveryRecord
    class SinkCursor
    RealTimeSinkAgent --> SinkReplayCoordinator
    AsyncSinkAgent --> SinkReplayCoordinator
    SinkReplayCoordinator --> EventSource
    SinkReplayCoordinator --> SinkCursorStore
    SinkReplayCoordinator --> SinkCursor
    RealTimeSinkAgent --> EventSink
    AsyncSinkAgent --> EventSink
    RealTimeSinkAgent --> DeliveryAttemptRegistry
    AsyncSinkAgent --> DeliveryAttemptRegistry
    DeliveryAttemptRegistry --> SinkDeliveryRecord
```

## 8. 测试

`SINK-01` ACK 丢失重复投递保持 position；`SINK-02` ACK 102 先到不能跨过101；`SINK-03` ACK后cursor落盘前crash；`SINK-04` 新 Leader较旧cursor保守重放；`SINK-05` 旧 ownership callback不能推进cursor；`SINK-06` 队列满可重扫；`SINK-07` 缺历史返回REPLAY_GAP；`SINK-08` 两来源Cluster同GroupId不串幂等键。
