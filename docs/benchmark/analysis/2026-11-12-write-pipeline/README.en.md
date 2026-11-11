# Write pipeline: overview and step-by-step comparison

Report version: 2026-11-12; measured timestamps are retained in raw environment records.

The source revisions below are the measured inputs. A later report commit is not a rerun. Complete binary/dependency digests are in receipt.json; measurement timestamps and host provenance are in environment.json.

Sustained load and cold first writes are separate populations. Old/current HyperRaft and JRaft share the runner, harness and aligned settings. Hosted same-JVM three-replica results are not production capacity or an SLA. Both use embedded submission and await real business results; replication uses Aeron versus Bolt/TCP. This is a complete-implementation comparison, not a pure Raft-algorithm comparison.

Actions: https://github.com/smartscity/HyperRaft/actions/runs/43063882810

H before: `1764471abffad1e983a3ccec899b92bae6cafdc3`; H current / harness: `989cc7df15f33fdeb2849bd3c4efc75d587a6c3e`.

Measurement completed: 27 sustained cases and 12 cold writes, with independent validation passed. The last Actions step failed because the report script did not recognize structural JRaft N/A at positions 10/11. This report was repaired offline from the same raw data; timing was not rerun.

[Evidence / validation](evidence.md) · [Raw stage statistics](pooled-stages.json) · [Raw E2E statistics](pooled-fixed.json)

[Findings and optimization priorities](findings.en.md)

| Matched condition | Setting |
|---|---|
| Topology / business | 1 Group, 3 replicas, same JVM; ordinary account writes, actual Apply result |
| Replication window / batch cap | W1; 32 entries; 49,152 bytes/RPC |
| Durability | H: data + recovery metadata force, commit metadata before Apply; J: sync=true, syncMeta=true |
| Work / repetitions | 4,096 requests, 64 inflight, 512 warmup; 3 trials per variant/workload |
| History workload | 4,096 preloaded account operations |
| Diagnostics | 2,048 requests/trial, 512 warmup; 6,144 requests/variant |
| JRaft 1.4.1 | applyBatch=32; pipeline=true; disruptorBufferSize=4096 |

## Overview: end-to-end first

Fixed-work results without the Java agent, retaining ordinary resource observation. One repetition per row; percentiles are not averaged.

| Workload | Variant | Trial | TPS | E2E Mean ms | E2E P99 ms |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 1 | 2265.6 | 27.335 | 76.557 |
| fixed-default | H_AFTER | 1 | 2829.3 | 20.824 | 70.162 |
| fixed-default | JRAFT | 1 | 4983.8 | 11.989 | 29.776 |
| fixed-default | H_AFTER | 2 | 2832.6 | 21.054 | 60.507 |
| fixed-default | JRAFT | 2 | 5108.1 | 11.616 | 25.167 |
| fixed-default | H_BEFORE | 2 | 2216.0 | 27.906 | 92.135 |
| fixed-default | JRAFT | 3 | 4638.7 | 12.821 | 29.301 |
| fixed-default | H_BEFORE | 3 | 2326.5 | 26.626 | 62.826 |
| fixed-default | H_AFTER | 3 | 2995.1 | 20.215 | 64.605 |
| fixed-history | H_BEFORE | 1 | 2945.1 | 21.307 | 42.044 |
| fixed-history | H_AFTER | 1 | 4556.6 | 13.564 | 23.711 |
| fixed-history | JRAFT | 1 | 8008.7 | 7.286 | 14.090 |
| fixed-history | H_AFTER | 2 | 4666.0 | 13.108 | 23.652 |
| fixed-history | JRAFT | 2 | 7284.9 | 8.118 | 15.144 |
| fixed-history | H_BEFORE | 2 | 3556.9 | 17.556 | 27.458 |
| fixed-history | JRAFT | 3 | 8595.5 | 6.716 | 14.934 |
| fixed-history | H_BEFORE | 3 | 3246.2 | 19.203 | 48.665 |
| fixed-history | H_AFTER | 3 | 4621.4 | 13.190 | 22.008 |

After pooling individual requests across three repetitions:

| Workload | Variant | Total requests / time TPS | Mean ms | P99 ms | P99.9 ms |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 2268.5 | 27.289 | 76.278 | 94.646 |
| fixed-default | H_AFTER | 2883.6 | 20.697 | 64.635 | 87.148 |
| fixed-default | JRAFT | 4902.0 | 12.142 | 29.136 | 33.525 |
| fixed-history | H_BEFORE | 3230.2 | 19.355 | 39.594 | 56.931 |
| fixed-history | H_AFTER | 4614.2 | 13.287 | 23.385 | 26.246 |
| fixed-history | JRAFT | 7926.6 | 7.373 | 14.987 | 17.823 |

**fixed-default:** Current H versus old H: mean -6.592 ms / -24.16%, P99 -11.643 ms / -15.26%; versus J: mean +8.556 ms / +70.46%, P99 +35.499 ms / +121.84%. Negative means lower latency.

**fixed-history:** Current H versus old H: mean -6.068 ms / -31.35%, P99 -16.209 ms / -40.94%; versus J: mean +5.914 ms / +80.20%, P99 +8.397 ms / +56.03%. Negative means lower latency.


## Overview: core resource positions

![Side-by-side core positions](overview.en.svg)

The chart and detailed tables use diagnostic cohorts: 3 × 2048 requests per variant, with quantiles recomputed from individual requests. Probe overhead is included; these do not replace agent-free E2E. Position 2 = 9 + 12; 9 contains 8 and overlaps 6/7; 12 contains 10/11.

