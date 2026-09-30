# EventEnvelope<T extends ApplicationEvent>

HyperRaft-owned immutable delivery/replay unit, **not** business event inheritance. Typed SDK view shown below; physical wire/storage representation is versioned encoded bytes managed by Codec.

| Field | Type | Required | Description |
|---|---|---|---|
| `position` | `EventPosition` | Yes | Stable identity: source Group, committed log index and ordinal |
| `eventType` | stable schema identifier (`String` or registered integer) | Yes | Never infer persisted type from Java class name |
| `schemaVersion` | `int` | Yes | Historical decode/compatibility contract |
| `payload` | `T` for typed SDK; encoded bounded bytes for persistence | Yes | Immutable deterministic business event payload |

Example conceptual API:

```java
public record EventEnvelope<T extends ApplicationEvent>(
    EventPosition position,
    String eventType,
    int schemaVersion,
    T payload
) { }
```

Event profiles/codec registration are fixed and **persisted per Group**; local deployment configuration must not change historical event meaning. Producer must make event bytes durably available or provably re-creatable across leadership changes and snapshots **before** treating an event as eligible for reliable delivery. Buffer handles are ephemeral and are not the recovery source.
