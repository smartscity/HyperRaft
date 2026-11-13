# Write-path optimization: overview and detailed comparison

**2× target: NOT_MET.** At matched concurrency, H E2E Mean must be at most half of J and P99 no higher. Each workload is evaluated separately using agent-free controls, not diagnostic timings.

Previous → A lowers per-entry State cost → B adds same-turn replication batching; J is matched JRaft 1.4.1. Prior reports are preserved; current conclusions use this matrix alone.

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43479903307) · [Evidence](evidence.md) · [Source identity](report-source.json) · [Acceptance](acceptance.json)

Report HEAD: `cc881fb07940fc1566e9311b902b2c4e404bca7a`; measured final source: `cc881fb07940fc1566e9311b902b2c4e404bca7a`; current production/build match: `True`.

| Checkpoint | Source |
|---|---|
| before | `e4fd19f9a910aa8bb8e9c46ddece76ac027d596e` |
| r5 | `cc881fb07940fc1566e9311b902b2c4e404bca7a` |
| s1 | `b7862af67b9952d76e94bd0d42f85a6285d3476e` |

One Group, three replicas in one JVM on a shared GitHub Actions runner; identical account business and actual Apply results; concurrency 64, W1, batch32, 49,152 bytes/RPC; J applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. Three rotated repetitions per cell. H uses Aeron and J Bolt/TCP; same-host results are not multi-host RTT or production capacity.

## Overview: agent-free E2E and resources

Quantiles are recomputed from 3×4096 raw requests per workload, not averaged P99 values. A separate fleet in the same JVM performs 512 warmup requests; the measured fleet is rebuilt, with 4096 prior operations for history. No Java agent or stage probes, but production physical counters remain enabled. CPU/heap allocation cover the whole JVM, including driver, three replicas and background threads; direct/native/mmap allocation is excluded. These are not per-stage CPU or zero-GC proof.

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE: Previous | 25.042 / 305.877 / 337.442 | 2487.4 | 0.671 | 23.153 | 6.000 / 126.000 |
| fixed-default | H_S1: Lower per-entry State cost | 21.929 / 174.669 / 360.211 | 2780.9 | 0.620 | 19.050 | 6.000 / 147.000 |
| fixed-default | H_AFTER: Plus same-turn replication batching | 29.777 / 270.288 / 378.875 | 2097.2 | 0.744 | 19.586 | 6.000 / 126.000 |
| fixed-default | JRAFT: JRaft 1.4.1 | 11.606 / 84.937 / 96.031 | 5276.6 | 0.339 | 15.289 | 6.000 / 68.000 |

**fixed-default: NOT_MET** — H/J Mean 2.566×; P99 3.182×. Mean target ≤ 5.803 ms; P99 ≤ 84.937 ms.

B versus previous: Mean +4.735 ms / +18.91%; P99 -35.589 ms / -11.63%. B versus J: Mean +18.171 ms / +156.56%; P99 +185.351 ms / +218.22%.

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-history | H_BEFORE: Previous | 15.259 / 135.219 / 139.439 | 4065.3 | 0.405 | 22.192 | 5.000 / 31.000 |
| fixed-history | H_S1: Lower per-entry State cost | 17.592 / 153.731 / 174.370 | 3547.2 | 0.406 | 18.414 | 6.000 / 34.000 |
| fixed-history | H_AFTER: Plus same-turn replication batching | 22.793 / 201.620 / 257.840 | 2752.0 | 0.493 | 18.434 | 6.000 / 45.000 |
| fixed-history | JRAFT: JRaft 1.4.1 | 8.996 / 84.876 / 153.766 | 6819.2 | 0.231 | 15.592 | 3.000 / 21.000 |

**fixed-history: NOT_MET** — H/J Mean 2.534×; P99 2.375×. Mean target ≤ 4.498 ms; P99 ≤ 84.876 ms.

B versus previous: Mean +7.534 ms / +49.37%; P99 +66.401 ms / +49.11%. B versus J: Mean +13.797 ms / +153.37%; P99 +116.744 ms / +137.55%.

### Does this candidate merit adoption?

This is an experimental branch candidate. Passing CI does not establish performance adoption.

**fixed-default, A:** heap allocation 23.153→19.050 KiB/request; E2E Mean delta -3.112 ms / -12.43%; P99 delta -131.208 ms / -42.90%.

**fixed-default, B versus A:** E2E Mean delta +7.847 ms / +35.79%; P99 delta +95.619 ms / +54.74%; CPU 0.620→0.744 ms/request.

**fixed-history, A:** heap allocation 22.192→18.414 KiB/request; E2E Mean delta +2.333 ms / +15.29%; P99 delta +18.512 ms / +13.69%.

**fixed-history, B versus A:** E2E Mean delta +5.201 ms / +29.56%; P99 delta +47.889 ms / +31.15%; CPU 0.406→0.493 ms/request.

**B/R5 does not qualify for performance adoption: Mean, P99 and CPU regress versus A in both workloads. Do not promote it as a performance improvement.** Preserve the experiment, current candidate and checkpoint pins for reproduction; this report does not silently revert code.

Judge A’s allocation and latency changes separately: fewer allocations do not make every workload faster. These are whole-JVM heap totals, not per-method contributions; A’s two code changes were not isolated. Trial directions follow. Shared-runner observations do not establish statistical significance or a production SLA.

## Overview: resource positions side by side

![Core resource-position latency](overview.en.svg)