| Diagnostic E2E | Mean ms | P99 ms |
|---|---:|---:|
| H_BEFORE | 75.730 | 372.103 |
| H_AFTER | 64.686 | 283.516 |
| JRAFT | 31.558 | 107.281 |

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1 Queue / admission<br/>5.609 ms Mean / 34.968 ms P99"] --> H9["9 Send + durable quorum<br/>24.222 ms Mean / 58.355 ms P99"] --> H12["12 Commit persistence + State handoff<br/>10.999 ms Mean / 44.780 ms P99"] --> H3["3 Compute<br/>0.081 ms Mean / 1.188 ms P99"] --> H4["4 Install<br/>0.049 ms Mean / 0.863 ms P99"] --> H5["5 Result stripe / callback<br/>23.725 ms Mean / 163.274 ms P99"]
    H9 -. "includes" .-> H8["8 Network + follower disk + ACK<br/>12.483 ms Mean / 29.531 ms P99"]
    H9 -. "overlaps send" .-> H6["6 Storage queue<br/>2.626 ms Mean / 10.154 ms P99"] --> H7["7 Local log persistence<br/>2.857 ms Mean / 10.016 ms P99"]
    H12 -. "includes" .-> H10["10 Commit queue<br/>2.471 ms Mean / 14.188 ms P99"] --> H11["11 Metadata force<br/>0.963 ms Mean / 4.002 ms P99"]
  end
  subgraph J[JRaft]
    direction TB
    J1["1 Apply queue<br/>1.042 ms Mean / 5.814 ms P99"] --> J9["9 Memory replication + durable quorum<br/>14.424 ms Mean / 42.170 ms P99"] --> J12["12 FSM queue<br/>15.764 ms Mean / 78.047 ms P99"] --> J3["3 Compute<br/>0.106 ms Mean / 3.208 ms P99"] --> J4["4 Install<br/>0.084 ms Mean / 2.562 ms P99"] --> J5["5 Callback<br/>0.138 ms Mean / 3.747 ms P99"]
    J9 -. "includes" .-> J8["8 Network + follower disk + ACK<br/>11.477 ms Mean / 28.177 ms P99"]
    J9 -. "overlaps send" .-> J6["6 Storage queue<br/>0.907 ms Mean / 6.470 ms P99"] --> J7["7 Local log persistence<br/>1.533 ms Mean / 5.948 ms P99"]
  end
  H ~~~ J
