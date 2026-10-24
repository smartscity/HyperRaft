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
| `io.hyperraft.core.membership.model` | `GroupMembership`, sealed `MembershipConfiguration`, `StableMembership`, `JointMembership`, `GroupMembershipConfig`, and committed removal proof; Stable bootstrap uses the same model. |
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
