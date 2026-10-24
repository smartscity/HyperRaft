# HyperRaft Core Domain Model

## 1. Purpose

This document defines the **core domain model** of HyperRaft.

It intentionally contains only the stable, top-level domain entities and their relationships.

It does **not** model protocol details such as:

- membership transitions
- voter / learner roles
- leader / follower / candidate state
- term / vote state
- joint consensus
- replication internals
- ReadIndex
- thread / agent / queue ownership
- runtime delivery records

Those belong to later design layers.

---

## 2. Core Domain Relationships

```mermaid
classDiagram
    direction TB

    class Cluster
    class Group
    class Node
    class Replica
    class Log
    class LogEntry
    class StateMachine
    class ApplicationState
    class Snapshot
    class Sink
    class RealTimeSink
    class AsyncSink

    Cluster "1" o-- "0..*" Group : assigns
    Cluster "1" o-- "0..*" Node : manages

    Group "1" o-- "0..*" Replica : replicas
    Node "1" o-- "0..*" Replica : hosts

    Replica "1" --> "1" Log : local logical log
    Replica --> StateMachine : executes
    Log "1" *-- "0..*" LogEntry : contains
    StateMachine --> ApplicationState : manages

    Replica "1" o-- "0..*" Snapshot : local checkpoints

    Group "1" o-- "0..*" Sink : configures
    Sink <|-- RealTimeSink
    Sink <|-- AsyncSink
```

---

## 3. Core Entities

### Cluster

Represents one HyperRaft placement and failure-domain boundary.

A Cluster contains:

- runtime Nodes
- Groups assigned to this Cluster

One Group belongs to exactly one Cluster at a time. All Replicas of that Group are hosted by Nodes inside the same Cluster.

Cluster does not represent one Raft consensus group and does not have a Cluster-global Leader. This relationship describes actual Group hosting; desired Placement is calculated outside the Core domain model and does not override effective Group Membership.

---

### Group

Represents an independent Raft consistency boundary.

Each Group has its own:

- replicated state
- command ordering
- consensus lifecycle
- recovery history

A Group is implemented by Replicas distributed across Nodes of its assigned Cluster. A control-plane Group may exist before any runtime Replica; this does not authorize online Group creation or a zero-voter effective configuration.

Each Group performs its own independent Raft election and therefore has its own Group-local Leader.

---

### Node

Represents one running application-server process.

A Node can host Replicas from multiple Groups.

Node itself is never globally a leader or follower.

The same Node may simultaneously host:

```text
Group-1001 Replica -> LEADER
Group-1002 Replica -> FOLLOWER
Group-1003 Replica -> LEARNER
```

Leadership and follower/learner roles are always associated with a specific Group Replica.

Membership eligibility comes from the voter/learner NodeId sets. `ReplicaRole` contains FOLLOWER/CANDIDATE/LEADER. A Learner remains FOLLOWER internally without voting or campaigning; LEARNER above is an administrative projection. See [role semantics](05-Replica-Roles-And-DR.md); its cross-Cluster DR portion remains deferred.

---

### Replica

Represents one Group running on one Node.

Conceptually:

```text
Replica = Group × Node
```

A Replica defines the local Group execution boundary on one Node. Its runtime realization associates that Replica with a local `Log` and `StateMachine` instance.

Protocol roles are not expanded in this core domain diagram, but their ownership is explicit:

```text
Leader / Follower / Learner
=
Group-local Replica role
```

They are never Node-global roles.

---

### Log

Represents the logical Raft log associated with one Replica.

The Log stores the ordered history required by the Raft protocol and recovery process.

A `Log` contains ordered `LogEntry` domain objects. Physical persistence belongs to `hyperraft-storage` through `LogStorage`; segment files, fsync, page cache, and other storage internals are excluded from this domain layer.


---

### LogEntry

Represents one ordered Raft log record inside a `Log`.

`LogEntry` belongs to the Core domain model. Its physical encoding and persistence format belong to `hyperraft-storage`.

---

### StateMachine

Represents the application-provided deterministic business execution boundary hosted by a Replica.

The StateMachine:

- applies committed commands
- updates application state
- serves application queries through the runtime

The current `StateMachine.apply(Command<R>)` synchronously returns a stable business R on every replica and committed replay. Runtime encodes only an eligible local waiting result after apply; StateMachine does not publish a framework response or perform network completion. Business acceptance/rejection belongs to R. The [StateMachine contract](../05-Code-Level-Design/02-Core/06-State.md) owns this API; the earlier void-apply description predates the typed-result update.

---

### ApplicationState

Represents business state managed by the StateMachine. The application owns its lifecycle; the association does not require the StateMachine to allocate or destroy all state resources.

Examples include:

- account balances
- positions
- order state
- matching state

`ApplicationState` is a domain concept, not necessarily a required public Java interface.

---

### Snapshot

Represents a recoverable checkpoint of a Group at a defined applied position. Physical generation, storage, installation, recovery and cleanup belong to the local Replica on its Node. Same-Group Replicas may retain different checkpoint indexes.

Snapshots support:

- state recovery
- replica rebuild
- log compaction

The current file adapter isolates Snapshot storage by NodeId and GroupId. Remote archives remain future infrastructure, not another domain object.

---

### Sink

Represents a configured outbound delivery capability associated with a Group.

Sink delivery is outside the source Group's consensus quorum.

HyperRaft supports two primary Sink categories.

#### RealTimeSink

Used for low-latency delivery to another business service.

Typical example:

```text
Account Group
    -> RealTimeSink
    -> Matching Cluster
```

#### AsyncSink

Used for asynchronous delivery to messaging infrastructure.

Typical example:

```text
Account Group
    -> AsyncSink
    -> Kafka
```

Internal delivery models, cursors, queues, replay records, and backpressure structures are intentionally excluded from the core domain model.

---

## 4. Canonical Topology

The essential topology is:

```text
Cluster
├── Group
└── Node

Group
└── Replica

Node
└── Replica
```

This means:

- Cluster is the placement boundary containing Nodes and its assigned Groups.
- One Group is assigned to exactly one Cluster at a time.
- Group defines an independent Raft consistency and election boundary.
- Node provides the runtime host.
- Replica is where a Group and a Node intersect.
- Leader/Follower/Learner are Replica roles scoped to one Group.

Everything else is built around this relationship.

---

## 5. Explicitly Excluded from the Core Domain Model

The following concepts are important, but belong to later design layers:

```text
GroupMembership
Voter
Learner
Stable / Joint configuration
Leader / Follower / Candidate
Term
Vote
CommitIndex
AppliedIndex
Replication
ConsensusEngine
ReadIndex
SinkCursor
RuntimeOutput
DeliveryRecord
Agent
Thread
RingBuffer
Backpressure
Transport
Codec
Metrics
Control Plane
```

Their absence from this diagram does not mean the capability does not exist.

It means they are **protocol, runtime, transport, observability, or management concerns rather than top-level core domain entities**.

---

## 6. Design Principle

The core domain model should remain stable even when protocol and runtime implementations evolve.

The canonical relationship is therefore intentionally small:

```text
Cluster
  -> Group
  -> Replica
  <- Node
```