```

[Flow SVG](flow.en.svg)

## Each position: gains, gaps and next steps

### 1. Submission / admission queue

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 5.620 / 40.988 | 5.609 / 34.968 | 1.042 / 5.814 | +4.567 ms / +438.15% | +29.155 ms / +501.48% | -0.010 ms / -0.18% |

Requests wait for the protocol owner to admit them and reserve indices. H now admits multiple batches; J ends this span earlier, at the log-manager entry. The entire gap is not queue delay. Correlate residence with owner execution next; bounded progress is implemented, but a larger budget is not proven better.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw stage statistics](pooled-stages.json) · `admission`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 2. Accepted to business Apply

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 42.559 / 123.956 | 35.221 / 97.850 | 30.188 / 103.626 | +5.033 ms / +16.67% | -5.775 ms / -5.57% | -7.338 ms / -17.24% |

This is the container for positions 9 and 12, not extra work. Follow their per-request partitions; do not add position 2 again. Improvements belong to pre-send work, ACK, commit persistence and State handoff.

**Cause status: confirmed timing containment.** This span covers 9 and 12; it is not additional execution cost.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/scripts/benchmark/normal_stage_analysis.py) · [raw stage statistics](pooled-stages.json) · `consensus_apply`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 3. Business computation

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 0.070 / 1.339 | 0.081 / 1.188 | 0.106 / 3.208 | -0.025 ms / -23.73% | -2.020 ms / -62.96% | +0.010 ms / +14.64% |

Both run the same account computation. Pipeline changes do not alter it. Thread context, caches, JIT and allocation may affect wall time; none is uniquely established by this span. Examine complete-call CPU/allocation without moving ordinary-write computation before commit.

**Cause status: UNKNOWN.** The business algorithm is shared; wall time alone does not distinguish caches, allocation, JIT or thread pauses.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw stage statistics](pooled-stages.json) · `compute`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 4. Immutable state installation

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 0.048 / 1.024 | 0.049 / 0.863 | 0.084 / 2.562 | -0.035 ms / -41.31% | -1.699 ms / -66.30% | +0.001 ms / +2.32% |

Install the computed in-memory state. Both use the same data model. Tail attribution requires same-thread pause evidence. Optimize repeated copying/allocation only after observing it; this change does not substitute a simpler workload.

**Cause status: UNKNOWN.** The business algorithm is shared; wall time alone does not distinguish caches, allocation, JIT or thread pauses.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw stage statistics](pooled-stages.json) · `install`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 5. Applied result to observed completion

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 27.433 / 192.234 | 23.725 / 163.274 | 0.138 / 3.747 | +23.587 ms / +17105.81% | +159.527 ms / +4257.28% | -3.708 ms / -13.52% |

Both return actual business results. H notifies a fixed result stripe after Apply, retires its receipt and dispatches completion; J completes a future from the FSM callback. H isolates callbacks from State but adds a handoff and receipt work. Polling, the global result lock and linear deadline removal are gone. Use 5.3/5.5/5.6 to distinguish queueing from cleanup; retain failure/deadline checks.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw stage statistics](pooled-stages.json) · `delivery`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 6. Storage setup / queue

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.921 / 12.939 | 2.626 / 10.154 | 0.907 / 6.470 | +1.719 ms / +189.50% | +3.685 ms / +56.95% | -0.295 ms / -10.09% |

Preparation and waiting between admission and I/O start. Both queue and batch disk work. H has an autonomous consumer, with idle startup deferred through bounded admission, but still waits behind earlier tasks. Compare physical batch sizes, queue depth and disk service; this is not exclusively executor overhead.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw stage statistics](pooled-stages.json) · `storage_queue`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 7. Leader synchronous log persistence

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 4.781 / 17.315 | 2.857 / 10.016 | 1.533 / 5.948 | +1.324 ms / +86.40% | +4.068 ms / +68.39% | -1.924 ms / -40.24% |

H forces log data and then recovery metadata; J uses synchronous RocksDB WriteBatch. H now reuses the active channel and appends metadata journal records, avoiding replacement/directory force on ordinary updates; checkpoints retain that work. The operation reduction is source-confirmed, its individual latency share is not. Compare force counts, batches and checkpoint tails next.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogMetadataJournal.java) · [raw stage statistics](pooled-stages.json) · `storage_io`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 8. First send to first successful ACK

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 14.601 / 36.479 | 12.483 / 29.531 | 11.477 / 28.177 | +1.007 ms / +8.77% | +1.354 ms / +4.81% | -2.118 ms / -14.50% |

This is not pure network RTT: it includes send, follower queue/persistence, ACK return and leader handling. Both require durable acknowledgements. Locate the largest child span rather than blaming the network icon. Storage changes also affect followers; separate their service from transport residuals.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/PeerReplicationProbe.java) · [raw stage statistics](pooled-stages.json) · `replication`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 9. Accepted to commit dispatch

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 29.747 / 62.989 | 24.222 / 58.355 | 14.424 / 42.170 | +9.798 ms / +67.92% | +16.185 ms / +38.38% | -5.525 ms / -18.57% |

Admission through send, ACK and commit dispatch. H now replicates accepted memory before local persistence; early ACKs free the send window but cannot bypass durable commit qualification. J also replicates memory logs. Inspect pre-send partitions and delay after both durability and ACK. The old explanation that H must persist before sending no longer applies.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw stage statistics](pooled-stages.json) · `commit_ready`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 10. Commit storage queue

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.194 / 11.225 | 2.471 / 14.188 | N/A | N/A | N/A | +0.277 ms / +12.61% |

H commit records wait in the ordered storage queue and cannot overtake dependent appends. J has no equivalent standalone commit-index task: N/A. Bounded coalescing is a candidate requiring recovery validation; this change retains the persistence contract.

**Cause status: confirmed structural difference.** H independently persists commit progress; J has no equivalent standalone stage, so a directly comparable subtraction is unavailable.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) · [raw stage statistics](pooled-stages.json) · `commit_queue`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 11. Commit metadata persistence

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.643 / 7.239 | 0.963 / 4.002 | N/A | N/A | N/A | -1.680 ms / -63.57% |

H forces committed progress before Apply; J has no separate equivalent. The journal removes ordinary replacement and directory force but retains synchronous publication. This extra work follows H recovery semantics; N/A is not missing zero, and disabling sync is not a valid optimization.

**Cause status: confirmed structural difference.** H independently persists commit progress; J has no equivalent standalone stage, so a directly comparable subtraction is unavailable.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw stage statistics](pooled-stages.json) · `commit_io`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

### 12. Commit dispatch to business Apply

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 12.812 / 71.766 | 10.999 / 44.780 | 15.764 / 78.047 | -4.765 ms / -30.23% | -33.267 ms / -42.62% | -1.814 ms / -14.15% |

H includes 10/11, owner collection, State notification and queueing; J includes FSM notification, log retrieval and preceding work. H now actively wakes State and collects a bounded completion prefix. This whole span is not disk time. Compare post-durability collection and State queueing; current-request computation remains position 3.

**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.

[Source owner](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw stage statistics](pooled-stages.json) · `apply_dispatch`

**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.

## Sustained children: position 1

These four sequential spans partition position 1 and exclude storage/replication after admission. Each row is a trial mean/P99; never add P99s. J lacks these H-specific boundaries; it is not zero.

| Variant | Trial | Child | Mean / P99 ms |
|---|---:|---|---:|
| H_BEFORE | 1 | 1.1 Driver to runtime entry · thread/memory | 0.313 / 3.773 |
| H_BEFORE | 1 | 1.2 Runtime entry to enqueue · memory/lock | 0.104 / 1.954 |
| H_BEFORE | 1 | 1.3 Enqueue to dequeue · thread wait/batching | 4.603 / 34.963 |
| H_BEFORE | 1 | 1.4 Dequeue to reservation · thread/memory | 0.789 / 6.708 |
| H_AFTER | 1 | 1.1 Driver to runtime entry · thread/memory | 0.295 / 3.821 |
| H_AFTER | 1 | 1.2 Runtime entry to enqueue · memory/lock | 0.088 / 1.770 |
| H_AFTER | 1 | 1.3 Enqueue to dequeue · thread wait/batching | 4.734 / 18.344 |
| H_AFTER | 1 | 1.4 Dequeue to reservation · thread/memory | 0.680 / 4.872 |
| H_AFTER | 2 | 1.1 Driver to runtime entry · thread/memory | 0.281 / 4.314 |
| H_AFTER | 2 | 1.2 Runtime entry to enqueue · memory/lock | 0.101 / 2.481 |
| H_AFTER | 2 | 1.3 Enqueue to dequeue · thread wait/batching | 5.011 / 41.584 |
| H_AFTER | 2 | 1.4 Dequeue to reservation · thread/memory | 0.557 / 4.794 |
| H_BEFORE | 2 | 1.1 Driver to runtime entry · thread/memory | 0.340 / 3.637 |
| H_BEFORE | 2 | 1.2 Runtime entry to enqueue · memory/lock | 0.102 / 1.877 |
| H_BEFORE | 2 | 1.3 Enqueue to dequeue · thread wait/batching | 4.057 / 24.989 |
| H_BEFORE | 2 | 1.4 Dequeue to reservation · thread/memory | 0.620 / 5.013 |
| H_BEFORE | 3 | 1.1 Driver to runtime entry · thread/memory | 0.385 / 4.011 |
| H_BEFORE | 3 | 1.2 Runtime entry to enqueue · memory/lock | 0.122 / 2.091 |
| H_BEFORE | 3 | 1.3 Enqueue to dequeue · thread wait/batching | 4.640 / 43.438 |
| H_BEFORE | 3 | 1.4 Dequeue to reservation · thread/memory | 0.783 / 8.774 |
| H_AFTER | 3 | 1.1 Driver to runtime entry · thread/memory | 0.430 / 6.347 |
| H_AFTER | 3 | 1.2 Runtime entry to enqueue · memory/lock | 0.113 / 2.147 |
| H_AFTER | 3 | 1.3 Enqueue to dequeue · thread wait/batching | 4.003 / 25.011 |
| H_AFTER | 3 | 1.4 Dequeue to reservation · thread/memory | 0.534 / 4.820 |

### 12: commit dispatch to business computation

H has four ordered partitions clipped to position 12; their means sum to its mean. These are not complete I/O/callback service times. Running State work may observe published durable progress before the protocol owner collects completion, so the last partitions may be zero. J lacks this commit-disk chain; its preceding-business/residual partition follows below.

| Variant | Trial | Child | Mean / P99 ms |
|---|---:|---|---:|
| H_BEFORE | 1 | 12.1 Wait to start commit write · storage queue | 2.399 / 12.107 |
| H_BEFORE | 1 | 12.2 Wait for commit durability · disk | 3.067 / 9.649 |
| H_BEFORE | 1 | 12.3 Durable to owner confirmation · thread | 2.823 / 21.922 |
| H_BEFORE | 1 | 12.4 Confirmed to State computation · thread | 4.775 / 77.044 |
| H_AFTER | 1 | 12.1 Wait to start commit write · storage queue | 2.903 / 14.188 |
| H_AFTER | 1 | 12.2 Wait for commit durability · disk | 1.058 / 4.002 |
| H_AFTER | 1 | 12.3 Durable to owner confirmation · thread | 3.877 / 14.615 |
| H_AFTER | 1 | 12.4 Confirmed to State computation · thread | 4.270 / 22.870 |
| H_AFTER | 2 | 12.1 Wait to start commit write · storage queue | 2.158 / 16.916 |
| H_AFTER | 2 | 12.2 Wait for commit durability · disk | 0.888 / 5.038 |
| H_AFTER | 2 | 12.3 Durable to owner confirmation · thread | 3.110 / 16.271 |
| H_AFTER | 2 | 12.4 Confirmed to State computation · thread | 4.245 / 40.496 |
| H_BEFORE | 2 | 12.1 Wait to start commit write · storage queue | 2.543 / 10.855 |
| H_BEFORE | 2 | 12.2 Wait for commit durability · disk | 2.586 / 6.872 |
| H_BEFORE | 2 | 12.3 Durable to owner confirmation · thread | 3.597 / 25.287 |
| H_BEFORE | 2 | 12.4 Confirmed to State computation · thread | 4.856 / 49.396 |
| H_BEFORE | 3 | 12.1 Wait to start commit write · storage queue | 1.640 / 6.358 |
| H_BEFORE | 3 | 12.2 Wait for commit durability · disk | 2.276 / 6.380 |
| H_BEFORE | 3 | 12.3 Durable to owner confirmation · thread | 3.482 / 20.898 |
| H_BEFORE | 3 | 12.4 Confirmed to State computation · thread | 4.393 / 45.961 |
| H_AFTER | 3 | 12.1 Wait to start commit write · storage queue | 2.351 / 11.033 |
| H_AFTER | 3 | 12.2 Wait for commit durability · disk | 0.943 / 3.480 |
| H_AFTER | 3 | 12.3 Durable to owner confirmation · thread | 3.177 / 17.777 |
| H_AFTER | 3 | 12.4 Confirmed to State computation · thread | 4.016 / 21.831 |

## Sustained children: positions 8, 9 and 12

All-follower entries form a separate cohort and cannot be added to the first-ACK path. JRaft lacks the first-ACK peer entry correlation: detailed cells are UNKNOWN, not replaced with all-follower averages. Previous-business overlap in 12 is a partition, not exclusive causation.

| Child | H before Mean ms | H current Mean ms | J Mean ms | H − J |
|---|---:|---:|---:|---:|
| 9A Admission to first send | 12.874 | 9.181 | 2.880 | +6.301 ms / +218.82% |
| 9B First send to ACK (position 8) | 14.601 | 12.483 | 11.477 | +1.007 ms / +8.77% |
| 9C ACK to commit dispatch | 2.272 | 2.558 | 0.068 | +2.489 ms / +3655.67% |
| 8 Follower entry to I/O (all follower entries) | 0.675 | 0.708 | 1.175 | -0.466 ms / -39.70% |
| 8 Follower persistence (all follower entries) | 5.413 | 3.455 | 1.982 | +1.473 ms / +74.35% |
| 8.1 Send to follower handler | 3.335 | 2.959 | UNKNOWN | N/A |
| 8.2 First-ACK follower queue | 0.623 | 0.613 | UNKNOWN | N/A |
| 8.3 First-ACK follower persistence | 4.955 | 3.194 | UNKNOWN | N/A |
| 8.4 Follower durable to ACK | 0.344 | 0.312 | UNKNOWN | N/A |
| 8.5 ACK return and leader handling | 5.345 | 5.405 | UNKNOWN | N/A |
| 8.3.1 First-ACK follower data force | 1.230 | 1.205 | UNKNOWN | N/A |
| 8.3.2 First-ACK follower metadata force | 1.073 | 0.743 | UNKNOWN | N/A |
| 8.3.3 First-ACK follower directory force | 0.463 | 0.000 | UNKNOWN | N/A |
| 8.3.4 Remaining follower persistence work | 2.189 | 1.246 | UNKNOWN | N/A |
| 12 Overlap with preceding business | 1.894 | 1.756 | 6.230 | -4.474 ms / -71.81% |
| 12 Remaining persistence and scheduling | 10.919 | 9.243 | 9.534 | -0.291 ms / -3.05% |

H_BEFORE: 0 / 6144 first ACKs followed a retry of the same RPC, without per-attempt identity. Full-cohort position-8 child means are UNKNOWN where coverage is incomplete. Parent spans and every request remain. Known-subset statistics and IDs remain in JSON, never substituted for full means. The separate all-follower cohort uses first observed handling/storage per entry and excludes additional retry operations.
H_AFTER: 0 / 6144 first ACKs followed a retry of the same RPC, without per-attempt identity. Full-cohort position-8 child means are UNKNOWN where coverage is incomplete. Parent spans and every request remain. Known-subset statistics and IDs remain in JSON, never substituted for full means. The separate all-follower cohort uses first observed handling/storage per entry and excludes additional retry operations.

### 9A: actual early sending and remaining post-durability waits

Sent-before-durable-marker counts compare H DURABLE and J IO-end observations. Markers follow persistence publication, so these counts do not all establish physical pre-force sends; old H can also race publication against its marker. Accepted-memory replication is separately source/native-gate qualified and cannot bypass commit durability. Below, only the nonnegative remaining marker-to-first-send span is partitioned; early sends contribute zero and all requests remain.

| Variant | Sent before durable marker / requests | Marker-to-send Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 377 / 6144 | 5.551 / 21.061 |
| H_AFTER | 1038 / 6144 | 4.358 / 18.755 |
| JRAFT | 2823 / 6144 | 1.190 / 12.706 |

Definitions and counts are in [deep statistics](pipeline-deep-summary.json). Window blocking and owner activity can overlap. This uses declared-priority accounting, not unique causal attribution. J has no H-style owner loop, so not every row has an equivalent.

| Variant | Observed partition | Mean ms | P99 ms |
|---|---|---:|---:|
| H_BEFORE | PREVIOUS_ACK_BEFORE_RECEIVE (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.289 | 8.275 |
| H_BEFORE | PUMP_OTHER (`PUMP_OTHER`) | 0.604 | 4.166 |
| H_BEFORE | PREVIOUS_FOLLOWER_IO_OTHER (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.345 | 3.535 |
| H_BEFORE | COMMIT_CHECK (`COMMIT_CHECK`) | 0.301 | 2.754 |
| H_BEFORE | CURRENT_PUBLICATION (`CURRENT_PUBLICATION`) | 0.272 | 2.155 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.250 | 2.165 |
| H_BEFORE | PREVIOUS_FOLLOWER_FORCE_METADATA (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.234 | 2.876 |
| H_BEFORE | CURRENT_PREPARATION (`CURRENT_PREPARATION`) | 0.234 | 1.648 |
| H_BEFORE | PREVIOUS_OUTBOUND (`PREVIOUS_OUTBOUND`) | 0.208 | 4.244 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.196 | 2.549 |
| H_BEFORE | PREVIOUS_ACK_PROCESSING (`PREVIOUS_ACK_PROCESSING`) | 0.189 | 2.889 |
| H_BEFORE | PREVIOUS_FOLLOWER_FORCE_DATA (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.150 | 1.754 |
| H_BEFORE | INBOX_ACK (`INBOX_ACK`) | 0.140 | 1.728 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.135 | 2.234 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.117 | 2.667 |
| H_BEFORE | PREVIOUS_FOLLOWER_FORCE_DIRECTORY (`PREVIOUS_FOLLOWER_FORCE_DIRECTORY`) | 0.112 | 1.284 |
| H_BEFORE | WINDOW_TRANSITION (`WINDOW_TRANSITION`) | 0.103 | 1.628 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.100 | 2.946 |
| H_BEFORE | PREVIOUS_ACK_ADMISSION_WAIT (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.099 | 2.304 |
| H_BEFORE | PREVIOUS_FOLLOWER_COMPLETION (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.078 | 1.037 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.074 | 1.481 |
| H_BEFORE | INBOX_APPEND (`INBOX_APPEND`) | 0.070 | 2.641 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.054 | 1.459 |
| H_BEFORE | PREVIOUS_FOLLOWER_QUEUE (`PREVIOUS_FOLLOWER_QUEUE`) | 0.046 | 0.984 |
| H_BEFORE | OWNER_OTHER (`OWNER_OTHER`) | 0.033 | 0.576 |
| H_BEFORE | STORAGE_COMPLETION (`STORAGE_COMPLETION`) | 0.031 | 1.029 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.017 | 0.613 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.012 | 0.325 |
| H_BEFORE | PREVIOUS_ACK_ADMISSION_WORK (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.011 | 0.062 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.010 | 0.210 |
| H_BEFORE | OUTSIDE_OWNER_NOT_QUEUED (`OUTSIDE_OWNER_NOT_QUEUED`) | 0.009 | 0.161 |
| H_BEFORE | INBOX_BATCH (`INBOX_BATCH`) | 0.008 | 0.106 |
| H_BEFORE | OTHER_PREPARATION (`OTHER_PREPARATION`) | 0.007 | 0.254 |
| H_BEFORE | OUTSIDE_OWNER_QUEUED (`OUTSIDE_OWNER_QUEUED`) | 0.004 | 0.029 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.002 | 0.095 |
| H_BEFORE | PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.002 | 0.013 |
| H_BEFORE | OTHER_PUBLICATION (`OTHER_PUBLICATION`) | 0.002 | 0.000 |
| H_BEFORE | OWNER_ENTRY (`OWNER_ENTRY`) | 0.001 | 0.014 |
| H_BEFORE | HEARTBEAT (`HEARTBEAT`) | 0.001 | 0.000 |
| H_AFTER | PREVIOUS_ACK_BEFORE_RECEIVE (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.055 | 6.356 |
| H_AFTER | PUMP_OTHER (`PUMP_OTHER`) | 0.522 | 3.246 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.242 | 2.875 |
| H_AFTER | CURRENT_PUBLICATION (`CURRENT_PUBLICATION`) | 0.234 | 2.316 |
| H_AFTER | COMMIT_CHECK (`COMMIT_CHECK`) | 0.226 | 2.707 |
| H_AFTER | CURRENT_PREPARATION (`CURRENT_PREPARATION`) | 0.214 | 1.688 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.213 | 2.530 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.179 | 3.629 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.174 | 2.364 |
| H_AFTER | PREVIOUS_FOLLOWER_FORCE_METADATA (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.133 | 3.066 |
| H_AFTER | PREVIOUS_ACK_PROCESSING (`PREVIOUS_ACK_PROCESSING`) | 0.124 | 1.552 |
| H_AFTER | PREVIOUS_FOLLOWER_IO_OTHER (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.120 | 2.170 |
| H_AFTER | PREVIOUS_OUTBOUND (`PREVIOUS_OUTBOUND`) | 0.117 | 2.867 |
| H_AFTER | PREVIOUS_FOLLOWER_FORCE_DATA (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.113 | 1.710 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.107 | 2.482 |
| H_AFTER | INBOX_ACK (`INBOX_ACK`) | 0.103 | 1.369 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.067 | 1.609 |
| H_AFTER | WINDOW_TRANSITION (`WINDOW_TRANSITION`) | 0.066 | 0.845 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.064 | 1.528 |
| H_AFTER | PREVIOUS_ACK_ADMISSION_WAIT (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.062 | 1.554 |
| H_AFTER | PREVIOUS_FOLLOWER_COMPLETION (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.059 | 1.024 |
| H_AFTER | OTHER_PREPARATION (`OTHER_PREPARATION`) | 0.042 | 1.261 |
| H_AFTER | PREVIOUS_FOLLOWER_QUEUE (`PREVIOUS_FOLLOWER_QUEUE`) | 0.028 | 0.559 |
| H_AFTER | OWNER_OTHER (`OWNER_OTHER`) | 0.026 | 0.666 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.018 | 0.465 |
| H_AFTER | INBOX_BATCH (`INBOX_BATCH`) | 0.014 | 0.260 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.011 | 0.023 |
| H_AFTER | PREVIOUS_ACK_ADMISSION_WORK (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 | 0.048 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 | 0.093 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 | 0.073 |
| H_AFTER | INBOX_APPEND (`INBOX_APPEND`) | 0.003 | 0.000 |
| H_AFTER | STORAGE_COMPLETION (`STORAGE_COMPLETION`) | 0.002 | 0.000 |
| H_AFTER | PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 | 0.019 |
| H_AFTER | OTHER_PUBLICATION (`OTHER_PUBLICATION`) | 0.000 | 0.000 |
| H_AFTER | HEARTBEAT (`HEARTBEAT`) | 0.000 | 0.000 |
| H_AFTER | OUTSIDE_OWNER_QUEUED (`OUTSIDE_OWNER_QUEUED`) | 0.000 | 0.000 |
| H_AFTER | OWNER_ENTRY (`OWNER_ENTRY`) | 0.000 | 0.000 |
| JRAFT | J_BEFORE_PREPARATION (`J_BEFORE_PREPARATION`) | 0.873 | 11.484 |
| JRAFT | J_SEND_PREPARATION (`J_SEND_PREPARATION`) | 0.317 | 3.113 |

## Change and experiment ledger

H_BEFORE→H_AFTER combines accepted-memory replication, bounded protocol progress, retained storage handles and metadata journaling, State notification and result stripes. Deltas establish only the combined effect. Individual gains, interactions and rollback costs remain UNKNOWN.

| Option | Status here | Decision scope |
|---|---|---|
| Combined pipeline | Measured above | This window, batch and workload; no component attribution |
| Isolated wakeup, lock narrowing and old commit scheduling | NOT_RUN here; historical reports retained | Old architecture findings do not qualify the new implementation |
| Larger windows/batches or weaker durability | NOT_RUN | First two need isolated matched runs; weaker durability is outside this task |

[Historical owner progress](../2026-11-05-owner-progress/final-report.en.md) · [Historical autonomous storage](../2026-11-07-autonomous-storage/final-report.en.md) · [Historical first-write detail](../2026-11-08-delivery-detail/README.en.md)

Accept a follow-up only if it reduces the targeted exclusive wait and agent-free E2E, while checking P99, low-load behavior and cross-Group fairness. Moving a wait to another stage is not removing it. Preserve term, durable quorum, commit-record and Apply success requirements.

## Cold first write and exclusive child steps

Three fresh-JVM first writes per engine/profile. No preceding business write; startup still includes election and NO_OP. P99/TPS are N/A. Exclusive children add only within their parent. Method self time includes unobserved callees and pauses, not CPU-instruction atomic time.

H 1.1–1.4 follow the four admission spans above. 5.1=installation to Apply marker; 5.2=Apply to result publication; 5.3=publication to result-worker consumption; 5.4=consumption to response decision; 5.5=decision to delivery start, including receipt retirement; 5.6=delivery to caller observation. These partition 5 and exclude later work. 9.1/9.2/9.3 map to 9A/9B/9C; see 8.1–8.5 above. 10.1/11.1/12.3/12.4 partition 12. Parallel follower storage views 8.F1/F2 must not be added to 8. J 1.1/1.2 are its apply call and subsequent admission wait; J 5.1/8.1/12.1 cover their whole parents and are not equivalent to H children with those numbers.

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 47.981 |
| probe-free | JRAFT | 1 | 18.135 |
| probe-free | JRAFT | 2 | 14.698 |
| probe-free | HYPERRAFT | 2 | 44.521 |
| probe-free | HYPERRAFT | 3 | 52.312 |
| probe-free | JRAFT | 3 | 12.949 |
| diagnostic | HYPERRAFT | 1 | 80.288 |
| diagnostic | JRAFT | 1 | 38.675 |
| diagnostic | JRAFT | 2 | 34.829 |
| diagnostic | HYPERRAFT | 2 | 88.869 |
| diagnostic | HYPERRAFT | 3 | 111.149 |
| diagnostic | JRAFT | 3 | 34.722 |

### HYPERRAFT · diagnostic first-write trial 1

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 26.927 | `io.hyperraft.server.write.GroupWrites.accept` 19.921; `io.hyperraft.server.write.GroupWrites.receipt` 3.076; `UNOBSERVED` 1.729; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.761; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.442; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.393; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.178; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.125; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.112; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.093; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.047; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 | 0.265 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.244; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.021 |
| 1.3 | 2.192 | `UNOBSERVED` 2.192 |
| 1.4 | 3.401 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.738; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.099; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.496; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.025; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010 |
| 3.1 | 0.929 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.566; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.331; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 | 4.306 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.746; `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.167; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.043; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.303; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.015 |
| 5.1 | 3.633 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.541; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.971; `io.hyperraft.runtime.state.WriteApplication.applied` 0.033; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.032; `UNOBSERVED` 0.020; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 | 0.548 | `UNOBSERVED` 0.548 |
| 5.3 | 0.367 | `UNOBSERVED` 0.367 |
| 5.4 | 0.064 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.053; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.004; `io.hyperraft.server.write.WriteNotice.consumed` 0.003 |
| 5.5 | 4.001 | `io.hyperraft.server.write.WriteResultStripe.drain` 1.819; `io.hyperraft.server.write.WriteReceipt.delivery` 0.723; `io.hyperraft.server.write.WriteReceipt.outcome` 0.380; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.304; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.211; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.183; `io.hyperraft.server.write.PendingWrites.drain` 0.159; `io.hyperraft.server.write.PendingWrites.finish` 0.139; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.019; `io.hyperraft.server.write.WriteDeadlines.remove` 0.017; `io.hyperraft.server.write.WriteReceipt.close` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.012; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.server.write.WriteNotice.close` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 | 4.226 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 1.398; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.363; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.957; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.397; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.022; `io.hyperraft.observability.metric.ClientObservation.completed` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 17.105 | `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.043; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.283; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 1.812; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.561; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 1.560; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.087; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.944; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.534; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.419; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.417; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.163; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.133; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.072; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 7.1 | 2.268 | `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 1.075; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.890; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.090; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.FileLogStorage.append` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 13.953 | `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.043; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.273; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 1.812; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.561; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.944; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.534; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.419; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.163; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.095; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.064; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006 |
| 9.2 | 7.372 | `UNOBSERVED` 7.372 |
| 9.3 | 1.530 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 1.058; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.190; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.159; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.065; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.034; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 | 3.321 | `UNOBSERVED` 3.321 |
| 8.2 | 0.236 | `UNOBSERVED` 0.236 |
| 8.3 | 1.979 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.607; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.098; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.080; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.123 | `UNOBSERVED` 0.123 |
| 8.5 | 1.713 | `UNOBSERVED` 1.713 |
| 10.1 | 0.424 | `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.190; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.162; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.011; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.006; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.000 |
| 11.1 | 0.812 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.419; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.307; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 | 1.106 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.859; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.166; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.030; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.003; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 | 4.234 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.181; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 1.281; `UNOBSERVED` 0.748; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 1.394 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.941; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.170; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.088; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 | 1.979 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.607; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.098; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.080; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 25.776 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.151 |
| 5.5 | `UNOBSERVED` | 2.698 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.196 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.341 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.020 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.734 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 4.226 |

