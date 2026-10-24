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

## Ownership and lifecycle

Replica → StateMachine (executes) and StateMachine → ApplicationState (manages)
are ordinary associations. ApplicationState is a domain concept; applications
choose allocation, resource disposal and immutable sharing. Mutable business
state is isolated per local Replica even when StateMachineFactory and State stripes
are shared. No StateMachine/StateFactory API rewrite is part of this refactor.

## Related Flow and invariants

[Apply](../../06-Core-Flows/07-Write-Flow.md),
[recovery](../../06-Core-Flows/02-Local-Recovery-Flow.md) and
[Snapshot](07-Snapshot.md) preserve ordered apply, deterministic committed replay
and capture/restore serialization. External asynchronous mutation cannot bypass
that owner. The removed pre-recovery sketch is historical and not a second API.
