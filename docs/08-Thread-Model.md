# HyperRaft Thread Model

This document is the Source of Truth for Agent ownership, thread mapping, cross-Agent handoff, queues, and backpressure.

HyperRaft uses the Aeron-style Agent model.

These Agents are HyperRaft runtime components, not Aeron framework classes.

## 1. Runtime Model

```mermaid
flowchart LR
    INPUT["Peer / API Input"] --> RA["ReplicaAgent"]

    RA -->|"Durability Work"| STA["StorageAgent"]
    STA -->|"Durability Completion"| RA

    RA -->|"Committed State Work"| SA["StateAgent"]
    SA -->|"Applied Progress"| RA

    SA --> SM["StateMachine"]
    SA --> MS["ManagedState"]

    MS -->|"capture"| SNAP["Snapshot"]
    SNAP --> SPA["SnapshotAgent"]
    SPA -->|"Persistence Work"| STA
```

## 2. Agent Responsibilities

| Agent | Responsibility | Does Not Own |
|---|---|---|
| `ReplicaAgent` | Drives Raft protocol processing for multiple local Replicas | Blocking storage IO, application-state mutation |
| `StateAgent` | Executes StateMachine and owns ManagedState mutation | Raft protocol decisions, physical storage |
| `StorageAgent` | Executes Log/Snapshot physical durability work | Raft protocol decisions, application behavior |
| `SnapshotAgent` | Executes expensive background Snapshot processing | Online mutable State, Raft protocol decisions |

### ReplicaAgent — Raft Protocol Driver

A ReplicaAgent drives multiple local Replicas.

Responsibilities:

- poll peer/API ingress assigned to the Agent;
- drive election, heartbeat, Log Replication, commit, and read-safety protocol processing;
- process protocol timers;
- dispatch durability work to StorageAgent;
- dispatch committed application work to StateAgent;
- consume durability and state progress;
- propagate explicit backpressure.

ReplicaAgent does not execute application StateMachine logic or blocking storage IO.

### StateAgent — Managed State Executor

A StateAgent owns ManagedState mutation for its assigned Groups.

Responsibilities:

- execute committed Commands in Log order;
- invoke `StateMachine.apply(state, command)`;
- execute Query after read safety is established;
- invoke `StateMachine.query(state, query)`;
- advance `appliedIndex`;
- capture a consistent Snapshot through ManagedState;
- restore ManagedState during Recovery.

### StorageAgent — Persistence Executor

StorageAgent owns physical durability work.

Responsibilities:

- append Log data;
- batch sequential IO;
- force / fsync;
- publish durability completion;
- read persisted data required by Recovery;
- persist Snapshot output according to Storage ownership.

### SnapshotAgent — Snapshot Worker

SnapshotAgent owns expensive background Snapshot work.

Responsibilities:

- process a stable Snapshot captured by StateAgent / ManagedState;
- serialize and prepare Snapshot data;
- coordinate verification;
- hand physical persistence to Storage ownership.

SnapshotAgent must never reread mutable online State to reconstruct an earlier capture point.

## 3. Agent Cardinality

There is never one Agent or thread per Group.

A Node owns a small configured number of Agents, and each Agent drives many Groups.

```mermaid
flowchart TB
    NODE["HyperRaft Node"]

    NODE --> RA["ReplicaAgent × R"]
    NODE --> SA["StateAgent × S"]
    NODE --> STA["StorageAgent × P"]
    NODE --> SPA["SnapshotAgent × K"]

    RA --> REPLICAS["Replica Group-1..N"]
    SA --> STATES["ManagedState Group-1..N"]
```

Exact Agent counts are runtime configuration.

Group assignment to an Agent remains stable while that Agent owns the Group's mutable state.

## 4. Single-Owner Mutation

| State | Owner |
|---|---|
| Replica `role` | `ReplicaAgent` |
| Replica `currentTerm` | `ReplicaAgent` |
| Replica `votedFor` | `ReplicaAgent` |
| `commitIndex` | `ReplicaAgent` |
| Protocol progress | `ReplicaAgent` |
| `ManagedState` | `StateAgent` |
| `appliedIndex` | `StateAgent` |
| Physical Log append state | `StorageAgent` |
| fsync / durability state | `StorageAgent` |
| Background Snapshot processing | `SnapshotAgent` |

Cross-Agent code must not mutate another Agent's owned state directly.

## 5. Cross-Agent Handoff