### JRAFT · diagnostic first-write trial 1

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 4.412 | `UNOBSERVED` 1.299; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.162; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.942; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.580; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.256; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.092; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.054; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.018; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 | 0.000 |  |
| 3.1 | 0.714 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.624; `io.hyperraft.benchmark.account.AccountComputation.result` 0.035; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.028; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.027 |
| 4.1 | 5.554 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.907; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.964; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.591; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.035; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016 |
| 5.1 | 6.843 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.168; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.418; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.848; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.641; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.363; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.332; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.327; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.251; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.242; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.150; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.066; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.020; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.017 |
| 6.1 | 5.357 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.291; `UNOBSERVED` 1.922; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.124; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.012; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 3.048 | `org.rocksdb.RocksDB.write` 2.854; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.050; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.023; `UNOBSERVED` 0.011 |
| 9.1 | 7.175 | `UNOBSERVED` 3.741; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.291; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.124; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.012; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 10.379 | `UNOBSERVED` 10.379 |
| 9.3 | 0.220 | `UNOBSERVED` 0.220 |
| 8.1 | 10.379 | `UNOBSERVED` 10.379 |
| 12.1 | 3.378 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.621; `io.hyperraft.benchmark.account.AccountCodec.decode` 1.617; `UNOBSERVED` 0.083; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 1.319 | `org.rocksdb.RocksDB.write` 1.151; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.058; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.023; `UNOBSERVED` 0.014 |
| 8.F2 | 2.235 | `org.rocksdb.RocksDB.write` 2.095; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.039; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.038; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.032; `UNOBSERVED` 0.020; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.011 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.412 |

