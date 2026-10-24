# Group Runtime

> **Deprecated — historical GroupRuntime API sketch.** It did not describe an
> implemented facade. The current APIs are [ReplicaRuntime](02-Replica.md) and
> [HyperRaftServer](../10-Server/01-Server.md); the
> [detailed domain model](../../02-Domain-Model/03-HyperRaft-Detailed-Domain-Model.md)
> owns Group/Node/Replica relationships. The obsolete declarations were removed
> so they cannot coexist with the current membership or Snapshot model.

A Group is a logical consensus boundary; each hosted Node has its own Replica,
log, effective membership view, application state and Snapshot lifecycle. A
Node-local facade may use GroupId as the lookup key because it hosts at most one
Replica of that Group. It does not own snapshots across all replicas.

Writes, reads, membership changes and captures delegate to existing owners.
[ReadIndex](06-Read-Index.md) confirms the current effective quorum and waits for
local apply. LOCAL reads may be stale; an unhosted Group returns GROUP_NOT_HOSTED.
No business read creates a Replica. [Membership flow](../../06-Core-Flows/11-Membership-Change-Flow.md)
uses the canonical Stable/Joint configurations; [capture](../../06-Core-Flows/12-Snapshot-Capture-Flow.md)
operates on the requested local Replica.
