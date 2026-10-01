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
Supplier<? extends StateMachine> per local Group
        │
        ▼
StateAgent drives lifecycle
        │
        ▼
StateMachine
  ├── owns private application State
  ├── initialize / restore / close
  ├── apply
  ├── query
  └── capture → business Snapshot → close
        │
        ▼
Snapshot
        │
        ▼
Runtime / Codec / Storage
```

Responsibilities:

- `StateMachine` owns application behavior, state, capture/restore and resource release; `StateAgent` drives its lifecycle.
- `Snapshot` represents business state only; Runtime metadata and the published storage artifact supply the exact Raft recovery boundary.
- Runtime / Codec / Storage own physical snapshot processing and durability.

The application API exposes StateMachine, Command, Query, Result and business Snapshot. `GroupRegistration` holds `Supplier<? extends StateMachine>`; StateAgent obtains a distinct instance for each local Group replica, initializes it, restores a Codec-decoded verified business Snapshot if present, replays the committed suffix, then opens service. Runtime maintains the corresponding Raft metadata separately. Failures close the instance without serving empty state. Leadership changes do not create another instance.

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