### JRAFT · diagnostic first-write trial 2

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 6.108 | `io.hyperraft.benchmark.JraftAccountReplica.append` 1.888; `UNOBSERVED` 1.607; `com.alipay.sofa.jraft.core.NodeImpl.apply` 1.227; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.598; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.323; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.285; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.120; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.049; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.012 |
| 1.2 | 0.000 |  |
| 3.1 | 0.893 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.830; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountComputation.result` 0.014 |
| 4.1 | 2.965 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.921; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.448; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.338; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.209; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013 |
| 5.1 | 4.550 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 2.232; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.759; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.365; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.305; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.280; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.251; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.234; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.026; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.025; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.021; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.016; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.015 |
| 6.1 | 4.403 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.581; `UNOBSERVED` 1.676; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.130; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 1.309 | `org.rocksdb.RocksDB.write` 1.121; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.072; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.049; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.036; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `UNOBSERVED` 0.010 |
| 9.1 | 7.563 | `UNOBSERVED` 4.837; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.581; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.130; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 10.409 | `UNOBSERVED` 10.409 |
| 9.3 | 0.065 | `UNOBSERVED` 0.065 |
| 8.1 | 10.409 | `UNOBSERVED` 10.409 |
| 12.1 | 2.276 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.510; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.644; `UNOBSERVED` 0.070; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.030; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 | 1.924 | `org.rocksdb.RocksDB.write` 1.783; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.056; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.009 |
| 8.F2 | 2.345 | `org.rocksdb.RocksDB.write` 2.227; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.020; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.007 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 6.108 |

### HYPERRAFT · diagnostic first-write trial 2

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 44.008 | `io.hyperraft.server.write.GroupWrites.accept` 32.782; `io.hyperraft.server.write.GroupWrites.receipt` 4.841; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.651; `UNOBSERVED` 1.553; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 1.208; `io.hyperraft.server.write.WriteCompletionTracker.submit` 1.096; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.348; `io.hyperraft.server.write.WriteResultStripe.accept` 0.215; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.206; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.032; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.021; `io.hyperraft.server.write.PendingWrites.admit` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.005 |
| 1.2 | 0.620 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.596; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.024 |
| 1.3 | 1.871 | `UNOBSERVED` 1.871 |
| 1.4 | 0.640 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.300; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.209; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.074; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.022; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.017; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.009 |
| 3.1 | 2.458 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.405; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013 |
| 4.1 | 1.936 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.959; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.602; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.339; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.012; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 | 2.472 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.780; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.445; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.150; `io.hyperraft.runtime.state.WriteApplication.applied` 0.030; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.027; `UNOBSERVED` 0.025; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.011; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 | 0.107 | `UNOBSERVED` 0.107 |
| 5.3 | 0.175 | `UNOBSERVED` 0.175 |
| 5.4 | 0.049 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.040; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 | 5.061 | `io.hyperraft.server.write.WriteReceipt.outcome` 4.488; `io.hyperraft.server.write.WriteReceipt.delivery` 0.284; `io.hyperraft.server.write.PendingWrites.finish` 0.129; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.036; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.PendingWrites.drain` 0.013; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 | 0.882 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.313; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.205; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.188; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.051; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.039; `io.hyperraft.observability.metric.ClientObservation.completed` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 21.281 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 7.732; `io.hyperraft.runtime.replica.ReplicaAgent.step` 3.340; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 2.957; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 2.864; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.342; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.048; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.352; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.232; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.101; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.060; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002 |
| 7.1 | 2.116 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.798; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.082; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.059; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.044; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.append` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.021; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 14.556 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 7.732; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 2.864; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.342; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.088; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.048; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.232; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.066; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.062; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006 |
| 9.2 | 7.680 | `UNOBSERVED` 7.680 |
| 9.3 | 2.670 | `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.784; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.446; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.104; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.055; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.044; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.037; `io.hyperraft.runtime.replica.AcceptedLeaderLog.durable` 0.030; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.019; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.017; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.013; `io.hyperraft.server.write.WriteNotice.signal` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.004; `UNOBSERVED` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 8.1 | 1.713 | `UNOBSERVED` 1.713 |
| 8.2 | 0.313 | `UNOBSERVED` 0.313 |
| 8.3 | 0.884 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.075; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.070; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.062; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.152 | `UNOBSERVED` 0.152 |
| 8.5 | 4.617 | `UNOBSERVED` 4.617 |
| 10.1 | 0.766 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.338; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.070; `UNOBSERVED` 0.059; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.045; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.044; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.033; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.030; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.017; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.010; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.010; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.007; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.002 |
| 11.1 | 0.423 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.311; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 | 1.164 | `UNOBSERVED` 1.121; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.023; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.002 |
| 12.4 | 1.331 | `UNOBSERVED` 0.664; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.627; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.019; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 0.884 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.075; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.070; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.062; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 | 1.330 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.924; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.123; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.095; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.019; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 42.467 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.541 |
| 5.5 | `UNOBSERVED` | 4.630 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.034 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.072 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.022 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.291 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 0.882 |

