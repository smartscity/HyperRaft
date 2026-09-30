# HyperRaft Performance Rules

Hot Path forbids per-entry allocation, boxing, temporary collections, string construction, logging, blocking locks, reflection, exceptions as normal flow, unbounded queues and blocking IO.

Prefer reusable flyweight, preallocated buffer, bounded queue, single-owner mutation, batch, sequential IO, explicit backpressure, object reuse and zero/bounded-copy.

Performance implementation does not determine package ownership.
Domain owns semantic objects/flyweights; Runtime owns Agents/lifecycle; Infrastructure owns generic queue/buffer; Codec owns physical layout.


## Compression

Hot-path compression must be bounded and allocation-controlled. LZ4 is the initial wire-capable algorithm. GZIP is forbidden on ReplicaAgent/StateAgent Hot Paths.

Bulk Snapshot/archive compression runs on background owners defined by `08-thread-model/10-Compression-Threading.md`.


## Precomputation

Move stable work out of the per-entry Hot Path.

Examples:

- pre-resolve Group → Agent ownership;
- pre-resolve peer publications/routes;
- precompute quorum/configuration metadata;
- preallocate codec/flyweight views;
- pre-size owner-local maps;
- reuse batch buffers and queue records.

Precomputation must not cache mutable protocol facts without an explicit invalidation/version rule.

## Batch / Flush Boundary

StateAgent and StorageAgent may batch bounded work to amortize overhead.

Batching changes execution mechanics, not semantic ordering.

StateAgent batch rules are defined by `08-thread-model/02-StateAgent.md`.

Storage batching must preserve the configured durability contract.

## Lock-Free / Concurrent Structures

HyperRaft's first concurrency tool is single-writer ownership, not `ConcurrentHashMap`.

Preferred order:

1. owner-local primitive/ordinary structure;
2. bounded SPSC ring buffer for one-producer/one-consumer handoff;
3. bounded MPSC only where producer cardinality requires it;
4. `ConcurrentHashMap` for genuinely shared registries;
5. Disruptor-style dependency graph only after a concrete multi-consumer requirement and benchmark evidence.

No blocking lock is allowed on the per-entry Hot Path unless separately reviewed and measured.

## Sink Latency Isolation

Real-time Sink is latency-priority but not inline downstream IO on StateAgent.

```text
StateAgent
→ preallocated Real-time Sink ring buffer
→ RealTimeSinkAgent
→ adapter / MatchClient
```

StateAgent must not wait for remote Match/Kafka acknowledgement.

Real-time and Async Sink use separate bounded queues so throughput-oriented downstream work cannot create head-of-line blocking for low-latency delivery.
