# Ordinary writes: attribution of the observed latency gap

See the [stage-by-stage assessment](stage-review.en.md) for strengths, weaknesses, improvements and acceptance criteria at all 12 positions. This appendix supplies detailed contention and pre-send evidence rather than a complete stage comparison.

The strongest explanation in this recording is **contention between log reads and persistence on HyperRaft's storage monitor, slowing serial Apply and accumulating delay for later requests**. Another measured delay occurs before the first replication send. Batching and parallelism elsewhere remain limited by these serial operations.

This appendix analyzes retained [run 41167409525](https://github.com/smartscity/HyperRaft/actions/runs/41167409525). No new timed run, implementation change, or measured optimization gain is claimed. The [original report](report.en.md) is preserved. [Evidence and reproduction](../../evidence/2026-10-31-normal-stages/corrected-41167409525/attribution/README.md).

## Locate the difference

| Mean elapsed time, ms | HyperRaft | JRaft | H − J |
|---|---:|---:|---:|
| Whole request | 115.705 | 70.676 | +45.029 |
| Commit dispatch → business computation | 79.688 | 48.499 | +31.189 |
| Acceptance → commit dispatch | 31.783 | 20.481 | +11.302 |
| Admission | 3.171 | 0.399 | +2.772 |

The largest interval locates approximately 69.3% of the mean difference. This is not a prediction that an optimization will remove 69.3% of the gap.

## 1. Confirmed: storage-monitor blocking and serial Apply accumulation

For each request, intersect its commit-dispatch-to-computation window with operation spans on the same Leader Apply thread. The following are request-weighted means. Each column has its own additive partition; instrumentation granularity differs.

| Work occupying the thread during the wait | HyperRaft, ms | JRaft, ms |
|---|---:|---:|
| Log-read spans, including monitor acquisition | 44.600 | Not separately measured |
| Earlier Apply execution plus this request's pre-computation wrapper | 30.515 | Not separately measured |
| Earlier business computation and state installation only | Included above: 29.953 | 46.430 |
| Remaining time not covered by those operations | 4.573 | 2.069 |
| Total | 79.688 | 48.499 |

**44.600 ms is not the duration of one log read.** It is the accumulated overlap with preceding reads and the request's own read while that request waits. Across 11,100 Leader reads, a single read averages approximately 0.993 ms. Serial queueing amplifies this cost.

Direct evidence:

- Leader `APPLY_READ` spans total **11.022 seconds** across both HyperRaft samples. **2,389** `FileLogStorage.entry` monitor-acquisition events on those threads total **8.824 seconds**, approximately **80.1%** of aggregate read-span elapsed time. JFR records only waits of at least 1 ms; this is not an exact accounting of all lock waiting.
- The two samples contain 3.400 and 5.424 seconds of these waits. The longest recorded wait is **302.312 ms**; the phenomenon occurs in both samples.
- Recorded CPU time for those reads totals **0.346 seconds**. Waiting dominates; the remainder cannot all be assigned to disk or OS scheduling.
- [`FileLogStorage.append/entry/commit`](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) use the same instance monitor. Append performs data persistence and metadata publication inside that monitor; commit publishes metadata under it too.
- [`ApplyGroup`](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) reads and applies entries serially. [`LogSegment.readRange`](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java) opens a channel, reads and decodes for each entry on this path.

This proves a storage-monitor blocking mechanism on the serial Apply path. The 8.824-second thread total **must not be added to the per-request 44.600 ms** or converted into a predicted speedup. Individual monitor waits have not been paired with the exact write operation holding the lock.

```mermaid
flowchart LR
    subgraph H["HyperRaft: observed blocking mechanism"]
        direction TB
        H1["Append / commit holds storage monitor"] --> H2["Data force / metadata publication inside monitor"]
        H2 --> H3["Apply reads entries serially<br/>contends for the same monitor"]
        H3 --> H4["Read-monitor waits: 8.824 seconds across two samples<br/>not per-request latency"]
        H4 --> H5["Earlier reads and business work accumulate<br/>Dispatch to computation: 79.688 ms"]
    end
    subgraph J["JRaft: implementation path and observations"]
        direction TB
        J1["LogManager.getEntry"] --> J2["Try logsInMemory first"]
        J2 --> J3["Call LogStorage.getEntry on a miss<br/>Hit rate not measured"]
        J3 --> J4["Business work remains serial<br/>Earlier business overlap: 46.430 ms"]
        J4 --> J5["Dispatch to computation: 48.499 ms"]
    end
    H ~~~ J
```

The JRaft path is confirmed by disassembly of the 1.4.1 binary whose SHA-256 matches the measured artifact. It proves a memory-first path, not a measured hit rate, lock-free behavior, or absence of disk access.

## 2. Located, not fully attributed: approximately 21 ms before first send

| Observed mean interval, ms | HyperRaft | JRaft |
|---|---:|---:|
| Acceptance → first send | 21.122 | 0.231 |
| First send → first successful ACK | 10.640 | 18.783 |

A substantial HyperRaft delay occurs before sending. A shorter send-to-ACK interval does not establish a faster entire replication path. ACK spans include follower storage and scheduling, not pure network RTT.

Candidate mechanisms in the source are [`LeaderReplicationSession`](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java)'s single retained request per peer and `readyForAppend` eligibility. Deferred sends use [`LeaderReplicationFlow.pump`](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java), including a cold log read and the `ReplicaStorage.busy()` gate. Events do not record every deferral reason, so assigning the entire 21.122 ms to these mechanisms would overstate the evidence.

For HyperRaft, once local durability and the first covering ACK are both observed, commit dispatch follows in **0.021 ms** on average. The evidence does not prioritize optimization of commit checking after those conditions. This decomposition is not applied to JRaft because native ACK/storage callback boundaries differ.

## 3. Explanations that are not established

- **An extra commit persistence step alone is insufficient.** HyperRaft commit queue, commit storage method and durability-to-callback average 0.229, 1.942 and 0.283 ms; callback-to-computation still averages 77.234 ms. Holding the monitor can affect other reads, but 1.942 ms does not directly explain the entire 31.189 ms gap. This decomposition overlaps the thread-operation partition above and must not be added to it.
- **Slower account computation does not fit this comparison.** Computation is 0.013/0.012 ms; installation is 0.640/0.845 ms. HyperRaft's individual business operation is not slower. Both engines copy growing receipts/outbox histories, so earlier business work contributes to serial queueing. JRaft completes more requests and reaches larger states in equal time; this is not an equal-fixed-state microbenchmark.
- **GC alone is not established.** HyperRaft GC pause totals are 410.190/86.373 ms; JRaft totals are 156.740/162.272 ms. GC exists, but these JVM-wide recording totals cannot be assigned directly to individual requests or replace the observed storage-monitor explanation.
- **Architectural superiority in performance remains unproven.** This is one Group, three replicas in one JVM, 2 vCPU, and asymmetric diagnostic instrumentation. Multi-Group resource amortization, separate-host network behavior and uninstrumented throughput were not established by this run.

## Recommended order

1. Design a **bounded log-read path with explicit commit/truncation/snapshot lifecycle rules**. Evaluate a recent-entry cache, batched Apply reads and channel reuse to reduce contention with long persistence critical sections. Review invariants before changes; do not simply remove synchronization or weaken success semantics.
2. Record why immediate sending is ineligible, time awaiting the prior request, and cold-read queueing before changing the replication pipeline.
3. Control state-history size, instrumentation and CPU allocation in validation. Verify normal writes and representative business workloads separately. Optimization gains require a new controlled comparison; no optimization or timed rerun was performed here.