### HYPERRAFT · diagnostic first-write trial 3

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 45.878 | `io.hyperraft.server.write.GroupWrites.accept` 32.271; `io.hyperraft.server.write.GroupWrites.receipt` 6.533; `UNOBSERVED` 3.721; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.926; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.739; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.563; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.367; `io.hyperraft.server.write.PendingWrites.admit` 0.295; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.287; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.055; `io.hyperraft.server.write.WriteResultStripe.accept` 0.044; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.033; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.030; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 | 0.155 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.137; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.018 |
| 1.3 | 0.984 | `UNOBSERVED` 0.984 |
| 1.4 | 0.608 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.297; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.184; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.065; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.023; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.011; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 | 2.810 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.750; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.026; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 | 6.992 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 3.897; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.226; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.828; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.006; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.005 |
| 5.1 | 1.095 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.770; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.212; `io.hyperraft.runtime.state.WriteApplication.applied` 0.035; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.025; `UNOBSERVED` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 | 0.597 | `UNOBSERVED` 0.597 |
| 5.3 | 0.326 | `UNOBSERVED` 0.326 |
| 5.4 | 0.203 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.192; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 | 1.897 | `io.hyperraft.server.write.PendingWrites.finish` 0.550; `io.hyperraft.server.write.WriteReceipt.delivery` 0.494; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.312; `io.hyperraft.server.write.WriteReceipt.outcome` 0.261; `io.hyperraft.server.write.WriteReceipt.close` 0.152; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.024; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.023; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.server.write.PendingWrites.drain` 0.014; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.011; `io.hyperraft.server.write.WriteResultStripe.drain` 0.009; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.003 |
| 5.6 | 5.133 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.594; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.412; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.693; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.635; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.622; `io.hyperraft.observability.metric.ClientObservation.completed` 0.094; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.041; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.026; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 19.054 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.679; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.067; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.396; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.194; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.960; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.927; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.638; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 0.586; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.500; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.076; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.068; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 7.1 | 2.459 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.120; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.064; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.FileLogStorage.append` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 15.115 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.671; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.396; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.960; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.927; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 0.586; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.575; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.064; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005 |
| 9.2 | 8.345 | `UNOBSERVED` 8.345 |
| 9.3 | 1.013 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.405; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.395; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.134; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.053; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.013; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 | 1.292 | `UNOBSERVED` 1.292 |
| 8.2 | 0.346 | `UNOBSERVED` 0.346 |
| 8.3 | 1.967 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.480; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.124; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.123; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.089; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.FileLogStorage.publish` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.145 | `UNOBSERVED` 0.145 |
| 8.5 | 4.595 | `UNOBSERVED` 4.595 |
| 10.1 | 0.764 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.295; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.217; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.177; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001 |
| 11.1 | 0.874 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.746; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.047; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 | 1.667 | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 1.527; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.066; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.021; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002 |
| 12.4 | 16.693 | `io.hyperraft.benchmark.account.AccountCodec.decode` 15.992; `UNOBSERVED` 0.658; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.021; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 2.206 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.208; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.774; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.062; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.021; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003 |
| 8.F2 | 1.967 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.480; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.124; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.123; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.089; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.FileLogStorage.publish` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 42.629 |
| 1.1 | `WRITE_RESULT_RESERVE` | 3.248 |
| 5.5 | `UNOBSERVED` | 0.709 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.305 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.199 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.004 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.167 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.504 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 5.133 |

