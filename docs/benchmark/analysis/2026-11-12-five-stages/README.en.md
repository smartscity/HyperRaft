# Five-stage write optimization: overview, steps and causes

<!-- publication-summary:start -->

## Measured conclusion: modest gains, still behind JRaft

All five structural changes are implemented. Actions completed 63 sustained cases and 12 cold writes; the complete raw artifact was independently reprocessed. Old reports remain intact. Comparisons below use controls from this same run.

Report date: 2026-11-13 (Asia/Singapore); measurement date: 2026-11-12 UTC. Final production checkpoint: `64754ff`; measured source/common harness: `2d6bd06`. Current production, build and benchmark Java inputs match. Later publication changes affect only reports/offline tooling; unrelated pre-existing historical-document edits did not enter the measurement.

| Workload / metric | H before | H final | JRaft | H final vs before | H final vs J |
|---|---:|---:|---:|---:|---:|
| fixed-default · Mean (ms) | 20.077 | 19.379 | 12.439 | -3.48% | +55.79% |
| fixed-default · P99 (ms) | 61.032 | 56.489 | 30.054 | -7.44% | +87.96% |
| fixed-default · CPU (ms/request) | 0.646 | 0.641 | 0.403 | -0.76% | +59.19% |
| fixed-default · Heap (KiB/request) | 19.723 | 19.343 | 15.717 | -1.92% | +23.07% |
| fixed-history · Mean (ms) | 12.829 | 12.586 | 7.453 | -1.90% | +68.88% |
| fixed-history · P99 (ms) | 23.637 | 26.712 | 15.623 | +13.01% | +70.98% |
| fixed-history · CPU (ms/request) | 0.400 | 0.392 | 0.241 | -2.03% | +62.84% |
| fixed-history · Heap (KiB/request) | 19.555 | 19.054 | 15.717 | -2.56% | +21.23% |

**Not all five changes improve performance.** S1 reduces commit queueing without an E2E gain; S2 improves means more consistently. S3 has workload tradeoffs. S4 saves only about 0.36 / 0.46 KiB of heap per request, with nearly unchanged default-workload mean. S5 improves default work but regresses pooled history mean and P99. Adjacent checkpoints and all three trial directions appear below; cumulative changes are not isolated ablations.

**Position 10 has materially improved.** Its diagnostic mean falls 2.181→0.915 ms and P99 18.178→4.329 ms. Per-request 10+11 also falls 3.011→2.084 ms, so this is not merely moving time into position 11. Position 1 still spends 4.003 ms from offer entry to common batch drain, including offer/drain work. Most of the position-9 gap precedes first send: H 7.970 versus J 2.939 ms.

**Position 9 is not the only E2E problem.** In diagnostics, 9 adds 6.001 ms while 12 saves 5.957 ms; admission-to-business-start differs by only 0.043 ms. Of the 26.643 ms diagnostic E2E gap, result delivery (5) contributes 22.763 ms, about 85.44%. This locates the diagnostic difference; it does not allocate the 6.940 ms agent-free E2E gap.

![Exclusive sequential partition of diagnostic E2E](sequential.en.svg)

[Run-specific causes, physical counts and next steps](findings.en.md) · [Final qualification and visual evidence](publication/qualification.json)

All positions 1–12, child spans and cold method details remain below. CPU/heap counts cover the whole process. This run establishes neither multi-host capacity, a production SLA, nor zero-copy/zero-GC.

<!-- publication-summary:end -->

This report uses one 63-case sustained matrix and 12 cold first writes. Evidence identifies run status, source and raw records; report generation is not another measurement.

Three replicas share one JVM on a hosted GitHub Actions runner. Both submit the same account business through embedded APIs and await actual Apply results; replication uses Aeron versus Bolt/TCP. This compares implementations, not dedicated capacity, multi-host RTT or a production SLA.

The protocol owner advances Raft: admission, ACKs, storage receipts and commit checks. State-machine workers execute committed business work; storage workers persist logs and commit progress.

