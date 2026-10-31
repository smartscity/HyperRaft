# Normal writes: final stage review and optimization results

**The retained runtime change is the bounded recent-log cache; the scheduling rotation was reverted. Architecture names do not guarantee lower latency.**

[Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462) · original `d301fd7` · retained/harness `83c9c06`

Same-host diagnostic end-to-end mean: 140.778 → 122.676 ms (-12.86%); JRaft 80.727 ms. This is the 64-inflight diagnostic observation; the fixed-work matrix is separate.

## Outcome: a retainable gain, not a general win over JRaft

**Retain the bounded recent-log cache and reject the scheduling rotation. Simultaneous Mean/P50/P99 improvement in every workload, and general superiority over JRaft, were not achieved.** The cache removes demonstrated redundant reads and long-lock coupling. Nine of ten comparable fixed-work cells have lower pooled means, but that is not nine independent significance findings: the multi-Group result reverses in one round, 32 KiB has no clear mean benefit, and the history-growth P99 regression occurs in all three rounds. Long-term retention has an explicit scope; history-sensitive tail latency remains an unresolved risk, not a passed universal performance gate.

| Fixed work / history | Original Mean / P99 ms | Cache Mean / P99 ms | JRaft Mean / P99 ms | Assessment |
|---|---|---|---|---|
| 64 inflight, 4,096 requests | 91.773 / 193.689 | 74.890 / 180.065 | 63.738 / 148.593 | Cache mean −18.40%, P99 −7.03%; mean improves in every round, but remains 17.50% above JRaft |
| 128 inflight, 4,096 requests | 183.566 / 378.709 | 140.660 / 265.534 | 158.513 / 388.277 | Pooled numbers favor cache over JRaft, but the first round loses; no stable superiority claim |
| Four Groups, 16,384 requests | 71.967 / 200.770 | 65.926 / 182.447 | 43.419 / 162.118 | Pooled cache mean −8.39%; mean/P99 reverse in round two; still slower than JRaft |
| Preload 4,096, measure 4,096 | 137.918 / 201.415 | 124.220 / 259.227 | 102.179 / 161.134 | Mean −9.93%, but P99 **+28.70%**; P99 worsens in all three rounds |
| 32 KiB requests | 490.362 / 1047.459 | 506.321 / 909.358 | 84.317 / 145.171 | Mean +3.25% with overlapping ranges: no clear mean benefit; P99.9 also worse; cache mean is about 6.00× JRaft |
| Fixed arrivals at 250/s | 12.641 / 28.385 | 11.441 / 23.959 | 1.806 / 5.434 | No drops; cache helps, but a substantial low-load latency gap remains |

Both 1,500/s and 5,000/s have bounded-driver drops and different accepted histories, explicitly `NOT_COMPARABLE_ACCEPTED_HISTORY`. In particular, cache mean 106.961 ms versus JRaft 112.820 ms at 5,000/s is not a valid win. Default 64-inflight P99.9 changes from 224.363 to 229.092 ms (+2.11%), despite the mean gain.

The separate diagnostic mean improves 140.778→122.676 ms (−12.86%), while P99 worsens 250.712→266.221 ms (+6.19%) and P99.9 worsens 282.066→482.297 ms (+70.99%). It is an instrumented, fixed-duration experiment with growing business history. It must not be subtracted from the matrix or selected as the sole conclusion because one statistic looks preferable.

## Three main mechanisms: the original cost and the remaining gap

**First, original Apply retrieval couples to the storage mutation monitor.** All 27,226 original Leader logical reads enter Segment; all 31,295 cache reads hit, with zero Segment calls. Actual read-wall mean falls 0.969102→0.008696 ms; total storage-monitor waits ≥1 ms fall 20,863.991→45.071 ms. Read intersections with request stage 12 fall 45.580→0.322 ms. This is the strongest code–observation–controlled-change evidence for the cache. The same operation intersects multiple waiting requests; this is not another independently recoverable 45 ms gain.

