# Sink Classes — SPI vs Runtime

Business code defines an immutable `ApplicationEvent` and emits it through final `EventEmitter` during committed StateMachine apply. HyperRaft adds `EventPosition` and encoded/versioned `EventEnvelope`, then dispatches it **outside** consensus/apply. Spring inspires the marker + publisher + handler split, but HyperRaft guarantees deterministic capture and recoverable delivery, **not** synchronous application listeners.

```mermaid
classDiagram
 class ApplicationEvent { <<interface>> }
 class EventEmitter { <<interface>> +emit(ApplicationEvent) void }
 class EventPosition { +GroupId groupId +long logIndex +int eventSequence }
 class EventEnvelope~T~ { +EventPosition position +String eventType +int schemaVersion +T payload }
 class EventSink~T~ { <<interface>> +deliver(EventEnvelope~T~) CompletionStage~DeliveryResult~ }
 class RealTimeSinkAgent { +poll() +retry() +checkpoint() }
 class AsyncSinkAgent { +pollBatch() +retry() +checkpoint() }
 class MatchPushSink { +deliver(EventEnvelope) CompletionStage }
 ApplicationEvent <|.. MatchBusinessEvent
 EventEmitter --> ApplicationEvent
 EventEnvelope --> EventPosition
 EventSink <|.. MatchPushSink
 RealTimeSinkAgent --> EventSink
 AsyncSinkAgent --> EventSink
```

Illustrative SPI:

```java
public interface EventSink<T extends ApplicationEvent> {
    CompletionStage<DeliveryResult> deliver(EventEnvelope<T> event);
}
```

`MatchPushSink` converts source event into a new Matching command with `EventPosition` as idempotency key and submits it via independent `HyperRaftGroup`. **Only confirmed downstream durable business acceptance** returns delivery success; unknown outcomes remain retry/reconcile candidates. Matching persists deduplication atomically with its state mutation. Cross-Group atomicity is not claimed.

## Module/package ownership

```text
hyperraft-api: ApplicationEvent, EventEmitter, EventPosition and public typed EventEnvelope contracts
hyperraft-sink:
  spi/             EventSink, DeliveryResult, SinkConfiguration
  runtime/         SinkCursor, SinkDeliveryRecord, replay/cursor store
  realtime/        RealTimeSinkAgent, bounded queue, cursor/retry/replay orchestration
  async/           AsyncSinkAgent, batching, cursor/retry/replay orchestration
  adapter/kafka/   optional Kafka adapter (must not leak Kafka dependencies to core)
application repo: MatchPushSink and Matching command mapping
```

Sync `LocalEventSink` is **excluded** from the first-version core due to replayable side effects. Each sink's cursor and retry policy are independent; agent queue handles are temporary, never authoritative durable event storage. Group `EventProfile` is persisted and must not drift by Node.


`SinkCursor` is internal to delivery runtime (expose read-only admin diagnostics if required). See `../07-Data-Structures/event-delivery/00-README.md` for source-of-truth schemas.