```mermaid
flowchart LR
    RA["ReplicaAgent<br/>role / term / vote / commitIndex"]
    SA["StateAgent<br/>ManagedState / appliedIndex"]
    STA["StorageAgent<br/>Log IO / fsync"]
    SPA["SnapshotAgent<br/>Snapshot processing"]

    RA -->|"State Work Queue"| SA
    SA -->|"State Progress Queue"| RA

    RA -->|"Durability Work Queue"| STA
    STA -->|"Durability Completion Queue"| RA

    SA -->|"Snapshot Work Queue"| SPA
    SPA -->|"Persistence Work"| STA
```

| Channel | Producer | Consumer | Purpose |
|---|---|---|---|
| Durability Work | `ReplicaAgent` | `StorageAgent` | Log append / durability request |
| Durability Completion | `StorageAgent` | `ReplicaAgent` | Durable Log/index completion |
| State Work | `ReplicaAgent` | `StateAgent` | Committed Log range / safe Query |
| State Progress | `StateAgent` | `ReplicaAgent` | `appliedIndex` / state progress |
| Snapshot Work | `StateAgent` | `SnapshotAgent` | Stable Snapshot handle/reference |
| Snapshot Persistence | `SnapshotAgent` | `StorageAgent` | Persist prepared Snapshot |
| Snapshot Completion | `StorageAgent` | Runtime owner | Durable Snapshot completion |

Concrete queue-record fields belong to `07-Data-Structures.md` after each channel contract is frozen.

## 6. Queue Rules

Every cross-Agent queue must be:

- bounded;
- preallocated where practical;
- explicit about producer/consumer cardinality;
- explicit about ownership transfer;
- explicit about full-queue behavior;
- safe against stale handles or generations.

A multi-field record is published atomically as one logical slot.

Consumers must never observe a partially written record.

No unbounded executor queue is allowed on the runtime path.

## 7. Backpressure

Backpressure is part of correctness and capacity control.

| Condition | Behavior |
|---|---|
| Durability queue full | Stop accepting additional work that requires durability |
| State queue full | Stop dispatching additional committed application work |
| Snapshot queue full | Defer Snapshot work; do not asynchronously reread mutable State |
| Transport backpressure | Return control to protocol ownership; do not silently drop required data |

Backpressure propagates toward ingress.

## 8. Read Path

```mermaid
sequenceDiagram
    participant API
    participant RA as ReplicaAgent
    participant SA as StateAgent
    participant MS as ManagedState
    participant SM as StateMachine

    API->>RA: Query
    RA->>RA: Establish safe read position
    RA->>RA: Wait until appliedIndex >= safeIndex
    RA->>SA: Dispatch Query
    SA->>MS: state()
    MS-->>SA: State
    SA->>SM: query(state, query)
    SM-->>SA: Response
    SA-->>API: Response
```

Read safety belongs to Raft protocol processing.

ManagedState owns application State.

StateMachine owns application query behavior.

## 9. Snapshot Path

```mermaid
sequenceDiagram
    participant SA as StateAgent
    participant MS as ManagedState
    participant SPA as SnapshotAgent
    participant STA as StorageAgent

    SA->>SA: Capture exact applied position
    SA->>MS: capture()
    MS-->>SA: Snapshot
    SA->>SPA: Snapshot
    SPA->>SPA: Serialize / prepare / verify
    SPA->>STA: Persist Snapshot
    STA-->>SPA: Durable completion
```

Snapshot and its Raft position must refer to the same applied state.

## 10. Recovery Startup

```mermaid
flowchart LR
    A["Open / Verify Storage"] --> B["Locate recoverable Snapshot + Log"]
    B --> C["Restore ManagedState"]
    C --> D["Replay committed Log suffix"]
    D --> E["Establish Replica state"]
    E --> F["Start Peer / API ingress"]
```

A Group must not accept normal traffic before recoverable state is established.

## 11. Shutdown

```mermaid
flowchart LR
    A["Stop new ingress"] --> B["Drain protocol work"]
    B --> C["Drain state work"]
    C --> D["Complete required durability"]
    D --> E["Stop Snapshot background work"]
    E --> F["Close Storage / Transport"]
```

## 12. Rules

- single-owner mutation;
- no thread per Group;
- bounded cross-Agent handoff;
- no hidden executor;
- explicit backpressure;
- no mutable domain object shared across owners for convenience;
- performance optimization must not collapse Domain and Runtime ownership.
