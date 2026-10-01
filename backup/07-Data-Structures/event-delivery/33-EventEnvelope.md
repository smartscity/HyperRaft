# EventEnvelope

Runtime-created immutable output record delivered to a Sink. The name is retained for the existing Sink and cursor contract; this is **not** a business event produced by StateMachine. **Module:** `hyperraft-api`; package `api.event` is a read-only output contract, not a publisher API. The physical representation is versioned and bounded by Codec.

| Field | Type | Required | Description |
|---|---|---|---|
| `position` | `EventPosition` | Yes | Source Group, original log index, sequence `0` |
| `commandType` | stable Command type name (`String`) | Yes | Frozen Command type used for Sink filtering; never inferred from a Java class name |
| `schemaVersion` | `int` | Yes | Version of the captured Command payload |
| `command` | `Command<?>` | Yes | Immutable owned view decoded from the original committed Command bytes; not live StateMachine state |

```java
public record EventEnvelope(
    EventPosition position,
    String commandType,
    int schemaVersion,
    Command<?> command
) { }
```

Runtime creates one record after a new Command's `void apply` returns normally. Its processing result is precisely **Apply completed**; neither this record nor submit success claims that the business branch was accepted. An unhandled Apply failure isolates the Group and produces no deliverable record. Runtime must not call `query` or infer business result from private StateMachine fields. If a Sink needs accepted/rejected business outcomes or a transformed event payload, this contract cannot provide them without a separately approved input/API change.

The type and payload are sourced from the frozen, versioned Command encoding and persisted execution profile. Replay reproduces the same bytes and original position, even after an upgrade; incompatible historical codecs reject service rather than reinterpret output. Sink delivery occurs only after the recoverable source boundary. See [delivery design](../../14-Code-Level-Design/18-Event-Sink-Replay.md).
