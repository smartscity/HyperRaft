# EventEmitter

The **single final business-visible event emission interface** inside deterministic `StateMachine.apply`, analogous to Spring's event publishing ergonomics but **not** synchronous listener invocation. Do not expose whether execution is online or replay: that would make event sequences path-dependent.

```java
public interface EventEmitter {
    void emit(ApplicationEvent event);
}
```

Contract:

1. Runtime provides one `EventEmitter` per committed log-entry application; call order determines `EventPosition.eventSequence` starting from zero. `groupId` and `logIndex` are assigned by runtime, never business code.
2. `emit` only stages immutable values and performs bounded local work. It never does network I/O, calls Sink, waits on Kafka/Matching, or mutates another Group.
3. Emission is deterministic for the same committed command, deterministic state, event profile and schema version. Runtime rejects unsupported/ambiguous event types before opening business ingress.
4. State mutation and staged event finalization have one well-defined committed apply boundary. A failed apply cannot expose partially generated external events. Historical event bytes must be retained or reconstruction must be demonstrably equivalent across code upgrades.
5. Sink queue is a **notification**; recoverable EventEnvelope records plus per-Sink Cursor govern retries, replay, snapshot and cleanup.

Typed convenience helpers/annotations may be added separately without changing this minimal final interface.

## Purpose and usage

Business-visible staging interface; assigns no transport side effects during apply. **Domain:** `application`. **Module:** `hyperraft-api`. **Where used:** [`08-Publish-Sink-Flow.md`](../../flows/08-Publish-Sink-Flow.md). See the [domain index](00-README.md) for neighboring structures.
