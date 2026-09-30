# HyperRaft Performance Rules

Hot Path forbids per-entry allocation, boxing, temporary collections, string construction, logging, blocking locks, reflection, exceptions as normal flow, unbounded queues and blocking IO.

Prefer reusable flyweight, preallocated buffer, bounded queue, single-owner mutation, batch, sequential IO, explicit backpressure, object reuse and zero/bounded-copy.

Performance implementation does not determine package ownership.
Domain owns semantic objects/flyweights; Runtime owns Agents/lifecycle; Infrastructure owns generic queue/buffer; Codec owns physical layout.


## Compression

Hot-path compression must be bounded and allocation-controlled. LZ4 is the initial wire-capable algorithm. GZIP is forbidden on ReplicaAgent/StateAgent Hot Paths.

Bulk Snapshot/archive compression runs on background owners defined by `thread-model/09-Compression-Threading.md`.
