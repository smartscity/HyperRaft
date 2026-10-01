# Sink Classes — SPI vs Runtime

After a committed `StateMachine.apply(Command<?>)` returns normally, StateAgent derives one output from the frozen Command type/content, Group and original log position. The output means **Apply completed**, not business accepted. StateMachine has no publisher dependency. Runtime owns filtering, bounded queues, ordering, batching, retries, cursor, replay and backpressure. See [delivery design](../14-Code-Level-Design/18-Event-Sink-Replay.md) and [schemas](../07-Data-Structures/event-delivery/00-README.md).

```mermaid
classDiagram
 class StateMachine { <<interface>> +apply(Command) void }
 class EventPosition { +GroupId groupId +long logIndex +int eventSequence }
 class EventEnvelope { +EventPosition position +String commandType +int schemaVersion +Command command }
 class SinkConfiguration { +Set~String~ commandTypes }
 class EventSink { <<interface>> +commandTypes() Set~String~ +deliver(EventEnvelope) CompletionStage~DeliveryResult~ }
 class RealTimeSinkAgent { +poll() +retry() +checkpoint() }
 class AsyncSinkAgent { +pollBatch() +retry() +checkpoint() }
 class MatchPushSink { +deliver(EventEnvelope) CompletionStage~DeliveryResult~ }
 StateMachine --> EventEnvelope : Runtime derives after apply
 EventEnvelope --> EventPosition
 SinkConfiguration --> EventEnvelope : filters by Command type
 EventSink <|.. MatchPushSink
 RealTimeSinkAgent --> EventSink
 AsyncSinkAgent --> EventSink
```

```java
public interface EventSink {
    Set<String> commandTypes();
    CompletionStage<DeliveryResult> deliver(EventEnvelope output);
}
```

`MatchPushSink` subscribes to `PLACE_ORDER` and `CANCEL_ORDER` through `SinkConfiguration.commandTypes`; other Commands are skipped before its delivery queue. It may convert subscribed output into an idempotent Matching Command and submit it via an independent `HyperRaftGroup`. Because Apply returns `void`, this output describes a processed Command attempt, not proof that an order was accepted. A Matching flow requiring accepted orders cannot use this output as that proof without an approved business-result contract. Only confirmed downstream durable acceptance returns delivery success; unknown outcomes remain retry/reconcile candidates. Matching persists `(sourceClusterId, EventPosition)` deduplication atomically with its state mutation. Cross-Group atomicity is not claimed.

## Module/package ownership

```text
hyperraft-api: read-only EventPosition and EventEnvelope output contracts; no business event/publisher SPI
hyperraft-sink:
  spi/             EventSink, DeliveryResult, SinkConfiguration
  runtime/         SinkCursor, SinkDeliveryRecord, replay/cursor store
  realtime/        RealTimeSinkAgent, bounded queue, cursor/retry/replay orchestration
  async/           AsyncSinkAgent, batching, cursor/retry/replay orchestration
  adapter/kafka/   optional Kafka adapter
application repo: MatchPushSink and Matching command mapping
```

Sync `LocalEventSink` remains excluded from the first-version core due to replayable side effects. Each Sink's cursor and retry policy are independent; queue handles are temporary. The persisted execution profile fixes historical Command type/bytes. There is no business-side event schema or mapper.