**Second, the dominant remaining gap is before first send: owner, storage-slot and peer-progress gates.** Cache stage 9 exceeds JRaft by **40.989 ms**, against a 41.948 ms total mean gap. This is arithmetic localization in additive intervals, not a promise that one parameter recovers 98% of the gap. Cache pre-send wait is 32.474 ms: APPEND-slot intersection 24.484, COMMIT 2.194, READ 1.318, UNKNOWN about 0.001, and outside slots 4.479 ms. The 3.051 ms owner-return intersection is already inside those slots. Send-to-ACK is another 13.280 ms, including follower durability and Leader ACK consumption, not pure network time. The configured data window is one per peer, but observed occupancy is only about 31.6%–42.5%; window size alone is not the explanation. Continuous append storage occupancy, peer progress and owner scheduling interact. The earlier rotation shortened pre-send waiting but failed to improve E2E consistently and damaged extreme tails, so it was reverted.

**Third, serial predecessor business execution amplifies waiting, with hardware and workload affecting its tails.** After caching, 61.422 ms of stage 12 intersects Leader Apply execution, including 59.778 ms of preceding business intervals. These overlap, not add. Apply task queue means are roughly 0.23–0.37 ms; the 71.641 ms request interval is not all thread-pool queueing. Account installation copies growing receipt/outbox history. In the matched history control, cache Java allocation rises from about 671 to 1,915 KiB/success and CPU from 2.247 to 3.696 ms/success. This supports history sensitivity, but does not assign each tail to a GC event or a particular copy operation. The shared two-vCPU runner limits parallelism; cross-machine network, exclusive device service and CPU/off-CPU flame graphs remain unmeasured.

These are not additive causal percentages. Architectural goals cannot substitute for execution evidence: shared threads, layering and bounded resources do not automatically remove long locks, send gates or serial state installation. JRaft has different native recovery, pipeline, queue and thread implementations. This report compares concrete configurations, not architecture names.

## What worked and what should not accumulate

- **Largest demonstrated implementation gain: the storage-owned recent-log cache.** Default fixed-work mean falls 16.883 ms and retrieval/lock coupling is directly validated. Retain the 256-entry/1 MiB payload bounds, stable metadata/health checks and safe miss path. It does not solve durability, send gates or history-sensitive tails.
- **Scheduling rotation: reverted.** In its own matched experiment, stage 9 falls 43.179→25.524 ms, while stage 12 rises 72.341→83.361 ms and admission rises 3.511→5.077 ms. E2E gains vary by round and P99.9 worsens 31.46%. A local improvement is insufficient for retention.
- **Existing batching has measured value.** Cache mean is 74.890 ms by default and 122.904 ms with Leader append ceiling one; three-node forces/success rise about 1.401→3.386. This only limits Leader client-append batches: followers can still replicate batches, explaining a three-node mean of 2.804 entries/append operation. JRaft native settings are unchanged in this ablation.
- **32 KiB is not explained by caching alone.** A 48 KiB byte ceiling cannot fit two 32 KiB requests; observed three-node append mean is 1.000. Cache forces/success are about 11.087 versus default 1.401. Cache CPU is 13.184 ms/success and Java allocation about 7,934 KiB versus JRaft 2.601 ms and 1,174 KiB (excluding native allocation); cache GC totals 3,008 ms across three samples. This locates batching, force-frequency and allocation pressure, not their exclusive causal shares. Main-matrix cache-hit probes are absent, so eviction cannot be asserted as the whole cause.
- **Commit-file removal, persistent channels and extra spinning/pools: not implemented.** Cache Leader commit-operation mean is 1.910 ms: force 1.314 and residual 0.596 ms. The 1.910 ms operation mean differs from request-weighted stage 11 at 2.036 ms; residual is not all channel open/close. Existing coalescing and recovery fences remain; any change needs a concrete gain and lifecycle/failure proof, not weaker durable commit.

## Evidence-led next steps

