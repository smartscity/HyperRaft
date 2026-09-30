# HyperRaft Class Design

This document contains only class relationships that are already justified by the domain model.

Protocol capabilities are defined in `09-Raft-Protocol.md`.

## Topology Classes

```mermaid
classDiagram
class Cluster {
  +ClusterId id
}
class Node {
  +NodeId id
}
class Group {
  +GroupId id
}
class Replica {
  +GroupId groupId
  +NodeId nodeId
  +Role role
}
class Role {
  <<enum>>
  LEADER
  FOLLOWER
  CANDIDATE
  LEARNER
}

Cluster "1" o-- "*" Node
Cluster "1" o-- "*" Group
Node "1" o-- "*" Replica : hosts
Group "1" o-- "*" Replica : consists of
Replica --> Role
```

`Role` is a value type owned by Replica, not an independent subsystem.

## StateMachine / ManagedState

```mermaid
classDiagram
class StateMachine~S~ {
  <<interface>>
  +apply(S, Command)
  +query(S, Query) Response
}
class ManagedState~S~ {
  +state() S
  +capture() Snapshot
  +restore(Snapshot)
  +release()
}
class Snapshot {
  +index
  +term
  +configuration
  +applicationState
}

StateMachine --> ManagedState : operates on State
ManagedState --> Snapshot : capture / restore
```

`StateMachine` owns application behavior.

`ManagedState` owns application-state lifecycle.

`Snapshot` is the recoverable state produced and consumed by ManagedState.


## Log

```mermaid
classDiagram
class Log {
  +append(LogEntry)
  +entry(index) LogEntry
  +match(index, term)
  +truncate(index)
}
class LogEntry {
  +index
  +term
  +kind
  +payload
}

Log "1" o-- "*" LogEntry
```

`Log` is the aggregate.

`LogEntry` is one record in that aggregate.

## Snapshot

Snapshot is a single recoverable model:

```text
Snapshot
├── index
├── term
├── configuration
└── applicationState
```

The application-state representation is selected by ManagedState.

Physical serialization and persistence remain Runtime / Codec / Storage responsibilities.


## Protocol Capabilities and Classes

Election, PreVote, Vote, Heartbeat, Log Replication, Commit, Read, ReadIndex, and Lease are protocol capabilities or mechanisms.

Class design for these capabilities follows:

```text
Capability
→ Ownership
→ State
→ Lifecycle
→ Invariant
→ Responsibility
→ Class / Method
```

## Node Discovery

```mermaid
classDiagram
class Node {
  +NodeId nodeId
  +Endpoint endpoint
}
class Endpoint {
  +String host
  +int port
}
class NodeDiscovery {
  <<interface>>
  +resolve(NodeId) Endpoint
}
class StaticNodeDiscovery

Node --> Endpoint
NodeDiscovery --> Endpoint
StaticNodeDiscovery ..|> NodeDiscovery
```

Initial SPI:

```java
interface NodeDiscovery {
    Endpoint resolve(NodeId nodeId);
}
```

The initial contract is intentionally small.

Dynamic watch/subscription APIs are added only when a concrete Control Plane or registry integration requires them.

`NodeDiscovery` never changes `Group.Configuration`.

## Runtime Classes

Runtime execution ownership is defined in `thread-model/`.

### ReplicaAgent
Protocol executor for multiple local Replicas.

### StateAgent
Single-writer executor for Application State and StateMachine execution.

### StorageAgent
Single owner of local physical durability IO.

### SnapshotAgent
Background Snapshot serialization/compression/verification executor.

### AsyncSinkAgent
Background asynchronous Sink delivery and Cursor owner.

### ArchiveAgent
Optional remote object-storage/archive IO executor.

Recovery and lifecycle coordination are execution phases, not permanent per-Group Agents.

The initial design intentionally has no generic TransportAgent, CompressionAgent, RecoveryAgent, TimerAgent, or Agent-per-Group.

## Infrastructure Interfaces

### Transport
Physical peer-message boundary with explicit backpressure.

### Storage
Physical persistence boundary for Log and Snapshot data.

Storage does not own Raft protocol decisions.

## Review Rule

This document defines class responsibility and collaboration only.

Every field, enum value, queue record, handle and persisted record is reviewed in `07-Data-Structures.md`.
