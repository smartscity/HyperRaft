# Sink Runtime Classes — Internal Delivery Ownership

**Purpose:** show how configuration, durable event source, checkpoint and transient delivery work are owned by the Sink runtime. Field-level schemas live only in `../07-Data-Structures/event-delivery/`; execution is in `../flows/08-Publish-Sink-Flow.md`.

```mermaid
classDiagram
    class SinkConfiguration {
        +Set~String~ commandTypes
    }
    class SinkCursor
    class EventPosition
    class SinkDeliveryRecord
    class EventEnvelope
    class DeliveryResult
    class EventSink {
        <<interface>>
        +commandTypes() Set~String~
        +deliver(EventEnvelope) CompletionStage
    }
    class RealTimeSinkAgent
    class AsyncSinkAgent
    SinkCursor --> EventPosition : last contiguous confirmed event
    SinkDeliveryRecord --> EventPosition : active delivery identity
    SinkDeliveryRecord --> EventEnvelope : pinned or owned view
    RealTimeSinkAgent --> SinkConfiguration : validates
    AsyncSinkAgent --> SinkConfiguration : validates
    RealTimeSinkAgent --> SinkCursor : resumes and checkpoints
    AsyncSinkAgent --> SinkCursor : resumes and checkpoints
    RealTimeSinkAgent --> SinkDeliveryRecord : transient work
    AsyncSinkAgent --> SinkDeliveryRecord : transient work
    RealTimeSinkAgent --> EventSink : invokes
    AsyncSinkAgent --> EventSink : invokes
    SinkConfiguration --> EventEnvelope : Runtime filters by command type
    EventSink --> DeliveryResult : completes with
```

Only subscribed `EventEnvelope` records are passed through the public `EventSink` contract. A successful `DeliveryResult` is **not itself** a persisted checkpoint: a Sink agent must advance and durably record `SinkCursor` only over contiguous, safely confirmed events. Timeout after downstream commit is ambiguous and requires downstream idempotency keyed by `EventPosition`. Ring slots/handles are internal, and must be copied or pinned until asynchronous completion; rejected/saturated delivery work remains recoverable from the durable or provably reconstructible event source and cannot silently advance the cursor. The initial cursor (no confirmed event) needs an explicit sentinel/optional representation defined by its data-structure contract. Replay coordination is an Agent responsibility here, not a newly defined class.