1. **Explain the reproduced history-growth P99 regression first.** Keep fixed history and business semantics, then correlate installation, allocation and scheduling intervals. Preserve every tail; do not simply enlarge the cache. Require mean/P99 gains not to trade against each other across three rounds and inspect P99.9. This remains OPEN.
2. **Design and test a separate bounded peer window for stage 9.** Specify request/byte limits, owner/storage-slot scheduling, stale/out-of-order ACKs, conflict fallback, term invalidation, retransmission and shutdown. Evaluate E2E plus stages 1/9/12; revert if waiting is merely displaced or tails worsen. This is not the rejected scheduling-only rotation.
3. **Isolate byte budgets and replication/encoding allocation for 32 KiB.** Measure actual batches, forces, copies, heap/native memory and peak bounds before changing bounded batching or duplicate copying. Do not blindly enlarge batches, remove force fences or add per-Group threads.

Further work needs bounded architectural experiments and measurements of uncovered paths, rather than another guessed Disruptor parameter. Dedicated machines/network and longer stable workloads are still required to separate runner, disk, network and growing-business-state limits.


[12-stage raw distributions](phase-f-stage-data.en.md) · [Fixed-work matrix](phase-f-matrix.en.md) · [Resources](phase-f-resources.en.md) · [Gates / retrieval](phase-f-gates.en.md) · [Evidence](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/README.md)

## Whole request and every measured position

![Resource paths](phase-f-resource-paths.en.svg)

![Stage comparison](phase-f-stages.en.svg)

| Position | Original Mean / P50 / P99 | Retained Mean / P50 / P99 | JRaft Mean / P50 / P99 | Retained mean delta |
|---|---|---|---|---|
| Whole request | 140.778 / 134.794 / 250.712 | 122.676 / 116.534 / 266.221 | 80.727 / 77.997 / 160.861 | -18.102 ms |
| Submission / admission queue | 2.519 / 1.667 / 15.277 | 3.057 / 1.790 / 25.168 | 0.509 / 0.139 / 5.004 | +0.538 ms |
| Accepted to business Apply | 136.737 / 131.134 / 246.009 | 117.487 / 111.336 / 255.568 | 78.422 / 75.707 / 157.338 | -19.250 ms |
| Business computation | 0.033 / 0.010 / 0.599 | 0.051 / 0.010 / 0.916 | 0.033 / 0.005 / 0.656 | +0.018 ms |
| Immutable state installation | 0.913 / 0.524 / 4.332 | 1.431 / 1.092 / 5.531 | 1.108 / 0.448 / 5.531 | +0.518 ms |
| Applied result to observed completion | 0.575 / 0.257 / 3.991 | 0.650 / 0.258 / 4.628 | 0.655 / 0.245 / 4.369 | +0.075 ms |
| Storage setup / queue | 0.470 / 0.167 / 3.391 | 0.480 / 0.172 / 3.925 | 0.584 / 0.245 / 5.182 | +0.010 ms |
| Leader synchronous log persistence | 2.542 / 1.987 / 8.376 | 3.035 / 2.442 / 8.969 | 0.967 / 0.580 / 4.619 | +0.494 ms |
| First send to first successful ACK | 11.970 / 10.432 / 32.154 | 13.280 / 12.266 / 34.259 | 4.468 / 3.267 / 22.475 | +1.310 ms |
| Accepted to commit dispatch | 33.453 / 24.712 / 133.660 | 45.846 / 39.907 / 128.736 | 4.856 / 3.575 / 23.985 | +12.393 ms |
| Commit storage queue | 0.323 / 0.113 / 2.530 | 0.291 / 0.108 / 2.210 | N/A | -0.032 ms |
| Commit metadata persistence | 1.935 / 1.454 / 5.526 | 2.036 / 1.661 / 6.414 | N/A | +0.101 ms |
| Commit dispatch to business Apply | 103.284 / 102.441 / 220.838 | 71.641 / 60.949 / 223.447 | 73.565 / 71.300 / 150.899 | -31.643 ms |

Rows 1–5 partition the request; 2=9+12. Rows 6–12 overlap or nest and cannot be added again; percentiles never add. Row 12 starts at commit dispatch to storage, not durable completion. Existing Apply work may observe the newly durable prefix before this owner callback.

![Mean change decomposition](phase-f-waterfall.en.svg)

