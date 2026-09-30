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
ReplicaAgent drives local Replica protocol processing and runtime effects. Storage/Transport/State/Snapshot remain outside Core.

Do not introduce generic Plan/Output/Action bags as domain models.

## Design Discipline
Requirements → Protocol Capabilities → Domain → Class/Method → Runtime.

A protocol feature becomes a class only when ownership, state, lifecycle, invariant and responsibility justify it.

See `10-Raft-Protocol.md`.
