# HyperRaft write performance plan: reach JRaft parity, then qualify the 2× target

Status: **PROPOSED; design only. Implementation, new tests, build and Benchmark: NOT RUN.** This document changes no persistence, public API or wire contract. Public extensions and format changes require their owning design review. [中文版](Write-Path-Performance-Plan-2026-11-14.md)

## 1. Selected architecture

**Drive networking and Raft in one bounded duty cycle; share owned immutable log data between asynchronous storage and replication; encode and write contiguous batches; deliver a terminal result promptly.** Keep disk I/O, business Apply and external callbacks isolated from the protocol lane. First remove work and handoffs per request, then separately consider fewer physical durability boundaries.

This supports the original Aeron/SBE/Agrona and non-RocksDB direction. These components do not guarantee superior end-to-end performance. **Parity is an adoption gate; Mean ≤ JRaft/2 with P99 ≤ JRaft is the second gate.** Both require matched resources, workload, concurrency and success conditions.

HyperRaft still qualifies commit against its local durable prefix and persists commitIndex before Apply. JRaft's ordinary internal dependencies differ. Preserving these contracts means the minimum dependency paths are not identical. If required durability dominates the remaining gap, report that limit rather than remove safety work to claim success.

## 2. Measured baseline and engineering budgets

Evidence: completed [Actions 43551596129](https://github.com/smartscity/HyperRaft/actions/runs/43551596129), [English report](../benchmark/analysis/2026-11-14-owner-turn-progress/README.en.md), and [pooled data](../benchmark/analysis/2026-11-14-owner-turn-progress/pooled-fixed.json). Measured source: `6739eb6`; the production code reviewed at `f334377` is equivalent. These are prior measurements, not a new run.

| Agent-free workload | H Mean / P99 ms | J Mean / P99 ms | Parity Mean ceiling | 2× Mean ceiling |
|---|---:|---:|---:|---:|
| default | 21.881 / 61.226 | 12.008 / 29.178 | 12.008 ms | 6.004 ms |
| history | 13.062 / 25.139 | 7.927 / 15.990 | 7.927 ms | 3.964 ms |

Recalculate ceilings from each new matched JRaft control; these are not fixed SLAs. Qualify both workloads independently. The current setup uses three replicas in one JVM, real same-host networking, two logical CPUs, concurrency 64, per-peer window 1, and batch limits of 32 entries / 49,152 bytes. Both engines average approximately 1.9 logical CPUs during their resource windows. [Derivation](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/measured-review.json)

| CPU per request | Current H | Current J | Reduction to match J | Half-J engineering budget |
|---|---:|---:|---:|---:|
| default | 0.695 ms | 0.393 ms | about 43% | about 0.197 ms; about 72% below H |
| history | 0.407 ms | 0.260 ms | about 36% | about 0.130 ms; about 68% below H |

These budgets apply to CPU-constrained capacity reasoning and include the workload, driver and all replicas. They are neither universally necessary nor sufficient for halving latency. Removing a getter clone alone cannot justify the target. Current allocation is H 19.151 / 19.231 KiB/op versus J 15.771 / 15.724; first aim for H ≤ J, then qualify each structural allocation budget.

The diagnostic continuous interval **request entry → first SENT marker**, positions 1 + 9A, was **18.085 ms before, 18.088 ms after, versus J 3.635 ms**. Admission improved while the following stage worsened by approximately the same amount. Qualify the continuous interval and agent-free E2E, not position 1 alone. Only adjacent interval Means from the same cohort are added; never add P99s or transfer diagnostic proportions to agent-free E2E.

The send endpoints also differ: H records SENT after outbound admission, while J records SEND at entry to `appendEntries`; neither is a wire timestamp. Adding 1+9A removes the admission split mismatch, not this endpoint mismatch. A2 must retain the original markers and separately record actual successful publication rather than silently moving the endpoint.

## 3. Target execution structure

![Current and target execution structure](assets/write-performance-plan-2026-11-14/architecture.en.svg)

Legend: 🌐 network, 💾 disk, 🧠 memory/encoding, ⚙ execution. The left side shows deferred ordinary APPEND; already-running storage is not blocked by that start order. This is a structural proposal, not a timing chart. Parallel branches cannot be added to estimate speedup. [Mermaid source](assets/write-performance-plan-2026-11-14/architecture.en.mmd)

| Dimension | Current H | JRaft comparison boundary | Target H |
|---|---|---|---|
| Admission / durability | Already decoupled; accepted-memory replication already works | Memory registration and disk consumption are separate | Preserve this; improve service cost and subsequent handoffs |
| Network / protocol | Inbound transfers to protocol; outbound waits for another network loop | Exact J thread handoff counts are not asserted; its measured entry-to-send interval is shorter | Bounded receive, protocol work and publication in one shared duty cycle |
| Buffers | Direct outer publication, heap aggregation and clones inside | No SBE/direct-buffer advantage has been established for this J control | Encode the inner payload into its final target with explicit ownership |
| Storage | Custom WAL, per-record writes, batch force, separate durable metadata | J uses synchronous RocksDB, not memory-only storage | Contiguous writes in the existing format; separately review a unified WAL |
| Results | Per-entry Apply notification exists; premature notices and cleanup barriers remain | J also returns actual business results after Apply | Notify only when potentially terminal; deliver each retired receipt promptly |

## 4. A: network and protocol advance in one cycle

Targets positions 1, 9A and 8.5, while allowing position 6 to start earlier. Split A1 and A2 into independently validated changes.

**A1 — start storage before final replication encoding.** `ReplicaAgent` currently calls `protocol.finishTurn()`, including its final encoding/send pump, before `storage.finishTurn()` starts an idle deferred APPEND consumer. Already-running consumers are unaffected. This is not waiting for a remote ACK.

```java
// Proposed sequencing, not existing new APIs.
stepOwnerWithinExistingBudget();
protocol.sealTurnIntentions(); // commit/send intentions; no final pump
storage.finishTurn();         // retain same-turn APPEND/COMMIT fusion; start I/O
protocol.pumpReadyPeers();     // encoding can now overlap local I/O
```

Do not simply swap the two existing finish calls: that may lose fusion. Sending failure cannot roll back physical writes already started; retain rejection, drain and failure semantics. Propagate actual final-pump progress into the turn result and requeue remaining runnable peer work with bounds, preventing another false-idle-after-progress regression.

**A2 — combine bounded network and protocol duties.** A Server-assembled `ProtocolShard` performs: bounded input poll → mark ready replicas → fair bounded replica turns → bounded output drain → due work / idle handling. Poll callbacks only decode/admit bounded input; protocol execution starts after poll returns, avoiding reentrancy.

- Exactly one shard polls a Subscription. Assign transport endpoints first; multiple endpoints can share a fixed shard count. Arbitrary Group hashing does not eliminate all cross-shard transfers.
- A Runtime ready scheduler owns one token per replica and explicit IDLE / QUEUED / RUNNING / RESIGNALLED transitions. No lost signals; busy Groups yield after their allowance.
- A Transport caller-driven duty capability is composed by Server, with the independent-worker strategy retained for compatibility. Runtime sees no Aeron types. Review public extensions before implementation.
- Use shared managed workers, no per-Group threads. Disk, State Apply and user callbacks remain outside the shard. The Aeron MediaDriver remains separate.
- Valid ACKs release sending windows and trigger bounded refill in the same cycle; local durability still caps commit qualification. Do not bypass higher-term, conflict or exclusive barriers.
- Preserve window and batch limits. Bound output work too; a blocked window is not runnable work and must not cause spinning.
- Incoming UDP does not directly unpark the current application poll adapter. Retain a bounded network poll interval, initially the existing 100 μs idle cap. Park only until the earliest protocol timer, transport poll deadline or outbound retry deadline; admission/storage signals can wake earlier. Reserve per-cycle allowances for network and timers under hot Groups. This removes extra thread handoffs, not the need to poll.

The current protocol owner already has unpark signaling. A2 removes cross-loop transfers and idle-Group scans; it is not another wakeup patch. Do not default to busy-spinning on the two-CPU setup. Aeron documents the responsiveness/CPU tradeoff of idle strategies. [Official guide](https://github.com/aeron-io/aeron/wiki/Best-Practices-Guide)

## 5. B: realize low allocation in the actual account path

| Step | Concrete change | Structural budget | Ownership contract |
|---|---|---|---|
| B1 | Add `LogEntry.copyPayloadTo(ByteBuffer)`; network/storage encoders stop calling the cloning getter | Zero getter temporary payload arrays per entry | Preserve constructor/getter defensive copies; JDK-only Core; check capacity before modifying target |
| B2 | Transport `PayloadEncoding` with exact length and target writes; immutable Runtime replication plans; adapter for old `PeerMessage` | Zero intermediate full Raft payload/envelope heap arrays on output | Capture immutable entries and header/term/index; existing outbound lifecycle owns the plan; no new queue |
| B3 | Actual account command/result SBE mappings plus compatible caller-target encoding | Avoid mandatory ByteArrayOutputStream and temporary arrays | No shared mutable flyweight; retain byte[] API; no silent reinterpretation of old logs |
| B4 | Only after preceding gains: bounded pooled payload memory and leases | Aim for one necessary ownership copy on input | Reuse only after storage, replication and Apply release; logical term invalidation is separate from reclamation |

Small-frame tryClaim and the large-frame direct pool already exist. B2 removes earlier intermediate arrays. Small frames write into a claim; large frames use the existing pool and retain the required offer copy. `tryClaim` is limited by `maxPayloadLength()` and must commit or abort. Do not claim arbitrary-size zero-copy publication. [Official API](https://aeron.io/docs/aeron/publications-subscriptions/)

Current `SbePayload` allocates byte[] and wraps it with UnsafeBuffer; the type alone does not establish off-heap storage. SBE supplies low-latency binary encoding, not storage or Raft scheduling. [Official SBE introduction](https://real-logic.github.io/simple-binary-encoding/)

Keep a common-codec engine comparison and a comparison using the same account SBE representation on both engines. Label H-only business-codec improvements separately. Business objects, futures, results and diagnostics still allocate: no end-to-end zero-GC claim. B4 must define a process-wide direct-memory budget and per-Group quota. C1 staging is borrowed from a bounded pool for active work; idle Groups must not each retain a maximum-size buffer.

## 6. C: contiguous writes, then a separate WAL review

**C1 — unchanged format.** `ActiveSegmentWriter` currently writes each encoded record then forces the batch; `LogSegment` materializes a list of record buffers. Use an owner-exclusive bounded staging buffer to encode the same bytes and write contiguous batches. Split at segment boundaries, handle partial writes fully, and reuse fixed metadata scratch. Preserve CRC, indices, force ordering and durable publication. Do not promise exactly one syscall or fewer fsyncs from C1.

**C2 — DESIGN_CHANGE_REQUIRED.** A self-describing WAL with DATA / COMMIT / TRUNCATE / CHECKPOINT records could recover the durable tail directly and remove the separate lastIndex journal force after ordinary append.

```text
Current tail: DATA force → lastIndex journal force → quorum → COMMIT journal force → Apply
Target tail:  recoverable DATA force               → quorum → COMMIT force         → Apply
Busy stream:  previously qualified COMMIT + next DATA may share a force; flush without waiting forever for another batch.
```

This is a dependency sketch: replication overlaps local append, so quorum wait is not necessarily an additional full serial interval. COMMIT must follow existing qualification. **It does not make every request a one-force operation.** Existing adjacent APPEND/qualified-COMMIT fusion is already implemented; C2 targets another durability boundary, not that existing fusion.

Before C2, specify format versioning, old-format reading/migration, truncated-branch identification, corrupt-record handling, snapshots/checkpoints and crash recovery. Do not implement or replace the format before that design is approved.

## 7. D: notify on useful readiness and deliver each terminal receipt

Diagnostic position 5 Mean is H/J **9.325 / 0.139 ms**. N3 is 7.063 ms, of which 5.584 ms remains unattributed; own retirement work is only about 0.068 ms. Do not attribute the entire gap to cleanup. [Detail](../benchmark/analysis/2026-11-14-owner-turn-progress/delivery-wait-detail.json)

- **D1:** replace the unconditional initial `WriteReceipt.subscribe()` signal with a post-subscription check of original term, lifecycle and Apply failure; signal if already invalid. Successful append signals only when `application.completionPublished()` is true, including published terminal invalidation. Failed append, Apply publication and invalidation still signal. Preserve the `PendingWrites.admit` deadline wakeup. Cover term changes before reserve, before subscription and after subscription, plus publication before subscription.
- **D2:** decide and retire one terminal receipt inside the existing serial region, leave the monitor, and immediately invoke its delivery on the existing result lane. Do not wait for subsequent receipts to retire. Keep `PendingWrites.finish` as the unique terminal arbiter, existing outcome precedence, timeout and term semantics. Process identified receipts with coalesced notices, not full-request scans.
- Do not run sinks or `CompletableFuture.complete` on State, protocol or storage threads. Synchronous continuations can block. A slow callback can still delay its result lane; D2 does not eliminate all N3/N5. Reuse shared bounded lanes, without adding a pool by default.
- Bound receipts, Apply slots, result bytes and pending delivery. Backpressure before admission; local timeout must not cancel committed business Apply.

Validate D1 and D2 independently. D2 changes monitor acquisition frequency: reject it if E2E or CPU regresses. Defer a larger INSTALL-queue/single-result-owner rewrite; it adds registration and shutdown complexity without established benefit. A future callback dispatcher would add a hop and require pre-admission delivery credits, not silent loss after Apply.

## 8. Ownership, patterns and sequence

| Owner / layer | Responsibility and pattern | Excluded responsibilities |
|---|---|---|
| `LeaderProgressBatch` / Runtime | Keep turn intentions; separate sealing from execution | Physical I/O and network buffers |
| `ProtocolShard` / Server | Composite of transport duty and Runtime readiness; shared ManagedExecutor | Term/commit algorithms and business Apply |
| Ready scheduler / Runtime | Explicit State transitions, owner token, coalescing and fair rotation | Unstructured queues/booleans added to ReplicaAgent |
| `PayloadEncoding` / Transport | Strategy + Adapter, preserving old messages | Infrastructure dependency in Core |
| Staging/lease owners / Storage, Transport | Bounded buffer ownership and release | Shared mutable flyweights or a generic Context |
| `PendingWrites` / Server | Existing deadlines, terminal arbitration and credits; Observer notifications | Success decisions delegated to producers |

Reject a generic Manager, per-Group threads and a giant loop containing business execution. Update owning designs for new interfaces and buffer contracts; this proposal is not a replacement API/format source of truth.

Implementation sequence: **A1 → B1/B2/C1 → A2 → D1/D2 → B3 → (if warranted, B4/C2)**. Commit and validate each logical change, then evaluate the combined candidate. Reduce service work before the larger scheduling change. Do not hide B4/C2 inside compatible patches.

Position 12 already has an advantage: diagnostic Mean H/J **14.629 / 16.281 ms**, P99 **61.387 / 78.776 ms**. Protect it; do not relocate waiting from 1/9 into 10/11/12.

## 9. Qualification

| Gate | Required evidence |
|---|---|
| A1 ordering | Real entry point: pause final encoding and prove idle storage started; preserve fusion, running consumers, exclusive barriers and failure behavior |
| A2 ownership | No lost park/resignal races; one Subscription poll owner; fair hot/quiet Groups and timers; slow Apply/callback does not block protocol |
| B1/B2/C1 bytes and resources | Identical wire/disk golden bytes under the same business codec; capacity and partial-write handling; no premature reuse/leak/double release under pressure, retry, term, truncate, snapshot and stop |
| B3 business encoding | Separate SBE golden fixtures, same schema/results on both engines, restart replay; compatible old-data reading, explicit migration or clear rejection, never silent misdecoding |
| D completion | Exactly one outcome under subscription/timeout/term/stop races; retain deadline/term qualification at the terminal decision, without adding a guarantee about later physical delivery time; committed work survives local timeout; bounded slow callbacks |
| C2 recovery | Crash at write/force/checkpoint/rotation/migration boundaries; no ACK for unrecoverable data or Apply before the retained commit contract |
| Performance | Agent-free, separate default/history: first H Mean ≤ J and P99 ≤ J; then Mean ≤ J/2 and P99 ≤ J; include CPU/op and allocation/op |
| No displaced waiting | Preserve bilingual 1–12/substep reports; continuous 1+9A; separate input/queue/handling in 8.5 and waiting/execution in 5; no overlapping additions |
| Coverage | Keep same-host control; later matched-resource multi-process/multi-host, low-load, multi-Group and GC-pressure qualification; unexecuted scope remains NOT RUN |

An intermediate correctness improvement may remain without satisfying performance parity, but must be labeled accordingly. Compare against both pre-change H and J. Do not add isolated speedups. Use matched rounds, rotated order and agent-free controls, report per-round variation, and do not cherry-pick or rerun until passing.

If CPU remains high after compatible changes, reduce measured service work. If necessary durable boundaries dominate despite low CPU, review C2. If the retained minimum safe path still exceeds J/2, report the target as unmet for that workload/resource/contract. The plan specifies work, safety and acceptance; it does not manufacture unmeasured speed guarantees.

## 10. Evidence and delivery status

Pinned source and owning-document links are collected in [the Chinese source index](Write-Path-Performance-Plan-2026-11-14.md#10-源码定位及本次交付状态). They cover ReplicaAgent, LeaderReplicationFlow, OrderedStorageQueue, Aeron input/output, RaftPeerCodec, write flow, storage format, SBE ownership and package direction. Older numbers in the linked systemic review must not replace this plan's section 2 baseline.

Only bilingual proposals and diagrams are added; historical reports are preserved. Architecture/Pattern review: proposal reviewed with explicit compatibility gates; implementation review not performed. [Document verification receipt](assets/write-performance-plan-2026-11-14/verification.json). Production and test code are unchanged. New Java tests, build and Benchmark: **NOT RUN**.