## Per position: what improved, what remains and how to improve it

Numeric changes are observations; mechanisms come from code and independent probes. One background operation can intersect multiple request waits, so each delta is not an independent optimization gain.

| # | Same-host observation (Mean / P99 delta) | Mechanism and evidence limit | Improvement and validation direction |
|---|---|---|---|
| 1. Submission / admission queue | Vs original: mean worsened, P99 worsened. Original→cache +0.538 / +9.891 ms; cache−J +2.548 / +20.164 ms | Bounded admission, owner acceptance and storage gates all contribute; this is not pure encoding or Disruptor time. | Keep backpressure; separate offer, queue residence and owner-return timing before adding wakeup/spin changes. |
| 2. Accepted to business Apply | Vs original: mean improved, P99 worsened. Original→cache -19.250 / +9.560 ms; cache−J +39.065 / +98.230 ms | Parent interval equal to rows 9 + 12; it is not a third independent cost. | Optimize the concrete mechanisms in rows 9 and 12 and reconcile each request. |
| 3. Business computation | Vs original: mean worsened, P99 worsened. Original→cache +0.018 / +0.317 ms; cache−J +0.018 / +0.259 ms | Both engines execute the same account calculation at Apply; ordinary writes were not changed to precomputation. | Preserve calculation placement and business semantics. |
| 4. Immutable state installation | Vs original: mean worsened, P99 worsened. Original→cache +0.518 / +1.199 ms; cache−J +0.323 / -0.000 ms | Installing immutable accounts, receipts and outbox copies growing history; its service time also delays later requests. | If fixed-history controls confirm this limit, separately evaluate shared business-state structures while preserving idempotency, ordering, snapshots and outbox. |
| 5. Applied result to observed completion | Vs original: mean worsened, P99 worsened. Original→cache +0.075 / +0.638 ms; cache−J -0.005 / +0.259 ms | HyperRaft adapter polls committed/applied/receipt state; JRaft uses an FSM closure. This interval includes adapter differences. | Measure full SDK/RPC latency separately; do not generalize polling cost to the production Raft core. |
| 6. Storage setup / queue | Vs original: mean worsened, P99 worsened. Original→cache +0.010 / +0.534 ms; cache−J -0.104 / -1.257 ms | Storage preparation/queueing on shared workers; already overlaps request intervals, not an extra additive cost. | Correlate queue distributions, CPU and force tails; do not add a pool per Group. |
| 7. Leader synchronous log persistence | Vs original: mean worsened, P99 worsened. Original→cache +0.494 / +0.593 ms; cache−J +2.068 / +4.351 ms | WAL, data force, atomic metadata publication, software and locks contribute; JRaft uses a different native RocksDB layout. | Use append-1 ablation and observed batch/force counts; do not delete recovery fences or add a fixed sleep. |
| 8. First send to first successful ACK | Vs original: mean worsened, P99 worsened. Original→cache +1.310 / +2.105 ms; cache−J +8.811 / +11.784 ms | Includes transport, follower queues/durability and Leader ACK consumption; it is not network RTT. | Separate pre-send from post-send waits; any pipeline must also check ACK tails, retries and fallback. |
| 9. Accepted to commit dispatch | Vs original: mean worsened, P99 improved. Original→cache +12.393 / -4.924 ms; cache−J +40.989 / +104.751 ms | Owner storage slots, peer progress/single-flight gates and quorum advancement contribute; local disk and eligible fast sends already overlap. | Next evaluate a separately designed bounded peer window: request/byte limits, stale ACKs, conflict fallback and term invalidation; do not restore the rejected scheduling-only rotation. |
| 10. Commit storage queue | Vs original: mean improved, P99 improved. Original→cache -0.032 / -0.320 ms; J: N/A | Commit operation queueing on shared storage workers. JRaft has no independently equivalent file interval; N/A is not zero. | Keep highest-committable-index coalescing; intersect its interval with request waits instead of adding it again to row 12. |
| 11. Commit metadata persistence | Vs original: mean worsened, P99 worsened. Original→cache +0.101 / +0.887 ms; J: N/A | Temporary metadata file force, rename and directory force; the same storage lock could block reads of older committed entries. | Cache hits now avoid the unrelated long mutation lock; misses remain safe. Format/durability simplification needs a separate failure-model and migration review. |
| 12. Commit dispatch to business Apply | Vs original: mean improved, P99 worsened. Original→cache -31.643 / +2.609 ms; cache−J -1.924 / +72.548 ms | From commit dispatch to business start: commit publication, Apply queueing, prior business work, retrieval and decode; not a single read I/O. | Retain verified recent-log reuse; distinguish residual read/execution/uncovered intersections instead of blaming the whole parent interval on disk or GC. |

