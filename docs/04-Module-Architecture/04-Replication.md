# 04.04 hyperraft-replication

## Responsibility

Owns Leader/Follower replication calculations and peer progress values.
`io.hyperraft.replication.leader` contains `LeaderReplication`,
`ReplicationBatch`, `ReplicationProgress`, and
`ReplicationProgressTracker`; `.follower` contains `FollowerReplication`.
Core owns `Replication`/`ReplicationResult` protocol values and
`GroupMembership` quorum rules.

`LeaderReplication` chooses bounded entries and next positions;
`FollowerReplication` inspects an incoming prefix and produces a decision;
`ReplicationProgressTracker` advances or rewinds one peer's progress. Runtime
owns active Leader/Follower flow, peer address resolution, async storage
scheduling, and response correlation. Storage owns actual durable log mutation.
No Transport implementation, network I/O, StateMachine execution, or
observation registry belongs in Replication.

The direct HyperRaft project dependencies are Core, Consensus, and Storage.
The [Package Map](13-Package-Map.md) owns dependency direction.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.04 hyperraft-replication

## Responsibility

Owns Leader-to-Follower log replication behavior.

## Package Layout

```text
io.hyperraft.replication
├── Replication
├── ReplicationResult
│
├── leader
│   └── LeaderReplication
│
├── follower
│   └── FollowerReplication
│
├── progress
│   ├── ReplicationProgress
│   └── ReplicationProgressTracker
│
└── conflict
    ├── LogConflict
    └── ConflictResolver
```

## Boundary

Does not contain:

```text
Request / Response envelope
Consensus decision
Transport implementation
WAL / fsync implementation
StateMachine execution
Snapshot storage
Runtime orchestration
```

Shared protocol envelopes remain in:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

Replication messages use:

```text
Request<Replication>
Response<ReplicationResult>
```

## Dependencies

```text
hyperraft-replication
├── hyperraft-core
├── hyperraft-consensus
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

`LeaderReplication.next(...)` produces the next `Replication` payload based on `ReplicationProgress`.

`FollowerReplication.accept(...)` handles follower-side replication semantics and returns `ReplicationResult`.

`ReplicationProgressTracker.advance(...)` moves replication progress forward.

`ReplicationProgressTracker.rewind(...)` moves `nextIndex` backward after conflict.

Inbound request orchestration belongs to Runtime. Replication must not absorb storage scheduling or response-flow coordination.

Replication tracks peers by Core `NodeId`; when a peer needs a network address, Runtime reads the current `io.hyperraft.discovery.Registry.nodes()` topology and obtains the Core `Node.endpoint()` for Transport. A missing Node blocks peer communication; Registry cannot change effective Membership. Replication depends on neither Client nor Discovery directly.

</details>
