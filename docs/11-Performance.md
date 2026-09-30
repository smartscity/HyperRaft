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


## ReadIndex Batching v1 benchmark gate

ReadIndex Batching is a first-release requirement. Use identical hardware, 3-voter topology, durability contract, state-machine workload, client concurrency, serialization and read/write mix when comparing with JRaft. Report P50/P99 read/write latency, sustained QPS, CPU%, GC, admission rejects and quorum confirmations per 1000 reads. Compare 1/16/64/256 concurrency with batching enabled/disabled; add term-change, member joint-transition, follower lag and saturated bounded queue tests. HyperRaft may optimize only after correctness equivalence; do not assert superiority without measured results. See `08-thread-model/10-ReadIndex-Batching.md`.

## Low-level structure rules retained from prior reviews

- single-writer ownership is preferred over concurrent containers; `ConcurrentHashMap` is reserved for genuinely shared registries, not owner-local Replica/Application State;
- SPSC handoff uses a preallocated ring/array structure; MPSC/Disruptor is used only when producer cardinality actually requires it and benchmark evidence justifies the complexity;
- fixed multi-field runtime records use one-slot claim/write/release publication;
- hot-path temporary object creation, captured lambdas, Streams and formatting are avoided unless measurement proves the cost irrelevant;
- padded counters/sequence fields are used where measured false sharing exists;
- performance-motivated complexity requires benchmark evidence.