## Actual full path and concurrency

```mermaid
sequenceDiagram
    participant C as Driver / embedded ingress
    participant O as Shared Replica owner
    participant W as Shared storage workers
    participant L as FileLogStorage owner
    participant N as Aeron / Follower
    participant A as Shared State stripe
    C->>C: Encode and copy payload
    C->>O: Bounded append mailbox
    O->>O: Validate, reserve indexes, prepare peer gates
    par Local durability
        O->>W: Submit immutable append batch
        W->>L: WAL force then metadata publication
        L-->>O: Durable append receipt
    and Eligible replication
        O->>N: Send immutable batch when peer gate allows
        N->>N: Follower durable append
        N-->>O: Matching ACK through bounded inbox
    end
    O->>O: Local durable plus current-term quorum
    O->>W: Dispatch commit publication
    W->>L: Temp file force, rename, directory force
    L->>L: Publish durable commitIndex
    opt No active Apply task
        W-->>O: Completed operation
        O->>A: Coalesced CommittedApply task
    end
    Note over L,A: Active Apply may observe durable commit before owner callback
    loop Ordered committed entries
        A->>L: Synchronous entry lookup on State thread
        alt Retained cache hit with stable metadata and health
            L-->>A: Immutable LogEntry via short cache lock
        else Original runtime or safe cache fallback
            L->>L: Mutation monitor, segment read, CRC and reconstruction
            L-->>A: Immutable LogEntry
        end
        A->>A: Payload copy, decode, calculate, install, appliedIndex
    end
    C->>C: Verify committed/apply receipt then complete result
```

Calling L accesses the storage object, not a thread hop: original/miss reads run synchronously on the State stripe. Disk and eligible network sends already overlap; an early ACK cannot bypass local durability or quorum.

```mermaid
flowchart LR
    subgraph BEFORE["Original HyperRaft"]
        direction TB
        B0["1 Admission<br/>2.519 ms"]
        B1["9 Before commit<br/>33.453 ms"]
        B0 --> B1
        B2["12 Before business Apply<br/>103.284 ms"]
        B1 --> B2
        B3["3 Compute<br/>0.033 ms"]
        B2 --> B3
        B4["4 Install<br/>0.913 ms"]
        B3 --> B4
        B5["5 Completion<br/>0.575 ms"]
        B4 --> B5
    end
    subgraph AFTER["Retained-cache HyperRaft"]
        direction TB
        C0["1 Admission<br/>3.057 ms"]
        C1["9 Before commit<br/>45.846 ms"]
        C0 --> C1
        C2["12 Before business Apply<br/>71.641 ms"]
        C1 --> C2
        C3["3 Compute<br/>0.051 ms"]
        C2 --> C3
        C4["4 Install<br/>1.431 ms"]
        C3 --> C4
        C5["5 Completion<br/>0.650 ms"]
        C4 --> C5
    end
    BEFORE ~~~ AFTER
```

Only additive request-time partitions are shown; parallel disk and network operations are not forced into a serial execution chain.

## Retained and rejected changes

