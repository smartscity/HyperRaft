# HyperRaft PRD

## Position
Java low-latency Multi-Group Raft SDK: mature Raft/JRaft semantics + Aeron performance discipline.

## Capabilities
Election, Heartbeat, Log Replication, Majority Commit, Linearizable Read, Membership, Snapshot, Recovery, Idempotency, Multi-Group.

## API
```java
HyperRaft raft = HyperRaft.open(config);
Group group = raft.group(groupId);
group.submit(request, callback);
group.query(request, callback);
```

Request/Response are API contracts.

## StateMachine
```java
interface StateMachine {
    void apply(Command command);
    Response query(Query query);
    Snapshot capture();
    void restore(Snapshot snapshot);
}
```

`apply()` has no Response. API write completion is separate from state mutation.

## Idempotency
Request may carry optional `IdempotencyKey`.
No key: no request-level Exactly-Once guarantee.
Same key + same write: no duplicate execution.
Same key + different write: reject.
State survives Snapshot/Recovery.

## Non-goals
No deterministic time/random, logicalTime/randomSeed/SplittableRandom, business Timer capability, cross-Group transaction, SQL/Managed State, production Control Plane, production Snapshot/Log GC.
