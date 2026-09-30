# ManagedState<S>

`ManagedState<S>` is the **application state ownership and snapshot lifecycle SPI**, not the normal query path. Do not prescribe an implementation-defined `lifecycle state` field; an SPI is specified by behavior, not storage layout.

```java
public interface ManagedState<S> extends AutoCloseable {
    S state();
    void restore(SnapshotReader reader) throws SnapshotException;
    void capture(SnapshotWriter writer) throws SnapshotException;
    @Override void close();
}
```

`state()` supplies the state for deterministic `StateMachine.apply/query` under the StateAgent's single-owner discipline. `capture` must obey the chosen consistent snapshot boundary (copy/freeze/handoff; expensive encoding off hot path); `restore` is fenced and validated before normal ingress. No sink/network side effects in capture/restore. Snapshot asynchronous orchestration belongs to SnapshotAgent design; the signatures above illustrate **semantic contracts**, not a requirement to block StateAgent on snapshot I/O.

## Purpose and usage

Application snapshot capture/restore/release lifecycle SPI; not the normal query path. **Domain:** `application`. **Module:** `hyperraft-api`. **Where used:** [`07-Recovery-Flow.md`](../../flows/07-Recovery-Flow.md). See the [domain index](00-README.md) for neighboring structures.