| Phase | Implementation / experimental decision | Evidence |
|---|---|---|
| A | The original one-run P99 advantage did not reproduce consistently; no assumed architectural superiority. | [Phase A](phase-a.zh-CN.md) |
| B | RecentLogEntries: 256 entries / 1 MiB payload, owned by Storage. Repeated diagnostics support retrieval reuse; applicability is bounded by this matrix. | [Phase B](phase-b.en.md) |
| C | Fair rotation shortened pre-send waits but E2E gains were inconsistent across rounds and P99.9 worsened 31.46%; reverted without layering a multi-window protocol. | [Phase C](phase-c-scheduler.en.md) |
| D/E | Preserve commit recovery fences, existing coalescing, shared workers and backpressure; residual timing did not justify persistent channels or busy spinning. | [D/E review](phase-d-e.en.md) |
| F | Matched work, history, payload, shared Groups, arrival rates and separate cold/warm reads; no production runtime change. | [Matrix](phase-f-matrix.en.md) |

## Cache mechanism, cost and safety boundary

The original FileLogStorage.entry/entries path acquires the mutation monitor, can wait for unrelated append/commit force, then reads segments, checks CRC and reconstructs entries. RecentLogEntries owns FIFO eviction, count/byte budgets, contiguous-range lookup and invalidation. A committed hit verifies stable durable metadata and health before returning without the unrelated long mutation lock. Defensive payload copying, business decoding and computation remain.

Costs are up to 1 MiB payload plus object/map overhead per replica/Group, a short cache lock and miss checks—not 1 MiB for the entire cluster. Large payloads, working sets, reopen and eviction can reduce benefits. The cache changes no WAL/metadata force policy and is not recovery authority. Phase B preserves truncation, replacement, snapshot, compaction, poisoning and reopen evidence.

## Unmeasured substeps and profiling limits

Exclusive Mean/P50/P99 for encoding, admission validation, offer, owner wakeup, index reservation and business decoding are NOT_MEASURED. They sit within rows 1/9/12; parent times cannot be repeated as their costs. Force, thresholded monitor waits, Apply read/execute, peer gates and wait-window intersections come from diagnostics. CPU/off-CPU flame graphs are NOT_MEASURED. GC/OS spikes can cross steps; temporal overlap alone does not prove causation.

This run has no isolated cross-machine RTT, hardware power-loss validation or long steady-state capacity proof. Weaker durability modes were not run; unsupported symmetric modes are not invented. Short fixed-arrival observations still contain growing business history.

## Code and thread ownership index

- [Admission](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java)
- [Owner/storage gates](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java)
- [Storage operation owner](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java)
- [Replication/commit](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java)
- [Peer flight identity](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java)
- [Apply scheduling](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/CommittedApply.java)
- [Ordered retrieval](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java)
- [Durable log/cache](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Cache owner](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/RecentLogEntries.java)
- [Atomic publication](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java)
- [Business state](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java)
- [HyperRaft completion adapter](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java)
- [JRaft completion adapter](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java)

The Replica owner advances multiple Groups serially; shared storage workers execute blocking I/O; shared State stripes preserve per-Group order. Aeron/Follower and native JRaft workers retain their ownership. No per-Group application worker was added.

## Threads, queues and cross-stage effects

```mermaid
flowchart TB
    C["Driver / embedded ingress"] --> Q["Bounded Disruptor mailbox"]
    Q --> O["Shared Replica owner / per-Group serial state"]
    O --> W["Bounded shared storage executor"]
    W --> D[("WAL / metadata / directory force")]
    O --> N["Aeron / native transport / durable Follower ACK"]
    N --> Q
    W --> O
    O --> A["Coalesced task / shared State stripe"]
    A --> H["Cache hit / short lock / payload copy"]
    A --> M["Safe miss / mutation monitor / segment read"]
    D -. "May block a concurrent miss" .-> M
    H --> B["Ordered decode / compute / immutable install"]
    M --> B
    B --> C
    J["JVM GC / safepoint / OS scheduling"] -. "Possible cross-stage influence; not proven attribution" .-> A
    J -.-> O
    J -.-> W
    classDef memory fill:#dcfce7,stroke:#15803d
    classDef disk fill:#ffedd5,stroke:#b45309
    classDef network fill:#dbeafe,stroke:#2563eb
    classDef queue fill:#e2e8f0,stroke:#475569
    classDef jitter fill:#f3e8ff,stroke:#9333ea
    class H,B memory
    class D,M disk
    class N network
    class Q,O,W,A queue
    class J jitter
```

