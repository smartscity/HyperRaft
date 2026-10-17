# 04.02 hyperraft-core

## Responsibility

Owns stable, infrastructure-free identities, membership values, command/query
contracts, StateMachine contracts, log values, Snapshot values, and
transport-neutral Raft message values. It does not own consensus execution,
storage, transport, metrics, or application lifecycle.

## Package ownership

| Package | Current types and role |
| --- | --- |
| `io.hyperraft.core.identity` | `ClusterId`, `NodeId`, `GroupId`, `SnapshotId`: validated String identities. |
| `io.hyperraft.core.endpoint`, `.cluster` | `Endpoint` and `Node` topology values. |
| `io.hyperraft.core.membership.model` | Bootstrap `Membership` compatibility value; effective `GroupMembership`, stable/joint configurations, member roles and committed removal proof. |
| `io.hyperraft.core.command`, `.query` | `Command<R>`, deprecated `WriteResult` metadata, `Query<R>`, `ReadConsistency`. |
| `io.hyperraft.core.log`, `.snapshot` | `LogEntry`/kind and Snapshot values; no file ownership. |
| `io.hyperraft.core.state` | `StateMachine`, `SnapshotStateMachine`, and `StateMachineFactory` application contracts. |
| `io.hyperraft.core.protocol` | Replication, install-Snapshot and TimeoutNow message values; wire framing remains in Transport. |

`StateMachineFactory` creates one distinct `StateMachine` per locally hosted
Group. Server binds this Core contract; Runtime receives the created instance.
StateMachine is a non-generic interface with generic apply/query methods;
`apply(Command<R>)` returns business R directly. It does not expose a public
`ApplicationState` type. `GroupId`, `NodeId`, and `ClusterId` are String records;
validation belongs to their constructors. The effective Raft membership rule
is `GroupMembership`, not desired Placement or Discovery topology.

## Boundary and dependencies

Core depends only on the JDK. It contains no Agent, Thread, Queue, RingBuffer,
Aeron, file implementation, Runtime orchestration, metrics, or Control Plane
types. Other modules may depend on Core, subject to the Package Map.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.02 hyperraft-core

## Responsibility

Owns HyperRaft stable domain models, domain contracts, and shared protocol envelopes.

## Package Layout

```text
io.hyperraft.core
├── identity
│   ├── ClusterId
│   ├── NodeId
│   ├── GroupId
│   └── SnapshotId
│
├── endpoint
│   └── Endpoint
│
├── cluster
│   ├── Cluster
│   ├── Node
│   ├── Group
│   └── Replica
│
├── membership
│   ├── model
│   │   ├── Membership
│   │   ├── MembershipState
│   │   ├── Member
│   │   └── MembershipRole
│   └── command
│       ├── MembershipChange
│       └── MembershipChangeType
│
├── command
│   ├── Command
│   └── WriteResult
│
├── query
│   ├── Query
│   └── ReadConsistency
│
├── log
│   ├── Log
│   └── LogEntry
│
├── state
│   ├── StateMachine
│   └── ApplicationState
│
├── snapshot
│   └── Snapshot
│
└── protocol
    ├── Request
    ├── Response
    ├── MessageHeader
    └── ResponseStatus
```

## Boundary

`hyperraft-core` contains stable domain types and shared protocol models only.

Sink and Delivery are optional Runtime integration capabilities, not Core domain types; see [Runtime ownership](08-Runtime.md).

It does not contain:

```text
Agent
Thread
Queue
RingBuffer
Transport implementation
Storage implementation
Runtime orchestration
Consensus algorithm
Metrics
Control Plane
```

`Command<R>` declares the direct business result of committed StateMachine apply. Client execute returns `R`; `WriteResult` remains deprecated legacy metadata only and is not a business-response envelope. Transport owns bounded result bytes and framework status.

`protocol` defines transport-neutral request/response envelopes only.

`MessageHeader` carries `requestId`, `clusterId`, and `groupId`. A non-null `groupId` identifies a Group request; a null `groupId` identifies a Cluster/Node request. Sender identities belong in their Raft payloads; Routing/Transport selects the target Core `Endpoint`.

`io.hyperraft.core.endpoint.Endpoint` is the single shared address model (`host`, `port`). `io.hyperraft.core.cluster.Node` consists of `NodeId` and that `Endpoint`; it does not carry registry settings or Aeron stream/MTU settings. Discovery resolves where a Node is, while Transport uses its Endpoint to access it.

`ClusterId`, `NodeId`, and `GroupId` are stable String identities; their validation, equality, ordering, and encoding are defined in [Core Identity](../05-Code-Level-Design/02-Core/01-Identity.md). Core `Membership` represents effective Group membership, not desired Placement. Placement scheduling belongs to the Control Plane; Node discovery belongs to the separate Discovery module.

The separate `hyperraft-discovery` module owns `HyperRaftDiscovery` and `Registry`, reusing Core `ClusterId`, `Node`, `NodeId`, and `Endpoint`. It supplies topology facts, not Group routing or Replica roles. `ReadConsistency` remains in Core query; current membership state belongs to `core.membership.model`, while change requests belong to `core.membership.command`. Consensus and Runtime consume these shared values without redefining them.

Transport encoding, network I/O, connection handling, and protocol-specific codecs remain outside `hyperraft-core`.

## Dependencies

```text
hyperraft-core
├── JDK
└── hyperraft-tools
```

Other HyperRaft modules may depend on `hyperraft-core`.

</details>
