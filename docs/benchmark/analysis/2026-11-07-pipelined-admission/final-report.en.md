# Normal writes: bounded pipelined admission versus JRaft

[Actions 42360281938](https://github.com/smartscity/HyperRaft/actions/runs/42360281938)

Report date: 2026-11-07 (UTC).

Measured candidate source: fad99611473869d1bd4553b708557a6200e5fc07

Timings come from the linked Actions run. The position-6 split and mechanism diagrams are offline analyses of existing events, without new timing or production changes. Retained verification.json records current/measured source correspondence, gates and file checks.

The control restores Runtime behavior from 52858aa with the same harness/dependencies. 54 samples, three rounds; windows 1/2, empty/4096-record history, 4096 requests per probe-free case; 2048 per diagnostic case. Three replicas and driver share a Java 21/1-GiB JVM on GitHub hosted hardware. Not distributed capacity or an SLA.

BASE is the pre-change current runtime, including existing completion wakeup and early commit checks; CANDIDATE adds only bounded ahead admission and pending coalescing. J is JRaft 1.4.1. W1/W2 denote replication windows 1/2; W1 remains the default.

Measured on 2026-11-07 UTC: 2-vCPU AMD EPYC 7763, about 8 GB RAM, ext4, Temurin 21.0.13 and a 1-GiB JVM heap. Admission/replication-related 32-entry settings, 49,152-byte message limits, replication windows and sync settings match. JRaft retains its own disk-consumer batching; realized disk batches and force counts are not assumed identical.

fixed-default has no preloaded history; fixed-history preloads 4096 records. Mean is the average; P99/P99.9 describe slow requests. ACK means replication acknowledgement; Apply is business execution after commitment.

## Overview: end-to-end and core positions

**Adoption review: NOT_MET**. W1 does not jointly satisfy lower means in both workloads, non-regressing P99/P99.9 and lower means in every round. Retain as a correctness-verified candidate; stable acceleration or parity with JRaft is not established.

- fixed-default / W1: Mean / P99 change versus baseline +4.31% / -11.66%; mean gap versus JRaft +72.94%.
- fixed-history / W1: Mean / P99 change versus baseline +13.09% / +25.90%; mean gap versus JRaft +134.58%.

| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean / P99 change vs matched baseline |
|---|---:|---:|---:|
| fixed-default/BASE_W1 | 24.123 / 59.814 / 66.193 | 2594.7 | +0.00% / +0.00% |
| fixed-default/CANDIDATE_W1 | 25.162 / 52.839 / 62.771 | 2495.5 | +4.31% / -11.66% |
| fixed-default/J_SHARED | 14.549 / 32.957 / 38.124 | 4196.5 | -39.69% / -44.90% |
| fixed-default/BASE_W2 | 21.861 / 53.779 / 69.918 | 2832.4 | +0.00% / +0.00% |
| fixed-default/CANDIDATE_W2 | 22.305 / 43.620 / 58.047 | 2804.1 | +2.03% / -18.89% |
| fixed-default/J_W2 | 13.241 / 30.973 / 42.298 | 4496.6 | -39.43% / -42.41% |
| fixed-history/BASE_W1 | 16.326 / 27.365 / 34.308 | 3870.7 | +0.00% / +0.00% |
| fixed-history/CANDIDATE_W1 | 18.463 / 34.452 / 48.573 | 3413.9 | +13.09% / +25.90% |
| fixed-history/J_SHARED | 7.871 / 15.967 / 18.514 | 7523.0 | -51.79% / -41.65% |
| fixed-history/BASE_W2 | 15.583 / 31.604 / 34.615 | 4058.0 | +0.00% / +0.00% |
| fixed-history/CANDIDATE_W2 | 17.445 / 29.477 / 34.278 | 3615.8 | +11.95% / -6.73% |
| fixed-history/J_W2 | 8.086 / 16.057 / 20.902 | 7300.1 | -48.11% / -49.19% |

Negative latency deltas are improvements. Throughput uses total successes/total measured duration. Better means with worse tails are not universal wins. Diagnostic and probe-free samples must not be subtracted.

![Overview](overview.en.svg)

### Does lower admission time save total latency?

| Variant | Same-request 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |
|---|---:|---:|
| BASE_W1 | 50.145 / 113.173 | 65.315 / 160.252 |
| CANDIDATE_W1 | 53.844 / 126.675 | 72.255 / 173.860 |
| J_SHARED | 16.240 / 42.539 | 31.977 / 89.807 |
| BASE_W2 | 40.036 / 130.840 | 56.891 / 154.672 |
| CANDIDATE_W2 | 48.419 / 94.877 | 69.612 / 150.907 |
| J_W2 | 16.395 / 40.372 | 37.605 / 104.445 |

P99 is recalculated from per-request sums, never added across distributions. Lower position 1 without lower 1+9 or E2E does not establish a speedup.

```mermaid
flowchart LR
  subgraph H["HyperRaft pipeline W1"]
    direction TB
    H1["1. Submission / admission queue<br/>6.678 / 53.053 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>47.166 / 92.205 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>15.860 / 71.642 ms<br/>Commit persistence / Apply scheduling"]
    H3["3. Business computation<br/>0.101 / 1.601 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.074 / 1.275 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>2.376 / 13.165 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>1.343 / 10.259 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>14.897 / 33.667 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>15.414 / 66.455 ms<br/>Prior Apply + retrieval + scheduling"]
    J3["3. Business computation<br/>0.099 / 3.104 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.076 / 2.227 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.147 / 3.984 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#2075bc,color:#18334a
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H3,H4,H5 hyper
  class J1,J9,J12,J3,J4,J5 jraft
  class H1,H9,H12 focus
```
Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

### This trial: where the time moved

**Measured displacement.** Position 1 mean changes 15.052 → 6.678 ms, while reservation-to-submission within position 6 changes 1.415 → 9.680 ms. Submission-to-I/O is only 1.024 → 0.978 ms. The increase in position 6 therefore occurs mainly before submission; it is not evidence of a slower shared storage worker. Evaluate 1+9 and E2E above to determine whether earlier dequeueing shortens completion.

**Coalescing missed its goal.** For the same 6144 diagnostic entries, actual leader append batches increase from 339 to 415 (+22.42%), with mean batch size falling 18.12 → 14.80. When storage becomes idle, the owner flushes already-reserved entries before processing fresh ingress. Coalescing combines that reserved set without ensuring a full batch. Source confirms the order and measurements confirm smaller batches, but ingress availability at each submission was not independently recorded; the entire regression cannot be assigned to this order.

**Remaining dispatch wait persists.** The later-of-local-durability/first-successful-ACK-to-dispatch mean changes 4.989 → 5.921 ms. The new pending queue still depends on owner collection, commit eligibility and further dispatch. This includes protocol work, with the pure wakeup share unisolated. Earlier admission has not introduced JRaft-style autonomous disk-consumer progression.

**Next experiment order.** Record pending count, available ingress and realized storage batches at every dispatch; isolate bounded top-up before submission while preserving size limits and control fairness. Then investigate ordered disk consumption on shared workers with explicit term, index and failure-receipt ownership. These are NOT RUN proposals; do not blindly deepen the queue or merge this candidate on the present results.

## Detail: twelve positions

### 1. Submission / admission queue

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 15.052 / 68.713 | 6.678 / 53.053 | 1.343 / 10.259 |

Against baseline, mean changes -55.63%; P99 -22.79%.
Against JRaft, mean gap +5.335 ms (+397.13%); P99 +42.794 ms (+417.16%).

![admission](compare-admission.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 1 · 6.678 / 53.053 ms"]
    direction TB
    H0["Request enters bounded Disruptor mailbox"]
    H1["Admit while earlier storage is busy<br/>At most two pending batches; control traffic stops refill"]
    H2["Reserve logical indices and bind requests<br/>RESERVED: position 1 ends"]
    H3["Bounded pending writes await storage availability<br/>This wait belongs to positions 6/9"]
    H4["Coalesce within existing limits and submit storage<br/>Actual disk operations remain ordered"]
    H0 --> H1 --> H2 --> H3 --> H4
  end
  subgraph J["JRaft · Position 1 · 1.343 / 10.259 ms"]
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
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class H0,H1,H2,H3,H4 hyper
  class J0,J1,J2,J3,J4,J5 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H3,H4 focus
```

</details>

Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.


**What waits.** Requests enter a bounded Disruptor mailbox; the replica protocol owner batches them and assigns indices. Previously, an unfinished append or commit-persistence operation stopped ordinary draining. The candidate can reserve up to two pending batches, which then wait for actual storage. Full capacity still backpressures admission.

**JRaft's path.** JRaft also batches with Disruptor, but tracks logical and durable progress separately and admits further work when the disk queue has capacity. The candidate adopts that separation while retaining owner-driven storage progression. Position 1 ends earlier in JRaft, at log-manager entry; HyperRaft ends after index reservation and request binding.

**Cause status and evidence.** Source and held-I/O tests confirm the old busy barrier and the new bounded admission path. They establish the mechanism, not the entire latency saving. Evaluate same-request 1+9, probe-free E2E and actual disk batches before calling lower position 1 a speedup.

**Next and ruled-out scope.** P1 combines ahead admission and pending-batch coalescing, so their individual contributions remain unisolated. Historical T1 wake-only had no stable gain, T3 traded means against tails, and T6 did not support attributing all residence to locking. Those runs are not causal subtraction controls here. Isolate coalescing at fixed pending capacity and check low-load tails, cross-Group fairness and failure receipts.

[Source S1 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 2. Accepted to business Apply

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 47.690 / 105.577 | 63.026 / 135.505 | 30.312 / 84.589 |

Against baseline, mean changes +32.16%; P99 +28.35%.
Against JRaft, mean gap +32.715 ms (+107.93%); P99 +50.917 ms (+60.19%).

**What waits.** Admission is complete, but business execution has not started. The request traverses position 9's replication/commit-dispatch work and position 12's subsequent wait.

**Cause status.** This is exactly 9+12 for the same request, not additional independent work. JRaft's acceptance boundary remains earlier than HyperRaft's reservation boundary.

**Next and experiment interpretation.** If P1 reduces 9 but increases 12, this interval exposes the net change. Recompute tails from per-request sums; never add two P99s. Optimize measured waits within 9 and 12 instead of adding a separate thread or knob for this aggregate. Other scheduling strategies have not been ruled out.

[Source S3 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 3. Business computation

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 0.085 / 1.383 | 0.101 / 1.601 | 0.099 / 3.104 |

Against baseline, mean changes +18.59%; P99 +15.81%.
Against JRaft, mean gap +0.002 ms (+1.87%); P99 -1.503 ms (-48.42%).

**What executes.** A business thread runs the same account calculation and produces balances and receipts. This is wall-clock duration, including pauses, not pure CPU time.

**JRaft and cause status.** Both engines use the same algorithm, unchanged by this patch. Source confirms that equivalence; the measurements do not independently apportion JIT, allocation, GC or scheduling effects. A timing difference does not establish an engine-specific business-algorithm advantage.

**Next and ruled-out scope.** P1 changes admission, not computation. Prioritize the absolute gap before tuning this position. Follow stable CPU evidence with a same-input experiment that preserves account results and history. Untested computation changes remain NOT RUN.

[Source S5 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 4. Immutable state installation

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 0.069 / 1.369 | 0.074 / 1.275 | 0.076 / 2.227 |

Against baseline, mean changes +6.32%; P99 -6.90%.
Against JRaft, mean gap -0.002 ms (-2.63%); P99 -0.953 ms (-42.77%).

**What executes.** The newly calculated immutable business state becomes the state visible to subsequent requests, involving objects and state publication.

**JRaft and cause status.** Both reuse the same SHARED representation. Structural sharing reduces history copying, but it is not exclusive to HyperRaft and does not explain every timing difference. Exclusive allocation, pause and scheduling contributions remain unmeasured.

**Next and ruled-out scope.** State installation is unchanged. Preserve an existing lead over JRaft rather than changing semantics merely to optimize every row. Historical COPY/SHARED trials concern business representation, not this admission change. Investigate allocation only when history growth exposes a stable hotspot; do not remove history or mutate published states.

[Source S5 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 5. Applied result to observed completion

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 2.418 / 12.440 | 2.376 / 13.165 | 0.147 / 3.984 |

Against baseline, mean changes -1.75%; P99 +5.83%.
Against JRaft, mean gap +2.229 ms (+1518.60%); P99 +9.181 ms (+230.46%).

![delivery](compare-delivery.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 5 · 2.376 / 13.165 ms"]
    direction TB
    H0["Business state installed"]
    H1["Wait for driver poll<br/>and visible commit / Apply progress"]
    H2["Validate receipt identity + result codecs"]
    H3["Complete Future → driver observes it"]
    H0 --> H1 --> H2 --> H3
  end
  subgraph J["JRaft · Position 5 · 0.147 / 3.984 ms"]
    direction TB
    J0["Business state installed"]
    J1["State machine encodes result and completes Future"]
    J2["Decode and propagate completion"]
    J3["Driver observes final Future"]
    J0 --> J1 --> J2 --> J3
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class H0,H1,H2,H3 hyper
  class J0,J1,J2,J3 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H1 focus
```

</details>

Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.


**What waits.** Business state is installed, but completion has not reached the caller. HyperRaft's normal benchmark adapter waits for the driver to poll again, check append receipt, commit/Apply progress and business receipt identity, then process the result.

**Why JRaft may be faster.** This benchmark's state machine encodes the result and completes its Future directly, avoiding the dependency on another driver check. Source confirms the adapter difference; it is not a claim about universal client-network performance.

**Cause status and trial.** P1 leaves this completion path unchanged. Changes in this row are initially indirect effects of arrival batches or scheduling. The shares of polling, visibility, receipt lookup and codecs remain UNKNOWN. Earlier wakeup/order/window trials did not independently eliminate all notification alternatives.

**Next.** Correlate result-processing end, Future completion and driver observation, then test active notification at the longest handoff. Preserve durable quorum, business Apply and receipt identity. Reporting success earlier without those conditions is not an optimization.

[Source S5 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 6. Storage setup / queue

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 2.439 / 9.634 | 10.658 / 36.710 | 0.967 / 6.164 |

Against baseline, mean changes +337.07%; P99 +281.06%.
Against JRaft, mean gap +9.691 ms (+1002.16%); P99 +30.546 ms (+495.55%).

**What waits.** This spans reservation completion to actual storage execution. The candidate may first wait in the pending-write queue for the previous batch, then undergo owner preparation/submission and shared-worker dispatch. It is not entirely executor queueing.

**JRaft's path.** JRaft starts at its earlier ACCEPT boundary, before index assignment, memory registration, disk enqueueing and consumer-side batching. Both spans contain preparation and waiting, with different responsibilities.

**Cause status and evidence.** Existing RESERVED, SUBMITTED and IO_BEGIN markers exactly partition position 6 into two intervals, shown per round below. Growth mainly before submission is consistent with waiting moving into the pending stage; it does not establish a slower executor. Each interval still includes preparation rather than pure queue service time.

**Next and ruled-out scope.** P1 adds no storage worker and changes no executor configuration. Isolate bounded coalescing and submission at fixed batch/capacity limits. An autonomous disk consumer is NOT RUN. Improvement must also reduce 1+9 or E2E without per-Group threads, unbounded queues or unordered writes.

[Source S2 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 7. Leader synchronous log persistence

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 7.734 / 21.933 | 6.966 / 17.279 | 1.622 / 7.948 |

Against baseline, mean changes -9.93%; P99 -21.22%.
Against JRaft, mean gap +5.344 ms (+329.46%); P99 +9.331 ms (+117.41%).

![storage](compare-storage.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Positions 6 and 7"]
    direction TB
    H0["Reserved entries in a bounded pending-write queue"]
    H1["6. Pending writes / preparation / shared I/O wait<br/>10.658 / 36.710 ms"]
    H2["7. Segment writes + durable metadata<br/>6.966 / 17.279 ms"]
    H3["Protocol owner collects completion"]
    H0 --> H1 --> H2 --> H3
  end
  subgraph J["JRaft · Positions 6 and 7"]
    direction TB
    J0["Batch incoming tasks"]
    J1["6. Log-manager / disk-consumer wait<br/>0.967 / 6.164 ms"]
    J2["Inside position 6: disk-consumer batching<br/>Subspan not separately timed"]
    J3["7. Synchronous RocksDB WriteBatch<br/>1.622 / 7.948 ms"]
    J0 --> J1 --> J2 --> J3
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class H0,H1,H2,H3 hyper
  class J0,J1,J2,J3 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H1,H2 focus
```

</details>

Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.


**What executes.** The leader writes a batch and performs the synchronous durability and metadata publication required by its storage path. This includes storage software and system calls, not only device service time.

**JRaft's path.** JRaft uses synchronous RocksDB WriteBatch and can combine tasks at the disk consumer. HyperRaft uses segments and its durable metadata path. The candidate only combines pending requests within existing count/byte limits; sync requirements and formats are unchanged.

**Cause status and trial.** Complete DURABLE events establish actual batch counts and sizes, allowing a check for fewer small batches. They do not measure force counts or assign the entire engine gap to batching or devices. Admission and coalescing change together in P1, so their individual contributions remain unisolated.

**Next.** Correlate batches with segment writes, metadata updates and force counts/durations before testing safe persistence coalescing. Require crash recovery, acknowledged-history and failure-receipt checks. Disabling sync or weakening durability is not an acceptable speedup.

[Source S2 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 8. First send to first successful ACK

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 16.660 / 34.197 | 18.024 / 35.070 | 11.919 / 25.249 |

Against baseline, mean changes +8.18%; P99 +2.55%.
Against JRaft, mean gap +6.104 ms (+51.21%); P99 +9.822 ms (+38.90%).

**What waits.** The leader has sent entries and awaits processing of the first successful follower ACK. Transport, follower queueing/parsing/persistence, reply transport and leader consumption all contribute; this is not pure network RTT.

**JRaft comparison.** Both can overlap local persistence and replication. Window, message-entry and byte limits match here, while transport implementations, follower storage and realized batches differ. This composite span cannot establish which network is intrinsically better.

**Cause status and trial.** P1 changes no transport stack and does not send reservations still waiting for storage submission. Timing changes may reflect batches or scheduling, but exclusive causes remain unconfirmed. W2 is a separate configuration control, not proof that increasing the window fixes network or follower persistence.

**Next.** Correlate send queue, follower receipt, persistence start/end, ACK return and leader consumption by RPC identity. Preserve ordering, memory bounds and retry semantics; never acknowledge before required persistence.

[Source S3 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 9. Accepted to commit dispatch

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 35.093 / 71.707 | 47.166 / 92.205 | 14.897 / 33.667 |

Against baseline, mean changes +34.40%; P99 +28.59%.
Against JRaft, mean gap +32.269 ms (+216.61%); P99 +58.538 ms (+173.87%).

![replication](compare-replication.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 9 · 47.166 / 92.205 ms"]
    direction TB
    H0["RESERVED: log indices reserved"]
    H1["Prepare storage and start replication"]
    H2["Local log persistence"]
    H3["8. Replication round trip + ACK handling<br/>18.024 / 35.070 ms"]
    H4["Protocol owner advances<br/>Free storage slot + commit eligibility"]
    H5["COMMIT_SUBMITTED<br/>Dispatch commit persistence"]
    HP["Await storage availability; coalesce pending writes<br/>Waiting and preparation lie within 6/9"]
    H0 --> HP --> H1
    H1 --> H2 --> H4
    H1 --> H3 --> H4
    H4 --> H5
  end
  subgraph J["JRaft · Position 9 · 14.897 / 33.667 ms"]
    direction TB
    J0["ACCEPT: enter log manager"]
    J1["Assign indices / memory logs / notify replication"]
    J2["Local persistence grants local ballot"]
    J3["8. Follower ACK grants peer ballot<br/>11.919 / 25.249 ms"]
    J4["BallotBox aggregates a durable quorum<br/>Update in-memory commit progress"]
    J5["onCommitted<br/>Dispatch business-execution event"]
    J0 --> J1
    J1 --> J2 --> J4
    J1 --> J3 --> J4
    J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class H0,H1,H2,H3,H4,H5 hyper
  class J0,J1,J2,J3,J4,J5 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class HP,H4 focus
```

</details>

Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.


**What waits.** After reservation, the request still waits for its storage batch to start, local durability and replication progress, then owner evaluation and commit-persistence dispatch. The candidate retains one actual storage operation and owner collection before subsequent progression.

**JRaft's path.** Local persistence and follower ACKs contribute progress to BallotBox. A durable quorum advances the in-memory committed index and notifies FSMCaller. The inspected ordinary path has no equivalent standalone commit-metadata task at this point. Queueing and scheduling still exist; an arbitrary single ACK is not success.

**Cause status and evidence.** The single storage operation and owner handoff are source-confirmed dependencies. The measured later-of-durability/ACK-to-dispatch interval quantifies remaining progression but includes protocol work, not just wakeup delay. Position 9 also contains the new pending-write queue, so evaluate 1+9 together.

**Next and ruled-out scope.** P1 implements bounded admission, not an autonomous disk consumer. Historical wake-only results did not stably improve E2E and do not rule out removing a handoff dependency. Correlate I/O end, Future publication, owner collection and commit eligibility before assessing ordered consumption on shared workers. Term, index and failure-receipt ownership must be explicit; simply deleting busy checks is unsafe.

[Source S3 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 10. Commit storage queue

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 0.782 / 4.261 | 0.899 / 4.889 | N/A |

Against baseline, mean changes +14.95%; P99 +14.75%.

**What waits.** Commit eligibility is established and HyperRaft has submitted a task to persist committed progress, but the shared storage worker has not started. This is a commit-metadata handoff, not business computation.

**JRaft and cause status.** Its inspected ordinary path has no equivalent separate task/marker, so N/A does not mean zero time. Source confirms HyperRaft's handoff; queue backlog, preparation and scheduling shares are not independently isolated.

**Next and trial scope.** P1 leaves the commit executor unchanged and may only alter task arrival patterns indirectly. Check task frequency and queue depth before combining already-eligible commit targets. Preserve monotonic progress and publish only persisted results. That combining experiment is NOT RUN, not ruled out.

[Source S4 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 11. Commit metadata persistence

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 3.384 / 9.037 | 3.356 / 9.231 | N/A |

Against baseline, mean changes -0.82%; P99 +2.15%.

**What executes.** HyperRaft synchronously persists committed progress before that durable progress can support business execution. File operations, metadata saving and synchronization contribute to the interval.

**JRaft and cause status.** The inspected ordinary JRaft path advances through an in-memory committed index and FSMCaller notification, without an equivalent independent measured span. The structural difference is confirmed, but N/A is not proof that all this work can simply be deleted: recovery boundaries differ.

**Next and ruled-out scope.** This trial removes no commit persistence, disables no sync and changes no recovery format. Measure entries per commit and closely repeated targets before designing coalescing of already-eligible targets. Require crash-recovery and acknowledged-history verification; skipping the operation without design review is not a valid comparison.

[Source S4 / S6](source-comparison.md) · [Raw statistics](review-data.json)

### 12. Commit dispatch to business Apply

| Baseline W1 Mean / P99 ms | Candidate W1 Mean / P99 ms | JRaft W1 Mean / P99 ms |
|---:|---:|---:|
| 12.597 / 56.188 | 15.860 / 71.642 | 15.414 / 66.455 |

Against baseline, mean changes +25.90%; P99 +27.50%.
Against JRaft, mean gap +0.445 ms (+2.89%); P99 +5.187 ms (+7.80%).

![apply](compare-apply.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 12 · 15.860 / 71.642 ms"]
    direction TB
    H0["COMMIT_SUBMITTED: dispatch starts"]
    H1["10. Commit storage-task queue<br/>0.899 / 4.889 ms"]
    H2["11. Persist commit-position metadata<br/>3.356 / 9.231 ms"]
    H3["Commit state visible<br/>Business progress / scheduling / log reads"]
    H4["Business computation begins"]
    H0 --> H1 --> H2 --> H3 --> H4
  end
  subgraph J["JRaft · Position 12 · 15.414 / 66.455 ms"]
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
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class H0,H1,H2,H3,H4 hyper
  class J0,J1,J2,J3,J4 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H1,H2,H3 focus
```

</details>

Numbered timing spans are measured; other boxes are source dependencies without separate timings. Arrows are not a scaled time axis.


**What waits.** After commit dispatch, work still includes commit persistence, business-worker scheduling, log retrieval and preceding business execution. An already-running Apply task may proceed after observing durable progress without waiting for the protocol callback.

**JRaft's path.** FSMCaller consumes commit notifications and can coalesce committed ranges, but also waits behind prior business work. Dispatch does not mean immediate execution in either engine; HyperRaft's interval additionally covers its commit-persistence path.

**Cause status and trial.** Source confirms these dependencies, not that P99 spikes are GC or JVM pauses. P1 changes batch arrivals and may shorten earlier work while increasing downstream queueing. Check this position and E2E tails together. Historical larger windows did not guarantee improvement here.

**Next.** Split each request into persistence intersection, retrieval, preceding business and unexplained waiting, then inspect the slow requests. Any Apply batching/notification change must retain per-Group order and cross-Group fairness. Those strategies are not independently tested or ruled out.

[Source S4 / S6](source-comparison.md) · [Raw statistics](review-data.json)

## Within-run experiment ledger: gains and regressions

| Workload / window | Mean / P99 / P99.9 change | Mean change in rounds 1, 2, 3 |
|---|---:|---:|
| fixed-default / W1 | +4.31% / -11.66% / -5.17% | -0.43%, +6.63%, +7.17% |
| fixed-default / W2 | +2.03% / -18.89% / -16.98% | -7.41%, +1.66%, +13.32% |
| fixed-history / W1 | +13.09% / +25.90% / +41.58% | +9.34%, +19.11%, +11.17% |
| fixed-history / W2 | +11.95% / -6.73% / -0.97% | +3.17%, +17.33%, +16.47% |

### Process resource counters: supporting evidence

| Workload / variant | CPU ms / success | Java allocated KiB / success | GC ms across three rounds |
|---|---:|---:|---:|
| fixed-default/BASE_W1 | 0.732 | 17.795 | 125.000 |
| fixed-default/CANDIDATE_W1 | 0.762 | 19.222 | 50.000 |
| fixed-default/J_SHARED | 0.465 | 15.816 | 63.000 |
| fixed-default/BASE_W2 | 0.672 | 17.776 | 139.000 |
| fixed-default/CANDIDATE_W2 | 0.677 | 18.587 | 31.000 |
| fixed-default/J_W2 | 0.436 | 16.011 | 56.000 |
| fixed-history/BASE_W1 | 0.481 | 17.710 | 27.000 |
| fixed-history/CANDIDATE_W1 | 0.542 | 18.874 | 35.000 |
| fixed-history/J_SHARED | 0.256 | 15.021 | 23.000 |
| fixed-history/BASE_W2 | 0.466 | 17.073 | 20.000 |
| fixed-history/CANDIDATE_W2 | 0.521 | 18.418 | 33.000 |
| fixed-history/J_W2 | 0.260 | 15.958 | 22.000 |

These counters cover the three replicas and driver in one JVM and cannot be added to stage wall times. Java allocation excludes native memory; aggregate GC is not causal evidence for an individual slow request.


Mixed directions are unstable evidence; lower means with worse tails are a tradeoff. This trial combines ahead admission and bounded coalescing, so their individual contributions are not isolated.

## Queue residence, realized batches and remaining dispatch wait

| Variant / round | Ingress residence Mean ms | Durable append batches / mean entries | Durable + ACK to dispatch Mean ms |
|---|---:|---:|---:|
| BASE_W1 / 1 | 14.909 | 108 / 18.96 | 5.492 |
| CANDIDATE_W1 / 1 | 6.661 | 130 / 15.75 | 6.980 |
| BASE_W2 / 1 | 12.074 | 101 / 20.28 | 3.432 |
| CANDIDATE_W2 / 1 | 6.167 | 116 / 17.66 | 6.242 |
| CANDIDATE_W2 / 2 | 6.972 | 111 / 18.45 | 5.148 |
| BASE_W2 / 2 | 12.222 | 100 / 20.48 | 3.921 |
| CANDIDATE_W1 / 2 | 3.689 | 155 / 13.21 | 4.928 |
| BASE_W1 / 2 | 13.509 | 107 / 19.14 | 4.988 |
| BASE_W1 / 3 | 11.385 | 124 / 16.52 | 4.486 |
| CANDIDATE_W1 / 3 | 5.848 | 130 / 15.75 | 5.855 |
| BASE_W2 / 3 | 12.009 | 116 / 17.66 | 5.138 |
| CANDIDATE_W2 / 3 | 7.935 | 115 / 17.81 | 5.668 |

Batches come from complete leader DURABLE events, not physical force counts. Dispatch wait starts at the later observation of local durability and the first successful ACK; it includes remaining protocol progress, not just thread scheduling. Equivalent JRaft subspans are not separately measured.

### Split position 6 to identify moved waiting

| Variant / round | Reserved → submitted Mean / P99 ms | Submitted → I/O start Mean / P99 ms |
|---|---:|---:|
| BASE_W1 / 1 | 1.719 / 8.633 | 1.180 / 3.904 |
| CANDIDATE_W1 / 1 | 11.064 / 40.002 | 1.051 / 3.384 |
| BASE_W2 / 1 | 1.437 / 8.276 | 0.977 / 3.805 |
| CANDIDATE_W2 / 1 | 8.983 / 32.068 | 1.168 / 5.779 |
| CANDIDATE_W2 / 2 | 9.348 / 32.331 | 1.072 / 5.308 |
| BASE_W2 / 2 | 1.272 / 5.030 | 1.309 / 5.612 |
| CANDIDATE_W1 / 2 | 8.046 / 27.365 | 0.867 / 4.130 |
| BASE_W1 / 2 | 1.381 / 8.685 | 0.912 / 4.249 |
| BASE_W1 / 3 | 1.144 / 6.358 | 0.980 / 3.442 |
| CANDIDATE_W1 / 3 | 9.931 / 35.617 | 1.015 / 3.685 |
| BASE_W2 / 3 | 1.417 / 8.151 | 1.088 / 4.454 |
| CANDIDATE_W2 / 3 | 10.090 / 34.465 | 1.143 / 5.402 |

The first span includes pending residence and dispatch preparation; the second includes remaining submission and shared-worker delay. They exactly partition each request’s position 6, but their P99s cannot be added. Neither isolates a pure queue. This offline split uses existing events without changing measured code or adding probes.

## Experiment scope and next steps

Only admission/persistence handoff changes; business logic, formats, success conditions, completion adapters and worker pools do not. Compare each window separately. Historical wakeup/order/lock trials are not cross-run controls. Verify joint 1+9 and E2E before expanding capacity or introducing an autonomous disk consumer; both remain NOT RUN.

Exclusive device/network/GC/preemption shares remain UNKNOWN. N/A is not zero. Low-load and multi-Group correctness gates do not constitute dedicated performance measurements for those loads.

Raw evidence: measurement/summary.json, receipt.json, per-request records and provenance in the same artifact. Acceptance requires build, compatibility, all samples and interference checks; a green workflow alone is not a performance pass.

[Historical trials and prior report](../2026-11-07-current-overview/final-report.en.md): T1/T3/T6 retain their original within-run controls and scope of rejection.