## A real tail: predecessor work, not an automatic disk or GC label

Request 1103 in diagnostic sample `1-5-CANDIDATE` takes **515.845 ms**, including **500.306 ms** in stage 12. Same-Leader State-thread intersections show **0.521 ms** in retrieval, **455.512 ms** in Apply execution and **44.273 ms** uncovered. Prior business accounts for **450.821 ms**, a subset of execution. The largest intersecting installations are about 15.086, 12.725 and 12.456 ms: a sequence of predecessor work amplifies the wait. This locates the tail but does not split installation wall time into exclusive CPU, GC and OS preemption.

The sample has 17 requests above 500 ms around request IDs 1098–1116; they are not all in the final 64 drained requests. Maximum sample GC pause is 54.968 ms and maximum observed force is 6.562 ms. Those maxima alone do not explain the 500 ms wait. All tails remain in [tails.json](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/tails.json); exact intersections are in [tail-focus.json](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/tail-focus.json).

For the default fixed-work cell, process CPU time divided by the same bracket wall time and two vCPUs yields 94.20%–94.84% for original HyperRaft, 94.51%–95.63% for cache and 97.47%–97.86% for JRaft across three samples. The runner is CPU-busy; this does not make every wait CPU service time or justify extra threads/spinning. Counters include the three replicas and driver in one JVM.

## Correctness, reproducibility and acceptance limits

| Check | Actual evidence | Outcome |
|---|---|---|
| Original / retained / common harness | Original d301fd7; retained/harness 83c9c06; source, binary and external-dependency hashes before/after | PASS; retained production main sources exactly match 5e10100 |
| Runtime / Storage regression | This Actions run: 132 / 59 tests, zero failures/errors/skips | PASS, not formal protocol proof |
| Benchmark correctness / native probes | This run: 26 tests; 2 original and 4 retained explicit probes | PASS, zero failures/errors/skips |
| Account history and success | All 108 samples verify all replicas, receipts/outbox, versions, balances, order and committed Apply | PASS; local append Future is not business success |
| Overload and failures | Every intention retained; pre-submission DRIVER_DROP separate; no submitted failures, hidden tails or measurement reruns | PASS; two overload cells have no latency ranking |
| Raw archive and reducers | Full ZIP SHA256, both raw manifests, 18 complete diagnostics and 120 matrix samples | Local recomputation PASS; no native signal-dump interference |
| Diagnostic blind spot | Candidate sample 3.5 has one UNKNOWN storage slot; mean pre-send overlap about 0.001 ms | UNKNOWN retained, not zeroed; protocol retransmissions are zero for both HyperRaft variants in this run |
| Cache failure boundaries | Phase B's full snapshot includes 59 Storage, Runtime/198 integration and truncation/replacement/snapshot/compaction/poison/reopen evidence | Prior proof is identified, not relabelled as a new full run; this run repeats the 59/132 regression scopes |
| Build | Remote baseline 2m6s, candidate 2m39s; final affected local build/installDist 2m42s | PASS; a new whole-repo Phase F clean build is NOT_RUN |
| Python / documents | Remote and local Python: 75 passing tests each; final link/graphics evidence recorded separately | Repeated executions are not counted as distinct tests |
| Formal capacity / hardware power loss / weaker durability / CPU and off-CPU flame graphs | Not executed or not measured | NOT_RUN / NOT_VERIFIED / NOT_MEASURED |

See [run validation](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/validation.json), [local correctness](../../evidence/2026-10-31-normal-write-optimization/phase-f-local/README.md), and [Phase B](phase-b.en.md). Three replicas share one JVM on a two-vCPU EPYC 7763 hosted runner, Java 21.0.13, 1 GiB heap and ext4. Three rounds are descriptive repeats, not independent-machine confidence intervals. Both preserve native durability and committed-Leader-Apply success, but storage layout, internal batching and native observation cost differ; missing JRaft force/queue observations remain N/A.
