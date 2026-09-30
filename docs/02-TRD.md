# HyperRaft TRD

## Goals
Learn Raft/JRaft semantics: Election, Heartbeat, Log Replication, Commit, Membership, Snapshot, Recovery, Linearizable Read.

Learn Aeron discipline: Single Writer, Agent, Bounded Queue, Preallocation, Flyweight, Low Allocation, Batch, Sequential IO, Explicit Backpressure.

Avoid NodeImpl/FSMCaller/Closure God Classes, per-Group thread pools, RocksDB default Raft Log, object-materialized Hot Path, Manager/Helper/Utils/Context dumping grounds.

## Core
Core = pure Raft semantic domain + protocol algorithms.

Core has no Agent/thread, Queue, IO, Storage/Transport implementation, file, business schema, Client or deterministic metadata.

Core != Codec. Core does not depend on Codec.

## Runtime
Runtime execution ownership is defined by `08-thread-model/00-README.md`.

ReplicaAgent drives protocol processing; StateAgent owns application execution; StorageAgent owns local durability; SnapshotAgent owns background snapshot work; AsyncSinkAgent isolates asynchronous publishing; ArchiveAgent isolates remote archive IO.

Transport/Storage/State/Snapshot/Sink/Archive remain outside Core.

Do not introduce generic Plan/Output/Action bags as domain models.

## Design Discipline
Requirements → Protocol Capabilities → Domain → Class/Method → Runtime.

A protocol feature becomes a class only when ownership, state, lifecycle, invariant and responsibility justify it.

See `09-Raft-Protocol.md`.

## State Architecture

```text
Application
StateMachine
  ├── apply
  └── query
        │
        ▼
ManagedState
  ├── owns application State
  ├── capture
  ├── restore
  └── release
        │
        ▼
Snapshot
        │
        ▼
Runtime / Codec / Storage
```

Responsibilities:

- `StateMachine` owns application behavior.
- `ManagedState` owns application-state lifecycle.
- `Snapshot` represents complete recoverable state at an exact Log position.
- Runtime / Codec / Storage own physical snapshot processing and durability.

The default application API exposes State, Command, Query, and StateMachine behavior while HyperRaft manages the lifecycle mechanics.

Future advanced state implementations may customize COW, MVCC, off-heap, or snapshot representation without changing the default StateMachine contract.

## Discovery Architecture

```text
Bootstrap Configuration
        ↓
NodeDiscovery
        ↓
NodeId → Endpoint
        ↓
Transport
```

Group membership is a separate concern:

```text
Group
  ↓
Configuration
  ↓
NodeId[]
  ↓
Membership Change
```

The boundaries are strict:

```text
Discovery  = where a Node is
Membership = which Nodes belong to a Group
```

A registry event must not directly change Raft membership.

The default discovery implementation is static configuration.

The SPI allows future adapters for external registries or a HyperRaft Control Plane without introducing those systems into Raft Core.
