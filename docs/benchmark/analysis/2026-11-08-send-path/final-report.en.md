# Normal writes: what waits before the first send

Report date: 2026-11-08 (Asia/Singapore).

This report retains the first run’s E2E/twelve-position comparison and adds a separate ACK diagnostic cohort. Current production code matches both runs; the supplement adds Benchmark probes, and offline reporting is refined after download. Cohorts remain separate; see [verification](verification.json) and [evidence](../../evidence/2026-11-08-send-path/README.md).

[Actions 42446672268](https://github.com/smartscity/HyperRaft/actions/runs/42446672268) · c3dd7f1ab3f1c06dde39667f6d1e5b93911e4921

Diagnostics only: no protocol, storage-algorithm or scheduling change. 18 samples, three rounds, W1. Each engine has two probe-free workloads at 4096 requests/round and separate deep diagnostics at 2048, each with a separate 512-request warmup. Total: 61440 measured requests.

W1 permits at most one unacknowledged batch per peer. Three replicas and driver share a JVM: same host, Java 21, 1-GiB heap, 64 inflight and 29-byte commands. Match 32-entry ingress batches, 49152-byte messages, JRaft pipeline/sync/syncMeta and 4096 Disruptor slots; actual disk batches can differ. HyperRaft uses 4096 entries/64 MiB probe-free and 256 entries/1 MiB diagnostically; do not pool or subtract those populations as probe overhead.

Environment: 2 vCPU / AMD EPYC 7763 64-Core Processor / ext4 / JDK 21.0.13+9-LTS.

Deep probes add events and scheduling work. This decomposition explains this run; subtracting the old 5.865 ms is not an optimization gain. Not multi-machine capacity or an SLA.

## Overview: end-to-end and core positions

| Workload / engine | Mean / P99 / P99.9 ms | TPS |
|---|---:|---:|
| fixed-default/H_W1 | 25.340 / 65.072 / 84.971 | 2467.2 |
| fixed-default/J_W1 | 12.022 / 32.551 / 34.692 | 4930.5 |
| fixed-history/H_W1 | 18.375 / 33.683 / 38.971 | 3437.1 |
| fixed-history/J_W1 | 7.980 / 16.088 / 19.026 | 7469.8 |

| Matched-workload gap | H−J Mean / P99 / P99.9 ms | Round 1 / 2 / 3 Mean gap ms |
|---|---:|---:|
| fixed-default | +13.318 / +32.520 / +50.280 | +12.752 / +14.131 / +13.072 |
| fixed-history | +10.395 / +17.595 / +19.945 | +10.620 / +9.675 / +10.889 |

The table is probe-free; the chart uses separate diagnostics. It does not partition the table’s E2E.

![Overview](overview.en.svg)

```mermaid
flowchart LR
  subgraph H["HyperRaft W1"]
    direction TB
    H1["1. Submission / admission queue<br/>8.908 / 51.465 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>38.191 / 81.718 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>18.070 / 120.755 ms<br/>Prior Apply + retrieval + scheduling"]
    H3["3. Business computation<br/>0.080 / 1.263 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.058 / 1.153 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>2.938 / 21.757 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>1.187 / 8.507 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>13.867 / 42.919 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>15.362 / 71.516 ms<br/>Prior Apply + retrieval + scheduling"]
    J3["3. Business computation<br/>0.105 / 3.514 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.079 / 2.480 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.125 / 3.373 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
```
Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

Serial path: 1→9→12→3→4→5. Position 9 contains 8; 12 contains HyperRaft 10/11. Overlapping spans and P99s are not additive.

## Detail: twelve measured positions

### 1. Submission / admission queue

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 8.908 / 51.465 | 1.187 / 8.507 | +7.722 ms / +650.74% |

Requests wait for owner admission. Both use Disruptor, but JRaft ends this measurement earlier. Correlate residence with the owner work below, then isolate bounded completion/ACK collection.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft batches its apply Disruptor into the log manager and separates accepted in-memory logs from durable logs. With disk-queue capacity it can accept another batch. HyperRaft now also has bounded admission and autonomous storage consumption; the gap cannot be explained as absent decoupling.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** In prior run 42376878427, autonomous storage changed admission mean from 4.850 to 5.347 ms; capacity control WIDE was 3.698 ms. Decoupling does not guarantee removal of ingress waiting. Earlier T1 wakeup shrank batches; T1 was not repeated and does not rule out every wakeup strategy. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 2. Accepted to business Apply

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 56.261 / 159.870 | 29.229 / 92.157 | +27.032 ms / +92.49% |

This is positions 9+12, not additional latency or exclusive disk/network cost. Validate pre-send, replication acknowledgement and post-dispatch waits separately.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft notifies the FSM after sufficient durable votes; HyperRaft also persists committed progress and hands off completion. Locate the measured difference in positions 9 and 12.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 3. Business computation

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 0.080 / 1.263 | 0.105 / 3.514 | -0.025 ms / -23.66% |

Current-request account computation. The business algorithm is unchanged; probes do not establish a computation cause. Require independent CPU/allocation evidence.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** Both execute the same account workload model; JRaft invokes it from its FSM iterator. This is not evidence of simpler business work in JRaft.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 4. Immutable state installation

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 0.058 / 1.153 | 0.079 / 2.480 | -0.021 ms / -26.31% |

Installing the new in-memory state does not mean client completion. Scheduling/GC can inflate this short operation but is not independently attributed.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** Both install the same kind of account state through different scheduling paths. No independent evidence establishes a superior installation algorithm.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 5. Applied result to observed completion

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 2.938 / 21.757 | 0.125 / 3.373 | +2.814 ms / +2258.87% |

State installation to driver-observed success. HyperRaft polls and checks commit/Apply; JRaft completes the future from its state machine. Split future completion from driver observation.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** This JRaft adapter completes its future from the FSM; the HyperRaft driver polls completion conditions. These are adapter-specific delivery paths, not universal client behavior.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 6. Storage setup / queue

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 3.020 / 11.272 | 0.777 / 8.334 | +2.243 ms / +288.49% |

Pre-I/O preparation and queueing. Autonomous consumption exists, but commands can follow earlier work. Measure actual queues/batches rather than calling this exclusively executor overhead.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft also queues disk work and coalesces it before RocksDB. HyperRaft shared storage workers also consume and coalesce commands. Compare actual batches, storage service and wakeups; queue presence alone is not the cause.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** Prior run 42376878427 used 6144 entries: HyperRaft appends rose from 412 to 590 (14.91 to 10.41 entries/batch), versus JRaft 773 (7.95/batch). Autonomous consumption increased synchronization executions, but JRaft was faster with smaller batches; larger batches alone cannot explain it. A new coalescing policy is untested. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 7. Leader synchronous log persistence

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 5.436 / 14.535 | 1.610 / 8.075 | +3.826 ms / +237.60% |

Leader synchronous storage. HyperRaft file/metadata synchronization differs from JRaft RocksDB batches. Correlate actual batches and force calls; do not disable durability.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft uses RocksDB WriteBatch with synchronous writes; HyperRaft writes log files and publishes durable metadata. Both preserve durability but execute different synchronization operations.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** Prior run 42376878427 used 6144 entries: HyperRaft appends rose from 412 to 590 (14.91 to 10.41 entries/batch), versus JRaft 773 (7.95/batch). Autonomous consumption increased synchronization executions, but JRaft was faster with smaller batches; larger batches alone cannot explain it. A new coalescing policy is untested. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 8. First send to first successful ACK

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 18.999 / 44.042 | 10.856 / 26.753 | +8.143 ms / +75.01% |

First send to first effective ACK includes follower persistence and both endpoints, not pure network RTT. If the send window dominates, investigate this chain. Prior breakdown values are preserved, not relabeled as current timings.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft also requires durable follower acknowledgements; success does not bypass follower persistence. Compare observed follower queues and storage below.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

| All follower-entry observations in this run | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|
| Follower receipt to storage start | 0.909 / 4.420 | 1.100 / 6.114 |
| Follower synchronous storage | 7.091 / 21.893 | 1.894 / 6.519 |

12288 follower-entry observations per engine. These compare observed storage paths, not the first-ACK peer; their sum is not position 8.

| HyperRaft path of the actual effective ACK | Mean / P99 ms |
|---|---:|
| Send to follower handler | 3.800 / 10.777 |
| Follower waits for storage | 0.863 / 4.308 |
| Follower persistence | 6.537 / 14.506 |
| Durable to ACK publication | 0.451 / 4.590 |
| ACK return and leader consumption | 7.349 / 25.012 |

These five means sum to HyperRaft position 8. JRaft ACK markers lack peer identity; do not fabricate a matching five-way path. Its total and all-follower observations remain comparable. ACK return still combines transport and leader queuing, not pure network.

**Tried options and rejection limits.** No algorithm or isolated candidate experiment changed this position. Untested is not ruled out. Previous autonomous-storage performance adoption remains NOT_MET; one lower mean does not establish a general win. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 9. Accepted to commit dispatch

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 38.191 / 81.718 | 13.867 / 42.919 | +24.324 ms / +175.41% |

Accepted to commit dispatch. The per-request pre-send decomposition follows. Target the largest measured component with an isolated change; this run measures and does not optimize.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft can prepare replication from accepted in-memory logs and advances commit through BallotBox durable votes. HyperRaft retains a durable-prefix guard. This explains a dependency, not all pre-send latency; use actual window/owner observations below.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

| Sequential split | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|
| 9A Accepted to first send | 15.709 / 41.372 | 2.898 / 15.240 |
| 9B First send to effective ACK (position 8) | 18.999 / 44.042 | 10.856 / 26.753 |
| 9C Effective ACK to commit dispatch | 3.483 / 31.271 | 0.113 / 2.737 |

These three means sum to position 9; do not add position 8 again. Below, split the portion of 9A after local durability.

**What waits after local I/O?** Retain every request; sending before local completion contributes zero, rather than being removed.

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|
| Accepted→first send | 15.709 / 41.372 | 2.898 / 15.240 |
| After local I/O→first send | 7.459 / 26.739 | 1.233 / 10.909 |

6144 requests per engine; sent before local completion: HyperRaft 319, JRaft 2866. No disk-then-send assumption.

**Exhaustive HyperRaft partition.** Means below must sum to its post-I/O window. Count an earlier blocked flight first, then classify remaining time by actual owner activity. Each instant is counted once; P99s are not additive. The partition follows the actual first-send peer; independent observations below show whether the alternative peer also lacked capacity.

| Observed wait/work | Mean / P99 ms | Share |
|---|---:|---:|
| Earlier flight: ACK return and leader consumption | 3.386 / 15.256 | 45.40% |
| Checks and progress inside the send loop | 0.825 / 4.741 | 11.06% |
| Checking and dispatching commits | 0.507 / 3.619 | 6.79% |
| Earlier flight: other follower storage work | 0.464 / 4.775 | 6.22% |
| Preparing the current log batch | 0.334 / 2.103 | 4.47% |
| Encoding and publishing the current message | 0.326 / 1.950 | 4.38% |
| Earlier flight: follower metadata force | 0.237 / 2.781 | 3.18% |
| Processing queued replication acknowledgements | 0.226 / 3.173 | 3.03% |
| Earlier flight: durable to ACK publication | 0.168 / 3.771 | 2.26% |
| Earlier flight: follower data force | 0.168 / 2.977 | 2.25% |
| Earlier flight: before follower handler | 0.165 / 3.906 | 2.21% |
| Other owner work and pauses within calls | 0.115 / 3.119 | 1.54% |
| Admitting new writes | 0.114 / 4.987 | 1.53% |
| Earlier flight: follower directory force | 0.113 / 1.974 | 1.52% |
| ACK to window-observation transition | 0.083 / 1.056 | 1.12% |
| Collecting storage completions and callbacks | 0.069 / 2.016 | 0.92% |
| Earlier flight: follower storage queue | 0.067 / 1.743 | 0.90% |
| Preparing another batch or checking for logs | 0.033 / 1.359 | 0.44% |
| Send queued, outside the protocol step | 0.026 / 0.730 | 0.34% |
| Processing ingress messages or writes | 0.013 / 0.240 | 0.17% |
| Encoding and publishing another message | 0.008 / 0.000 | 0.10% |
| Processing heartbeats | 0.006 / 0.066 | 0.09% |
| Not queued for sending, outside the protocol step | 0.005 / 0.005 | 0.07% |
| Waiting at protocol-step entry | 0.001 / 0.020 | 0.02% |

![Send wait](send-wait.en.svg)

Time inside a method includes possible preemption, GC and probe overhead, not pure CPU. Outside-step time does not alone identify OS scheduling, sleeping or locks. The ACK-to-window-observation gap is separately labeled, not proven extra disk waiting. Window blocking and owner work can overlap; the main partition gives blocking priority rather than denying overlap.

| Independent overlaps (not additive to the partition) | Mean ms |
|---|---:|
| Window/deferred-ACK prevents sending | 4.852 |
| Neither peer has send capacity | 4.701 |
| Other peer has capacity (not full send eligibility) | 0.447 |
| Inside observed owner methods | 6.848 |
| Peer remains queued for sending | 2.789 |

**JRaft counterpart.** It has no identical protocol-owner loop; do not impose HyperRaft categories. Associate the actual first-send peer and preparation call.

| Component | Mean / P99 ms |
|---|---:|
| JRaft before that batch preparation | 0.874 / 6.725 |
| JRaft preparing the first-send batch | 0.359 / 6.777 |

**All three rounds retained.** No sample is discarded or filled using older runners.

| Engine / round | Post-I/O to send Mean / P99 ms |
|---|---:|
| H_W1 / 1 | 7.742 / 25.359 |
| H_W1 / 2 | 7.443 / 26.947 |
| H_W1 / 3 | 7.191 / 25.452 |
| J_W1 / 1 | 1.178 / 7.940 |
| J_W1 / 2 | 0.842 / 5.826 |
| J_W1 / 3 | 1.679 / 25.571 |

#### Deeper ACK return: separate supplemental diagnosis

[Actions 42448485428](https://github.com/smartscity/HyperRaft/actions/runs/42448485428) · af8b7ed6ba31129e8ad7734a0d2f8e27511f4155

A separate six-case run on another hosted runner, 12288 requests. Production algorithms match; ACK arrival/admission/handling probes are added. These values neither subtract from nor pool with the earlier cohort. H/J remain matched within this run at W1.

An ACK reaches leader delivery, passes admission, enters the inbox, then is consumed/decoded by the owner to update progress. Send capacity is released as this chain advances. The same RPC identity links every boundary; post-arrival queueing is not network time.

**How JRaft differs.** Its RPC response callback enters replicator handling, acquires its lock, checks sequence and advances progress. HyperRaft first queues the ACK for a later owner step. JRaft still has RPC scheduling, locking and ordering waits; equivalent ACK ingress timing is UNKNOWN here, not zero. See [source review](source-comparison.md).

**Start with the complete post-I/O account.**

| Observed position | Mean / P99 ms |
|---|---:|
| Earlier ACK queued for owner handling | 0.958 / 7.031 |
| Earlier ACK before leader delivery | 0.944 / 6.218 |
| Send-loop checks and progress, including probes | 0.513 / 2.887 |
| Earlier batch persisting on follower | 0.509 / 4.555 |
| Read, prepare and publish messages, including probes | 0.444 / 3.296 |
| Other owner work and inter-step waits; detailed below | 0.344 / 3.362 |
| Commit checking and dispatch, including probes | 0.327 / 3.603 |
| Earlier outbound, follower queue and completion | 0.315 / 4.716 |
| Earlier ACK decoding and progress update | 0.137 / 1.863 |
| ACK-to-window observation gap | 0.085 / 1.719 |
| Earlier ACK admission and enqueue | 0.080 / 1.834 |

![ACK summary](ack-summary.en.svg)

**Established dependency.** With W1, an unacknowledged earlier batch holds the send slot. ACK arrival alone does not release it: the owner must consume the queued ACK. Of 0.958 ms in the queue, about 0.899 ms overlaps other owner work and only 0.060 ms is outside the owner step. Components include storage completion collection 0.200 ms, commit checking/dispatch 0.168 ms, new admission 0.144 ms and send-loop checks 0.115 ms. This is observed local queueing.

**Remaining internal attribution.** The 0.944 ms before delivery still combines transport, polling and decoding. Method wall time includes preemption, GC and instrumentation; send-loop/window observations include these probes. Positions are located, but removable cost requires a probe-free control.

![ACK paths](ack-flow.en.svg)

HyperRaft values are intersections of the current wait window with the earlier ACK phases, not a full ACK round trip. Equivalent missing JRaft boundaries are UNKNOWN.

**What waits after local I/O?** Retain every request; sending before local completion contributes zero, rather than being removed.

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|
| Accepted→first send | 10.730 / 38.523 | 2.090 / 8.195 |
| After local I/O→first send | 4.657 / 16.245 | 0.933 / 5.376 |

6144 requests per engine; sent before local completion: HyperRaft 194, JRaft 2341. No disk-then-send assumption.

**Exhaustive HyperRaft partition.** Means below must sum to its post-I/O window. Count an earlier blocked flight first, then classify remaining time by actual owner activity. Each instant is counted once; P99s are not additive. The partition follows the actual first-send peer; independent observations below show whether the alternative peer also lacked capacity.

| Observed wait/work | Mean / P99 ms | Share |
|---|---:|---:|
| Earlier ACK: before leader delivery | 0.944 / 6.218 | 20.26% |
| Checks and progress inside the send loop | 0.513 / 2.887 | 11.02% |
| Checking and dispatching commits | 0.327 / 3.603 | 7.02% |
| Encoding and publishing the current message | 0.238 / 3.103 | 5.12% |
| Earlier flight: other follower storage work | 0.227 / 1.853 | 4.88% |
| Processing queued replication acknowledgements | 0.209 / 3.050 | 4.50% |
| ACK queued: owner collecting storage results | 0.200 / 2.382 | 4.30% |
| Preparing the current log batch | 0.191 / 1.583 | 4.11% |
| Earlier flight: before follower handler | 0.190 / 3.662 | 4.08% |
| ACK queued: owner checking/dispatching commit | 0.168 / 2.519 | 3.61% |
| ACK queued: owner admitting new writes | 0.144 / 2.502 | 3.08% |
| Owner decoding/checking/accepting ACK | 0.137 / 1.863 | 2.93% |
| ACK queued: other owner work or in-call pauses | 0.136 / 2.695 | 2.93% |
| Earlier flight: follower metadata force | 0.128 / 1.600 | 2.75% |
| ACK queued: owner advancing the send loop | 0.115 / 3.825 | 2.47% |
| Earlier flight: follower data force | 0.088 / 1.256 | 1.88% |
| ACK to window-observation transition | 0.085 / 1.719 | 1.83% |
| ACK queued: owner processing other ACKs | 0.075 / 1.294 | 1.61% |
| ACK delivered: before inbox admission | 0.068 / 1.793 | 1.46% |
| Earlier flight: follower directory force | 0.066 / 1.029 | 1.42% |
| Earlier flight: durable to ACK publication | 0.066 / 0.767 | 1.41% |
| ACK queued: outside the protocol-owner step | 0.060 / 1.138 | 1.28% |
| Earlier flight: follower storage queue | 0.059 / 1.397 | 1.27% |
| Admitting new writes | 0.042 / 1.139 | 0.91% |
| ACK queued: owner processing other ingress work | 0.038 / 0.925 | 0.82% |
| Other owner work and pauses within calls | 0.037 / 0.527 | 0.79% |
| Collecting storage completions and callbacks | 0.028 / 0.706 | 0.60% |
| Preparing another batch or checking for logs | 0.015 / 0.366 | 0.31% |
| Processing ingress messages or writes | 0.012 / 0.085 | 0.26% |
| ACK admission checks and enqueue | 0.012 / 0.043 | 0.25% |
| Not queued for sending, outside the protocol step | 0.009 / 0.265 | 0.20% |
| ACK queued: owner publishing replication messages | 0.009 / 0.314 | 0.20% |
| ACK queued: owner preparing replication logs | 0.009 / 0.265 | 0.18% |
| Send queued, outside the protocol step | 0.005 / 0.009 | 0.10% |
| ACK queued: waiting at owner-step entry | 0.003 / 0.019 | 0.05% |
| ACK queued: owner processing heartbeats | 0.002 / 0.064 | 0.04% |
| Waiting at protocol-step entry | 0.001 / 0.008 | 0.01% |
| Processing heartbeats | 0.001 / 0.000 | 0.01% |
| Encoding and publishing another message | 0.000 / 0.000 | 0.01% |

![Send wait](ack-wait.en.svg)

Time inside a method includes possible preemption, GC and probe overhead, not pure CPU. Outside-step time does not alone identify OS scheduling, sleeping or locks. The ACK-to-window-observation gap is separately labeled, not proven extra disk waiting. Window blocking and owner work can overlap; the main partition gives blocking priority rather than denying overlap.

| Independent overlaps (not additive to the partition) | Mean ms |
|---|---:|
| Window/deferred-ACK prevents sending | 3.028 |
| Neither peer has send capacity | 2.922 |
| Other peer has capacity (not full send eligibility) | 0.337 |
| Inside observed owner methods | 4.188 |
| Peer remains queued for sending | 1.581 |

**JRaft counterpart.** It has no identical protocol-owner loop; do not impose HyperRaft categories. Associate the actual first-send peer and preparation call.

| Component | Mean / P99 ms |
|---|---:|
| JRaft before that batch preparation | 0.722 / 4.790 |
| JRaft preparing the first-send batch | 0.211 / 2.018 |

**All three rounds retained.** No sample is discarded or filled using older runners.

| Engine / round | Post-I/O to send Mean / P99 ms |
|---|---:|
| H_W1 / 1 | 4.736 / 22.104 |
| H_W1 / 2 | 4.454 / 16.245 |
| H_W1 / 3 | 4.781 / 15.750 |
| J_W1 / 1 | 1.233 / 5.889 |
| J_W1 / 2 | 0.785 / 4.804 |
| J_W1 / 3 | 0.781 / 5.376 |

**Tried options and rejection limits.** Prior run 42376878427 changed accepted→send from 17.150 to 14.519 ms, but ACK→dispatch only from 4.204 to 4.104 ms. The latter wait remained. Current detail selects the next isolated change; ACK batching, window changes and unpersisted-prefix replication are NOT RUN here. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 10. Commit storage queue

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 2.537 / 14.114 | N/A | N/A |

HyperRaft commit commands wait in the ordered storage queue. JRaft has no equivalent independent commit-index task; N/A is not a missing zero. Coalescing must preserve dependent append ordering.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft ordinary commit has no equivalent standalone commit-index persistence task, hence N/A. It still persists logs and term/vote metadata.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** Prior run 42376878427 changed position 12 from 10.979 to 15.699 ms. Commit I/O was 2.655→2.667 ms; queueing rose 0.714→3.473 and completion collection 1.234→3.857 ms. That regression was not exclusively slower disk. Bounded collection and commit coalescing remain independently untested. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 11. Commit metadata persistence

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 2.570 / 8.659 | N/A | N/A |

HyperRaft persists committed progress; JRaft has no equivalent independent operation. No change here; coalescing requires recovery validation, not deletion.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft does not execute this independent commit-position synchronization. Reducing HyperRaft work requires preserving recovery and successful-completion contracts.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

**Tried options and rejection limits.** Prior run 42376878427 changed position 12 from 10.979 to 15.699 ms. Commit I/O was 2.655→2.667 ms; queueing rose 0.714→3.473 and completion collection 1.234→3.857 ms. That regression was not exclusively slower disk. Bounded collection and commit coalescing remain independently untested. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

### 12. Commit dispatch to business Apply

| HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap |
|---:|---:|---:|
| 18.070 / 120.755 | 15.362 / 71.516 | +2.708 ms / +17.63% |

Dispatch to current computation. HyperRaft includes 10/11, receipt collection and Apply scheduling; JRaft includes FSM queueing, reads and prior requests. Current computation is position 3. Isolate collection/scheduling changes.

**Evidence status.** Source confirms the path; the measured gap does not prove one method exclusively caused it.

**How JRaft handles the work.** JRaft queues committed progress into the FSM, coalesces notifications and applies logs in order; it still waits behind preceding requests. HyperRaft additionally includes commit storage and handoff, split below.

[Source evidence: pinned JRaft 1.4.1 and the unchanged production path](../2026-11-07-replication-breakdown/source-comparison.md); [current statistics and per-request decomposition](review-data.json).

| Position-12 internal mean | HyperRaft ms | JRaft ms |
|---|---:|---:|
| Commit queue | 2.537 | N/A |
| Commit metadata persistence | 2.570 | N/A |
| Publication/owner collection | 6.314 | N/A |
| After owner marker to current computation | 6.649 | N/A |

Within JRaft position 12, 6.085 ms overlaps preceding business computation/install; 9.276 ms remains scheduling/reads/iteration, internally unsplit. These additive categories are not two fixed sequential operations.

**Tried options and rejection limits.** Prior run 42376878427 changed position 12 from 10.979 to 15.699 ms. Commit I/O was 2.655→2.667 ms; queueing rose 0.714→3.473 and completion collection 1.234→3.857 ms. That regression was not exclusively slower disk. Bounded collection and commit coalescing remain independently untested. [Prior report and experiment scope](../2026-11-07-replication-breakdown/final-report.en.md). Historical values are not subtracted from this run as gains.

## Revisiting the original 5.865 ms

This re-correlates 6144 original requests from run 42376878427, not a new benchmark. It lacks ACK ingress and owner internals; do not backfill current shares into old data.

| Position within the original wait | Mean / P99 ms |
|---|---:|
| Earlier flight: ACK return and leader consumption | 2.952 / 14.312 |
| Remaining time not split by old probes | 1.641 / 9.912 |
| Earlier flight: other follower storage work | 0.427 / 4.393 |
| Earlier flight: follower metadata force | 0.225 / 2.663 |
| Earlier flight: before follower handler | 0.192 / 3.467 |
| Earlier flight: follower data force | 0.155 / 2.141 |
| Earlier flight: durable to ACK publication | 0.118 / 2.276 |
| Earlier flight: follower directory force | 0.104 / 1.384 |
| Earlier flight: follower storage queue | 0.051 / 1.122 |

About 2.952 ms lies between prior ACK publication and leader acceptance; about 0.911 ms overlaps prior follower persistence. Another 1.641 ms was unsplit. This motivated the new ACK delivery and owner-work observations.

## Findings and next steps

Priorities below use the supplemental ACK cohort, separately from the main tables.

**First isolate processing of already-arrived ACKs.** They spend 0.958 ms in the local queue, with the occupying owner work identified above. Independently test bounded ACK draining and coalesced commit/replication checks, one quota at a time. Preserve term/conflict/control order and require shorter residence without regressions in positions 1/9/12 or probe-free E2E.

**Then isolate pre-delivery ACK time.** 0.944 ms occurs before leader delivery. Separate publication, receive polling and decoding before choosing receive scheduling; inbox draining does not remove this span.

**Persistence is a separate follow-up.** Prior follower persistence accounts for 0.509 ms of this window, split into data/metadata/directory force and other work. Measure actual force counts and bounded coalescing while preserving durable-before-ACK semantics.

**Limits of the JRaft attribution.** In the same supplemental run, post-I/O to first send is 4.657 ms for HyperRaft versus 0.933 ms for JRaft. Source confirms JRaft callback processing, but equivalent ACK ingress timing is absent; the entire 3.724 ms gap cannot be assigned to one segment. Proposed optimizations are NOT RUN. This delivery locates and validates waiting, not speedup.

[Preserved previous report](../2026-11-07-replication-breakdown/final-report.en.md) · [Design/measurement contract](../../../engineering/Normal-Write-Send-Path-Diagnostics-2026-11-08.md) · [Statistics](review-data.json)