[GitHub Actions](https://github.com/smartscity/HyperRaft/actions/runs/43258599799) · [Evidence](evidence.md) · [Raw pooled stages](pooled-stages.json) · [Raw fixed work](pooled-fixed.json)

| Checkpoint | Source commit |
|---|---|
| before | `814266c02da33b738078fe6ee0e929b190d058f4` |
| r5 | `2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa` |
| s1 | `a33b9bc95529cc23acc1649ca4722711421b7592` |
| s2 | `ac5871fad94f87af3911dc49787e1b423773b645` |
| s3 | `3a8def2266e4d31fa7cd2ddae7021e495fcb9d83` |
| s4 | `5ac24970817dc5b032bfdbf5994fbddc0b92acf7` |

Settings: 1 Group / 3 replicas; W1; 32 entries/batch; 49,152 bytes/RPC; JRaft 1.4.1 applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. Three rotated repetitions per variant/workload.

## Overview: agent-free end-to-end and resource cost

Pool 3 × 4096 raw requests per workload after 512 warmup; history adds 4096 prior operations. Recompute P99/P99.9 from pooled requests. TPS = total requests / summed elapsed time. CPU and allocation are process-wide deltas per request, including driver, three replicas and background threads, not individual-stage costs. GC is a count/time counter; zero collections imply neither zero allocation nor a zero-GC design.

Fixed workloads have no Java agent or stage probes, but production counters remain enabled by benchmark.observe=true and contribute overhead. The 512 warmup requests use a separate fleet in the same JVM; the measured fleet is rebuilt, and the 4096 history operations precede physical/resource counter baselines, so warmup does not establish that JIT, GC or fresh-fleet initialization effects have disappeared.

`allocatedBytes` is the JVM ThreadMXBean cumulative thread heap-allocation counter. It excludes retained direct buffers, native memory and mmap. Even a heap-allocation reduction in S4 does not establish zero total allocation or zero GC; direct and mapped resource lifecycles need separate evidence.

| Workload | Variant | TPS | Mean / P99 ms | P99.9 ms | CPU ms/request | Allocated KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 2944.1 | 20.077 / 61.032 | 95.435 | 0.646 | 19.723 | 6.000 / 176.000 |
| fixed-default | H_AFTER | 2983.3 | 19.379 / 56.489 | 70.032 | 0.641 | 19.343 | 6.000 / 137.000 |
| fixed-default | JRAFT | 4815.0 | 12.439 / 30.054 | 47.307 | 0.403 | 15.717 | 6.000 / 64.000 |

**fixed-default:** Current H versus old H: mean -0.698 ms / -3.48%, P99 -4.543 ms / -7.44%; current H versus J: mean +6.940 ms / +55.79%, P99 +26.435 ms / +87.96%.

| Workload | Variant | TPS | Mean / P99 ms | P99.9 ms | CPU ms/request | Allocated KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|---:|
| fixed-history | H_BEFORE | 4741.1 | 12.829 / 23.637 | 26.053 | 0.400 | 19.555 | 6.000 / 32.000 |
| fixed-history | H_AFTER | 4810.6 | 12.586 / 26.712 | 34.131 | 0.392 | 19.054 | 6.000 / 37.000 |
| fixed-history | JRAFT | 8014.1 | 7.453 / 15.623 | 27.587 | 0.241 | 15.717 | 3.000 / 19.000 |

**fixed-history:** Current H versus old H: mean -0.244 ms / -1.90%, P99 +3.075 ms / +13.01%; current H versus J: mean +5.133 ms / +68.88%, P99 +11.089 ms / +70.98%.

### Individual repetitions retain dispersion

| Workload | Variant | Trial | TPS | Mean / P99 ms |
|---|---|---:|---:|---:|
| fixed-default | H_BEFORE | 1 | 2994.4 | 19.815 / 51.978 |
| fixed-default | H_S1 | 1 | 2898.6 | 20.849 / 68.957 |
| fixed-default | H_S2 | 1 | 3041.2 | 20.050 / 66.436 |
| fixed-default | H_S3 | 1 | 3112.1 | 19.026 / 59.958 |
| fixed-default | H_S4 | 1 | 2984.0 | 19.907 / 62.308 |
| fixed-default | H_AFTER | 1 | 3122.4 | 19.149 / 54.139 |
| fixed-default | JRAFT | 1 | 5460.7 | 10.871 / 27.531 |
| fixed-default | H_S4 | 2 | 3163.8 | 18.992 / 51.600 |
| fixed-default | JRAFT | 2 | 4451.1 | 13.717 / 31.143 |
| fixed-default | H_S3 | 2 | 2952.4 | 20.348 / 60.207 |
| fixed-default | H_BEFORE | 2 | 3089.9 | 19.196 / 85.827 |
| fixed-default | H_AFTER | 2 | 2999.8 | 18.976 / 67.087 |
| fixed-default | H_S1 | 2 | 2903.8 | 20.563 / 80.704 |
| fixed-default | H_S2 | 2 | 2999.4 | 19.593 / 84.588 |
| fixed-default | H_AFTER | 3 | 2841.0 | 20.011 / 53.638 |
| fixed-default | H_S2 | 3 | 3085.6 | 19.205 / 55.448 |
| fixed-default | JRAFT | 3 | 4645.6 | 12.729 / 39.435 |
| fixed-default | H_S1 | 3 | 3097.1 | 19.101 / 58.453 |
| fixed-default | H_S3 | 3 | 2817.6 | 21.028 / 69.690 |
| fixed-default | H_S4 | 3 | 2778.0 | 21.476 / 61.658 |
| fixed-default | H_BEFORE | 3 | 2767.0 | 21.220 / 58.946 |
| fixed-history | H_BEFORE | 1 | 5279.3 | 11.710 / 19.842 |
| fixed-history | H_S1 | 1 | 4612.6 | 13.314 / 25.802 |
| fixed-history | H_S2 | 1 | 4740.8 | 12.995 / 24.122 |
| fixed-history | H_S3 | 1 | 4997.6 | 12.329 / 23.295 |
| fixed-history | H_S4 | 1 | 4830.6 | 12.584 / 23.521 |
| fixed-history | H_AFTER | 1 | 4923.1 | 12.445 / 27.965 |
| fixed-history | JRAFT | 1 | 7657.0 | 7.816 / 22.822 |
| fixed-history | H_S4 | 2 | 5259.2 | 11.604 / 19.635 |
| fixed-history | JRAFT | 2 | 7922.6 | 7.528 / 15.671 |
| fixed-history | H_S3 | 2 | 4694.5 | 13.029 / 25.218 |
| fixed-history | H_BEFORE | 2 | 4545.7 | 13.490 / 24.674 |
| fixed-history | H_AFTER | 2 | 4698.5 | 12.682 / 23.684 |
| fixed-history | H_S1 | 2 | 4768.9 | 12.565 / 24.148 |
| fixed-history | H_S2 | 2 | 4630.2 | 13.128 / 21.677 |
| fixed-history | H_AFTER | 3 | 4815.5 | 12.630 / 22.267 |
| fixed-history | H_S2 | 3 | 4624.7 | 13.081 / 24.214 |
| fixed-history | JRAFT | 3 | 8509.4 | 7.013 / 12.849 |
| fixed-history | H_S1 | 3 | 4499.5 | 13.649 / 25.791 |
| fixed-history | H_S3 | 3 | 4691.0 | 12.957 / 25.613 |
| fixed-history | H_S4 | 3 | 4645.1 | 13.107 / 30.982 |
| fixed-history | H_BEFORE | 3 | 4477.1 | 13.288 / 24.035 |

## Five checkpoints: where results improve or regress

These are cumulative checkpoints: baseline → S1 → S2 → S3 → S4 → final. Each row compares adjacent versions; negative latency/CPU/allocation and positive TPS deltas indicate reductions/increases respectively. This estimates adding a stage on top of earlier stages, not an isolated component ablation. Interactions and other orders remain UNKNOWN; three repeats do not generalize to every workload.

Lower-count columns compare adjacent versions at the same workload/repetition number, retaining directions across three JVM runs rather than declaring stable benefit from a pooled mean. This is not a significance test. The 6144/12288 requests share batches, threads and JVM runs, so they are not that many independent experiments. Raw trial deltas are in [stage-increments.json](stage-increments.json).

S3 also changes the effective per-turn cap: old ordinary inbox drain could admit one batch plus four in the progress loop, up to five in total. The new total cap is four. A mixed drain conservatively consumes one possible append opportunity even if it only handles peer/control work; unused allowance is not recycled. This bounded-fairness change does not keep every effective parameter identical. Evaluate realized batch sizes, positions 1/9 and agent-free CPU, including regressions.

S3 also corrects timing classification: S2 typed COMMIT recorded COMMIT_IO_BEGIN after term/localLast checks; S3 records execute entry, moving those checks from 10 into 11. The old opaque baseline COMMIT did not repeat the worker term check. Do not interpret all S2→S3 position-10 reductions or position-11 increases as speed changes. Below, sum 10+11 for each request before recomputing quantiles, preserving dispatch-to-durability closure alongside agent-free E2E.

S4 delegates some encoding work to the network thread. H records SENT after peers.replicate returns: the old path encoded the outer frame synchronously; S4 prepares/enqueues it and network poll executes writeTo. Some cost may move from 9A into 8.1, but poll can run first, so neither all cost nor a fixed proportion necessarily moves. Judge S3→S4 using 8.1, total position 9, and agent-free E2E, CPU and heap allocation—not a 9A reduction alone.

S5 supports two combinations: compatible increasing same-term commit targets that have not started can force their maximum together; an adjacent compatible append can also publish its data and the already-durable commit prefix together. Executing targets never upgrade, and commits flush without a following append. Original receipts remain separate and FIFO. An earlier receipt may wake State to consume the forced maximum before its own later receipt is collected; the corrected position-12 view identifies that legal ordering.

| Stage | Change | Workload | Δ Mean ms | Δ P99 ms | Mean / P99 lower trials | Δ TPS | Δ CPU ms/request | Δ allocated KiB/request |
|---|---|---|---:|---:|---:|---:|---:|---:|
| S1 H_BEFORE → H_S1 | Start an idle COMMIT consumer promptly | fixed-default | +0.094 | +14.880 | 1/3 · 2/3 | +19.6 | -0.003 | +0.013 |
| S1 H_BEFORE → H_S1 | Start an idle COMMIT consumer promptly | fixed-history | +0.347 | +2.101 | 1/3 · 1/3 | -116.7 | +0.009 | +0.033 |
| S2 H_S1 → H_S2 | Separate commit disk progress from receipt collection | fixed-default | -0.555 | -7.385 | 2/3 · 2/3 | +78.0 | -0.006 | -0.325 |
| S2 H_S1 → H_S2 | Separate commit disk progress from receipt collection | fixed-history | -0.108 | -2.196 | 2/3 · 3/3 | +40.2 | -0.002 | +0.047 |
| S3 H_S2 → H_S3 | Fair owner-turn opportunities and active wakeup | fixed-default | +0.518 | -5.409 | 1/3 · 2/3 | -85.8 | +0.012 | +0.326 |
| S3 H_S2 → H_S3 | Fair owner-turn opportunities and active wakeup | fixed-history | -0.297 | +1.416 | 3/3 · 1/3 | +125.5 | -0.011 | -0.175 |
| S4 H_S3 → H_S4 | Reuse transport encoding buffers | fixed-default | -0.009 | -2.187 | 1/3 · 2/3 | +11.0 | -0.006 | -0.359 |
| S4 H_S3 → H_S4 | Reuse transport encoding buffers | fixed-history | -0.340 | -1.464 | 1/3 · 1/3 | +108.3 | -0.010 | -0.455 |
| S5 H_S4 → H_AFTER | Coalesce pending commit targets and fuse compatible append publication | fixed-default | -0.746 | -4.442 | 3/3 · 2/3 | +16.4 | -0.002 | -0.035 |
| S5 H_S4 → H_AFTER | Coalesce pending commit targets and fuse compatible append publication | fixed-history | +0.154 | +3.217 | 2/3 · 1/3 | -87.8 | +0.006 | +0.049 |

Below are diagnostic stage deltas including agent cost; these do not replace agent-free E2E effects.

| Stage | Δ 1 Mean / P99 ms | Δ 9 Mean / P99 ms | Δ 10 Mean / P99 ms | Δ 10+11 Mean / P99 ms | Δ 12 Mean / P99 ms |
|---|---:|---:|---:|---:|---:|
| S1 | +0.054 / -12.876 | +0.131 / -0.764 | -0.826 / -11.425 | -0.781 / -11.785 | -0.970 / -14.095 |
| S2 | -0.201 / +2.941 | -1.187 / -8.626 | -0.094 / -0.449 | -0.191 / +0.796 | -1.026 / -11.180 |
| S3 | -1.238 / -7.446 | -0.452 / +0.734 | -0.044 / +0.987 | -0.001 / -0.579 | -0.083 / +4.288 |
| S4 | +0.975 / +8.929 | +1.855 / +2.256 | +0.306 / +0.226 | +0.298 / +0.624 | +1.023 / -9.851 |
| S5 | -0.358 / +8.833 | -1.447 / +4.967 | -0.608 / -3.187 | -0.252 / -1.660 | -0.631 / +10.324 |

## Overview: resource positions side by side

![Core resource-position latency](overview.en.svg)

The chart pools 3 × 2048 diagnostic requests per variant. Each position has its own mean/P99; never add percentiles. Positions 1–5 partition E2E, equivalently 1→9→12→3→4→5; 2 = 9 + 12; 9 includes 8 and overlaps 6/7. Position 12 counts only the request-wait portions of 10/11. When Apply precedes the durable marker, full 11 extends beyond 12; the late marker is separate, not additional request waiting. Original full 10/11 and parent 12 timings remain. Final fused storage commands may make 7 and 11 cover the same physical work: do not add them as total disk cost. J 10/11 are structural N/A, not zero. 🧵=handoff/queue, 💾=persistence, 🌐=transport/peer, 🧠=memory, 🧮=computation. JVM spikes require specific same-thread pause evidence; icons do not prove causality.

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 Admission / queue<br/>5.099 ms Mean / 44.915 ms P99"]
    H3["3. 🧮 Business computation<br/>0.063 ms Mean / 1.026 ms P99"]
    H4["4. 🧠 Install state<br/>0.055 ms Mean / 0.865 ms P99"]
    H5["5. 🧵 Return business result<br/>22.896 ms Mean / 142.893 ms P99"]
    H6["6. 🧵 Append storage queue<br/>2.619 ms Mean / 13.647 ms P99"]
    H7["7. 💾 Log persistence<br/>2.515 ms Mean / 12.632 ms P99"]
    H8["8. 🌐 Follower queue, disk and ACK<br/>11.958 ms Mean / 38.178 ms P99"]
    H9["9. 🧵 Send and durable quorum<br/>20.713 ms Mean / 54.319 ms P99"]
    H10["10. 🧵 Commit storage queue<br/>0.915 ms Mean / 4.329 ms P99"]
    H11["11. 💾 Commit persistence<br/>1.169 ms Mean / 5.110 ms P99<br/>Full 11; a late marker tail may extend beyond 12"]
    H12["12. 🧵 Commit dispatch to business start<br/>9.951 ms Mean / 52.083 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "includes" .-> H8
    H9 -. "overlaps" .-> H6 --> H7
    H12 -. "request-wait portion only" .-> H10 --> H11
    H7 -. "fused work may overlap; do not add" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 Admission / queue<br/>1.194 ms Mean / 7.963 ms P99"]
    J3["3. 🧮 Business computation<br/>0.106 ms Mean / 3.488 ms P99"]
    J4["4. 🧠 Install state<br/>0.079 ms Mean / 2.434 ms P99"]
    J5["5. 🧵 Return business result<br/>0.134 ms Mean / 3.527 ms P99"]
    J6["6. 🧵 Append storage queue<br/>0.885 ms Mean / 8.199 ms P99"]
    J7["7. 💾 Log persistence<br/>1.488 ms Mean / 6.487 ms P99"]
    J8["8. 🌐 Follower queue, disk and ACK<br/>11.684 ms Mean / 31.211 ms P99"]
    J9["9. 🧵 Send and durable quorum<br/>14.712 ms Mean / 39.866 ms P99"]
    J10["10. 🧵 Commit storage queue<br/>N/A"]
    J11["11. 💾 Commit persistence<br/>N/A"]
    J12["12. 🧵 Commit dispatch to business start<br/>15.908 ms Mean / 67.768 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "includes" .-> J8
    J9 -. "overlaps" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.en.mmd) · [SVG](flow.en.svg)

## Details: all twelve positions

### 1. Submission / admission queue

<!-- position-evidence:1:start -->
**This run’s evidence.** Corrected offer-entry→common-drain is still 4.003 ms, 78.51% of this parent, including offer/drain execution. Observer lag is only 0.172 ms. The single-APPEND restriction is already removed; the remaining target is admission opportunities competing with ACK/control work, not another idle wakeup.
<!-- position-evidence:1:end -->

**What the request does or waits for.** The caller submits into a bounded queue; the request then waits for the protocol owner to take its batch, validate it and reserve log indices.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 5.867 / 44.533 | 5.099 / 44.915 | 1.194 / 7.963 | +3.905 ms / +327.02% | -0.768 ms / -13.09% |

**Gains and gaps.** Mean is lower and P99 is higher versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** Requests enter a bounded queue; one protocol owner validates and reserves indices. Admission shares this owner with ACKs, storage receipts and commit checks. J also batches in its Apply consumer, while replicators and disk consumers progress independently; locks, capacity and scheduling still apply. J ends position 1 at log-manager entry, earlier than H index reservation, so owner work cannot explain the entire gap. H already admits batches while earlier disk work runs; the old single-APPEND explanation no longer applies.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Inspect corrected enqueue-to-common-drain and drain-to-reservation. If the first is high, correlate queued ACK/APPEND work, per-turn opportunities and control barriers; if the second is high, inspect reservation and observer loops. Budget increases also require cross-Group fairness checks.

**Tried / ruled-out scope.** S3 reserves work opportunities, alternates small batches and actively wakes the owner; see S2→S3. Schema 2 repairs observation only. An old isolated-wakeup result does not rule out this combination; a larger turn budget was not isolated.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. Accepted to business Apply

<!-- position-evidence:2:start -->
**This run’s evidence.** Position 9 adds 6.001 ms versus J, while 12 saves 5.957 ms. This parent differs by only 0.043 ms; position 9 alone does not describe the complete consensus-to-Apply wait.
<!-- position-evidence:2:end -->

**What the request does or waits for.** The log is admitted but business computation has not started; replication, durability and business-worker handoff remain.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 33.452 / 124.278 | 30.664 / 96.692 | 30.620 / 90.869 | +0.043 ms / +0.14% | -2.789 ms / -8.34% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** This is the total admission-to-Apply wait, not separate work. Positions 9 and 12 partition it exactly.

**Evidence status.** Timing containment is confirmed.

**Concrete next step.** Optimize the largest exclusive child in 9/12; moving a wait between positions is not removing it.

**Tried / ruled-out scope.** The five ordered changes affect this container through 9 and 12; there is no separate position-2 operation. Adjacent increments are measured; interactions remain UNKNOWN.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. Business computation

<!-- position-evidence:3:start -->
**This run’s evidence.** H is 0.063 ms versus J at 0.106 ms. The account algorithm is unchanged. H is faster in this diagnostic cohort, but the CPU/cache/JIT/pause contribution remains UNKNOWN; transport changes do not establish an algorithmic gain.
<!-- position-evidence:3:end -->

**What the request does or waits for.** The state-machine worker computes this account operation.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.068 / 1.036 | 0.063 / 1.026 | 0.106 / 3.488 | -0.044 ms / -40.98% | -0.005 ms / -7.70% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is lower than J, subject to the boundaries below.

**Why.** Both execute the same account algorithm. Wall time alone does not distinguish CPU, caches, JIT, allocation and pauses.

**Evidence status.** Gap cause UNKNOWN; wall time does not establish CPU or GC attribution.

**Concrete next step.** Locate complete-call CPU/allocation/JIT cost before changing business structures; ordinary writes still compute after commit.

**Tried / ruled-out scope.** This run neither changes the account algorithm nor computes before commit. Stage deltas here reflect execution context until isolated; they do not establish algorithm improvement/regression. Business-algorithm ablation is NOT_RUN.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. Immutable state installation

<!-- position-evidence:4:start -->
**This run’s evidence.** H is faster than J, while its own mean changes from 0.048 to 0.055 ms. No extra account installation work was introduced. This small change is not independently attributed and does not justify a new state representation.
<!-- position-evidence:4:end -->

**What the request does or waits for.** Computation is complete; the state machine installs the result as new in-memory business state.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.048 / 0.837 | 0.055 / 0.865 | 0.079 / 2.434 | -0.025 ms / -31.11% | +0.007 ms / +13.74% |

**Gains and gaps.** Mean is higher and P99 is higher versus old H. Mean is lower than J, subject to the boundaries below.

**Why.** Both install the same business state. A tail in a short method does not establish extra business work; same-thread and allocation evidence are needed.

**Evidence status.** Gap cause UNKNOWN; wall time does not establish CPU or GC attribution.

**Concrete next step.** Change state structures only after identifying repeated copying/allocation; retain snapshot consistency and history semantics.

**Tried / ruled-out scope.** The workload retains account history and state installation. Isolated business-state restructuring is NOT_RUN; current results do not rule out cache, JIT or pause effects.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. Applied result to observed completion

<!-- position-evidence:5:start -->
**This run’s evidence.** The 22.763 ms diagnostic gap is 85.44% of that cohort’s net E2E gap. Source still has two barriers: notify after the Apply batch, then dispatch after receipt preparation for the turn. Their individual shares are unmeasured. J completes each result inline, shifting more prior work into the next request’s 12. Both return actual results; do not project 85.44% onto agent-free E2E.
<!-- position-evidence:5:end -->

**What the request does or waits for.** Apply has finished but the caller has not observed its result; notification, receipt retirement and delivery remain.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 26.755 / 165.407 | 22.896 / 142.893 | 0.134 / 3.527 | +22.763 ms / +17031.85% | -3.859 ms / -14.42% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** Both return actual results. H notifies a result stripe after Apply, retires receipts and dispatches; J completes its future from the FSM callback. H isolates callbacks with a handoff and no longer polls commit/Apply.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Use cold 5.1–5.6 to distinguish notification, worker wait, retirement and delivery. Optimize the largest exclusive part while preserving deadline, failure and term checks.

**Tried / ruled-out scope.** Active Apply notification and result stripes already exist in baseline and are not new S1–S5 gains. Receipt retirement, deadlines and failure completion remain. A different callback-thread policy is NOT_RUN.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

### 6. Storage setup / queue

<!-- position-evidence:6:start -->
**This run’s evidence.** H is 2.619 ms versus J at 0.885 ms, a 1.734 ms gap before append execution rather than disk service. H retains a shared FIFO physical storage consumer; work may follow APPEND or COMMIT. S5 does not remove serial execution, and each command’s queue contribution is not independently quantified.
<!-- position-evidence:6:end -->

**What the request does or waits for.** The admitted log batch has not started persistence; task preparation and earlier queued storage work remain.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.708 / 16.268 | 2.619 / 13.647 | 0.885 / 8.199 | +1.734 ms / +196.04% | -0.089 ms / -3.30% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** Earlier storage work can precede an admitted append. The autonomous consumer preserves FIFO dependencies; J also has a log-disk queue.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Compare actual physical batches, queue depth and I/O service; bound batching and check low-load tails.

**Tried / ruled-out scope.** S1 starts idle COMMIT promptly, S3 changes owner work cadence and S5 fuses compatible tasks. Each can affect later APPEND queueing. Use realized batches and adjacent deltas; displaced waiting has not disappeared.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader synchronous log persistence

<!-- position-evidence:7:start -->
**This run’s evidence.** H forces data and publishes recovery metadata; J uses synchronous RocksDB WriteBatch. S5 reduces actual three-replica force totals by only 2.41% / 4.12%, with no reduction in DATA forces. The measured gain removes some metadata operations, not log durability. Equivalent J physical counters remain N/A.
<!-- position-evidence:7:end -->

**What the request does or waits for.** The storage worker writes this log batch and forces the information needed for recovery.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.918 / 12.351 | 2.515 / 12.632 | 1.488 / 6.487 | +1.027 ms / +68.99% | -0.404 ms / -13.84% |

**Gains and gaps.** Mean is lower and P99 is higher versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** H forces log data before recovery metadata; J syncs a RocksDB WriteBatch. Zero-copy or transport changes cannot remove force. Compatible fusion shares eligible metadata publication without permitting pre-durability success.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Compare data/metadata force counts per batch and recovery gates; do not disable sync to improve numbers.

**Tried / ruled-out scope.** Retained handles and the metadata journal already exist in baseline. S5 adds compatible publication fusion, measured as S4→final. Force disabling or weaker recovery is neither implemented nor an acceptable optimization.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. First send to first successful ACK

<!-- position-evidence:8:start -->
**This run’s evidence.** The full H/J difference is only 0.274 ms. H has 5.280 ms in ACK return/leader consumption, 2.947 ms in the first-ACK follower’s persistence, and 2.929 ms outbound-to-receive. These are path positions, not pure RTT. Equivalent J first-ACK children are unavailable, so a transport-only cause is not established.
<!-- position-evidence:8:end -->

**What the request does or waits for.** After its first send, the leader waits for follower reception, durability, ACK return and ACK handling.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 11.836 / 34.588 | 11.958 / 38.178 | 11.684 / 31.211 | +0.274 ms / +2.35% | +0.122 ms / +1.03% |

**Gains and gaps.** Mean is higher and P99 is higher versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** This includes network, follower queue/disk, ACK return and leader handling, not pure RTT. First-ACK peer identity requires correlation; all-follower averages cannot substitute for it.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Split the first-ACK path before changing follower queue/disk or ACK handling; retain UNKNOWN when identity is missing.

**Tried / ruled-out scope.** S4 changes encoding/send buffers, S3 affects follower/ACK handling and S5 storage. Adjacent checkpoints expose increments, but position 8 cannot exclusively attribute them to network. An isolated transport-protocol replacement is NOT_RUN.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. Accepted to commit dispatch

<!-- position-evidence:9:start -->
**This run’s evidence.** Pre-send accounts for 83.85% of this gap. After the local durable marker, 3.862 ms remains, overlapping 3.474 ms of active owner work: this is not simply an unscheduled thread. Exclusive accounting includes 0.840 ms with a prior ACK queued but unconsumed. Test a ready-send opportunity after eligible ACKs, while checking 1, 12 and agent-free E2E.
<!-- position-evidence:9:end -->

**What the request does or waits for.** An admitted request waits for first send, durable quorum and commit-task dispatch.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 21.814 / 55.753 | 20.713 / 54.319 | 14.712 / 39.866 | +6.001 ms / +40.79% | -1.101 ms / -5.05% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is higher than J, subject to the boundaries below.

**Why.** H and J replicate admitted memory logs. H requires leader-local durability and quorum before committing. J counts durable replica votes: two followers can form a three-node majority without the leader-local disk vote. Both still execute Apply and return actual results. Delay can occur before send, while awaiting ACK, or between ACK and commit dispatch. Inspect 9A/9B/9C separately. H records SENT after the replication call returns; S4 defers outer encoding to network poll, potentially moving some cost from 9A into 8.1. Poll can run first, so the transfer is not fixed. Evaluate S3→S4 changes alongside 8.1, total 9 and agent-free E2E, CPU and heap allocation.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** For 9A inspect window/preparation; for 9B first-ACK path; for 9C local durability/quorum and commit credits. Do not label every non-execution interval simply scheduling.

**Tried / ruled-out scope.** Accepted-memory replication already exists in baseline. S2 removes dependence on collecting an old commit receipt, S3 changes owner opportunities and S4 send preparation. Inspect 9C, 9A/9C and 9A respectively. Quorum and durability conditions remain.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. Commit storage queue

<!-- position-evidence:10:start -->
**This run’s evidence.** Mean is already 58.04% lower; P99 falls from 18.178 to 4.329 ms. The S5 increment removes 0.608 ms here but adds 0.356 ms in 11, saving 0.252 ms combined. Idle COMMIT now starts immediately; deliberate waiting for the full owner turn is no longer the explanation.
<!-- position-evidence:10:end -->

**What the request does or waits for.** The H commit task is dispatched and waits to begin on storage; J has no equivalent independent task.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.181 / 18.178 | 0.915 / 4.329 | N/A | N/A | -1.266 ms / -58.04% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. J has no equivalent stage; a direct latency gap is unavailable.

**Why.** H persists commit progress after its prerequisite logs; J has no equivalent independent commit-index write in this path. H queue time reflects actual dependencies and consumer scheduling, not a missing J measurement.

**Evidence status.** The extra durability contract is confirmed; exact queue causes still require per-command correlation.

**Concrete next step.** Inspect commit enqueue-to-execution and preceding APPEND service; compare S1 startup, S2 receipts and S5 fusion incremental deltas. Retain standalone idle flush.

**Tried / ruled-out scope.** S1 removes idle COMMIT waiting for owner batching to end; S2 separates disk progress from receipt reclamation; S5 fuses compatible publication. Judge their adjacent position-10 and E2E changes; less queueing does not remove durability work.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

**Cross-version boundary note.** S3 moves worker term/localLast checks from 10 into 11 without removing their cost. Evaluate S2→S3 with per-request 10+11 and E2E. Fused overlap of 7/11 is a different relationship: 7+11 is not total latency.

### 11. Commit metadata persistence

<!-- position-evidence:11:start -->
**This run’s evidence.** The 0.829→1.169 ms increase is not directly a disk regression: S3 corrects execute entry, and S5 fusion can include shared APPEND work. Full per-request 10+11 falls from 3.011 to 2.084 ms. Leader metadata forces do fall, but only in two of three trials per workload.
<!-- position-evidence:11:end -->

**What the request does or waits for.** H storage executes commit work to make committed progress recoverable after a crash; J has no independent equivalent.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.829 / 3.790 | 1.169 / 5.110 | N/A | N/A | +0.340 ms / +41.00% |

**Gains and gaps.** Mean is higher and P99 is higher versus old H. J has no equivalent stage; a direct latency gap is unavailable.

**Why.** H permits Apply after committed progress is recoverable; J has no equivalent standalone task. This also includes worker term/local-position checks. Term lookup uses an in-memory index, not an extra disk read, so 11 is not pure disk service. Compatible fusion may share metadata publication with a following APPEND; 11 remains that commit service span and may overlap 7.

**Evidence status.** The extra durability contract is confirmed; exact queue causes still require per-command correlation.

**Concrete next step.** Count fused versus standalone publications and verify data-before-metadata force and every completion on failure.

**Tried / ruled-out scope.** S5 coalesces pending commit targets and can share metadata publication with a compatible append; standalone commit flush remains. Original receipt count is not physical force count. Overlap with 7 is not double savings; measured physical evidence must confirm realized force reductions, not source capability alone.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

**Cross-version boundary note.** S3 moves worker term/localLast checks from 10 into 11 without removing their cost. Evaluate S2→S3 with per-request 10+11 and E2E. Fused overlap of 7/11 is a different relationship: 7+11 is not total latency.

### 12. Commit dispatch to business Apply

<!-- position-evidence:12:start -->
**This run’s evidence.** This parent is 5.957 ms faster than J. H still has 7.866 ms after publication before business starts, including owner work, earlier State work and handoffs rather than exclusively OS scheduling. For 566/6144 requests, Apply starts before the own owner-commit marker, so that receipt is not a prerequisite for every request.
<!-- position-evidence:12:end -->

**What the request does or waits for.** Commit is dispatched but business work has not started; H waits for commit durability and State handoff, while J waits for its FSM to reach the request.

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 11.638 / 72.597 | 9.951 / 52.083 | 15.908 / 67.768 | -5.957 ms / -37.45% | -1.687 ms / -14.50% |

**Gains and gaps.** Mean is lower and P99 is lower versus old H. Mean is lower than J, subject to the boundaries below.

**Why.** H includes commit queue, persistence, owner collection and State start; J includes FSM notification/log access and preceding work. Running State may see durable publication before owner receipt collection, so not every request waits for that callback.

**Evidence status.** The mechanism is source-confirmed; its independent share of this cross-engine gap remains incompletely isolated.

**Concrete next step.** Inspect 12.1–12.4 separately. Reducing owner pickup or State wait cannot expose unforced commit progress to Apply.

**Tried / ruled-out scope.** Active State wakeup already exists in baseline. S2/S3 change receipt progress and S5 persistence service; inspect their corresponding position-12 children. Apply never bypasses unforced commit progress.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## Children: identify specific waits

Admission schema 2 captures one timestamp after a batch drains, before emitting original per-request markers. Parent 1–12 and legacy 1.3/1.4 remain. New 1.1+1.2+1.3v2+1.4v2 and the legacy four spans each equal position 1; do not add the views. Observer lag is a boundary difference, not directly removable production time. Offer is marked at method entry and common drain after method return: 1.3v2 includes offer/drain work, observer cost and pauses, not pure queue residence. J lacks these H-specific markers: UNKNOWN.

### Position 1: corrected and legacy boundaries

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 Driver → runtime 🧵 | 0.282 / 3.776 | 0.321 / 4.771 | UNKNOWN |
| 1.2 Entry → offer marker 🧠 | 0.075 / 1.765 | 0.087 / 1.808 | UNKNOWN |
| 1.3v2 Offer → common batch drain 🧵 | 4.635 / 36.825 | 4.003 / 37.588 | UNKNOWN |
| 1.4v2 Common drain → reservation 🧠 | 0.875 / 7.975 | 0.688 / 8.193 | UNKNOWN |
| 1.3 legacy Offer → per-request drain (alternative view) | 4.898 / 38.877 | 4.175 / 39.171 | UNKNOWN |
| 1.4 legacy Per-request drain → reservation (alternative view) | 0.612 / 6.100 | 0.516 / 5.404 | UNKNOWN |
| Observer boundary lag: common drain → per-request marker (not additive) | 0.263 / 3.323 | 0.172 / 2.658 | UNKNOWN |

### Realized log batches: detect extra work from smaller batches

Count actual leader DURABLE batches covering all 6144 diagnostic entries per variant. Batch count is not fsync count and is separate from agent-free physical counters. J lacks the same batch marker: UNKNOWN.

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 664 | 9.253 |
| H_S1 | 6144 | 638 | 9.630 |
| H_S2 | 6144 | 629 | 9.768 |
| H_S3 | 6144 | 713 | 8.617 |
| H_S4 | 6144 | 648 | 9.481 |
| H_AFTER | 6144 | 760 | 8.084 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### Position 12: queue, durability, collection and State

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 Wait to execute commit 🧵 | 2.181 / 18.178 | 0.915 / 4.329 | UNKNOWN |
| 12.2 Execution/publication observation window 💾🧵 | 0.829 / 3.790 | 1.169 / 5.110 | UNKNOWN |
| 12.3 Callback boundary observed before Apply 🧵 | 2.667 / 22.206 | 2.901 / 21.003 | UNKNOWN |
| 12.4 Published progress → State computation 🧵 | 5.961 / 52.489 | 4.965 / 36.353 | UNKNOWN |

Schema 2 preserves three observed orders. Callback before Apply retains the original four parts. Durable marker ≤ Apply < callback assigns zero to 12.3 and marker-to-Apply to 12.4; the late callback is separate, not a prerequisite wait. Apply before the durable marker makes 12.2 an execution-start-to-Apply observation window with the actual force/publication split UNKNOWN. The marker follows durable publication: late observation does not imply premature Apply. Raw clocks, signed offsets and legacy intersections remain; full parent 10/11 service spans remain unchanged and parent 12 closes exactly.

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 379 / 6144 | 0 / 6144 |
| H_S1 | 506 / 6144 | 0 / 6144 |
| H_S2 | 792 / 6144 | 0 / 6144 |
| H_S3 | 668 / 6144 | 0 / 6144 |
| H_S4 | 586 / 6144 | 0 / 6144 |
| H_AFTER | 566 / 6144 | 0 / 6144 |
| JRAFT | N/A | N/A |

### Positions 8/9: before send, peer and acknowledgement

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A Admission → first send 🧵 | 8.230 / 22.401 | 7.970 / 29.359 | 2.939 / 14.404 |
| 9B First send → ACK (position 8) 🌐💾 | 11.836 / 34.588 | 11.958 / 38.178 | 11.684 / 31.211 |
| 9C ACK → commit dispatch 🧵 | 1.747 / 18.248 | 0.784 / 6.611 | 0.090 / 1.957 |
| 8.1 Send → follower entry 🌐 | 2.948 / 8.945 | 2.929 / 9.084 | UNKNOWN |
| 8.2 First-ACK follower queue 🧵 | 0.586 / 3.359 | 0.560 / 3.234 | UNKNOWN |
| 8.3 First-ACK follower persistence 💾 | 3.088 / 13.821 | 2.947 / 11.212 | UNKNOWN |
| 8.4 Follower durable → ACK 🧵 | 0.255 / 2.034 | 0.242 / 1.956 | UNKNOWN |
| 8.5 ACK return → leader handling 🌐🧵 | 4.960 / 18.157 | 5.280 / 25.525 | UNKNOWN |
| 8.3.1 First-ACK follower data force 💾 | 1.069 / 4.566 | 1.086 / 4.541 | UNKNOWN |
| 8.3.2 First-ACK follower metadata force 💾 | 0.590 / 2.573 | 0.649 / 3.607 | UNKNOWN |
| 8.3.3 First-ACK follower directory force 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 Remaining follower persistence work 🧵🧠 | 1.429 / 11.347 | 1.212 / 6.000 | UNKNOWN |
| All-follower queue (separate cohort) | 0.593 / 3.039 | 0.584 / 3.350 | 1.264 / 8.783 |
| All-follower persistence (separate cohort) | 3.271 / 11.191 | 3.166 / 11.212 | 2.044 / 6.961 |
| 12 Previous-business overlap | 2.055 / 21.886 | 1.631 / 9.381 | 6.308 / 26.341 |
| 12 Remaining wait | 9.583 / 57.014 | 8.319 / 41.965 | 9.600 / 48.210 |

9A+9B+9C equal 9 per request. 9C can still include local durability, not solely dispatch scheduling. All-follower samples cannot be added to the first-ACK path. If retries prevent attempt identity, affected full-cohort children remain UNKNOWN while parents/known subsets remain; slow requests are not dropped.

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_S1 | 0 / 6144 |
| H_S2 | 0 / 6144 |
| H_S3 | 0 / 6144 |
| H_S4 | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A: what remains after the local durability marker

This partitions max(first send − local durability marker, 0), not all of 9A. Early sends contribute zero; all requests remain. Window blocking and owner work can coincide; declared priority makes an exclusive accounting view, not exclusive causation. Markers follow durability publication, so pre-marker sends do not directly prove pre-force sends.

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1241 / 6144 | 3.886 / 15.617 |
| H_S1 | 1328 / 6144 | 3.623 / 16.978 |
| H_S2 | 1066 / 6144 | 3.938 / 13.469 |
| H_S3 | 1276 / 6144 | 4.070 / 15.693 |
| H_S4 | 1632 / 6144 | 3.928 / 16.701 |
| H_AFTER | 1420 / 6144 | 3.862 / 16.550 |
| JRAFT | 2866 / 6144 | 1.353 / 8.497 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.947 / 5.841 |
| H_BEFORE | pump other (`PUMP_OTHER`) | 0.435 / 3.660 |
| H_BEFORE | commit check (`COMMIT_CHECK`) | 0.220 / 2.344 |
| H_BEFORE | previous outbound (`PREVIOUS_OUTBOUND`) | 0.199 / 3.337 |
| H_BEFORE | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.190 / 1.909 |
| H_BEFORE | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.177 / 3.177 |
| H_BEFORE | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.172 / 3.847 |
| H_BEFORE | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.168 / 1.657 |
| H_BEFORE | current preparation (`CURRENT_PREPARATION`) | 0.167 / 1.466 |
| H_BEFORE | current publication (`CURRENT_PUBLICATION`) | 0.148 / 1.177 |
| H_BEFORE | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.131 / 1.490 |
| H_BEFORE | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.130 / 2.029 |
| H_BEFORE | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.128 / 1.662 |
| H_BEFORE | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.124 / 2.086 |
| H_BEFORE | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.090 / 2.028 |
| H_BEFORE | inbox ack (`INBOX_ACK`) | 0.074 / 1.362 |
| H_BEFORE | window transition (`WINDOW_TRANSITION`) | 0.067 / 1.191 |
| H_BEFORE | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.056 / 0.844 |
| H_BEFORE | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.048 / 1.174 |
| H_BEFORE | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.042 / 1.091 |
| H_BEFORE | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.037 / 0.693 |
| H_BEFORE | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.033 / 1.197 |
| H_BEFORE | other preparation (`OTHER_PREPARATION`) | 0.026 / 0.611 |
| H_BEFORE | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.020 / 0.492 |
| H_BEFORE | owner other (`OWNER_OTHER`) | 0.020 / 0.407 |
| H_BEFORE | inbox append (`INBOX_APPEND`) | 0.010 / 0.003 |
| H_BEFORE | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 / 0.058 |
| H_BEFORE | inbox batch (`INBOX_BATCH`) | 0.007 / 0.211 |
| H_BEFORE | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 / 0.059 |
| H_BEFORE | storage completion (`STORAGE_COMPLETION`) | 0.003 / 0.176 |
| H_BEFORE | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.003 / 0.152 |
| H_BEFORE | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.001 / 0.016 |
| H_BEFORE | other publication (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_BEFORE | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.000 / 0.000 |
| H_BEFORE | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_BEFORE | owner entry (`OWNER_ENTRY`) | 0.000 / 0.002 |
| H_AFTER | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.844 / 5.510 |
| H_AFTER | inbox append (`INBOX_APPEND`) | 0.383 / 4.264 |
| H_AFTER | pump other (`PUMP_OTHER`) | 0.300 / 2.199 |
| H_AFTER | commit check (`COMMIT_CHECK`) | 0.276 / 2.513 |
| H_AFTER | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.190 / 3.081 |
| H_AFTER | current preparation (`CURRENT_PREPARATION`) | 0.170 / 1.467 |
| H_AFTER | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.147 / 1.789 |
| H_AFTER | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.133 / 1.724 |
| H_AFTER | current publication (`CURRENT_PUBLICATION`) | 0.131 / 1.572 |
| H_AFTER | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.129 / 2.136 |
| H_AFTER | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.126 / 1.978 |
| H_AFTER | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.120 / 2.751 |
| H_AFTER | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.104 / 1.859 |
| H_AFTER | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.103 / 1.220 |
| H_AFTER | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.101 / 1.362 |
| H_AFTER | previous outbound (`PREVIOUS_OUTBOUND`) | 0.097 / 2.195 |
| H_AFTER | inbox ack (`INBOX_ACK`) | 0.069 / 1.182 |
| H_AFTER | window transition (`WINDOW_TRANSITION`) | 0.065 / 0.785 |
| H_AFTER | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.056 / 1.294 |
| H_AFTER | other preparation (`OTHER_PREPARATION`) | 0.053 / 1.059 |
| H_AFTER | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.052 / 1.150 |
| H_AFTER | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.045 / 0.669 |
| H_AFTER | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.042 / 0.902 |
| H_AFTER | owner other (`OWNER_OTHER`) | 0.031 / 0.562 |
| H_AFTER | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.026 / 1.679 |
| H_AFTER | inbox batch (`INBOX_BATCH`) | 0.021 / 0.190 |
| H_AFTER | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.019 / 0.581 |
| H_AFTER | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.011 / 0.104 |
| H_AFTER | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.006 / 0.156 |
| H_AFTER | storage completion (`STORAGE_COMPLETION`) | 0.005 / 0.055 |
| H_AFTER | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.152 |
| H_AFTER | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.002 / 0.054 |
| H_AFTER | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.016 |
| H_AFTER | other publication (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_AFTER | owner entry (`OWNER_ENTRY`) | 0.000 / 0.001 |
| H_AFTER | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_AFTER | heartbeat (`HEARTBEAT`) | 0.000 / 0.000 |
| JRAFT | j before preparation (`J_BEFORE_PREPARATION`) | 0.966 / 7.785 |
| JRAFT | j send preparation (`J_SEND_PREPARATION`) | 0.387 / 5.220 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

## Cold first writes and deeper children

Three fresh-JVM first writes per engine/probe profile. There is no previous business write, but startup includes election/NO_OP. With only three samples, P99/TPS are N/A and are not pooled with sustained load. Method self excludes observed children but includes unobserved calls, observer work and pauses; it is not CPU-instruction atomic cost.

Old/new internal classes are recorded only when present and invoked. Legacy PeerProtocolCodec.encode and new Encoding.writeTo are different implementation paths; a missing method is not zero time or evidence of acceleration. Compare common parent spans and agent-free E2E.

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 33.238 |
| probe-free | JRAFT | 1 | 14.792 |
| probe-free | JRAFT | 2 | 15.048 |
| probe-free | HYPERRAFT | 2 | 48.459 |
| probe-free | HYPERRAFT | 3 | 54.092 |
| probe-free | JRAFT | 3 | 17.820 |
| diagnostic | HYPERRAFT | 1 | 152.759 |
| diagnostic | JRAFT | 1 | 34.815 |
| diagnostic | JRAFT | 2 | 29.379 |
| diagnostic | HYPERRAFT | 2 | 85.832 |
| diagnostic | HYPERRAFT | 3 | 110.842 |
| diagnostic | JRAFT | 3 | 36.261 |

### HYPERRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 50.016 | 50.016 | `io.hyperraft.server.write.GroupWrites.accept` 35.736; `io.hyperraft.server.write.GroupWrites.receipt` 5.684; `UNOBSERVED` 2.849; `io.hyperraft.benchmark.account.AccountCodec.encode` 2.224; `io.hyperraft.server.write.WriteCompletionTracker.submit` 1.403; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 1.169; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.282; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.248; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.205; `io.hyperraft.server.write.WriteResultStripe.accept` 0.095; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.068; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.025; `io.hyperraft.server.write.PendingWrites.admit` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 50.016 → 51.368 | 1.352 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 1.322; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.030 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 51.368 → 53.826 | 2.458 | `UNOBSERVED` 2.458 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 53.826 → 56.091 | 2.264 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.342; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.483; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.314; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.070; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.027; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 🧮🧠 Business computation begin → end | 119.093 → 123.001 | 3.909 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 3.122; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.765; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.017; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005 |
| 4.1 🧠 Computation done → state installed | 123.001 → 132.457 | 9.456 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 4.120; `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.931; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.391; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 5.1 🧠 State installed → Apply marker | 132.457 → 141.653 | 9.196 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 7.718; `UNOBSERVED` 0.646; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.575; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.193; `io.hyperraft.runtime.state.WriteApplication.applied` 0.035; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 141.653 → 142.589 | 0.936 | `UNOBSERVED` 0.936 |
| 5.3 🧵 Result published → result worker consumes | 142.589 → 143.649 | 1.060 | `UNOBSERVED` 1.060 |
| 5.4 🧵🧠 Result consumed → response decision | 143.649 → 143.806 | 0.157 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.147; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 143.806 → 147.556 | 3.750 | `io.hyperraft.server.write.WriteDeadlines.remove` 1.824; `io.hyperraft.server.write.WriteReceipt.outcome` 1.352; `io.hyperraft.server.write.WriteReceipt.delivery` 0.316; `io.hyperraft.server.write.PendingWrites.finish` 0.129; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.020; `io.hyperraft.server.write.WriteReceipt.close` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.011; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.server.write.WriteNotice.close` 0.002; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 147.556 → 152.759 | 5.203 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 4.661; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.188; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.174; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.056; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.044; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.observability.metric.ClientObservation.completed` 0.021; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.016; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.004 |
| 6.1 🧵 Admission → append storage start | 56.091 → 97.707 | 41.616 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 21.775; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 5.909; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.399; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.523; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.345; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.235; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.923; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.809; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.247; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.192; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.058; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.053; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.011; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.008; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 97.707 → 100.588 | 2.882 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.100; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.043; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.append` 0.024; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 56.091 → 89.058 | 32.968 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 21.775; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.399; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.514; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.235; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.923; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.809; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.192; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.034; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.004 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 89.058 → 104.493 | 15.435 | `UNOBSERVED` 15.435 |
| 9.3 🧵💾 First ACK → commit dispatch | 104.493 → 104.732 | 0.239 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.119; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.110; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002 |
| 8.1 🌐 First-send marker → follower handling | 89.058 → 89.508 | 0.450 | `UNOBSERVED` 0.450 |
| 8.2 🧵 Follower handling → storage start | 89.508 → 89.927 | 0.419 | `UNOBSERVED` 0.419 |
| 8.3 💾🧵 Follower storage start → durable marker | 89.927 → 91.613 | 1.686 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.796; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.345; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.225; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.102; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.095; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 91.613 → 91.802 | 0.188 | `UNOBSERVED` 0.188 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 91.802 → 104.493 | 12.691 | `UNOBSERVED` 12.691 |
| 10.1 🧵 Commit dispatch → execution start | 104.732 → 105.098 | 0.366 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.289; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 105.098 → 105.688 | 0.590 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.463; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.031; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.030; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 105.688 → 108.742 | 3.054 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 1.442; `io.hyperraft.server.write.WriteNotice.signal` 0.364; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.310; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.299; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.200; `io.hyperraft.runtime.replica.AcceptedLeaderLog.durable` 0.191; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.046; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.037; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.025; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.025; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.011; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.009; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 108.742 → 119.093 | 10.351 | `io.hyperraft.benchmark.account.AccountCodec.decode` 8.970; `UNOBSERVED` 0.897; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.474; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.007; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 92.542 → 93.852 | 1.310 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.915; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.058; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.054; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.036; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.032; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 89.927 → 91.613 | 1.686 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.796; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.345; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.225; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.102; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.095; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -10.351 ms, durable marker − Apply = -13.405 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 2.558 |
| driverToRuntime | 50.016 |
| offerToBatchDrain | 2.164 |
| serverToOffer | 1.352 |
| Observer marker lag (not additive) | 0.294 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 46.669 |
| 1.1 | `WRITE_RESULT_RESERVE` | 3.347 |
| 5.5 | `UNOBSERVED` | 1.494 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.035 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.058 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 1.829 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.324 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.003 |
| 5.6 | `UNOBSERVED` | 5.203 |

### JRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 4.793 | 4.793 | `UNOBSERVED` 1.708; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.129; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.093; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.561; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.123; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.102; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.052; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.017; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 After apply call → log-manager admission | 4.793 → 4.975 | 0.181 | `UNOBSERVED` 0.113; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.068 |
| 3.1 🧮🧠 Business computation begin → end | 21.980 → 23.200 | 1.220 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.871; `io.hyperraft.benchmark.account.AccountComputation.result` 0.304; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022 |
| 4.1 🧠 Computation done → state installed | 23.200 → 28.276 | 5.076 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.003; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.487; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.775; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.763; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.012 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 28.276 → 34.815 | 6.539 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.857; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.312; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.093; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.922; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.897; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.310; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.029; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.025; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.021; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.019; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.014 |
| 6.1 🧵 Admission → append storage start | 4.975 → 11.929 | 6.954 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.529; `UNOBSERVED` 3.286; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.125; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 Append start → durable marker | 11.929 → 12.907 | 0.978 | `org.rocksdb.RocksDB.write` 0.800; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `UNOBSERVED` 0.011 |
| 9.1 🧵🧠 Admission → first send | 4.975 → 10.302 | 5.327 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.529; `UNOBSERVED` 1.659; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.125; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 10.302 → 20.575 | 10.273 | `UNOBSERVED` 10.273 |
| 9.3 🧵💾 First ACK → commit dispatch | 20.575 → 20.616 | 0.040 | `UNOBSERVED` 0.040 |
| 8.1 🌐💾 First send → first ACK (full 8) | 10.302 → 20.575 | 10.273 | `UNOBSERVED` 10.273 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 20.616 → 21.980 | 1.365 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.626; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.615; `UNOBSERVED` 0.070; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 18.069 → 18.659 | 0.590 | `org.rocksdb.RocksDB.write` 0.440; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.052; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.024; `UNOBSERVED` 0.009 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 17.846 → 18.856 | 1.011 | `org.rocksdb.RocksDB.write` 0.898; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.029; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.016; `UNOBSERVED` 0.008 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.793 |

### JRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 6.434 | 6.434 | `UNOBSERVED` 2.235; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.224; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.050; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.800; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.653; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.270; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.137; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.057; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 After apply call → log-manager admission | 6.434 → 6.434 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 24.746 → 25.414 | 0.668 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.599; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 Computation done → state installed | 25.414 → 27.370 | 1.957 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.578; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.560; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.390; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.323; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.063; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.021 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 27.370 → 29.379 | 2.008 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.461; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.391; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.287; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.235; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.226; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.222; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.069; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.015 |
| 6.1 🧵 Admission → append storage start | 6.434 → 11.896 | 5.462 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.357; `UNOBSERVED` 1.982; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.106; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 Append start → durable marker | 11.896 → 12.536 | 0.641 | `org.rocksdb.RocksDB.write` 0.448; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.063; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.039; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.037; `UNOBSERVED` 0.012 |
| 9.1 🧵🧠 Admission → first send | 6.434 → 14.191 | 7.757 | `UNOBSERVED` 4.278; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.357; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.106; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 14.191 → 22.712 | 8.521 | `UNOBSERVED` 8.521 |
| 9.3 🧵💾 First ACK → commit dispatch | 22.712 → 22.756 | 0.044 | `UNOBSERVED` 0.044 |
| 8.1 🌐💾 First send → first ACK (full 8) | 14.191 → 22.712 | 8.521 | `UNOBSERVED` 8.521 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 22.756 → 24.746 | 1.989 | `io.hyperraft.benchmark.account.AccountCodec.decode` 1.180; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.687; `UNOBSERVED` 0.069; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.030; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 22.068 → 24.140 | 2.072 | `org.rocksdb.RocksDB.write` 1.929; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.054; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.033; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `UNOBSERVED` 0.009 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 20.763 → 21.196 | 0.433 | `org.rocksdb.RocksDB.write` 0.303; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.042; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.020; `UNOBSERVED` 0.010 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 6.434 |

### HYPERRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 30.532 | 30.532 | `io.hyperraft.server.write.GroupWrites.accept` 24.728; `UNOBSERVED` 1.951; `io.hyperraft.server.write.GroupWrites.receipt` 1.818; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.783; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.568; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.376; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.078; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.053; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.053; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.034; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.020; `io.hyperraft.server.write.PendingWrites.admit` 0.020; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 30.532 → 31.420 | 0.887 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.676; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.211 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 31.420 → 33.672 | 2.252 | `UNOBSERVED` 2.252 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 33.672 → 36.482 | 2.811 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 2.161; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.469; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.083; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.061; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.009 |
| 3.1 🧮🧠 Business computation begin → end | 76.846 → 80.158 | 3.312 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 2.038; `io.hyperraft.benchmark.account.AccountComputation.prepare` 1.246; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013 |
| 4.1 🧠 Computation done → state installed | 80.158 → 80.787 | 0.629 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.588; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.012; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.006; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 5.1 🧠 State installed → Apply marker | 80.787 → 83.794 | 3.007 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.649; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.586; `UNOBSERVED` 0.369; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.239; `io.hyperraft.runtime.state.WriteApplication.applied` 0.131; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 83.794 → 84.184 | 0.391 | `UNOBSERVED` 0.391 |
| 5.3 🧵 Result published → result worker consumes | 84.184 → 84.346 | 0.161 | `UNOBSERVED` 0.161 |
| 5.4 🧵🧠 Result consumed → response decision | 84.346 → 84.398 | 0.052 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.043; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 84.398 → 84.986 | 0.588 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.217; `io.hyperraft.server.write.PendingWrites.finish` 0.121; `io.hyperraft.server.write.WriteReceipt.outcome` 0.120; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.019; `io.hyperraft.server.write.WriteDeadlines.remove` 0.016; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.012; `io.hyperraft.runtime.state.WriteApplication.close` 0.011; `io.hyperraft.server.write.WriteReceipt.close` 0.009; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.007; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.server.write.WriteNotice.close` 0.002; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 84.986 → 85.832 | 0.845 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.353; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.169; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.162; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.048; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.038; `io.hyperraft.observability.metric.ClientObservation.completed` 0.023; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 36.482 → 68.598 | 32.116 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.656; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.087; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.908; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.471; `io.hyperraft.runtime.replica.ReplicaAgent.step` 1.276; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.110; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 1.105; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.005; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.192; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.126; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.106; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.048; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.034; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.016; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.013; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003 |
| 7.1 💾🧵 Append start → durable marker | 68.598 → 70.203 | 1.606 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.790; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.427; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.150; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.106; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.FileLogStorage.append` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 36.482 → 63.710 | 27.228 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.656; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.087; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.898; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.110; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.282; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.123; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.101; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.034; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.014; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 63.710 → 71.292 | 7.582 | `UNOBSERVED` 7.582 |
| 9.3 🧵💾 First ACK → commit dispatch | 71.292 → 72.605 | 1.314 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.771; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.283; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.194; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 63.710 → 65.052 | 1.342 | `UNOBSERVED` 1.342 |
| 8.2 🧵 Follower handling → storage start | 65.052 → 65.398 | 0.345 | `UNOBSERVED` 0.345 |
| 8.3 💾🧵 Follower storage start → durable marker | 65.398 → 67.290 | 1.893 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.394; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.120; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.019; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 67.290 → 67.428 | 0.137 | `UNOBSERVED` 0.137 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 67.428 → 71.292 | 3.864 | `UNOBSERVED` 3.864 |
| 10.1 🧵 Commit dispatch → execution start | 72.605 → 73.428 | 0.822 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.235; `UNOBSERVED` 0.224; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.059; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.043; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.023; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.023; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.020; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.018; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.017; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.017; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.012; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.011; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.011; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.009; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.009; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.008; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.008; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.005; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 73.428 → 74.269 | 0.841 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.364; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 74.269 → 74.583 | 0.314 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.101; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.098; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.058; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `UNOBSERVED` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 74.583 → 76.846 | 2.263 | `io.hyperraft.benchmark.account.AccountCodec.decode` 1.900; `UNOBSERVED` 0.281; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.059; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 65.398 → 67.290 | 1.893 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.394; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.120; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.019; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 65.948 → 67.742 | 1.794 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.078; `io.hyperraft.storage.log.LogSegment.append` 0.353; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.143; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.067; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.019; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -2.263 ms, durable marker − Apply = -2.577 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 2.951 |
| driverToRuntime | 30.532 |
| offerToBatchDrain | 2.111 |
| serverToOffer | 0.887 |
| Observer marker lag (not additive) | 0.141 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 29.959 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.573 |
| 5.5 | `UNOBSERVED` | 0.245 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.037 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.049 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.020 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.222 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.010 |
| 5.6 | `UNOBSERVED` | 0.845 |

### HYPERRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 26.514 | 26.514 | `io.hyperraft.server.write.GroupWrites.accept` 19.276; `io.hyperraft.server.write.GroupWrites.receipt` 4.021; `UNOBSERVED` 1.546; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.893; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.349; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.211; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.055; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.036; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.029; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.028; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.023; `io.hyperraft.server.write.WriteResultStripe.accept` 0.021; `io.hyperraft.server.write.PendingWrites.admit` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 26.514 → 26.769 | 0.255 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.219; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.036 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 26.769 → 28.821 | 2.052 | `UNOBSERVED` 2.052 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 28.821 → 30.726 | 1.905 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.875; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.666; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.307; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.023; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.008 |
| 3.1 🧮🧠 Business computation begin → end | 91.713 → 92.162 | 0.449 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.391; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 🧠 Computation done → state installed | 92.162 → 100.590 | 8.428 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 6.533; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.121; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.404; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.341; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.009; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 100.590 → 104.726 | 4.136 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.924; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.059; `io.hyperraft.runtime.state.WriteApplication.applied` 0.480; `UNOBSERVED` 0.368; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.271; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 104.726 → 104.866 | 0.140 | `UNOBSERVED` 0.140 |
| 5.3 🧵 Result published → result worker consumes | 104.866 → 105.342 | 0.476 | `UNOBSERVED` 0.476 |
| 5.4 🧵🧠 Result consumed → response decision | 105.342 → 105.394 | 0.051 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.042; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 105.394 → 107.167 | 1.773 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.634; `io.hyperraft.server.write.PendingWrites.finish` 0.404; `io.hyperraft.server.write.WriteReceipt.outcome` 0.338; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.108; `io.hyperraft.server.write.WriteDeadlines.remove` 0.107; `io.hyperraft.server.write.WriteResultStripe.drain` 0.049; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.046; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.021; `io.hyperraft.server.write.PendingWrites.drain` 0.014; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.runtime.state.WriteApplication.close` 0.012; `io.hyperraft.server.write.WriteReceipt.close` 0.011; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 107.167 → 110.842 | 3.675 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.874; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.619; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.426; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.244; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.232; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.144; `io.hyperraft.observability.metric.ClientObservation.completed` 0.106; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 30.726 → 77.774 | 47.048 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 28.252; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.686; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.802; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.991; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 1.302; `io.hyperraft.runtime.replica.ReplicaAgent.step` 1.116; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.095; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.850; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.308; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.298; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.095; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.057; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.036; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 77.774 → 80.028 | 2.253 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.031; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.678; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.309; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.085; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.append` 0.021; `io.hyperraft.storage.log.FileLogStorage.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 30.726 → 70.574 | 39.847 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 28.252; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.802; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.438; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.482; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.317; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.308; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.298; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.013; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.009; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 70.574 → 84.988 | 14.414 | `UNOBSERVED` 14.414 |
| 9.3 🧵💾 First ACK → commit dispatch | 84.988 → 85.501 | 0.513 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.373; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.049; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.007; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.005; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 70.574 → 73.369 | 2.795 | `UNOBSERVED` 2.795 |
| 8.2 🧵 Follower handling → storage start | 73.369 → 73.723 | 0.354 | `UNOBSERVED` 0.354 |
| 8.3 💾🧵 Follower storage start → durable marker | 73.723 → 75.493 | 1.770 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.077; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.032; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 75.493 → 75.662 | 0.170 | `UNOBSERVED` 0.170 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 75.662 → 84.988 | 9.326 | `UNOBSERVED` 9.326 |
| 10.1 🧵 Commit dispatch → execution start | 85.501 → 88.072 | 2.571 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 2.112; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.241; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.110; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.058; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 88.072 → 89.522 | 1.450 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.678; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.671; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.047; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.021; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 89.522 → 90.177 | 0.655 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.316; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.210; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.045; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.019; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 90.177 → 91.713 | 1.535 | `UNOBSERVED` 0.943; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.553; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.018; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 73.723 → 75.493 | 1.770 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.077; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.032; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 72.769 → 76.293 | 3.523 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.774; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.341; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.112; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.085; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.076; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.039; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.027; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -1.535 ms, durable marker − Apply = -2.190 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 1.953 |
| driverToRuntime | 26.514 |
| offerToBatchDrain | 2.004 |
| serverToOffer | 0.255 |
| Observer marker lag (not additive) | 0.048 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 25.432 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.083 |
| 5.5 | `UNOBSERVED` | 0.707 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.136 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.079 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.112 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.728 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 3.675 |

### JRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 3.360 | 3.360 | `UNOBSERVED` 0.968; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.952; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.615; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.537; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.108; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.098; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.055; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.019; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.009 |
| 1.2 🧵 After apply call → log-manager admission | 3.360 → 3.502 | 0.142 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.073; `UNOBSERVED` 0.069 |
| 3.1 🧮🧠 Business computation begin → end | 23.745 → 25.139 | 1.394 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.769; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.584; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 🧠 Computation done → state installed | 25.139 → 31.106 | 5.967 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 2.416; `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.125; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.099; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.260; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.023; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.014 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 31.106 → 36.261 | 5.155 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.564; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.200; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.718; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.507; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.483; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.293; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.240; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.027; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.026; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.022; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.020 |
| 6.1 🧵 Admission → append storage start | 3.502 → 10.390 | 6.888 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 5.834; `UNOBSERVED` 0.918; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.120; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 Append start → durable marker | 10.390 → 12.294 | 1.904 | `org.rocksdb.RocksDB.write` 1.718; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.060; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.024; `UNOBSERVED` 0.010 |
| 9.1 🧵🧠 Admission → first send | 3.502 → 13.073 | 9.572 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 5.834; `UNOBSERVED` 3.602; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.120; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 13.073 → 22.041 | 8.967 | `UNOBSERVED` 8.967 |
| 9.3 🧵💾 First ACK → commit dispatch | 22.041 → 22.087 | 0.046 | `UNOBSERVED` 0.046 |
| 8.1 🌐💾 First send → first ACK (full 8) | 13.073 → 22.041 | 8.967 | `UNOBSERVED` 8.967 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 22.087 → 23.745 | 1.659 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.602; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.551; `UNOBSERVED` 0.448; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.036; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 18.918 → 19.395 | 0.478 | `org.rocksdb.RocksDB.write` 0.359; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.036; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.019; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.016; `UNOBSERVED` 0.008 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 19.184 → 20.148 | 0.964 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.449; `org.rocksdb.RocksDB.write` 0.360; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.106; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.007 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.360 |

Complete calls, CPU values and JVM overlaps remain in single-summary.json. Temporal JVM overlap is correlation, not additive time or automatic causation.

## Acceptance limits and experiment ledger

S1–S5 effects are reported only as measured adjacent-version deltas. A stage without stable benefit is not a solved bottleneck. Other orders, isolated ablations, larger windows/batches, multi-host and long-running loads are NOT_RUN. Historical reports remain unchanged; schema correction is not production acceleration.

Next changes must check the targeted wait, agent-free E2E, P99, CPU/allocation, low-load and cross-Group fairness while retaining commit, Apply, term, failure and recovery semantics. Source gates and Actions status are in evidence.md; a green workflow does not substitute for raw-data qualification.

[Previous pipeline report](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-12-write-pipeline/README.en.md) · [Historical autonomous storage](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-07-autonomous-storage/final-report.en.md) · [Historical delivery detail](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-08-delivery-detail/README.en.md)
