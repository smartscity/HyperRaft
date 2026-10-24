# 04.08 hyperraft-runtime

## Responsibility

Owns per-Group Raft execution and the shared State apply, Snapshot and
recovery orchestration. It consumes Core values and Consensus/Replication
decisions, but leaves file formats to Storage, wire codecs to Transport, and
Server/Client lifecycles to their owners.

| Package | Current owner |
| --- | --- |
| `io.hyperraft.runtime.replica` | `ReplicaRuntime` facade, `ReplicaAgent`/`ReplicaInbox`, election/replication/read/leadership/membership flows, topology and peer channel. |
| `.replica.readindex` | Bounded ReadIndex requests, batches and correlated quorum rounds. |
| `.membership` | Effective log-backed membership view and refresh. |
| `.state` | `ApplyCoordinator`, `ApplyGroupRoster`, `ApplyGroup`, fixed `StateStripe` workers, ordered queries and Snapshot callbacks. |
| `.snapshot`, `.recovery` | Snapshot capture/install orchestration and committed replay. |
| `.peer`, `.config`, `.failure` | Peer payload adaptation, runtime settings and typed failure categories. |

A Replica agent serializes protocol mutations. Server assembly supplies
resolved peer Endpoints through `ReplicaTopology`; Runtime does not import
Discovery or Client. `GroupMembership` from Core is the effective Raft rule;
only durable membership log transitions replace it. The Core
`StateMachineFactory` is bound by Server, while Runtime receives the resulting
Group-local StateMachine and controls its ordered callbacks. A Group joins an
existing State stripe; no thread or executor is created per Group. Queues,
timers, inflight sends and admission credits remain bounded at their owners.

Direct HyperRaft dependencies are Consensus, Core, Observability,
Replication, Storage, Tools, and Transport. The [Package Map](13-Package-Map.md)
owns dependency direction. Runtime records metrics through non-authoritative
facets; it does not import Prometheus, Micrometer, or Aeron types.

`PendingApplyResults` and `WriteApplication` own bounded ephemeral local write
result correlation in `.state`; the [typed-result review](../engineering/Typed-Write-Result-Review.md)
owns their invariants. No business result cache or Sink is added to Raft state.

`SnapshotService` is Node-local; each `SnapshotGroup` tracks that Node's one Replica
of the keyed Group. Persistent resources use NodeId/GroupId isolation. Runtime owns
ordered callbacks, not all application resource allocation/disposal. The
[domain model](../02-Domain-Model/03-HyperRaft-Detailed-Domain-Model.md) uses ordinary
StateMachine/ApplicationState associations and Replica-local Snapshot ownership.
