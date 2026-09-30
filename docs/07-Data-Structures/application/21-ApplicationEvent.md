# ApplicationEvent

**Application-defined immutable deterministic domain event** emitted as the result of applying a *committed* Command. Like Spring's event marker concept, business authors define the concrete event shape. Unlike Spring's `ApplicationEventPublisher`, `EventEmitter.emit` does not dispatch an in-process callback or perform network I/O.

```java
public interface ApplicationEvent { }

public record FundsFrozenEvent(long accountId, long orderId, long amount)
        implements ApplicationEvent { }
```

No `GroupId`, log index, ordinal, raw borrowed transport buffer, or delivery status belongs in the **business event** type. Runtime assigns these to `EventPosition` and `EventEnvelope`; a stable event type and schema version come from the registered codec/schema. Determinism requires the same committed input and versioned execution profile to produce an identical number, order, and encoded content of events across replicas/replay. Time, randomness and remote lookups must be explicit deterministic command inputs, never ambient calls in `apply`.

Compatibility and persisted/reconstructible delivery source are mandatory; changing application code must not silently alter replayed historical event bytes. See `../event-delivery/33-EventEnvelope.md` and `34-EventEmitter.md`.

## Purpose and usage

Immutable domain event created during deterministic application of committed Commands. **Domain:** `application`. **Module:** `hyperraft-api`. **Where used:** [`08-Publish-Sink-Flow.md`](../../flows/08-Publish-Sink-Flow.md). See the [domain index](00-README.md) for neighboring structures.

## Immutability and schema requirements

Marker interface alone does not enforce immutability: business events must be immutable value objects with immutable (or defensively copied) nested members. Validate registered codec/schema and execution profile before admitting commands. Preserve compatible historical codecs or persist authoritative event bytes so replay after upgrades cannot silently change historical output. `EventEmitter.emit` stages only; no synchronous listeners or remote I/O.
