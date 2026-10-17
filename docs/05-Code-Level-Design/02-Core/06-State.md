# StateMachine contracts

`io.hyperraft.core.state.StateMachine` is a non-generic application contract:

```java
public interface StateMachine {
    <R> R apply(Command<R> command);
    <R> R query(Query<R> query);
}

@FunctionalInterface
public interface StateMachineFactory {
    StateMachine create(GroupId groupId);
}
```

Runtime serializes apply and query for one Group on a shared State stripe.
Committed commands reach apply in log order. An implementation must be
deterministic and must not perform external blocking I/O, network calls,
wall-clock-dependent mutation, randomness, or asynchronous state mutation.
Queries are side-effect-free. Server may call one shareable factory to obtain
a distinct mutable StateMachine instance per hosted Group before recovery.
The factory is a Core contract; Server owns binding, and Runtime owns the
created instance's ordered callbacks.

`SnapshotStateMachine extends StateMachine` adds `capture`, `readSnapshot`, and
`restore`. Capture/restore run on the Group State stripe; `readSnapshot` runs
on a shared storage worker. A failed restore leaves the Group unavailable
until recovery. The domain term *application state* does not imply a required
public `ApplicationState` Java interface.

Every replica and committed startup replay synchronously computes the business
result. R must be immutable or detached from later mutation. Only an eligible
local write waiter is encoded/responded to; idempotency and durable business
results remain application-owned state. No future, transport response or
network completion becomes StateMachine state. Existing snapshot and committed
log recovery run before protocol admission; the old pre-Recovery MVP restriction
is not the current startup contract.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# State

The Query + ReadIndex MVP exposes:

```java
public interface StateMachine {
    <R> R apply(Command<R> command);
    <R> R query(Query<R> query);
}
```

Each hosted Group owns a distinct instance. `apply` is deterministic, performs no network or blocking external I/O, does not use randomness or wall-clock state, and does not spawn asynchronous state mutations. It produces the same state from the same initial state and Command sequence. Runtime decodes a committed DATA payload immediately before this callback. `query` is read-only, has no external I/O or side effects, and executes on the same Group State stripe as `apply`; application mutation during a Query violates the contract. `ApplicationState` and Sink are later phases. Without Recovery, startup fails with `RECOVERY_REQUIRED` if a typed Group has a persisted `commitIndex > 0`.

Application Query code should honor cooperative interruption promptly. The [Server contract](../10-Server/01-Server.md) owns Query admission, timeout, process-list, and slow-log behavior.

Every replica and startup replay synchronously computes R. A returned result must be immutable or detached from subsequent state mutation. Only a valid local waiting write is encoded/responded to; business results for replicated idempotency remain application-owned state. Framework Response, futures and network completion are never StateMachine state.

</details>