### JRAFT · diagnostic first-write trial 3

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 4.861 | `UNOBSERVED` 1.474; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.322; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.913; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.617; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.344; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.107; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.057; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 | 0.000 |  |
| 3.1 | 2.335 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.214; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.081; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 | 5.502 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 2.649; `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.968; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.817; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013 |
| 5.1 | 4.104 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.460; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.631; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.524; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.482; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.239; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.233; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.197; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.158; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.090; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.032; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.014 |
| 6.1 | 3.389 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.147; `UNOBSERVED` 0.134; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.093; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 2.047 | `org.rocksdb.RocksDB.write` 1.835; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.083; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.025; `UNOBSERVED` 0.013 |
| 9.1 | 7.231 | `UNOBSERVED` 3.976; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.147; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.093; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 9.326 | `UNOBSERVED` 9.326 |
| 9.3 | 0.044 | `UNOBSERVED` 0.044 |
| 8.1 | 9.326 | `UNOBSERVED` 9.326 |
| 12.1 | 1.319 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.610; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.590; `UNOBSERVED` 0.064; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.034; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 | 0.860 | `org.rocksdb.RocksDB.write` 0.755; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.038; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.009 |
| 8.F2 | 2.259 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 1.846; `org.rocksdb.RocksDB.write` 0.331; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.012; `UNOBSERVED` 0.009 |

The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.861 |

All three trials, partitions, call trees and JVM overlaps are retained in `single-summary.json`. JVM overlap is temporal evidence, not an additive cost or an automatically established cause.
