# HyperRaft UML Index

This directory contains implementation-facing UML views. UML does not invent architecture; every class/component shown here must already be owned by its Source of Truth.

| UML | Purpose |
|---|---|
| `01-Module-Dependencies.md` | Module dependency boundaries |
| `02-Runtime-Classes.md` | Runtime class collaboration |
| `03-Agent-Queues.md` | Agent ownership and bounded queue topology |
| `04-Write-Sequence.md` | Leader/Follower durability, replication, commit propagation and apply |
| `05-Read-Sequence.md` | Read safety and StateMachine query |
| `06-Snapshot-Sequence.md` | Exact-position capture and background persistence |
| `07-Recovery-Sequence.md` | Snapshot restore + committed Log replay + Leader catch-up |
| `08-Lifecycle-State.md` | Node lifecycle / graceful vs crash |
| `10-Sink.md` | Source committed Event → Real-time/Async Sink; independent Matching Cluster |
| `11-Sink-Runtime-Classes.md` | Internal Sink configuration, cursor and delivery-record relationships |
| [12-MVP0-Core-Raft.puml](12-MVP0-Core-Raft.puml) | MVP0 package/class/method stage projection; edit alongside the review tree |
| [12-MVP0-Core-Raft-Review-Tree.md](12-MVP0-Core-Raft-Review-Tree.md) | Flat, editable type/signature/relationship review view of the same PUML |

## Rule

If UML requires a new class, Agent, queue, or domain concept, update the owning design document first.

Descriptive Mermaid action nodes are not Java classes. Number 09 is unused because the Control Plane request sequence is owned by `../control-plane/01-Architecture-Layering.md`. ReadIndex Batching detail is in `05-Read-Sequence.md` and `../08-thread-model/13-ReadIndex-Batching.md`.