The chart pools 3 × 2048 diagnostic requests per variant. Each position has its own mean/P99; never add percentiles. Positions 1–5 partition E2E, equivalently 1→9→12→3→4→5; 2 = 9 + 12; 9 includes 8 and overlaps 6/7. Position 12 counts only the request-wait portions of 10/11. When Apply precedes the durable marker, full 11 extends beyond 12; the late marker is separate, not additional request waiting. Original full 10/11 and parent 12 timings remain. Final fused storage commands may make 7 and 11 cover the same physical work: do not add them as total disk cost. J 10/11 are structural N/A, not zero. 🧵=handoff/queue, 💾=persistence, 🌐=transport/peer, 🧠=memory, 🧮=computation. JVM spikes require specific same-thread pause evidence; icons do not prove causality.

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 Admission / queue<br/>3.620 ms Mean / 22.027 ms P99"]
    H3["3. 🧮 Business computation<br/>0.049 ms Mean / 0.980 ms P99"]
    H4["4. 🧠 Install state<br/>0.032 ms Mean / 0.654 ms P99"]
    H5["5. 🧵 Return business result<br/>5.370 ms Mean / 34.566 ms P99"]
    H6["6. 🧵 Append storage queue<br/>10.630 ms Mean / 239.573 ms P99"]
    H7["7. 💾 Log persistence<br/>6.709 ms Mean / 94.317 ms P99"]
    H8["8. 🌐 Follower queue, disk and ACK<br/>15.990 ms Mean / 131.745 ms P99"]
    H9["9. 🧵 Send and durable quorum<br/>38.048 ms Mean / 304.887 ms P99"]
    H10["10. 🧵 Commit storage queue<br/>4.889 ms Mean / 92.774 ms P99"]
    H11["11. 💾 Commit persistence<br/>3.271 ms Mean / 36.360 ms P99<br/>Full 11; a late marker tail may extend beyond 12"]
    H12["12. 🧵 Commit dispatch to business start<br/>16.041 ms Mean / 132.405 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "includes" .-> H8
    H9 -. "overlaps" .-> H6 --> H7
    H12 -. "request-wait portion only" .-> H10 --> H11
    H7 -. "fused work may overlap; do not add" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 Admission / queue<br/>0.847 ms Mean / 8.259 ms P99"]
    J3["3. 🧮 Business computation<br/>0.047 ms Mean / 1.145 ms P99"]
    J4["4. 🧠 Install state<br/>0.040 ms Mean / 0.854 ms P99"]
    J5["5. 🧵 Return business result<br/>0.068 ms Mean / 1.739 ms P99"]
    J6["6. 🧵 Append storage queue<br/>1.294 ms Mean / 28.880 ms P99"]
    J7["7. 💾 Log persistence<br/>1.567 ms Mean / 13.357 ms P99"]
    J8["8. 🌐 Follower queue, disk and ACK<br/>9.529 ms Mean / 30.905 ms P99"]
    J9["9. 🧵 Send and durable quorum<br/>12.289 ms Mean / 43.164 ms P99"]
    J10["10. 🧵 Commit storage queue<br/>N/A"]
    J11["11. 💾 Commit persistence<br/>N/A"]
    J12["12. 🧵 Commit dispatch to business start<br/>7.069 ms Mean / 43.685 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "includes" .-> J8
    J9 -. "overlaps" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.en.mmd)

Diagnostic E2E (including observer cost):

| Variant | Mean / P99 ms |
|---|---:|
| H_BEFORE | 58.898 / 238.882 |
| H_S1 | 51.831 / 190.635 |
| H_AFTER | 63.160 / 441.612 |
| JRAFT | 20.360 / 67.365 |

Do not subtract diagnostic and agent-free latency to estimate an optimization. The smallest leaf is only the smallest observed operation and can contain internal waiting; wall time is not CPU without request-aligned CPU evidence.

## Incremental gains and regressions

| Workload | Change | Trial | Mean delta ms | P99 delta ms |
|---|---|---:|---:|---:|
| fixed-default | H_BEFORE → H_S1 | 1 | -2.709 | +199.684 |
| fixed-default | H_BEFORE → H_S1 | 2 | -5.440 | -160.997 |
| fixed-default | H_BEFORE → H_S1 | 3 | -1.188 | -21.931 |

fixed-default: Mean improved 3/3, regressed 0/3; P99 improved 2/3, regressed 1/3.

| Workload | Change | Trial | Mean delta ms | P99 delta ms |
|---|---|---:|---:|---:|
| fixed-history | H_BEFORE → H_S1 | 1 | +13.375 | +36.534 |
| fixed-history | H_BEFORE → H_S1 | 2 | -0.167 | +4.785 |
| fixed-history | H_BEFORE → H_S1 | 3 | -6.209 | -77.359 |

fixed-history: Mean improved 2/3, regressed 1/3; P99 improved 1/3, regressed 2/3.

| Workload | Change | Trial | Mean delta ms | P99 delta ms |
|---|---|---:|---:|---:|
| fixed-default | H_S1 → H_AFTER | 1 | +8.698 | +10.685 |
| fixed-default | H_S1 → H_AFTER | 2 | +6.643 | +77.904 |
| fixed-default | H_S1 → H_AFTER | 3 | +8.201 | +67.549 |

fixed-default: Mean improved 0/3, regressed 3/3; P99 improved 0/3, regressed 3/3.

| Workload | Change | Trial | Mean delta ms | P99 delta ms |
|---|---|---:|---:|---:|
| fixed-history | H_S1 → H_AFTER | 1 | +7.886 | +80.653 |
| fixed-history | H_S1 → H_AFTER | 2 | +3.173 | +24.261 |
| fixed-history | H_S1 → H_AFTER | 3 | +4.543 | +111.207 |

fixed-history: Mean improved 0/3, regressed 3/3; P99 improved 0/3, regressed 3/3.

Negative means improvement. Matching repetition numbers are descriptive controls within a rotated sequence, not simultaneous execution or statistical significance. A changes publication and result lookup together; their individual contribution is not isolated. B changes replication batch formation and final-turn progress reporting on top of A. Other orders, multi-host and soak tests are NOT RUN. A local reduction cannot justify an E2E regression.

| Workload | Variant | Trial | Mean / P99 ms | TPS |
|---|---|---:|---:|---:|
| fixed-default | H_BEFORE | 1 | 24.410 / 158.973 | 2552.7 |
| fixed-default | H_S1 | 1 | 21.701 / 358.657 | 2845.4 |
| fixed-default | H_AFTER | 1 | 30.398 / 369.342 | 2045.4 |
| fixed-default | JRAFT | 1 | 9.207 / 43.158 | 6493.6 |
| fixed-default | H_AFTER | 2 | 30.778 / 251.372 | 2039.2 |
| fixed-default | JRAFT | 2 | 11.091 / 73.516 | 5530.8 |
| fixed-default | H_BEFORE | 2 | 29.574 / 334.465 | 2123.6 |
| fixed-default | H_S1 | 2 | 24.134 / 173.468 | 2568.7 |
| fixed-default | JRAFT | 3 | 14.521 / 94.827 | 4278.1 |
| fixed-default | H_S1 | 3 | 19.953 / 185.559 | 2958.3 |
| fixed-default | H_AFTER | 3 | 28.154 / 253.108 | 2216.5 |
| fixed-default | H_BEFORE | 3 | 21.140 / 207.490 | 2911.9 |
| fixed-history | H_BEFORE | 1 | 15.944 / 137.599 | 3887.2 |
| fixed-history | H_S1 | 1 | 29.319 / 174.134 | 2149.6 |
| fixed-history | H_AFTER | 1 | 37.205 / 254.787 | 1700.4 |
| fixed-history | JRAFT | 1 | 15.393 / 153.548 | 4058.5 |
| fixed-history | H_AFTER | 2 | 13.402 / 56.852 | 4647.0 |
| fixed-history | JRAFT | 2 | 6.659 / 47.423 | 9122.4 |
| fixed-history | H_BEFORE | 2 | 10.396 / 27.807 | 5872.7 |
| fixed-history | H_S1 | 2 | 10.229 / 32.591 | 6029.6 |
| fixed-history | JRAFT | 3 | 4.936 / 14.201 | 11917.1 |
| fixed-history | H_S1 | 3 | 13.227 / 58.985 | 4657.9 |
| fixed-history | H_AFTER | 3 | 17.771 / 170.192 | 3486.3 |
| fixed-history | H_BEFORE | 3 | 19.436 / 136.344 | 3221.5 |

### Realized batches and persistence: was work actually reduced?

| Workload | Variant | Leader append batches | Leader entries/batch | Three-node data forces | Metadata forces | Outbound replication messages |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 1280.000 | 9.600 | 2468.000 | 2820.000 | 2436.000 |
| fixed-default | H_S1 | 1089.000 | 11.284 | 2105.000 | 2487.000 | 2076.000 |
| fixed-default | H_AFTER | 1033.000 | 11.895 | 2028.000 | 2465.000 | 2036.000 |
| fixed-default | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| fixed-history | H_BEFORE | 1258.000 | 9.768 | 2417.000 | 2778.000 | 2382.000 |
| fixed-history | H_S1 | 951.000 | 12.921 | 1975.000 | 2349.000 | 2086.000 |
| fixed-history | H_AFTER | 909.000 | 13.518 | 1904.000 | 2304.000 | 2048.000 |
| fixed-history | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |

These are production-counter deltas from three sequential node scrapes, not one atomic snapshot. Amortized counts are not per-request attribution; follower work outside snapshots may be omitted, with coverage/per-node values retained in raw evidence. Replication messages include requests, ACKs and heartbeats, not network packets. Append batches are not fsync counts. J lacks equivalent native counters: UNKNOWN is not zero.

[All physical counts and scrape qualification](physical-counters.json)

### Did the batching premise hold?

Distinguish two batch types: the table above counts append batches under agent-free load; the table below counts per-peer replication sends under diagnostics. They are different operations and request populations, not interchangeable measurements.

fixed-default, A→B: leader append entries/batch 11.284→11.895; three-node data forces 2105.000→2028.000. These counts measure how much work occurred, not whether requests waited less.

fixed-history, A→B: leader append entries/batch 12.921→13.518; three-node data forces 1975.000→1904.000. These counts measure how much work occurred, not whether requests waited less.

| Variant | Trial | Observed send batches | Mean entries/batch | Retries | Flights still open at observation end |
|---|---:|---:|---:|---:|---:|
| H_BEFORE | 1 | 225 | 18.204 | 0 | 0 |
| H_BEFORE | 2 | 205 | 19.980 | 0 | 0 |
| H_BEFORE | 3 | 236 | 17.356 | 0 | 0 |
| H_S1 | 1 | 204 | 20.078 | 0 | 0 |
| H_S1 | 2 | 203 | 20.177 | 0 | 0 |
| H_S1 | 3 | 216 | 18.963 | 0 | 0 |
| H_AFTER | 1 | 217 | 18.876 | 0 | 1 |
| H_AFTER | 2 | 207 | 19.589 | 2 | 1 |
| H_AFTER | 3 | 217 | 18.876 | 0 | 0 |

Retain retry and observation-tail limits: an incomplete observed mean is not a complete matched-cohort comparison. J lacks equivalent markers, so its realized send batches are UNKNOWN; the configured limit of 32 is not an observed mean. These counts also do not directly establish fewer network packets.

**Source-confirmed condition gap.** Deferring sends until turn end does not guarantee another admission in that turn. For example, start with idle storage, 64 small requests already queued, and no ACK/completion: the outer loop admits 32 and spends the round’s single admission opportunity. The storage-progress loop then has no new ACK/receipt and no second admission opportunity. It does not count the outer admission in `roundWork`, exits as if no work occurred, and leaves the other 32 for another dispatch despite remaining total budget and capacity. No late-arrival race is needed. An ACK that advances `roundWork`, or a turn that starts busy with its first admission opportunity unused, takes a different path.

**What this proves.** The control-flow gap is confirmed, but this run does not count which delayed requests took that exit, so it cannot exclusively explain B’s regression. The existing replication test manually admits two batches: it proves coalescing after both are admitted, not that ReplicaAgent admits the second in this scenario. Next test the real entry and fix work accounting with all limits retained, then compare again. A first batch already containing 32 entries cannot exceed the RPC cap and become 64.

[ReplicaAgent admission and exit conditions](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [Replication test scope](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/LeaderReplicationTurnTest.java) · [R5 admission-turn source review](publication/r5-owner-turn-source-review.md)

## Why requests wait: how each side progresses

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["🧵 Admission shares owner with ACKs/receipts"]
    H2["🧠 Select an accepted-log batch at turn end; W1 per peer"]
    H3["🌐💾 Follower persists and ACKs"]
    H4["💾 Confirm local durability + quorum → persist commit progress"]
    H5["🧮🧠 Sequential Apply; raw progress snapshot; exact lookup"]
    H6["🧵 Notify result worker → retire → business result"]
    H1 --> H2 --> H3 --> H4 --> H5 --> H6
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["🧵 Apply consumer batches → log-manager entry"]
    J2["🧠 Memory logs feed replicators; disk consumer progresses separately"]
    J3["🌐💾 Follower persists and ACKs"]
    J4["🧠 Durable quorum → notify FSM"]
    J5["🧮 Sequential Apply → adapter completes Future"]
    J1 --> J2 --> J3 --> J4 --> J5
  end
  H ~~~ J
```

[Mermaid source](mechanism.en.mmd)

This diagram shows source-confirmed dependencies; unmeasured internal arrows are not assigned invented durations. Timed flow/child tables carry the measurements. Commit, Apply, term and durability requirements remain; results are not returned before durability.

## Details: all twelve positions

### 1. Submission / admission queue

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 3.559 / 22.943 | 4.351 / 24.109 | 3.620 / 22.027 | 0.847 / 8.259 | +2.773 ms / +327.45% |

**Observed in this run.** B admission Mean is 3.620 ms, versus previous 3.559, A 4.351 and J 0.847 ms. B spends 2.819 ms from offer to batch drain and 0.466 ms from drain to index reservation. These boundaries locate the wait; offer-to-drain also includes queue operations and observation, so it is not all time when the thread was not running. Admission itself was not changed here; indirect movement does not establish that its bottleneck is solved.

The caller submits into a bounded queue; the request then waits for the protocol owner to take its batch, validate it and reserve log indices.

Confirmed mechanism: an enqueued request waits for the Raft owner to take its admission opportunity. That owner also collects storage receipts, handles ACKs, checks commits and prepares replication. H disk consumption already progresses independently, and admission need not wait for the preceding batch to persist. Admission, ACK handling and storage receipts still share one protocol owner; a single-APPEND restriction is no longer the explanation. J progresses admission, disk consumption and replication separately, with its own queues and locks. J ends this span at log-manager entry while H ends after index reservation, so the entire gap cannot be assigned to owner work. This change does not replace admission or increase its per-turn limits. Whether replication batching reduces later ACK work and improves admission needs measurement; any reduction in leader storage batches or receipts needs separate counter evidence.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** If most time remains in the queue, follow the same request timeline: which ACKs or storage receipts was the owner processing, or was it not running? If most time follows dequeue, inspect index reservation, request binding and probe recording separately. Change a per-turn limit only after confirming that it stopped progress while useful work remained, then check whether other Groups are delayed.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +0.793 ms / +22.27%; B − A Mean: -0.732 ms / -16.81%; B − A P99: -2.082 ms / -8.63%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [Measured intervals](pooled-stages.json) · `admission`

### 2. Accepted to business Apply

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 51.661 / 236.100 | 41.338 / 180.868 | 54.089 / 436.082 | 19.358 / 60.636 | +34.731 ms / +179.42% |

The log is admitted but business computation has not started; replication, durability and business-worker handoff remain.

This is the total admission-to-Apply wait, not separate work. Positions 9 and 12 partition it exactly.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Optimize the largest exclusive child in 9/12; moving a wait between positions is not removing it.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -10.323 ms / -19.98%; B − A Mean: +12.751 ms / +30.85%; B − A P99: +255.215 ms / +141.11%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/scripts/benchmark/normal_stage_analysis.py) · [Measured intervals](pooled-stages.json) · `consensus_apply`

### 3. Business computation

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 0.051 / 0.849 | 0.055 / 0.914 | 0.049 / 0.980 | 0.047 / 1.145 | +0.002 ms / +3.55% |

The state-machine worker computes this account operation.

Both execute the same account algorithm. Wall time alone does not distinguish CPU, caches, JIT, allocation and pauses.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Locate complete-call CPU/allocation/JIT cost before changing business structures; ordinary writes still compute after commit.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +0.005 ms / +9.34%; B − A Mean: -0.006 ms / -11.51%; B − A P99: +0.066 ms / +7.26%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [Measured intervals](pooled-stages.json) · `compute`

### 4. Immutable state installation

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 0.035 / 0.677 | 0.046 / 0.788 | 0.032 / 0.654 | 0.040 / 0.854 | -0.008 ms / -19.61% |

Computation is complete; the state machine installs the result as new in-memory business state.

Both install the same business state. A tail in a short method does not establish extra business work; same-thread and allocation evidence are needed.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Change state structures only after identifying repeated copying/allocation; retain snapshot consistency and history semantics.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +0.010 ms / +28.71%; B − A Mean: -0.013 ms / -29.15%; B − A P99: -0.134 ms / -16.95%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [Measured intervals](pooled-stages.json) · `install`

### 5. Applied result to observed completion

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 3.592 / 38.920 | 6.041 / 48.686 | 5.370 / 34.566 | 0.068 / 1.739 | +5.302 ms / +7824.33% |

Apply has finished but the caller has not observed its result; notification, receipt retirement and delivery remain.

Confirmed mechanism: both return real account results. H notifies a result worker after each Apply, then retires receipts and dispatches; this J adapter completes its Future from the FSM callback. H previously formatted a timestamp for each progress publication and parsed it again in its administrative DTO. The change retains raw time and projects display values when management state is read, still publishing before each notification. Exact result lookup also avoids repeatedly hashing the entire payload while preserving full-entry equality. Removed code work is confirmed; its exclusive share of wall-time gaps is UNKNOWN.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Compare 5.N2, 12.4 and agent-free CPU/allocation. If they do not improve, measure full-call CPU/allocation for publication, lookup and notification separately. Keep callbacks off State and never notify success before Apply.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +2.448 ms / +68.16%; B − A Mean: -0.670 ms / -11.10%; B − A P99: -14.121 ms / -29.00%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [Measured intervals](pooled-stages.json) · `delivery`

### 6. Storage setup / queue

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 7.231 / 98.869 | 5.483 / 54.879 | 10.630 / 239.573 | 1.294 / 28.880 | +9.336 ms / +721.63% |

The admitted log batch has not started persistence; task preparation and earlier queued storage work remain.

Earlier storage work can precede an admitted append. The autonomous consumer preserves FIFO dependencies; J also has a log-disk queue.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Compare actual physical batches, queue depth and I/O service; bound batching and check low-load tails.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -1.748 ms / -24.17%; B − A Mean: +5.147 ms / +93.88%; B − A P99: +184.693 ms / +336.55%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [Measured intervals](pooled-stages.json) · `storage_queue`

### 7. Leader synchronous log persistence

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 3.890 / 34.750 | 4.369 / 50.944 | 6.709 / 94.317 | 1.567 / 13.357 | +5.142 ms / +328.17% |

The storage worker writes this log batch and forces the information needed for recovery.

H forces log data before recovery metadata; J syncs a RocksDB WriteBatch. Zero-copy or transport changes cannot remove force. Compatible fusion shares eligible metadata publication without permitting pre-durability success.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Compare data/metadata force counts per batch and recovery gates; do not disable sync to improve numbers.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +0.479 ms / +12.31%; B − A Mean: +2.340 ms / +53.57%; B − A P99: +43.373 ms / +85.14%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [Measured intervals](pooled-stages.json) · `storage_io`

### 8. First send to first successful ACK

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 14.518 / 109.930 | 14.021 / 77.586 | 15.990 / 131.745 | 9.529 / 30.905 | +6.460 ms / +67.79% |

**Observed in this run.** Full-cohort position-8 Mean is A 14.021→B 15.990 ms; J is 9.529 ms. B has 17/6144 requests without unique first-ACK attempt identity; the parent interval retains them. Within only the 6127 requests with known identity, follower persistence Mean is 6.433 ms and ACK return/leader handling is 4.441 ms. These are location clues, not a full-cohort partition. Do not subtract them from complete A/J cohorts or assign the entire gap to network or disk. Full-cohort children remain UNKNOWN.

After its first send, the leader waits for follower reception, durability, ACK return and ACK handling.

Confirmed mechanism: this span includes transport, follower queueing and disk persistence, ACK return and leader handling. J also waits for durable follower replies; neither succeeds merely on send. Each peer has its own W1 window. While an earlier batch occupies that slot, the next batch cannot be sent to that peer; a returned ACK must still be processed before it can release the slot. When the peer window and other send conditions allowed it, old H could send after the first small admission in a turn. Later admissions in that turn could not join the batch already sent. The new version waits for the bounded admission turn to end, then selects a batch from the contiguous accepted log. Each peer send remains limited to 32 entries/49,152 bytes; additional entries await later sends. Only if realized batches grow can disk/ACK operations per request fall. First-successful-ACK identity and 8.1–8.5 details are below. J lacks equivalent fine markers, so absent children remain UNKNOWN rather than proof of a slower transport protocol.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Follow the peer and send attempt that produced the first successful ACK. If follower queueing dominates, identify the preceding storage tasks. If persistence dominates, inspect actual force counts and service time. If time remains after ACK return, inspect leader admission and handling waits. Retain UNKNOWN when identity is missing; averages across all followers cannot replace this path. Validate one location at a time against E2E and P99.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -0.498 ms / -3.43%; B − A Mean: +1.969 ms / +14.04%; B − A P99: +54.160 ms / +69.81%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/scripts/benchmark/normal_path_breakdown.py) · [Measured intervals](pooled-stages.json) · `replication`

### 9. Accepted to commit dispatch

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 29.401 / 210.808 | 26.811 / 168.007 | 38.048 / 304.887 | 12.289 / 43.164 | +25.760 ms / +209.62% |

**Observed in this run.** 9A: A 11.875→B 20.183 ms; J 2.611 ms；9B: A 14.021→B 15.990 ms; J 9.529 ms；9C: A 0.915→B 1.876 ms; J 0.149 ms. The largest B/J Mean gap lies in 9A. Locate that interval’s actual wait before attributing all of position 9 to transport. These three intervals close per request. The source-level admission-turn condition identifies a possible mechanism, not its isolated measured contribution.

An admitted request waits for first send, durable quorum and commit-task dispatch.

Separate three waits: 9A runs from admission to first send; 9B ends when the leader observes the first successful ACK; 9C runs from that ACK to commit dispatch. The first ACK does not guarantee that every required durability condition is satisfied. Thus 9C can still include local persistence, quorum checks and waiting for commit-queue capacity, not just dispatcher delay. Same-turn batching may make the first entry wait for the remainder of this bounded turn while saving a later entry another network/disk round trip; evaluate all of 9 and E2E. A final-turn send now reports actual progress so the dispatcher does not park after productive work; a full window still reports no work to avoid spinning. H and J replicate accepted memory logs, but H preserves leader-local durability plus quorum; J can form a three-node majority from two durable followers. This experiment does not weaken that difference. The parent interval cannot uniquely identify each condition’s causal share.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** First fix the work accounting: include the outer loop’s completed initial admission in turn progress/exit decisions so eligible queued requests can reach the next round. Retain 250µs, at most four rounds, ACK/receipt quotas, capacity and control barriers; check Group fairness. Test through the real ReplicaAgent entry, not only two manual admissions. An RPC remains limited to 32 entries; an already-full first batch cannot become a 64-entry RPC. Verify earlier second-batch admission before judging 9A and E2E. An empty PREPARE plan may be deliberate deferral, not window blocking. Analyze 9B through the first-ACK path. For 9C align local durability, required votes, commit capacity and actual dispatch to find the last unmet condition.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -2.590 ms / -8.81%; B − A Mean: +11.237 ms / +41.91%; B − A P99: +136.880 ms / +81.47%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [Measured intervals](pooled-stages.json) · `commit_ready`

[JRaft 1.4.1 official source: quorum grants and onCommitted in BallotBox.commitAt](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java)

### 10. Commit storage queue

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 2.109 / 25.348 | 3.145 / 48.910 | 4.889 / 92.774 | N/A | N/A |

The H commit task is dispatched and waits to begin on storage; J has no equivalent independent task.

H persists commit progress after its prerequisite logs; J has no equivalent independent commit-index write in this path. H queue time reflects actual dependencies and consumer scheduling, not a missing J measurement.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Correlate realized APPEND/COMMIT batches to see whether same-turn replication submits commits sooner only to queue behind old work. Merge only adjacent compatible tasks, retain term/snapshot/exclusive barriers and judge E2E rather than shifted waits.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: +1.036 ms / +49.09%; B − A Mean: +1.744 ms / +55.44%; B − A P99: +43.864 ms / +89.68%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [Measured intervals](pooled-stages.json) · `commit_queue`

### 11. Commit metadata persistence

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 3.939 / 98.267 | 1.652 / 22.023 | 3.271 / 36.360 | N/A | N/A |

H storage executes commit work to make committed progress recoverable after a crash; J has no independent equivalent.

H permits Apply after committed progress is recoverable; J has no equivalent standalone task. This also includes worker term/local-position checks. Term lookup uses an in-memory index, not an extra disk read, so 11 is not pure disk service. Compatible fusion may share metadata publication with a following APPEND; 11 remains that commit service span and may overlap 7.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Count fused versus standalone publications and verify data-before-metadata force and every completion on failure.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -2.287 ms / -58.06%; B − A Mean: +1.619 ms / +97.97%; B − A P99: +14.337 ms / +65.10%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [Measured intervals](pooled-stages.json) · `commit_io`

### 12. Commit dispatch to business Apply

| Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean / relative |
|---:|---:|---:|---:|---:|
| 22.260 / 113.184 | 14.527 / 71.542 | 16.041 / 132.405 | 7.069 / 43.685 | +8.971 ms / +126.91% |

**Observed in this run.** Position-12 Mean: previous 22.260→A 14.527→B 16.041 ms; J is 7.069 ms. 12.1: A 3.145→B 4.889 ms; 12.2: A 1.652→B 3.271 ms; 12.3: A 2.968→B 2.741 ms; 12.4: A 6.761→B 5.140 ms. Separate the remaining wait before State starts from commit queueing/persistence: a reduction in one can be offset by increases elsewhere. J lacks H’s independent commit-position persistence task; do not invent matching J 12.1–12.4 parts. Nor do H’s internal parts exclusively explain the cross-engine gap.

Commit is dispatched but business work has not started; H waits for commit durability and State handoff, while J waits for its FSM to reach the request.

Commit is dispatched but this business operation has not started. H waits for durable commit progress and for the state-machine worker to reach the entry; J waits for its own state machine (FSM) notification and preceding entries, without H’s separate commit-index persistence task. State execution is sequential: after an earlier operation it still publishes progress, finds its result and notifies it before moving on. Removing repeated ancillary work targets later entries’ 12.4. A running state machine may observe durable progress before the owner collects its receipt, so that callback is not every request’s prerequisite. Children 12.1–12.4 distinguish waiting for storage to start, persistence, the interval to the receipt marker and remaining delay before business execution. Late receipts are accounted for according to the observed order in the child tables.

**Evidence boundary.** The table measures the gap; children below locate waits. Source confirms these dependencies, not that they exclusively explain the entire H/J gap. Residual cost without request-aligned CPU/pause evidence remains UNKNOWN.

**Next step.** Use 12.1–12.4 to locate the wait. Before commit storage starts, identify preceding storage tasks. During persistence, inspect actual writes and forces. After durability, identify preceding State entries and their per-entry progress publication and result notification. A receipt arriving after business execution starts was not a prerequisite wait for that request. Test these locations separately while allowing State to read only forced durable commit progress.

**Tried in this run.** A reduces progress publication and result lookup after each Apply. It may shorten the current entry’s position 5 and let later entries start earlier, shortening their position 12. B changes same-turn replication batches; inspect positions 8/9 and later admission cadence. Adjacent differences follow. Interpret changes elsewhere through arrival cadence, realized batches and preceding work, without claiming a new algorithm in unchanged code.

A − previous Mean: -7.733 ms / -34.74%; B − A Mean: +1.514 ms / +10.42%; B − A P99: +60.863 ms / +85.07%.

[H source](https://github.com/smartscity/HyperRaft/blob/cc881fb07940fc1566e9311b902b2c4e404bca7a/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [Measured intervals](pooled-stages.json) · `apply_dispatch`

**Replication-preparation marker boundary.** B may deliberately return an empty send plan from prepareAppend during admission and form the batch at turn end. A PREPARE no-offer/reason label therefore describes only that instant, not measured window-blocking time. This report does not use those counts for exclusive attribution. Actual sends remain correlated through TRACK/SENT/transport publication; position-8/9 boundaries are unchanged.

### Focused children: previous, A, B and J side by side

| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|---:|
| 1.3v2 Offer → common drain 🧵 | 2.816 / 20.561 | 3.371 / 21.102 | 2.819 / 18.380 | UNKNOWN |
| 1.4v2 Drain → reservation 🧠 | 0.494 / 5.475 | 0.617 / 6.567 | 0.466 / 4.543 | UNKNOWN |
| 9A Admission → first send 🧵 | 13.969 / 114.029 | 11.875 / 139.233 | 20.183 / 279.956 | 2.611 / 15.278 |
| 8.1 Send → follower entry 🌐 | 2.884 / 12.016 | 2.876 / 10.572 | UNKNOWN | UNKNOWN |
| 8.2 Follower storage queue 🧵 | 0.565 / 5.550 | 0.556 / 2.810 | UNKNOWN | UNKNOWN |
| 8.3 Follower persistence 💾 | 6.001 / 98.843 | 5.096 / 69.900 | UNKNOWN | UNKNOWN |
| 8.4 Follower durable → ACK 🧵 | 0.277 / 2.701 | 0.351 / 3.672 | UNKNOWN | UNKNOWN |
| 8.5 ACK return and handling 🌐🧵 | 4.791 / 16.039 | 5.141 / 23.312 | UNKNOWN | UNKNOWN |
| 9C ACK → commit dispatch 🧵 | 0.913 / 31.991 | 0.915 / 16.447 | 1.876 / 68.360 | 0.149 / 1.772 |
| 12.1 Commit queue 🧵 | 2.109 / 25.348 | 3.145 / 48.910 | 4.889 / 92.774 | N/A |
| 12.2 Commit execution/publication observation 💾🧵 | 3.939 / 98.267 | 1.652 / 22.023 | 3.271 / 36.360 | N/A |
| 12.3 Pre-Apply callback boundary 🧵 | 3.144 / 23.647 | 2.968 / 23.933 | 2.741 / 27.263 | N/A |
| 12.4 Published progress → State computation 🧵 | 13.067 / 93.090 | 6.761 / 49.707 | 5.140 / 31.021 | N/A |

These are repeated views of the same requests as the complete tables below; do not add them twice. Children lacking complete first-ACK attempt identity remain UNKNOWN; H-specific markers are N/A for J.

## Children: identify specific waits

Admission schema 2 captures one timestamp after a batch drains, before emitting original per-request markers. Parent 1–12 and legacy 1.3/1.4 remain. New 1.1+1.2+1.3v2+1.4v2 and the legacy four spans each equal position 1; do not add the views. Observer lag is a boundary difference, not directly removable production time. Offer is marked at method entry and common drain after method return: 1.3v2 includes offer/drain work, observer cost and pauses, not pure queue residence. J lacks these H-specific markers: UNKNOWN.

### Position 1: corrected and legacy boundaries

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 Driver → runtime 🧵 | 0.206 / 3.536 | 0.283 / 5.162 | UNKNOWN |
| 1.2 Entry → offer marker 🧠 | 0.043 / 0.899 | 0.052 / 1.052 | UNKNOWN |
| 1.3v2 Offer → common batch drain 🧵 | 2.816 / 20.561 | 2.819 / 18.380 | UNKNOWN |
| 1.4v2 Common drain → reservation 🧠 | 0.494 / 5.475 | 0.466 / 4.543 | UNKNOWN |
| 1.3 legacy Offer → per-request drain (alternative view) | 2.926 / 20.675 | 2.952 / 18.494 | UNKNOWN |
| 1.4 legacy Per-request drain → reservation (alternative view) | 0.384 / 5.277 | 0.333 / 3.406 | UNKNOWN |
| Observer boundary lag: common drain → per-request marker (not additive) | 0.110 / 1.998 | 0.133 / 1.750 | UNKNOWN |

### Realized log batches: detect extra work from smaller batches

Count actual leader DURABLE batches covering all 6144 diagnostic entries per variant. Batch count is not fsync count and is separate from agent-free physical counters. J lacks the same batch marker: UNKNOWN.

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 736 | 8.348 |
| H_S1 | 6144 | 618 | 9.942 |
| H_AFTER | 6144 | 650 | 9.452 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### Position 12: queue, durability, collection and State

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 Wait to execute commit 🧵 | 2.109 / 25.348 | 4.889 / 92.774 | UNKNOWN |
| 12.2 Execution/publication observation window 💾🧵 | 3.939 / 98.267 | 3.271 / 36.360 | UNKNOWN |
| 12.3 Callback boundary observed before Apply 🧵 | 3.144 / 23.647 | 2.741 / 27.263 | UNKNOWN |
| 12.4 Published progress → State computation 🧵 | 13.067 / 93.090 | 5.140 / 31.021 | UNKNOWN |

Schema 2 preserves three observed orders. Callback before Apply retains the original four parts. Durable marker ≤ Apply < callback assigns zero to 12.3 and marker-to-Apply to 12.4; the late callback is separate, not a prerequisite wait. Apply before the durable marker makes 12.2 an execution-start-to-Apply observation window with the actual force/publication split UNKNOWN. The marker follows durable publication: late observation does not imply premature Apply. Raw clocks, signed offsets and legacy intersections remain; full parent 10/11 service spans remain unchanged and parent 12 closes exactly.

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 215 / 6144 | 0 / 6144 |
| H_S1 | 1038 / 6144 | 0 / 6144 |
| H_AFTER | 567 / 6144 | 0 / 6144 |
| JRAFT | N/A | N/A |

### Positions 8/9: before send, peer and acknowledgement

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A Admission → first send 🧵 | 13.969 / 114.029 | 20.183 / 279.956 | 2.611 / 15.278 |
| 9B First send → ACK (position 8) 🌐💾 | 14.518 / 109.930 | 15.990 / 131.745 | 9.529 / 30.905 |
| 9C ACK → commit dispatch 🧵 | 0.913 / 31.991 | 1.876 / 68.360 | 0.149 / 1.772 |
| 8.1 Send → follower entry 🌐 | 2.884 / 12.016 | UNKNOWN | UNKNOWN |
| 8.2 First-ACK follower queue 🧵 | 0.565 / 5.550 | UNKNOWN | UNKNOWN |
| 8.3 First-ACK follower persistence 💾 | 6.001 / 98.843 | UNKNOWN | UNKNOWN |
| 8.4 Follower durable → ACK 🧵 | 0.277 / 2.701 | UNKNOWN | UNKNOWN |
| 8.5 ACK return → leader handling 🌐🧵 | 4.791 / 16.039 | UNKNOWN | UNKNOWN |
| 8.3.1 First-ACK follower data force 💾 | 3.005 / 59.106 | UNKNOWN | UNKNOWN |
| 8.3.2 First-ACK follower metadata force 💾 | 2.105 / 90.906 | UNKNOWN | UNKNOWN |
| 8.3.3 First-ACK follower directory force 💾 | 0.000 / 0.000 | UNKNOWN | UNKNOWN |
| 8.3.4 Remaining follower persistence work 🧵🧠 | 0.892 / 7.335 | UNKNOWN | UNKNOWN |
| All-follower queue (separate cohort) | 0.592 / 3.244 | 0.545 / 3.533 | 1.149 / 12.415 |
| All-follower persistence (separate cohort) | 6.939 / 98.843 | 9.031 / 150.887 | 1.936 / 13.140 |
| 12 Previous-business overlap | 2.420 / 18.093 | 1.435 / 11.199 | 2.587 / 19.990 |
| 12 Remaining wait | 19.840 / 109.304 | 14.606 / 128.950 | 4.483 / 27.870 |

9A+9B+9C equal 9 per request. 9C can still include local durability, not solely dispatch scheduling. All-follower samples cannot be added to the first-ACK path. If retries prevent attempt identity, affected full-cohort children remain UNKNOWN while parents/known subsets remain; slow requests are not dropped.

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_S1 | 0 / 6144 |
| H_AFTER | 17 / 6144 |
| JRAFT | 0 / 6144 |

### 9A: what remains after the local durability marker

This partitions max(first send − local durability marker, 0), not all of 9A. Early sends contribute zero; all requests remain. Window blocking and owner work can coincide; declared priority makes an exclusive accounting view, not exclusive causation. Markers follow durability publication, so pre-marker sends do not directly prove pre-force sends.

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1424 / 6144 | 4.538 / 19.890 |
| H_S1 | 1644 / 6144 | 3.957 / 20.180 |
| H_AFTER | 1196 / 6144 | 6.155 / 79.165 |
| JRAFT | 3098 / 6144 | 0.973 / 7.214 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.041 / 6.297 |
| H_BEFORE | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.583 / 3.247 |
| H_BEFORE | pump other (`PUMP_OTHER`) | 0.257 / 2.239 |
| H_BEFORE | inbox append (`INBOX_APPEND`) | 0.241 / 4.019 |
| H_BEFORE | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.222 / 3.905 |
| H_BEFORE | previous outbound (`PREVIOUS_OUTBOUND`) | 0.216 / 3.998 |
| H_BEFORE | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.209 / 2.718 |
| H_BEFORE | commit check (`COMMIT_CHECK`) | 0.197 / 2.146 |
| H_BEFORE | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.180 / 2.648 |
| H_BEFORE | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.166 / 2.140 |
| H_BEFORE | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.161 / 4.414 |
| H_BEFORE | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.124 / 1.338 |
| H_BEFORE | current publication (`CURRENT_PUBLICATION`) | 0.123 / 2.135 |
| H_BEFORE | current preparation (`CURRENT_PREPARATION`) | 0.113 / 1.142 |
| H_BEFORE | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.110 / 2.065 |
| H_BEFORE | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.099 / 1.514 |
| H_BEFORE | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.078 / 1.901 |
| H_BEFORE | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.072 / 1.561 |
| H_BEFORE | inbox ack (`INBOX_ACK`) | 0.062 / 1.092 |
| H_BEFORE | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.053 / 1.368 |
| H_BEFORE | window transition (`WINDOW_TRANSITION`) | 0.052 / 1.008 |
| H_BEFORE | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.048 / 0.764 |
| H_BEFORE | owner other (`OWNER_OTHER`) | 0.025 / 0.393 |
| H_BEFORE | other preparation (`OTHER_PREPARATION`) | 0.024 / 0.544 |
| H_BEFORE | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.017 / 0.421 |
| H_BEFORE | inbox batch (`INBOX_BATCH`) | 0.013 / 0.262 |
| H_BEFORE | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.012 / 0.730 |
| H_BEFORE | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.012 / 0.371 |
| H_BEFORE | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.010 / 0.077 |
| H_BEFORE | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.005 / 0.040 |
| H_BEFORE | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.004 / 0.002 |
| H_BEFORE | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.003 / 0.057 |
| H_BEFORE | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.002 / 0.013 |
| H_BEFORE | storage completion (`STORAGE_COMPLETION`) | 0.001 / 0.000 |
| H_BEFORE | other publication (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_BEFORE | owner entry (`OWNER_ENTRY`) | 0.000 / 0.001 |
| H_AFTER | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.096 / 6.652 |
| H_AFTER | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 1.073 / 8.209 |
| H_AFTER | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.606 / 2.912 |
| H_AFTER | previous outbound (`PREVIOUS_OUTBOUND`) | 0.411 / 4.251 |
| H_AFTER | pump other (`PUMP_OTHER`) | 0.323 / 2.859 |
| H_AFTER | commit check (`COMMIT_CHECK`) | 0.314 / 3.032 |
| H_AFTER | inbox append (`INBOX_APPEND`) | 0.235 / 3.451 |
| H_AFTER | previous retry unresolved (`PREVIOUS_RETRY_UNRESOLVED`) | 0.207 / 0.000 |
| H_AFTER | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.203 / 2.985 |
| H_AFTER | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.159 / 1.728 |
| H_AFTER | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.143 / 2.564 |
| H_AFTER | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.142 / 1.739 |
| H_AFTER | current preparation (`CURRENT_PREPARATION`) | 0.141 / 1.564 |
| H_AFTER | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.130 / 2.948 |
| H_AFTER | current publication (`CURRENT_PUBLICATION`) | 0.124 / 1.530 |
| H_AFTER | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.121 / 1.678 |
| H_AFTER | owner other (`OWNER_OTHER`) | 0.112 / 1.495 |
| H_AFTER | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.083 / 1.947 |
| H_AFTER | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.070 / 0.868 |
| H_AFTER | inbox ack (`INBOX_ACK`) | 0.061 / 1.344 |
| H_AFTER | other preparation (`OTHER_PREPARATION`) | 0.058 / 1.034 |
| H_AFTER | window transition (`WINDOW_TRANSITION`) | 0.053 / 0.830 |
| H_AFTER | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.051 / 1.189 |
| H_AFTER | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.051 / 0.679 |
| H_AFTER | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.050 / 1.085 |
| H_AFTER | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.043 / 1.327 |
| H_AFTER | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.024 / 0.540 |
| H_AFTER | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.015 / 0.332 |
| H_AFTER | inbox batch (`INBOX_BATCH`) | 0.014 / 0.279 |
| H_AFTER | storage completion (`STORAGE_COMPLETION`) | 0.013 / 0.536 |
| H_AFTER | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.013 / 0.112 |
| H_AFTER | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.010 / 0.376 |
| H_AFTER | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.000 |
| H_AFTER | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.001 / 0.011 |
| H_AFTER | other publication (`OTHER_PUBLICATION`) | 0.001 / 0.000 |
| H_AFTER | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.001 |
| H_AFTER | owner entry (`OWNER_ENTRY`) | 0.000 / 0.001 |
| JRAFT | j before preparation (`J_BEFORE_PREPARATION`) | 0.724 / 6.536 |
| JRAFT | j send preparation (`J_SEND_PREPARATION`) | 0.249 / 2.982 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

### Position 5: retained detail reveals shifted costs

| Child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |
|---|---:|---:|---:|---|
| 5.N1 State installation → visible index 🧠 | 0.160 / 3.090 | 0.162 / 2.327 | 0.142 / 2.435 | N/A |
| 5.N2 Visible index → notification 🧵 | 0.227 / 3.333 | 0.039 / 0.768 | 0.033 / 0.752 | N/A |
| 5.N3 Notification → response decision 🧵 | 2.459 / 33.432 | 4.566 / 38.318 | 4.093 / 30.177 | N/A |
| 5.N4 Decision → this receipt retired/enqueued 🧠 | 0.170 / 1.954 | 0.208 / 2.240 | 0.185 / 2.304 | N/A |
| 5.N5 Retired/enqueued → delivery 🧵 | 0.530 / 6.103 | 1.013 / 7.618 | 0.865 / 6.045 | N/A |
| 5.N6 Delivery → caller completion 🧵🧠 | 0.046 / 0.780 | 0.053 / 0.830 | 0.052 / 0.886 | N/A |

The six parts close exactly to 5 per request; P99 values do not add. 5.N2 can include publication/pauses; 5.N3 starts at notification invocation and includes that call plus worker handoff; 5.N5 can include other cleanup and earlier callbacks. This matrix invokes production result notification through writeLocally. Its 5.N6 includes local callbacks, result decoding and Future completion, not a client RPC network return. J lacks H-specific barriers: N/A is not zero. Original cold 5.1–5.6 and deeper operations remain below.

| Exclusive child | Previous Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |
|---|---:|---:|---:|
| Before notice: later complete Apply | 0.000 / 0.000 | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: prior notifications | 0.000 / 0.000 | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: remainder including publication/probes/pauses | 0.227 / 3.333 | 0.039 / 0.768 | 0.033 / 0.752 |
| Notice to decision: other cleanup | 0.155 / 2.580 | 0.306 / 3.875 | 0.264 / 2.358 |
| Notice to decision: prior callbacks | 0.246 / 4.139 | 0.431 / 4.834 | 0.427 / 4.150 |
| Notice to decision: unattributed remainder | 2.058 / 29.497 | 3.829 / 30.360 | 3.402 / 25.464 |
| Own receipt: seven cleanup operations | 0.034 / 0.581 | 0.037 / 0.664 | 0.030 / 0.576 |
| Own receipt: decision/inter-operation remainder | 0.136 / 1.702 | 0.171 / 2.114 | 0.155 / 2.177 |
| Before delivery: other cleanup | 0.042 / 0.687 | 0.078 / 1.211 | 0.064 / 1.067 |
| Before delivery: prior callbacks excluding nested cleanup | 0.078 / 1.123 | 0.142 / 1.411 | 0.136 / 1.922 |
| Before delivery: unattributed remainder | 0.410 / 4.998 | 0.792 / 6.469 | 0.665 / 5.473 |

[Full correlated barrier evidence](delivery-barriers.json) · [Exclusive work partitions](delivery-wait-detail.json)

## Cold first writes and deeper children

Three fresh-JVM first writes per engine/probe profile. There is no previous business write, but startup includes election/NO_OP. With only three samples, P99/TPS are N/A and are not pooled with sustained load. Method self excludes observed children but includes unobserved calls, observer work and pauses; it is not CPU-instruction atomic cost.

Old/new internal classes are recorded only when present and invoked. Legacy PeerProtocolCodec.encode and new Encoding.writeTo are different implementation paths; a missing method is not zero time or evidence of acceleration. Compare common parent spans and agent-free E2E.

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 19.811 |
| probe-free | JRAFT | 1 | 14.118 |
| probe-free | JRAFT | 2 | 15.601 |
| probe-free | HYPERRAFT | 2 | 34.475 |
| probe-free | HYPERRAFT | 3 | 31.727 |
| probe-free | JRAFT | 3 | 11.857 |
| diagnostic | HYPERRAFT | 1 | 61.991 |
| diagnostic | JRAFT | 1 | 25.968 |
| diagnostic | JRAFT | 2 | 260.235 |
| diagnostic | HYPERRAFT | 2 | 351.515 |
| diagnostic | HYPERRAFT | 3 | 62.205 |
| diagnostic | JRAFT | 3 | 28.329 |

### HYPERRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 10.612 | 10.612 | `io.hyperraft.server.write.GroupWrites.accept` 7.326; `io.hyperraft.server.write.GroupWrites.receipt` 1.684; `UNOBSERVED` 0.601; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.431; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.177; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.163; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.104; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.024; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.023; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.023; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.017; `io.hyperraft.server.write.WriteResultStripe.accept` 0.017; `io.hyperraft.server.write.PendingWrites.admit` 0.015; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.005; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 10.612 → 10.946 | 0.334 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.306; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.028 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 10.946 → 12.926 | 1.980 | `UNOBSERVED` 1.980 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 12.926 → 16.790 | 3.864 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.467; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.323; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.809; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.230; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.017; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 🧮🧠 Business computation begin → end | 56.577 → 56.609 | 0.031 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.020; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.006; `io.hyperraft.benchmark.account.AccountComputation.result` 0.004; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.001 |
| 4.1 🧠 Computation done → state installed | 56.609 → 59.078 | 2.470 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.224; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.887; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.333; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.018; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.001 |
| 5.1 🧠 State installed → Apply marker | 59.078 → 59.666 | 0.588 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.351; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.150; `io.hyperraft.runtime.state.WriteApplication.applied` 0.028; `UNOBSERVED` 0.019; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.017; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 59.666 → 59.800 | 0.134 | `UNOBSERVED` 0.134 |
| 5.3 🧵 Result published → result worker consumes | 59.800 → 60.142 | 0.342 | `UNOBSERVED` 0.342 |
| 5.4 🧵🧠 Result consumed → response decision | 60.142 → 60.193 | 0.051 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.042; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 60.193 → 61.274 | 1.082 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.451; `io.hyperraft.server.write.WriteReceipt.delivery` 0.232; `io.hyperraft.server.write.WriteDeadlines.remove` 0.155; `io.hyperraft.server.write.PendingWrites.finish` 0.130; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.028; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.020; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.runtime.state.WriteApplication.close` 0.010; `io.hyperraft.server.write.WriteReceipt.close` 0.009; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.009; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.007; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.server.write.WriteResultStripe.drain` 0.004; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.server.write.WriteNotice.close` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 61.274 → 61.991 | 0.717 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.301; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.142; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.137; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.037; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.035; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.019; `io.hyperraft.observability.metric.ClientObservation.completed` 0.018; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.012; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 16.790 → 40.744 | 23.953 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 12.062; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.564; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.708; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.646; `UNOBSERVED` 1.311; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.325; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.216; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.205; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.169; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.136; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.108; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.093; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.066; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.037; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.026; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.024; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.023; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.018; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.016; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.015; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.013; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.010; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.010; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.009; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.008; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.004 |
| 7.1 💾🧵 Append start → durable marker | 40.744 → 43.056 | 2.312 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.902; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.124; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.079; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.041; `io.hyperraft.storage.log.FileLogStorage.append` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.029; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.020; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 16.790 → 38.722 | 21.931 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 12.062; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.564; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.693; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.622; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.216; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.180; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.169; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.108; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.079; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.049; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.032; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.016; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 38.722 → 48.575 | 9.854 | `UNOBSERVED` 9.854 |
| 9.3 🧵💾 First ACK → commit dispatch | 48.575 → 48.660 | 0.084 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.057; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.018; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.000 |
| 8.1 🌐 First-send marker → follower handling | 38.722 → 42.021 | 3.300 | `UNOBSERVED` 3.300 |
| 8.2 🧵 Follower handling → storage start | 42.021 → 42.348 | 0.327 | `UNOBSERVED` 0.327 |
| 8.3 💾🧵 Follower storage start → durable marker | 42.348 → 45.815 | 3.467 | `io.hyperraft.storage.file.DurableFileIo$1.force` 3.181; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.058; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.027; `io.hyperraft.storage.log.LogSegment.append` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.013; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.012; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 45.815 → 46.688 | 0.873 | `UNOBSERVED` 0.873 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 46.688 → 48.575 | 1.887 | `UNOBSERVED` 1.887 |
| 10.1 🧵 Commit dispatch → execution start | 48.660 → 48.813 | 0.154 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.054; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.006; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.002; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `UNOBSERVED` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 48.813 → 49.998 | 1.185 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.869; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.163; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.067; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.029; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.014; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 49.998 → 51.634 | 1.636 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 1.562; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.024; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 51.634 → 56.577 | 4.944 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.859; `UNOBSERVED` 2.071; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.006; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.006; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 42.348 → 45.815 | 3.467 | `io.hyperraft.storage.file.DurableFileIo$1.force` 3.181; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.058; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.027; `io.hyperraft.storage.log.LogSegment.append` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.013; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.012; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 42.832 → 46.926 | 4.094 | `io.hyperraft.storage.file.DurableFileIo$1.force` 3.755; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.101; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.068; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.048; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.041; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.014; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -4.944 ms, durable marker − Apply = -6.579 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 3.897 |
| driverToRuntime | 10.612 |
| offerToBatchDrain | 1.947 |
| serverToOffer | 0.334 |
| Observer marker lag (not additive) | 0.033 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 10.225 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.387 |
| 5.5 | `UNOBSERVED` | 0.573 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.031 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.057 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.013 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.161 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.239 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.003 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.003 |
| 5.6 | `UNOBSERVED` | 0.717 |

### JRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 2.766 | 2.766 | `io.hyperraft.benchmark.JraftAccountReplica.append` 0.767; `UNOBSERVED` 0.758; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.531; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.472; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.089; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.081; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.043; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.015; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.010 |
| 1.2 🧵 After apply call → log-manager admission | 2.766 → 3.290 | 0.524 | `UNOBSERVED` 0.451; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.074 |
| 3.1 🧮🧠 Business computation begin → end | 17.560 → 18.418 | 0.858 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.789; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.033; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.023; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 18.418 → 22.622 | 4.204 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.013; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.454; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.635; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.056; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.011 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 22.622 → 25.968 | 3.345 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.750; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.578; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.272; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.195; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.172; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.148; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.092; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.060; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.019; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.011 |
| 6.1 🧵 Admission → append storage start | 3.290 → 6.447 | 3.157 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.672; `UNOBSERVED` 0.371; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.097; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.011; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 7.1 💾🧵 Append start → durable marker | 6.447 → 7.221 | 0.774 | `org.rocksdb.RocksDB.write` 0.618; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.057; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.033; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.025; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 Admission → first send | 3.290 → 7.790 | 4.500 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.672; `UNOBSERVED` 1.715; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.097; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.011; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 7.790 → 16.225 | 8.435 | `UNOBSERVED` 8.435 |
| 9.3 🧵💾 First ACK → commit dispatch | 16.225 → 16.264 | 0.039 | `UNOBSERVED` 0.039 |
| 8.1 🌐💾 First send → first ACK (full 8) | 7.790 → 16.225 | 8.435 | `UNOBSERVED` 8.435 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 16.264 → 17.560 | 1.296 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.624; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.562; `UNOBSERVED` 0.062; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.030; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 13.777 → 14.600 | 0.823 | `org.rocksdb.RocksDB.write` 0.721; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.015; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.012; `UNOBSERVED` 0.006 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 14.259 → 14.840 | 0.581 | `org.rocksdb.RocksDB.write` 0.494; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.030; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.028; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.013; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.012; `UNOBSERVED` 0.005 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 2.766 |

### JRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 2.834 | 2.834 | `io.hyperraft.benchmark.JraftAccountReplica.append` 0.757; `UNOBSERVED` 0.715; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.632; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.459; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.085; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.073; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.058; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.040; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.015 |
| 1.2 🧵 After apply call → log-manager admission | 2.834 → 2.834 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 257.306 → 257.804 | 0.498 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.447; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.017; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 257.804 → 258.874 | 1.070 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.432; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.352; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.240; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.015; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.012; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.010; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.009 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 258.874 → 260.235 | 1.361 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.381; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.335; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.179; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.156; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.125; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.087; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.025; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.017; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.015; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.013; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.012; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.010; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.007 |
| 6.1 🧵 Admission → append storage start | 2.834 → 8.871 | 6.037 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.333; `UNOBSERVED` 1.584; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.109; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.005 |
| 7.1 💾🧵 Append start → durable marker | 8.871 → 253.990 | 245.119 | `org.rocksdb.RocksDB.write` 244.936; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.080; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.049; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.033; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.007 |
| 9.1 🧵🧠 Admission → first send | 2.834 → 6.071 | 3.237 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.151; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.080; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 6.071 → 255.888 | 249.817 | `UNOBSERVED` 249.817 |
| 9.3 🧵💾 First ACK → commit dispatch | 255.888 → 255.943 | 0.055 | `UNOBSERVED` 0.055 |
| 8.1 🌐💾 First send → first ACK (full 8) | 6.071 → 255.888 | 249.817 | `UNOBSERVED` 249.817 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 255.943 → 257.306 | 1.363 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.608; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.538; `UNOBSERVED` 0.167; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.031; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 12.337 → 254.266 | 241.928 | `org.rocksdb.RocksDB.write` 241.484; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.345; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.050; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.010; `UNOBSERVED` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 12.450 → 253.990 | 241.540 | `org.rocksdb.RocksDB.write` 241.467; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.021; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.009; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.008; `UNOBSERVED` 0.005 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 2.834 |

### HYPERRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 31.144 | 31.144 | `io.hyperraft.server.write.GroupWrites.accept` 16.549; `io.hyperraft.server.write.GroupWrites.receipt` 5.440; `UNOBSERVED` 4.059; `io.hyperraft.benchmark.account.AccountCodec.encode` 2.424; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 1.542; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.622; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.304; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.085; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.028; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.023; `io.hyperraft.server.write.WriteResultStripe.accept` 0.021; `io.hyperraft.server.write.PendingWrites.admit` 0.018; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 Runtime entry → offer call | 31.144 → 31.379 | 0.236 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.218; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.017 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 31.379 → 32.340 | 0.961 | `UNOBSERVED` 0.961 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 32.340 → 35.309 | 2.970 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.275; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.016; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.626; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.021; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.016; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.009; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 🧮🧠 Business computation begin → end | 330.928 → 330.973 | 0.045 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.033; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.006; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 4.1 🧠 Computation done → state installed | 330.973 → 334.921 | 3.948 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 3.599; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.288; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.021; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.011; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 334.921 → 342.631 | 7.710 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 3.850; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 3.172; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.371; `UNOBSERVED` 0.239; `io.hyperraft.runtime.state.WriteApplication.applied` 0.040; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.019; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply marker → result publication | 342.631 → 342.909 | 0.278 | `UNOBSERVED` 0.278 |
| 5.3 🧵 Result published → result worker consumes | 342.909 → 343.941 | 1.032 | `UNOBSERVED` 1.032 |
| 5.4 🧵🧠 Result consumed → response decision | 343.941 → 344.518 | 0.576 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.564; `io.hyperraft.server.write.PendingWrites.drain` 0.007; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.003 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 344.518 → 346.227 | 1.709 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.742; `io.hyperraft.server.write.WriteDeadlines.remove` 0.408; `io.hyperraft.server.write.WriteReceipt.delivery` 0.278; `io.hyperraft.server.write.PendingWrites.finish` 0.118; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.054; `io.hyperraft.server.write.WriteReceipt.close` 0.020; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.019; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.010; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.007; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 346.227 → 351.515 | 5.288 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 3.802; `io.hyperraft.benchmark.account.AccountCodec.readResult` 1.048; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.143; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.140; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.059; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.037; `io.hyperraft.observability.metric.ClientObservation.completed` 0.027; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 35.309 → 60.015 | 24.705 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.133; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.973; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.789; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.137; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.778; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.621; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.442; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.400; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.355; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.287; `UNOBSERVED` 0.210; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.147; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.057; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.048; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.036; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.032; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.031; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.029; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.027; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.017; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.013; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.012; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.010; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.008; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.004; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.003 |
| 7.1 💾🧵 Append start → durable marker | 60.015 → 308.479 | 248.464 | `io.hyperraft.storage.file.DurableFileIo$1.force` 247.701; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.359; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.148; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.125; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.032; `io.hyperraft.storage.log.FileLogStorage.append` 0.025; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.022; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.006; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 35.309 → 57.792 | 22.482 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.133; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.973; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.768; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.117; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.371; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.338; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.338; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.136; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.047; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.038; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.036; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.031; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.029; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.019; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.017; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.008; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 57.792 → 312.475 | 254.683 | `UNOBSERVED` 254.683 |
| 9.3 🧵💾 First ACK → commit dispatch | 312.475 → 313.215 | 0.740 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.372; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.318; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.030; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.015; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.000 |
| 8.1 🌐 First-send marker → follower handling | 57.792 → 60.875 | 3.083 | `UNOBSERVED` 3.083 |
| 8.2 🧵 Follower handling → storage start | 60.875 → 61.088 | 0.214 | `UNOBSERVED` 0.214 |
| 8.3 💾🧵 Follower storage start → durable marker | 61.088 → 308.311 | 247.223 | `io.hyperraft.storage.file.DurableFileIo$1.force` 246.557; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.171; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.116; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.113; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.091; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.030; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.007; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 308.311 → 308.627 | 0.316 | `UNOBSERVED` 0.316 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 308.627 → 312.475 | 3.847 | `UNOBSERVED` 3.847 |
| 10.1 🧵 Commit dispatch → execution start | 313.215 → 313.582 | 0.367 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.162; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.104; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.020; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.013; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.011; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `UNOBSERVED` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 313.582 → 320.866 | 7.284 | `io.hyperraft.storage.file.DurableFileIo$1.force` 6.878; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.251; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.062; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.051; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.010; `io.hyperraft.storage.log.FileLogStorage.commit` 0.006; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 320.866 → 321.255 | 0.389 | `UNOBSERVED` 0.240; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.067; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.042; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.023; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.001 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 321.255 → 330.928 | 9.673 | `io.hyperraft.benchmark.account.AccountCodec.decode` 7.413; `UNOBSERVED` 2.240; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.010; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.009; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 61.088 → 308.311 | 247.223 | `io.hyperraft.storage.file.DurableFileIo$1.force` 246.557; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.171; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.116; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.113; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.091; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.030; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.007; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 62.198 → 321.044 | 258.846 | `io.hyperraft.storage.file.DurableFileIo$1.write` 246.611; `io.hyperraft.storage.file.DurableFileIo$1.force` 11.743; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.185; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.145; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.027; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.025; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.025; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.020; `io.hyperraft.storage.log.LogSegment.append` 0.019; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.015; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.013; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.011; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -9.673 ms, durable marker − Apply = -10.062 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 3.007 |
| driverToRuntime | 31.144 |
| offerToBatchDrain | 0.923 |
| serverToOffer | 0.236 |
| Observer marker lag (not additive) | 0.038 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 27.896 |
| 1.1 | `WRITE_RESULT_RESERVE` | 3.248 |
| 5.5 | `UNOBSERVED` | 0.864 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.034 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.097 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.001 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.414 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.284 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.006 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.008 |
| 5.6 | `UNOBSERVED` | 5.288 |

### HYPERRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 22.211 | 22.211 | `io.hyperraft.server.write.GroupWrites.accept` 15.269; `io.hyperraft.server.write.GroupWrites.receipt` 4.121; `UNOBSERVED` 1.098; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.690; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.297; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.186; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.184; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.117; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.107; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.074; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.025; `io.hyperraft.server.write.WriteResultStripe.accept` 0.017; `io.hyperraft.server.write.PendingWrites.admit` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.006; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 22.211 → 22.573 | 0.361 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.342; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.019 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 22.573 → 23.411 | 0.839 | `UNOBSERVED` 0.839 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 23.411 → 23.890 | 0.478 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.216; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.158; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.060; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.014; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.011; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.007 |
| 3.1 🧮🧠 Business computation begin → end | 49.993 → 50.375 | 0.382 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.336; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.020; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.012 |
| 4.1 🧠 Computation done → state installed | 50.375 → 53.632 | 3.258 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.258; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.592; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.358; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.013; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.010 |
| 5.1 🧠 State installed → Apply marker | 53.632 → 57.965 | 4.333 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 3.352; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.625; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.211; `UNOBSERVED` 0.078; `io.hyperraft.runtime.state.WriteApplication.applied` 0.030; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply marker → result publication | 57.965 → 58.048 | 0.082 | `UNOBSERVED` 0.082 |
| 5.3 🧵 Result published → result worker consumes | 58.048 → 58.498 | 0.450 | `UNOBSERVED` 0.450 |
| 5.4 🧵🧠 Result consumed → response decision | 58.498 → 58.548 | 0.050 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.041; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 58.548 → 59.896 | 1.348 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.536; `io.hyperraft.server.write.WriteReceipt.delivery` 0.316; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.246; `io.hyperraft.server.write.PendingWrites.finish` 0.125; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.026; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.019; `io.hyperraft.server.write.WriteDeadlines.remove` 0.017; `io.hyperraft.runtime.state.WriteApplication.close` 0.011; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.011; `io.hyperraft.server.write.PendingWrites.drain` 0.011; `io.hyperraft.server.write.WriteReceipt.close` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 59.896 → 62.205 | 2.309 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.609; `io.hyperraft.observability.metric.ClientObservation.completed` 0.553; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.470; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.413; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.179; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.035; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.014; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 23.890 → 43.942 | 20.053 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 10.702; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.809; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 2.096; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 1.074; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.000; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.648; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.480; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.359; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.232; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.216; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.101; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.083; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.033; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.027; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.019; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.015; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.013; `UNOBSERVED` 0.011; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.008; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 43.942 → 46.223 | 2.281 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.814; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.118; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.109; `io.hyperraft.storage.log.FileLogStorage.append` 0.060; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.042; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.038; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.035; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 23.890 → 41.885 | 17.996 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 10.702; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.791; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 2.096; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.982; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.434; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.415; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.213; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.098; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.066; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.033; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.027; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.019; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.013; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.008; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 41.885 → 47.282 | 5.397 | `UNOBSERVED` 5.397 |
| 9.3 🧵💾 First ACK → commit dispatch | 47.282 → 47.344 | 0.062 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.039; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 41.885 → 43.021 | 1.136 | `UNOBSERVED` 1.136 |
| 8.2 🧵 Follower handling → storage start | 43.021 → 43.308 | 0.287 | `UNOBSERVED` 0.287 |
| 8.3 💾🧵 Follower storage start → durable marker | 43.308 → 44.605 | 1.297 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.934; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.061; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.054; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 44.605 → 44.816 | 0.211 | `UNOBSERVED` 0.211 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 44.816 → 47.282 | 2.467 | `UNOBSERVED` 2.467 |
| 10.1 🧵 Commit dispatch → execution start | 47.344 → 47.758 | 0.413 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.314; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.059; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.008 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 47.758 → 48.155 | 0.397 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.273; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.038; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.028; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 48.155 → 49.138 | 0.983 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.817; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.111; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.011; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.001 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 49.138 → 49.993 | 0.855 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.528; `UNOBSERVED` 0.287; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.018; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 43.600 → 44.726 | 1.126 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.848; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.068; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.042; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.041; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.027; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 43.308 → 44.605 | 1.297 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.934; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.061; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.054; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -0.855 ms, durable marker − Apply = -1.838 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 0.516 |
| driverToRuntime | 22.211 |
| offerToBatchDrain | 0.800 |
| serverToOffer | 0.361 |
| Observer marker lag (not additive) | 0.038 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 20.607 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.605 |
| 5.5 | `UNOBSERVED` | 0.670 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.272 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.053 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.021 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.322 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.003 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 2.309 |

### JRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 2.943 | 2.943 | `io.hyperraft.benchmark.JraftAccountReplica.append` 0.825; `UNOBSERVED` 0.734; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.678; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.462; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.094; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.082; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.046; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.014; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 After apply call → log-manager admission | 2.943 → 2.943 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 18.328 → 20.119 | 1.791 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 1.710; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.040; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 20.119 → 22.471 | 2.352 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.534; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.434; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.309; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.032; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.019; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.014; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 22.471 → 28.329 | 5.858 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.444; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.023; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.577; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.574; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.501; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.332; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.290; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.025; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.024; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.024; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.019; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.013; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.012 |
| 6.1 🧵 Admission → append storage start | 2.943 → 9.167 | 6.225 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.299; `UNOBSERVED` 1.819; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.093; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 7.1 💾🧵 Append start → durable marker | 9.167 → 9.736 | 0.569 | `org.rocksdb.RocksDB.write` 0.411; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.058; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.042; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.032; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 Admission → first send | 2.943 → 6.831 | 3.888 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.809; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.073; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 6.831 → 15.898 | 9.067 | `UNOBSERVED` 9.067 |
| 9.3 🧵💾 First ACK → commit dispatch | 15.898 → 15.935 | 0.037 | `UNOBSERVED` 0.037 |
| 8.1 🌐💾 First send → first ACK (full 8) | 6.831 → 15.898 | 9.067 | `UNOBSERVED` 9.067 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 15.935 → 18.328 | 2.393 | `io.hyperraft.benchmark.account.AccountCodec.decode` 1.178; `UNOBSERVED` 0.595; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.568; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 14.026 → 14.529 | 0.503 | `org.rocksdb.RocksDB.write` 0.410; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.030; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 14.658 → 15.032 | 0.374 | `org.rocksdb.RocksDB.write` 0.301; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.019; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.012; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.011; `UNOBSERVED` 0.007 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 2.943 |

Complete calls, CPU values and JVM overlaps remain in single-summary.json. Temporal JVM overlap is correlation, not additive time or automatic causation.


## Implementation and adoption boundary

This run isolates A’s ancillary State work and B’s same-turn replication on top; accepted-memory replication, active notification and autonomous disk consumption are existing capabilities. Window tuning, larger budgets, transport replacement and removing leader-local durability were not implemented here. Only observed improvements count as benefits; regressions retain workload/percentile scope rather than disproving an entire mechanism. Dedicated, multi-host and further low-load fairness measurements are NOT RUN.

[Physical counters](physical-counters.json) · [Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)