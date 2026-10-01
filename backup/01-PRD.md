# HyperRaft PRD

## Position
Java low-latency Multi-Group Raft SDK: mature Raft/JRaft semantics + Aeron performance discipline.

## Capabilities
Election, Heartbeat, Log Replication, Majority Commit, Linearizable Read, Membership, Snapshot, Recovery, Idempotency, Multi-Group.

Compression is an infrastructure capability: `NONE` and `LZ4` are supported initially; additional algorithms such as GZIP are reserved for cold paths.

## API
```java
HyperRaft raft = HyperRaft.open(config);
Group group = raft.group(groupId);
group.submit(request, callback);
group.query(request, callback);
```

`api.message.Request/Response` are communication contracts. Business query output is `api.application.Result`; successful write acknowledgement is `LogPosition` after Commit + Apply.

## Application Model

The default application model is a Group-local StateMachine that owns its business state.

Applications define business state and behavior:

```java
interface StateMachine extends AutoCloseable {
    void initialize();
    void apply(Command<?> command);
    Result<?> query(Query<?> query);
    Snapshot capture();
    void restore(Snapshot snapshot);
    void close();
}
```

StateAgent drives each StateMachine's lifecycle and safe execution; the instance owns its private business state.

Ordinary applications do not manage Raft Log, Snapshot persistence, Recovery, Codec, or Storage.

### Advanced State

The architecture reserves an advanced state extension for applications that require explicit control over:

- immutable state;
- copy-on-write;
- MVCC;
- off-heap state;
- custom indexes;
- custom snapshot representation.

This extension must preserve the default StateMachine contract.

### Future Schema / DSL

A future declarative Schema / DSL may allow applications to describe State, Command, and Query while HyperRaft generates or manages the corresponding state representation, serialization, Snapshot, and Recovery behavior.


## Idempotency
Request may carry optional `IdempotencyKey`.
No key: no request-level Exactly-Once guarantee.
Same key + same write: no duplicate execution.
Same key + different write: reject.
State survives Snapshot/Recovery.

## Non-goals
No deterministic time/random, business Timer capability, cross-Group transaction, SQL engine, production Control Plane, or production Snapshot/Log GC.

## Node Discovery

HyperRaft supports a minimal discovery boundary for resolving a stable Node identity to its current network address.

Default behavior uses static bootstrap configuration.

A discovery SPI is reserved for dynamic environments and external service registries.

Discovery answers:

> Where is this Node?

Discovery does not change Group membership.

Runtime Group membership changes continue to use Raft Membership Change.
