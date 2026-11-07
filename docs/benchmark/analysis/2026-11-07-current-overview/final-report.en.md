# Current normal-write performance: overview → twelve positions

Report date 2026-11-07. Reviewed code: c59d08a; measured source: 7a8dd64, measured on 2026-11-05. Production code, build configuration and benchmark harness match; intervening changes are documentation only. This report reuses those measurements and does not represent a new Benchmark.

The current default adds completion wakeup and an earlier commit check to COMMIT_ONLY, with replication window 1; this is “combined W1.” COMMIT_ONLY prioritizes commit work alone; COMMIT_BASE denotes its window-1 control. W1 / W2 mean replication-window limits of 1 / 2. W2 and standalone COMMIT_ONLY are comparison variants, not the current default.

[Actions 42042523520 · attempt 2](https://github.com/smartscity/HyperRaft/actions/runs/42042523520)

## 1. Overview: E2E and core resource positions

**The default configuration takes about twice as long as JRaft on average. The largest diagnostic gaps are position 1, waiting for admission, and position 9, waiting from admission to commit dispatch.** Execution and data-completeness checks passed (PASS), but the goal of consistent overall improvement from the combined changes was not met (NOT_MET). Earlier commit processing shortened one interval without offsetting increases elsewhere. Position 12 tails and position 5 completion delivery also need further investigation.

Start with end-to-end results without diagnostic probes, then inspect the separately measured positions. Mean is the average; P99 / P99.9 are latencies below which 99% / 99.9% of requests fall. fixed-default starts without preloaded history; fixed-history starts with 4096 historical records. H means HyperRaft, J means JRaft; a positive latency delta means HyperRaft is slower.

| Load / window | HyperRaft Mean / P99 / P99.9 ms | JRaft Mean / P99 / P99.9 ms | H Mean Δ |
|---|---:|---:|---:|
| fixed-default / W1 | 20.198 / 56.407 / 77.637 | 9.949 / 24.711 / 30.653 | +103.02% |
| fixed-default / W2 | 18.642 / 49.990 / 67.445 | 11.094 / 26.243 / 36.803 | +68.04% |
| fixed-history / W1 | 14.697 / 24.445 / 29.752 | 7.499 / 15.672 / 27.861 | +95.98% |
| fixed-history / W2 | 13.276 / 25.647 / 36.575 | 6.801 / 16.845 / 20.257 | +95.21% |

| Load / window | HyperRaft TPS | JRaft TPS |
|---|---:|---:|
| fixed-default / W1 | 3091.0 | 5955.7 |
| fixed-default / W2 | 3332.7 | 5325.1 |
| fixed-history / W1 | 4290.4 | 8036.0 |
| fixed-history / W2 | 4744.8 | 8647.8 |

Throughput is total successes / total measured duration across three rounds, not peak capacity.

The resource chart shows where elapsed time is observed. Values are Mean / P99 in milliseconds. The Leader is the primary replica; Followers replicate its log; an ACK is a returned acknowledgment. Apply means executing business logic and updating business state after commitment.

**The rows overlap and cannot be added into a total.** Position 8 includes transport, follower persistence and acknowledgment processing, not just network transit. Positions 7 and 11 include storage software work, not just device service. The measurements do not isolate network round-trip time, device service, JVM garbage collection or thread preemption. A tall bar alone cannot identify which resource caused the delay.

| Core position | Step | HyperRaft | JRaft |
|---|---:|---:|---:|
| Memory queue / admission | 1 | 8.905 / 55.844 | 1.172 / 7.467 |
| Shared I/O queue | 6 | 1.715 / 9.908 | 0.725 / 4.260 |
| Leader disk durability | 7 | 4.274 / 9.502 | 1.416 / 5.058 |
| Network + follower disk + ACK | 8 | 12.849 / 28.171 | 9.446 / 22.535 |
| Accepted to commit dispatch (composite) | 9 | 25.692 / 48.357 | 11.846 / 27.058 |
| Commit task queue | 10 | 0.577 / 2.984 | N/A |
| Commit metadata durability | 11 | 2.286 / 6.511 | N/A |
| Commit dispatch to Apply (composite) | 12 | 12.537 / 76.518 | 12.134 / 48.810 |
| CPU business computation | 3 | 0.083 / 1.429 | 0.077 / 2.047 |
| Memory state installation | 4 | 0.055 / 1.009 | 0.065 / 1.906 |
| Result completion / observation | 5 | 2.018 / 11.263 | 0.122 / 3.320 |

![Overview](overview.en.svg)

Diagnostic end-to-end Mean / P99 is 49.291 / 132.162 ms for HyperRaft and 25.415 / 69.102 ms for JRaft. Of the 23.876 ms mean gap, positions 1 and 9 contribute 7.733 and 13.846 ms, together about 90.4%. That supports prioritizing these positions, while leaving the individual network, disk and scheduling contributions unresolved.

The side-by-side flow follows the same request through 1→9→12→3→4→5; their means are additive. Position 2 encompasses 9+12. Positions 6/7/8 lie within 9, and 10/11 within 12, so showing them again in the sequential path would double-count time. Percentiles are not additive because each position can have different slow requests. Diagnostic and probe-free results also use different samples; subtracting them does not measure probe overhead.

```mermaid
flowchart LR
  subgraph H["HyperRaft COMMIT + wake + order"]
    direction TB
    H1["1. Submission / admission queue<br/>8.905 / 55.844 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>25.692 / 48.357 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>12.537 / 76.518 ms<br/>Commit persistence / Apply scheduling"]
    H3["3. Business computation<br/>0.083 / 1.429 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.055 / 1.009 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>2.018 / 11.263 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>1.172 / 7.467 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>11.846 / 27.058 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>12.134 / 48.810 ms<br/>Prior Apply / scheduling"]
    J3["3. Business computation<br/>0.077 / 2.047 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.065 / 1.906 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.122 / 3.320 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#2075bc,color:#18334a
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H12,H3,H4,H5 hyper
  class J1,J9,J12,J3,J4,J5 jraft
  class H1,H9 focus
```

[Rendered flow](flow.en.svg)


[Boundary definitions and reducers](../../../../scripts/benchmark/normal_stage_analysis.py) · [Raw per-position statistics](../2026-11-05-commit-wakeup/review-data.json)

## 2. Detail: twelve causes, proposals and dispositions

Five mechanism comparisons follow: A admission, B delivery, C storage, D replication/commit, E commit-to-business execution. Values are existing diagnostic **Mean / P99 ms**. Untimed boxes describe verified code paths, not zero cost. Arrows show dependencies, not a scaled time axis. Orange marks HyperRaft waits or work to investigate, not fully removable cost.

Each position explains the work and waiting, what the evidence establishes, previous attempts and the next experiment. Explaining why a code path waits does not prove that it causes the entire gap against JRaft. Unresolved causes are stated explicitly. N/A means no equivalent independent measurement, not zero. A regression in one configuration does not permanently rule out a whole approach. Section 3 identifies the experiments and controls.

### 1. Submission / admission queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 8.905 / 55.844 | 1.172 / 7.467 | +7.733 ms / +659.99% |

**Figure A: must admission wait for the previous disk batch?**

![Figure A: must admission wait for the previous disk batch?](compare-admission.en.svg)

The diagram illustrates admission while preceding storage is busy. Endpoints differ. JRaft still has capacity, lock and scheduling waits. Accepted and durable progress are separate.

<details>
<summary>Mermaid source</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 1 · 8.905 / 55.844 ms"]
    direction TB
    H0["Request enters bounded queue"]
    H1["Prior storage still busy: next batch waits"]
    H2["Disk finishes + protocol owner collects it"]
    H3["Reserve indices and bind requests<br/>RESERVED: position 1 ends"]
    H4["Submit to storage executor"]
    H0 --> H1 --> H2 --> H3 --> H4
  end
  subgraph J["JRaft · Position 1 · 1.172 / 7.467 ms"]
    direction TB
    J0["Apply Disruptor batches requests"]
    J1["Check disk-queue capacity<br/>ACCEPT: enter log manager, position 1 ends"]
    J2["Assign logical indices + retain memory logs"]
    J3["Publish this batch to diskQueue"]
    J4["With capacity, admit later batches<br/>No preceding-disk-completion prerequisite"]
    J0 --> J1 --> J2 --> J3
    J5["Disk consumer batches and persists"]
    J3 --> J4
    J3 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#eaf7ef,stroke:#31805b,color:#163e2b
  class H0,H1,H2,H3,H4 hyper
  class J0,J1,J2,J3,J4,J5 jraft
  classDef focus fill:#fff0e9,stroke:#c9683e,color:#692d19
  class H1,H2 focus
```

</details>

**Work and waiting.** It is already queued but cannot start its write. Each replica currently permits one storage operation at a time: writing a log batch or persisting how far the log has committed. Until that operation finishes and the Raft-driving thread recognizes completion, the next ordinary batch remains queued.

**Gap and cause.** That serialization is a confirmed source of waiting. Admission averages 8.905 ms, including 7.909 ms of queue residence, or 88.81%. The admission interval intersects append and commit storage operations for 2.797 and 2.395 ms respectively. Those operations also contain task queueing and completion collection, so these are not pure disk-service times. JRaft ends its admission measurement at a different point; serialization has not been shown to explain its entire advantage.

**Evidence and limitations.** Completion notification makes the protocol thread learn about finished work sooner; it does not remove the batch-to-batch restriction. Actual batches fell from 17.07 to 14.56 entries with wakeup alone, creating more writes for the same workload. Admission rose from 9.502 to 9.860 ms. Smaller batches are confirmed; how much they offset wakeup savings is unresolved. The combination improves mean but worsens P99, and earlier lock-shortening experiments did not establish stable gains.

**Next validation.** Correlate actual batch sizes and write counts with I/O completion and protocol-thread collection, then test bounded coalescing. Overlapping next-batch admission with prior persistence requires explicit index reservation, leadership-change and failure ownership. Accept changes only with E2E, low-load tails and other-group fairness checks.

**How JRaft admits later batches sooner.** It separates accepted progress from durable progress. An apply Disruptor batches tasks; with disk-queue capacity, the log manager assigns logical indices, retains memory logs and queues persistence without waiting for the preceding disk completion. HyperRaft waits for its single pending storage operation to finish and be collected. The difference is bounded admission of multiple batches, not simply using Disruptor.

JRaft ACCEPT is at log-manager entry, before index assignment and memory/disk-queue work. HyperRaft RESERVED follows reservation and binding. Thus not all 7.733 ms represents avoided disk waiting. JRaft retains locks, queue bounds and scheduling; successful requests still require a durable quorum and business execution.

Separate accepted and durable indices with bounded in-flight ownership rather than simply deleting busy checks. Preserve term changes, failure receipts and ordering; verify positions 1+9 and end-to-end latency together.

[Source comparison S1](source-comparison.md).

### 2. Accepted to business Apply

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 38.230 / 106.513 | 23.980 / 64.071 | +14.250 ms / +59.42% |

**Work and waiting.** After admission, a request still needs replication, commit eligibility, commit persistence and scheduling before business execution starts. This is the encompassing wait for positions 9 and 12.

**Gap and cause.** HyperRaft averages 38.230 ms versus JRaft 23.980 ms, a 14.250 ms gap. Position 9 contributes 13.846 ms and position 12 contributes 0.404 ms. Most of the gap is therefore before commit dispatch, not in business computation. This locates the delay without yet separating every network, disk and scheduling cause.

**Evidence and limitations.** The wakeup-plus-earlier-check combination adds 1.446 ms versus COMMIT_ONLY here. Its last pre-dispatch segment improves, but admission-to-business-start does not. A local saving alone is insufficient evidence of an overall improvement.

**Next validation.** Review positions 9 and 12 together for the same requests, alongside probe-free E2E and tails. Otherwise waiting can simply move downstream. Their means can be reconciled with the total; their P99s cannot be added.

**JRaft's corresponding path.** Admission, disk consumption, replication and business execution have separate handoffs. An earlier admission endpoint does not remove work; some moves into this position. Most of the gap is in position 9, not an established faster business Apply algorithm. Figures in positions 9 and 12 explain both halves.

[Source comparison S1](source-comparison.md).

### 3. Business computation

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.083 / 1.429 | 0.077 / 2.047 | +0.006 ms / +8.08% |

**Work and waiting.** Account business logic computes the operation's result. The measurement is elapsed wall-clock time, not exclusive CPU consumption.

**Gap and cause.** HyperRaft averages 0.083 ms, JRaft 0.077 ms, about 0.006 ms apart; HyperRaft has lower P99. This is much smaller than admission, commit progress or delivery gaps. Both execute the same SHARED business logic; no evidence currently identifies a substantial HyperRaft algorithm defect here.

**Evidence and limitations.** The cause is unresolved. Execution, JIT compilation, scheduling or observation may affect such a small difference, but their contributions were not isolated. Wakeup and commit-order trials do not independently change business computation and cannot establish algorithmic causality. No specific computation optimization has been ruled out.

**Next validation.** Deprioritize this position until CPU profiling identifies a concrete hotspot. Test that hotspot with identical inputs while preserving balances, receipts, pending business events and complete outcome equivalence.

**No established JRaft computation advantage.** Both execute the same account computation on their respective business owners. The mean differs by about 0.006 ms and JRaft P99 is higher. There is no evidence for a faster JRaft business algorithm to illustrate.

[Source comparison S5](source-comparison.md).

### 4. Immutable state installation

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.055 / 1.009 | 0.065 / 1.906 | -0.010 ms / -15.66% |

**Work and waiting.** The newly computed business state becomes available for subsequent requests. This involves in-memory state installation and related work, not one isolated memory access.

**Gap and cause.** HyperRaft averages 0.055 ms versus JRaft 0.065 ms and also has lower P99. There is currently no cross-engine deficit to recover here. Changing every position merely to claim an optimization would be unjustified.

**Evidence and limitations.** The isolated cause remains unproven. Immutable state and structural sharing are implemented, but their existence does not prove they explain the roughly 0.010 ms advantage. Historical COPY/SHARED controls examine copying costs rather than this exact cross-engine delta. No installation proposal was independently falsified this round.

**Next validation.** Preserve current semantics. If growing history exposes allocation or CPU costs, measure objects allocated and CPU spent per installation; then verify that previous states remain immutable and history has not been removed.

**No JRaft advantage to recover here.** Both reuse the account state model, and HyperRaft has better mean and P99. Structural sharing is not exclusive to one Raft engine. Preserve this result.

[Source comparison S5](source-comparison.md).

### 5. Applied result to observed completion

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.018 / 11.263 | 0.122 / 3.320 | +1.896 ms / +1553.58% |

**Figure B: who completes the result after business execution?**

![Figure B: who completes the result after business execution?](compare-delivery.en.svg)

Confirmed benchmark-adapter difference; the polling dependency has not been assigned an exclusive share of the 1.896 ms gap.

<details>
<summary>Mermaid source</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 5 · 2.018 / 11.263 ms"]
    direction TB
    H0["Business state installed"]
    H1["Wait for driver poll<br/>and visible commit / Apply progress"]
    H2["Validate receipt identity + result codecs"]
    H3["Complete Future → driver observes it"]
    H0 --> H1 --> H2 --> H3
  end
  subgraph J["JRaft · Position 5 · 0.122 / 3.320 ms"]
    direction TB
    J0["Business state installed"]
    J1["State machine encodes result and completes Future"]
    J2["Decode and propagate completion"]
    J3["Driver observes final Future"]
    J0 --> J1 --> J2 --> J3
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#eaf7ef,stroke:#31805b,color:#163e2b
  class H0,H1,H2,H3 hyper
  class J0,J1,J2,J3 jraft
  classDef focus fill:#fff0e9,stroke:#c9683e,color:#692d19
  class H1 focus
```

</details>

**Work and waiting.** Business state is installed, but the caller has not yet observed completion. This includes result handling and propagation through futures, callbacks and the benchmark driver's observation. A future is the object carrying an asynchronous operation's completion result.

**Gap and cause.** HyperRaft averages 2.018 ms against JRaft 0.122 ms, about 1.896 ms extra after business execution. Calling that a network delay would be misleading: this benchmark invokes a local API without a separate client RPC connection.

**Evidence and limitations.** Existing markers identify installation end and driver-observed completion, not each intermediate handoff. Source now confirms polling versus direct state-machine completion, while the timing of progress visibility, polling and completion propagation has not been isolated. The combination barely changes 2.020 to 2.018 ms; window 2 raises it to 2.750 ms. These trials do not solve delivery, but do not rule out all completion-notification strategies.

**Next validation.** Timestamp result-processing completion, future completion, callback start/end and driver observation. Locate the longest handoff before reducing thread switches or changing notification. Caller-visible success must still follow business Apply.

**One fewer polling dependency in this benchmark.** JRaft's account state machine encodes the applied result and completes its Future directly. HyperRaftNormalLane waits for driver polling to check append completion, commit/Apply visibility and receipt identity before completing the result. This difference is confirmed, but polling, visibility, lookup and codec costs have not been timed separately; polling cannot yet be assigned all 1.896 ms.

This is an adapter comparison, not a universal JRaft client advantage. Test notification from the applied result while preserving commit, Apply and identity checks, measuring the specific handoff removed.

[Source comparison S5](source-comparison.md).

### 6. Storage setup / queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 1.715 / 9.908 | 0.725 / 4.260 | +0.990 ms / +136.59% |

**Work and waiting.** Its log-storage task has been submitted, but the disk-work thread has not started it. The measured interval also includes preparation between submission and execution; it is not exclusively time inside an executor queue.

**Gap and cause.** Shared workers execute storage tasks asynchronously. Earlier tasks, unavailable CPU time and task setup can all delay execution. HyperRaft averages 1.715 ms versus JRaft 0.725 ms. The code explains the handoff, but not which contributor dominates the extra 0.990 ms.

**Evidence and limitations.** The tested changes did not resolve this wait. Wakeup alone changes 1.642 to 1.763 ms; the combination is 1.715 ms. It wakes the protocol-driving thread rather than letting storage work bypass its executor. More small batches may also increase task counts, but that effect is not independently quantified.

**Next validation.** Record task submission, queue entry and execution start with queue depth and batch size. Change executor policy only after identifying the main delay. Keep bounded admission and shared workers rather than adding a thread per Group or allowing unlimited accumulation.

**JRaft's disk handoff.** A disk-event consumer can combine submitted batches before invoking storage. HyperRaft submits a batch to its shared executor and collects completion on the protocol owner. That structural difference does not assign all 0.990 ms to executor choice or justify a worker per Group. Measure queueing and batch formation first. Position 7 illustrates both queueing and persistence.

[Source comparison S2](source-comparison.md).

### 7. Leader synchronous log persistence

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 4.274 / 9.502 | 1.416 / 5.058 | +2.857 ms / +201.74% |

**Figure C: storage queueing and disk batching**

![Figure C: storage queueing and disk batching](compare-storage.en.svg)

Equal admission/RPC limits do not fix disk batches. Additional batching may amortize work; its isolated gain is unmeasured.

<details>
<summary>Mermaid source</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Positions 6 and 7"]
    direction TB
    H0["One admitted log batch"]
    H1["6. Preparation / shared I/O worker wait<br/>1.715 / 9.908 ms"]
    H2["7. Segment writes + durable metadata<br/>4.274 / 9.502 ms"]
    H3["Protocol owner collects completion"]
    H0 --> H1 --> H2 --> H3
  end
  subgraph J["JRaft · Positions 6 and 7"]
    direction TB
    J0["Batch incoming tasks"]
    J1["6. Log-manager / disk-consumer wait<br/>0.725 / 4.260 ms"]
    J2["Inside position 6: disk-consumer batching<br/>Subspan not separately timed"]
    J3["7. Synchronous RocksDB WriteBatch<br/>1.416 / 5.058 ms"]
    J0 --> J1 --> J2 --> J3
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#eaf7ef,stroke:#31805b,color:#163e2b
  class H0,H1,H2,H3 hyper
  class J0,J1,J2,J3 jraft
  classDef focus fill:#fff0e9,stroke:#c9683e,color:#692d19
  class H1,H2 focus
```

</details>

**Work and waiting.** The storage thread is making the leader log recoverable. HyperRaft's FileLogStorage path includes log writes and durable metadata updates; JRaft uses its native RocksDB log path.

**Gap and cause.** HyperRaft averages 4.274 ms versus JRaft 1.416 ms, about 2.857 ms more. The full persistence implementation path is slower. This does not establish a slower SSD: write patterns, realized batches, metadata handling and syscalls differ, while software execution and scheduling also contribute to elapsed time.

**Evidence and limitations.** Current HyperRaft batches average 14.91 entries. Wakeup alone reduces baseline batches from 17.07 to 14.56 and changes this span from 4.754 to 5.602 ms; the combination instead reaches 4.274 ms. Batch and timing changes coexist without proving that batching explains all of them. The combination has a local gain but still trails JRaft.

**Next validation.** Correlate entries/bytes with log-file, metadata-file and directory force counts and durations per batch. Determine whether equal work incurs more persistence operations before testing coalescing. Disabling synchronous persistence was not tested and is not an equivalent-reliability optimization. Preserve crash-recovery validation.

**Two levels of JRaft batching.** Admission groups tasks; the disk consumer can combine those groups before RocksDB WriteBatch writes them. Sync is enabled. HyperRaft uses its own segment and durable-metadata path. Equal 32-entry admission limits do not establish equal disk batches or sync counts.

Amortizing fixed storage costs over more entries is a candidate explanation, not an attribution of all 2.857 ms. Compare realized entries, bytes, writes and sync calls per batch.

[Source comparison S2](source-comparison.md).

### 8. First send to first successful ACK

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.849 / 28.171 | 9.446 / 22.535 | +3.403 ms / +36.03% |

**Work and waiting.** The leader has sent logs and is waiting for a successful acknowledgment that can contribute to a majority. The follower must process the request, persist its log and return confirmation; the leader must then handle that confirmation. Transmission is only part of the path.

**Gap and cause.** The full span averages 12.849 ms for HyperRaft and 9.446 ms for JRaft, a 3.403 ms difference. Current evidence does not isolate transport, follower persistence or acknowledgment consumption as the dominant cause. The chart's network-related position is not pure RTT, and same-host data do not establish cross-host networking performance.

**Evidence and limitations.** The gap remains after matching window and batch limits, rejecting the explanation that larger JRaft limits account for all of it. HyperRaft window 2 increases this span to 15.490 ms while potentially helping other positions. Larger windows do not make every segment faster.

**Next validation.** Timestamp send, follower receive, follower durability, acknowledgment send, leader receive and leader consumption. Optimize the station that actually dominates. Cross-machine analysis must handle clock skew rather than directly subtracting unrelated machine clocks.

**JRaft replication progress.** Replicator sends within a window and gives successful follower progress to BallotBox for quorum evaluation. Memory logs allow replication to overlap local persistence. HyperRaft already overlaps these operations too; drawing it as strictly disk-then-network would be wrong. Position 9 shows the handoffs, while the 3.403 ms transport/follower-storage/handling split remains unmeasured.

[Source comparison S3](source-comparison.md).

### 9. Accepted to commit dispatch

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 25.692 / 48.357 | 11.846 / 27.058 | +13.846 ms / +116.89% |

**Figure D: both overlap disk and replication; commit handoffs differ**

![Figure D: both overlap disk and replication; commit handoffs differ](compare-replication.en.svg)

Branches are progress sources; not every JRaft quorum must include the local leader vote. Position 8 is inside 9; do not double-count.

<details>
<summary>Mermaid source</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 9 · 25.692 / 48.357 ms"]
    direction TB
    H0["RESERVED: log indices reserved"]
    H1["Prepare storage and start replication"]
    H2["Local log persistence"]
    H3["8. Replication round trip + ACK handling<br/>12.849 / 28.171 ms"]
    H4["Protocol owner advances<br/>Free storage slot + commit eligibility"]
    H5["COMMIT_SUBMITTED<br/>Dispatch commit persistence"]
    H0 --> H1
    H1 --> H2 --> H4
    H1 --> H3 --> H4
    H4 --> H5
  end
  subgraph J["JRaft · Position 9 · 11.846 / 27.058 ms"]
    direction TB
    J0["ACCEPT: enter log manager"]
    J1["Assign indices / memory logs / notify replication"]
    J2["Local persistence grants local ballot"]
    J3["8. Follower ACK grants peer ballot<br/>9.446 / 22.535 ms"]
    J4["BallotBox aggregates a durable quorum<br/>Update in-memory commit progress"]
    J5["onCommitted<br/>Dispatch business-execution event"]
    J0 --> J1
    J1 --> J2 --> J4
    J1 --> J3 --> J4
    J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#eaf7ef,stroke:#31805b,color:#163e2b
  class H0,H1,H2,H3,H4,H5 hyper
  class J0,J1,J2,J3,J4,J5 jraft
  classDef focus fill:#fff0e9,stroke:#c9683e,color:#692d19
  class H4 focus
```

</details>

**Work and waiting.** A request is admitted but commit work has not yet been dispatched. HyperRaft averages 25.692 ms against JRaft 11.846 ms, a 13.846 ms difference: the largest current diagnostic gap.

**Gap and cause.** A commit function is not simply running for 25 ms. There are three intervals: admitted to first send, about 10.226 ms; first send until local durability and successful acknowledgment are both observed, about 12.849 ms; then both conditions observed to commit dispatch, about 2.618 ms. The middle includes replication and related handling. The last starts at observations rather than exact future publication. This partitions time without proving one unique cause for the cross-engine gap.

**Evidence and limitations.** The combination reduces the last interval from 3.149 to 2.618 ms, saving about 0.531 ms, but adds about 0.768 ms earlier. The whole span grows about 0.237 ms. Window 2 cuts pre-send waiting to 3.092 ms but increases other waits and some tails. Neither is an unconditional overall win.

**Next validation.** Add COMMIT_ONLY with window 2 to test whether window gains need wakeup and earlier checking at all. Then control or account for realized batches when testing earlier completion awareness. Only advance commit when majority, current-term and durability conditions hold; never shorten this metric by reporting success early.

**JRaft commit notification.** Local persistence and follower acknowledgments grant progress through BallotBox. A quorum advances in-memory committed progress and invokes FSMCaller.onCommitted. This is not HyperRaft's same dependency on a free single storage slot followed by a commit-metadata task.

HyperRaft advanceCommit returns while storage is busy and needs subsequent protocol-owner progress. This explains a dependency, not all 13.846 ms, which includes pre-send and replication time. Evaluate timely acknowledgment-driven progress while retaining protocol state ownership; callbacks must not mutate arbitrary Raft state.

[Source comparison S3](source-comparison.md).

### 10. Commit storage queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.577 / 2.984 | N/A | N/A |

**Work and waiting.** The protocol thread has submitted work to persist commit progress, but the disk-work thread has not begun that task. Like position 6, this is a task handoff, specifically for commit metadata.

**Gap and cause.** HyperRaft averages 0.577 ms, but JRaft exposes no equivalent standalone boundary. N/A means it cannot be separately aligned, not that JRaft waits zero time. Continue comparing the enclosing commit-to-Apply path.

**Evidence and limitations.** The combination reduces HyperRaft's own baseline from 0.702 to 0.577 ms, with lower P99 too. This is a real local gain, not proof of a faster complete commit path or an advantage over JRaft.

**Next validation.** Record commit-task frequency, preceding tasks and execution start. If adjacent updates can safely be combined, evaluate bounded coalescing while preserving which entries remain committed after failure or restart.

**No equivalent standalone JRaft task.** The inspected ordinary path publishes a business event after quorum rather than first queueing a commit-index file write. This is absent equivalent measurement, not measured zero delay. Business events still queue in position 12; its diagram shows the distinction.

[Source comparison S4](source-comparison.md).

### 11. Commit metadata persistence

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.286 / 6.511 | N/A | N/A |

**Work and waiting.** The running commit task saves how far the log is committed. HyperRaft explicitly persists commit metadata, involving metadata updates/replacement and directory force. This is real persistence work rather than an in-memory assignment.

**Gap and cause.** HyperRaft averages 2.286 ms. No equivalent JRaft standalone timing exists, so a reliable cross-engine delta cannot be computed. Different persistence/recovery strategies are source facts; a missing marker proves neither that JRaft has no related cost nor that HyperRaft's write is unnecessary.

**Evidence and limitations.** The combination reduces HyperRaft's mean from 2.437 to 2.286 ms but raises P99. Mean improves without a joint tail improvement. Removing this persistence or disabling synchronous writes was not validated and would change reliability conditions.

**Next validation.** Separate metadata writing, force, replacement and directory-force costs before deciding whether adjacent commit updates should be combined. Changes must preserve the recovered commit position, monotonicity and caller-success requirements.

**No equivalent per-advance commit-position write on this JRaft path.** BallotBox updates memory and notifies FSMCaller. Durable logs, terms and votes still exist. Removing HyperRaft's persistence requires recovery-contract review and does not guarantee 2.286 ms saved end to end. First evaluate combining updates while preserving existing guarantees.

[Source comparison S4](source-comparison.md).

### 12. Commit dispatch to business Apply

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.537 / 76.518 | 12.134 / 48.810 | +0.404 ms / +3.33% |

**Figure E: from commit dispatch to actual business execution**

![Figure E: from commit dispatch to actual business execution](compare-apply.en.svg)

No equivalent standalone JRaft commit-position write here: 10/11 are N/A. Running HyperRaft Apply may observe commit state without the same callback.

<details>
<summary>Mermaid source</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 12 · 12.537 / 76.518 ms"]
    direction TB
    H0["COMMIT_SUBMITTED: dispatch starts"]
    H1["10. Commit storage-task queue<br/>0.577 / 2.984 ms"]
    H2["11. Persist commit-position metadata<br/>2.286 / 6.511 ms"]
    H3["Commit state visible<br/>Business progress / scheduling / log reads"]
    H4["Business computation begins"]
    H0 --> H1 --> H2 --> H3 --> H4
  end
  subgraph J["JRaft · Position 12 · 12.134 / 48.810 ms"]
    direction TB
    J0["onCommitted: notification starts"]
    J1["Business-execution event queues<br/>May wait for scheduling and preceding work"]
    J2["Coalesce highest committed index"]
    J3["Read logs and advance in order"]
    J4["Business computation begins"]
    J0 --> J1 --> J2 --> J3 --> J4
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#eaf7ef,stroke:#31805b,color:#163e2b
  class H0,H1,H2,H3,H4 hyper
  class J0,J1,J2,J3,J4 jraft
  classDef focus fill:#fff0e9,stroke:#c9683e,color:#692d19
  class H1,H2,H3 focus
```

</details>

**Work and waiting.** Commit work has been dispatched, but business logic has not started. HyperRaft includes commit persistence and subsequent business-execution progress here. This is not exclusively an Apply executor's queue.

**Gap and cause.** HyperRaft averages 12.537 ms versus JRaft 12.134 ms, only about 0.404 ms extra, but P99 is 76.518 versus 48.810 ms. Internal work also differs; similar means do not establish equivalent costs.

**Evidence and limitations.** Against its own baseline the span grows from 11.328 to 12.537 ms. The observed interval after the protocol-thread completion callback and before computation grows from 7.519 to 9.062 ms. Much of the regression is downstream of commit dispatch. Prior business work, reads, queueing and preemption have not been isolated. Already-running business execution may directly observe published commit state, so not every request waits for the same callback notification.

**Next validation.** Timestamp commit publication, business-task enqueue/start, log retrieval and preceding request work. Locate the longest wait before changing scheduling. Window 2 raises this position to 13.572 ms and does not solve it. Continue accepting changes using positions 9 and 12 together plus probe-free E2E, preventing waiting from merely moving downstream.

**JRaft coalesces notifications before ordered execution.** FSMCaller can combine commit events up to their largest index before business execution. Queueing and preceding work remain; its mean is still 12.134 ms.

HyperRaft also includes positions 10 and 11. Already-running business work may observe published commit state directly rather than wait for the same callback. Notification coalescing is worth evaluating, but the mean gap is only 0.404 ms while tails differ more. Inspect slow-request reads, prior work and scheduling before attributing the tail to a notification.

[Source comparison S4](source-comparison.md).

## 3. Experiment ledger and next steps

Positive latency changes mean slower; negative changes mean faster. Unless otherwise stated, T1–T3 compare against this run's COMMIT_ONLY window-1 baseline.

| ID | Change | Measured result | Supported conclusion |
|---|---|---|---|
| T1 | Wake the protocol thread after storage completion | Empty-history mean −2.17%; preloaded-history mean +4.08%; batch 17.07→14.56 entries | Local collection benefit, but smaller batches and no joint improvement across workloads |
| T2 | Check commit eligibility earlier | Preloaded-history mean +6.25%, P99 +85.61% | Do not adopt this variant alone; other check policies remain open |
| T3 | Wakeup plus earlier check, window 1 | Empty-history mean −1.02%, P99.9 +9.23%; preloaded-history mean +1.75% | Mean and tails do not improve together; overall gain target NOT_MET |
| T4 | The same combination, window 2 | Against COMMIT_BASE, empty/preloaded means −8.65%/−8.10%; against combined W1, preloaded P99 +4.92%, P99.9 +22.93% | Better means with a tail tradeoff; standalone COMMIT_ONLY window 2 remains missing |
| T5 | Align JRaft replication window and batch limits | Both test windows 1/2, up to 32 entries and 49152 bytes per batch; gap remains | Parameter mismatch alone does not explain the result; actual batch sizes still need comparison |
| T6 | Earlier run: prioritize ACK handling and shorten lock holding | ACK+COMMIT empty-history mean +15.82%; release-with-pending-continuation variant empty/preloaded means +7.18%/+2.53% | Prior within-run controls do not support these variants; this does not reject all scheduling or lock improvements |
| T7 | COMMIT_ONLY window 2; bounded batch formation; finer completion timestamps | NOT RUN | Proposed experiments, none ruled out by measurement |

T1–T5 use this run's controls. T6 cites only comparisons within its earlier run, not differences between absolute times from unrelated runners. Smaller batches are measured; their causal latency contribution still requires correlating batch sizes, writes, forced persistence and waiting.

Run the next experiments in this order, changing one main factor at a time:

1. **Separate window gains from combination gains.** Add COMMIT_ONLY window 2 alongside COMMIT_ONLY window 1 and combined window 2 in the same run. Similar means with better tails would support removing additions that do not contribute.
2. **Address waiting in positions 1 and 9.** Follow each batch through formation, storage submission, persistence completion and protocol-thread recognition. If smaller batches create more storage operations, test batching with explicit time and size bounds. If completion delivery dominates, optimize that handoff. Do not assume locks or wakeups explain everything.
3. **Split positions 5 and 12 before moving more work downstream.** Separate result processing, asynchronous completion, callbacks and driver observation in position 5. Separate commit publication, business-task queueing, log reads and preceding business work in position 12. Choose a change after identifying the longest wait.

Check equal request counts, direction across all three rounds, end-to-end mean and P99/P99.9. Include low-load tails and fairness across Groups. Preserve durability, majority acknowledgment and caller success only after business execution completes.

## 4. Setup and evidence

Both engines use the same SHARED account workload (shared immutable state), at most 64 outstanding requests and a 29-byte request payload. Each probe-free round contains 4096 requests, starting with either no history or 4096 preloaded records. Each diagnostic round contains 2048 requests. Each configuration runs three rounds.

Three replicas and the driver share one JVM on a GitHub-hosted 2-vCPU runner, Java 21 and a 1-GiB heap. Requests use a local API, with no separate client RPC network hop. Replication-window and batch limits match; actual batch sizes, encoding, native storage and transport differ. These results compare complete implementations in this setup, not dedicated-hardware capacity or cross-machine network performance.

- [Complete measured report](../2026-11-05-commit-wakeup/final-report.en.md)
- [Prior isolated trials](../2026-11-05-owner-progress/final-report.en.md)
- [Evidence / hashes / tests](../../evidence/2026-11-05-commit-wakeup/README.md)
- [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) · [FileLogStorage](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Report contract](../../../engineering/Performance-Report-Contract.md)

The evidence package records historical validation: 764 standard tests (4 skipped, zero failures/errors), 6 native probes, 87 analysis tests and 153 gates, with 63 complete samples and 215040 measured requests. These are inherited results associated with the original measurement. This revision checks code correspondence, report values, links and bilingual consistency. New build, code tests and Benchmark: NOT RUN.
