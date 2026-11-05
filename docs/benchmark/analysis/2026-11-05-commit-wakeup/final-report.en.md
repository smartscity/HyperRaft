# Normal writes: COMMIT_ONLY and aligned native settings

[Actions 42042523520](https://github.com/smartscity/HyperRaft/actions/runs/42042523520)

Measured source: 7a8dd64bf4d99691ca7233a4434320172c76f513

63 samples, three rounds: 4096 requests with empty/4096 preloaded history; 2048 diagnostic requests. Three replicas in one JVM, SHARED business, Java 21, 1 GiB. Both engines use windows 1/2, entry limit 32 and byte limit 49152; encoding, actual batches and storage still differ. Not a dedicated capacity baseline. Judge HyperRaft gains against COMMIT_BASE; a changed JRaft ranking alone is not a HyperRaft optimization.

COMMIT_BASE removes prior ACK priority; WAKE_ONLY adds completion notification; ORDER_ONLY checks commit eligibility earlier; CANDIDATE combines them. Old reports are preserved; use same-run controls as denominators.

## Outcome and adoption decision

**Execution and evidence validation PASS; the goal of fixing both admission and commit dispatch at window 1 is NOT_MET.** The combined candidate provides partial improvements, not an overall performance win. It remains on the test branch for review; do not replace the COMMIT_ONLY baseline or change the default replication window on this evidence. No merge, release or deployment occurred.

- **Position 1:** mean **9.502 → 8.905 ms (6.28% better)**, but P99 **51.645 → 55.844 ms (8.13% worse)**; its mean remains **7.60×** matched-window JRaft.
- **Position 9:** observed durable-and-ACK to dispatch falls **3.149 → 2.618 ms (16.86%)**, while the entire position rises **25.456 → 25.692 ms (0.93% worse)**; still **2.17×** JRaft. Shortening the last segment did not fix the whole wait.
- **Probe-free window 1:** empty-history mean **20.407 → 20.198 ms (−1.02%)**, P99.9 **71.079 → 77.637 ms (+9.23%)**; preloaded-history mean **14.445 → 14.697 ms (+1.75%)**. Round directions disagree; no stable gain is established.
- **Window 2 merits further validation:** combined W2 improves mean versus COMMIT_BASE in all three rounds of both workloads, pooled **−8.65% / −8.10%**, with lower pooled P99/P99.9 too. Against combined W1, however, preloaded-history P99 rises **4.92%** and P99.9 **22.93%**. This does not justify changing the default window.
- **Alignment leaves a substantial gap:** at W1, empty/preloaded means are HyperRaft **20.198 / 14.697 ms**, JRaft **9.949 / 7.499 ms**; at W2, **18.642 / 13.276 ms** versus **11.094 / 6.801 ms**. The previous larger JRaft window cannot explain the whole gap.

![Focused positions and E2E comparison](focus.en.svg)

Source references: [ReplicaStorage](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java), [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java), [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java), [JRaft native settings](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountReplica.java).

### Position 1: queue residence still dominates; wakeup does not remove the storage barrier

Combined W1 admission comprises **0.076 + 0.123 + 7.909 + 0.797 = 8.905 ms**. Mailbox residence accounts for **88.81%**. Runtime-to-offer includes copying, monitor acquisition and enqueue work; the entire 0.123 ms is not lock contention.

Residence decreases **8.431 → 7.909 ms**. Admission intersects APPEND/COMMIT slots for **2.797 / 2.395 ms**, totaling **58.31%**. Time outside storage slots barely changes, **3.671 → 3.713 ms**. The single storage slot still protects index and durability ordering. Completion notification only brings forward collection opportunities; it does not admit ordinary writes across unfinished I/O.

WAKE_ONLY reduces observed I/O-end-to-owner-complete-entry mean **0.695 → 0.454 ms**, supporting a local notification benefit, yet admission mean rises **9.502 → 9.860 ms**. Across 6,144 diagnostic writes, APPEND slots increase **360 → 422**, COMMIT slots **320 → 351**. Faster consumption can change batching cadence: the counts support a smaller-batch/more-operation hypothesis, not a proven unique cause or physical fsync counts. Combined W1 records **412 / 331** slots, also above baseline. Next correlate actual entries, bytes, force counts and service times per batch before evaluating bounded coalescing or notification policies.

An additional reduction of raw leader `DURABLE` events verifies complete, nonduplicated index coverage for each 2,048-request sample. Actual mean append batch size falls from **17.07 entries** at baseline to **14.56** for WAKE_ONLY and **14.91** for combined W1; combined W2 averages **17.41**. Smaller realized batches in the wakeup candidates are directly observed; attributing additional latency still requires per-batch service and force evidence. [Raw batch reduction](../../evidence/2026-11-05-commit-wakeup/remote/append-batch-summary.json).

### Position 9: savings in the last segment are offset earlier

The following **mean partition** uses the same request population: accepted→first send, first send→both local durability and ACK observed, then both observed→commit dispatch. The middle includes follower persistence and owner consumption; it is not network RTT. Percentiles are not additive.


| Variant | Accepted→send | Send→both observed | Both→dispatch | Position 9 total ms |
|---|---:|---:|---:|---:|
| COMMIT_BASE | 9.967 | 12.340 | 3.149 | 25.456 |
| WAKE_ONLY | 11.804 | 13.844 | 3.698 | 29.346 |
| ORDER_ONLY | 10.521 | 13.259 | 3.261 | 27.041 |
| CANDIDATE_W1 | 10.226 | 12.849 | 2.618 | 25.692 |
| CANDIDATE_W2 | 3.092 | 15.505 | 2.663 | 21.260 |

Combined W1 saves **0.531 ms** in the last segment, adds **0.258 ms** before first send and **0.509 ms** in the middle, yielding **0.237 ms** more across position 9. Neither ORDER_ONLY nor WAKE_ONLY reduces the last segment alone; do not credit the combined gain independently to both changes.

Window 2 reduces pre-send **10.226 → 3.092 ms**, but the middle grows **12.849 → 15.505 ms**, admission **8.905 → 9.793 ms**, and position 12 **12.537 → 13.572 ms**. It relieves the window-1 pre-send constraint while exposing downstream queueing; not every position gets faster.

Combined W1 adds **1.210 ms** to position 12 versus baseline; the post-owner-callback-to-compute intersection grows **7.519 → 9.062 ms**. Same-request **1+9+12** mean rises **46.285 → 47.134 ms**, diagnostic E2E **48.415 → 49.291 ms**. A shorter final dispatch segment therefore does not establish reduced total waiting. The durable marker follows publication and is not the precise future-ready or runnable instant.

### Isolated changes and next steps

1. **Retain COMMIT_ONLY as the performance control; do not promote WAKE/ORDER yet.** WAKE_ONLY improves empty-history mean 2.17% but regresses preloaded mean 4.08%. ORDER_ONLY regresses preloaded mean 6.25% and P99 85.61%. A shorter local path does not justify general adoption.
2. **Measure batching and completion collection before changing admission.** Correlate queue entry, I/O start/end, future publication, owner consumption, entries, bytes and force counts per batch. Test whether smaller batches offset wakeup savings. Evaluate bounded coalescing only with supporting evidence, checking low-load tails, hot/cold-group fairness and shutdown rejection.
3. **Isolate window gains.** Add COMMIT_ONLY W2 versus combined W2. Only combined W1→W2 isolates window size today; the experiment does not establish that W2 needs WAKE/ORDER. Keep default W1 until tails are validated across both workloads.
4. **Then review admission/persistence pipelining.** Do not simply accept another batch while storage is busy. Model reserved versus durable indices, term changes, failures, shutdown and bounded receipt ownership, then perform architecture review and fault validation.
5. **Further split position 12 and position 5.** Separate Apply queues, preceding business work, reads, future completion, callbacks and driver observation. Success must still require majority-durable commit and leader Apply. Resource metrics nominate causes; they do not attribute spikes directly to GC.

These are proposed follow-ups, not additional timed runs. The position review below uses same-run COMMIT_BASE and matched W1 JRaft; complete W2 stage data follows separately.

## Twelve positions: strengths, regressions and verification

| Position | Combined−baseline Mean / P99 ms | Combined−JRaft W1 Mean / P99 ms | Assessment and next verification |
|---|---:|---:|---|
| 1. Submission / admission queue | -0.597 / +4.199 | +7.733 / +48.377 | Residence remains 88.81%; inspect barriers, batching and owner collection per batch without bypassing busy. |
| 2. Accepted to business Apply | +1.446 / +12.961 | +14.250 / +42.441 | The combined 9+12 mean and tail regress; accept changes using same-request joint wait and probe-free E2E. |
| 3. Business computation | +0.021 / +0.256 | +0.006 / -0.618 | Mean slightly exceeds JRaft while P99 is lower; preserve account semantics and require CPU evidence before tuning. |
| 4. Immutable state installation | +0.007 / +0.030 | -0.010 / -0.897 | Lower mean/P99 than JRaft, but worse than own baseline; retain shared state and full history. |
| 5. Applied result to observed completion | -0.002 / +0.039 | +1.896 / +7.943 | At 2.018 ms it remains far above JRaft; future completion, callbacks and driver observation were not split this round. |
| 6. Storage setup / queue | +0.073 / +3.416 | +0.990 / +5.648 | Mean/P99 exceed both baseline and JRaft; separate shared I/O queueing from physical service per actual batch. |
| 7. Leader synchronous log persistence | -0.480 / -2.544 | +2.857 / +4.444 | Improves against baseline but remains above JRaft; inspect batches and force, preserving synchronous durability. |
| 8. First send to first successful ACK | +0.554 / +1.625 | +3.403 / +5.636 | Mean/P99 regress; split transport, follower persistence, ACK callbacks and owner handling, not a pure RTT. |
| 9. Accepted to commit dispatch | +0.237 / -0.796 | +13.846 / +21.300 | The last segment improves without lowering the full mean; use the three-part partition without double-counting. |
| 10. Commit storage queue | -0.126 / -0.734 | N/A | Mean/P99 improve; JRaft has no equivalent standalone boundary, so neither zero nor a ranking is valid. |
| 11. Commit metadata persistence | -0.151 / +0.481 | N/A | Mean improves but P99 worsens; preserve commit recovery semantics despite the absent JRaft boundary. |
| 12. Commit dispatch to business Apply | +1.210 / +13.198 | +0.404 / +27.709 | Mean/P99 regress; much of the increase is after the owner callback. Split Apply queueing and preceding business work. |

Negative is lower; positive is higher. Diagnostics are separate from probe-free E2E. Admission ends at HyperRaft RESERVED versus JRaft LogManager.appendEntries entry; a single position cannot rank algorithms.

## Isolated effects and round variation

| Cell | Before → after | Mean Δ | P99 Δ | P99.9 Δ | Round Mean Δ |
|---|---|---:|---:|---:|---|
| fixed-default | COMMIT_BASE → WAKE_ONLY | -2.17% | -10.29% | -2.18% | +3.12%, -3.58%, -6.07% |
| fixed-default | COMMIT_BASE → ORDER_ONLY | +0.74% | -7.71% | -4.98% | +0.64%, +7.97%, -5.77% |
| fixed-default | COMMIT_BASE → CANDIDATE_W1 | -1.02% | -8.98% | +9.23% | -2.39%, +3.00%, -3.36% |
| fixed-default | COMMIT_BASE → CANDIDATE_W2 | -8.65% | -19.34% | -5.11% | -3.59%, -1.93%, -19.74% |
| fixed-default | CANDIDATE_W1 → CANDIDATE_W2 | -7.70% | -11.38% | -13.13% | -1.23%, -4.79%, -16.95% |
| fixed-default | J_SHARED → CANDIDATE_W1 | +103.02% | +128.27% | +153.28% | +114.42%, +89.66%, +106.32% |
| fixed-default | J_W2 → CANDIDATE_W2 | +68.04% | +90.49% | +83.26% | +60.85%, +76.63%, +67.76% |
| fixed-history | COMMIT_BASE → WAKE_ONLY | +4.08% | +2.68% | -16.62% | -8.65%, +11.33%, +10.28% |
| fixed-history | COMMIT_BASE → ORDER_ONLY | +6.25% | +85.61% | +74.83% | +8.49%, +10.58%, -0.22% |
| fixed-history | COMMIT_BASE → CANDIDATE_W1 | +1.75% | -8.50% | -23.69% | -0.41%, +7.52%, -1.57% |
| fixed-history | COMMIT_BASE → CANDIDATE_W2 | -8.10% | -4.01% | -6.19% | -10.90%, -6.19%, -7.03% |
| fixed-history | CANDIDATE_W1 → CANDIDATE_W2 | -9.67% | +4.92% | +22.93% | -10.54%, -12.75%, -5.54% |
| fixed-history | J_SHARED → CANDIDATE_W1 | +95.98% | +55.98% | +6.79% | +60.75%, +106.27%, +138.13% |
| fixed-history | J_W2 → CANDIDATE_W2 | +95.21% | +52.26% | +80.56% | +95.88%, +88.77%, +101.18% |

These are short fixed-work bursts with balanced ordering across three rounds, without confidence intervals or dedicated-hardware validation. W2 versus COMMIT_BASE changes both window and implementation; do not assign its total gain to one factor.

## Window 2: per-position matched-setting comparison

| Position | HyperRaft W2 Mean / P99 ms | JRaft W2 Mean / P99 ms |
|---|---:|---:|
| 1. Submission / admission queue | 9.793 / 42.611 | 1.145 / 6.391 |
| 2. Accepted to business Apply | 34.832 / 111.728 | 26.709 / 66.371 |
| 3. Business computation | 0.064 / 1.328 | 0.090 / 2.660 |
| 4. Immutable state installation | 0.057 / 1.261 | 0.071 / 2.065 |
| 5. Applied result to observed completion | 2.750 / 19.803 | 0.141 / 4.122 |
| 6. Storage setup / queue | 1.718 / 6.405 | 0.710 / 5.524 |
| 7. Leader synchronous log persistence | 5.088 / 14.953 | 1.504 / 6.359 |
| 8. First send to first successful ACK | 15.490 / 34.674 | 10.229 / 21.976 |
| 9. Accepted to commit dispatch | 21.260 / 45.675 | 11.794 / 24.103 |
| 10. Commit storage queue | 0.679 / 3.223 | N/A |
| 11. Commit metadata persistence | 2.401 / 6.089 | N/A |
| 12. Commit dispatch to business Apply | 13.572 / 86.993 | 14.915 / 53.747 |

## Actual settings and evidence limits

| Setting | HyperRaft | JRaft |
|---|---|---|
| Input | SHARED, inflight 64, 29 B, 4096 requests, preload 0/4096 | Same |
| Replication window | 1/2; observed diagnostic peaks 1/2 | Actual maxReplicatorInflightMsgs=1/2; pipeline=true; occupancy not independently measured |
| Batch limits | appendEntries=32, appendBytes=49152, batchWait=0 | Actual maxEntriesSize=32, maxByteCountPerRpc=49152, applyBatch=32 |
| Durability | WAL/metadata/directory force; Apply after commit | sync=true, syncMeta=true; native RocksDB implementation |
| Other | Apply stripes/node=2 | Disruptor=1024, enableMetrics=false |

Actual runtime outputs supply these settings and the raw validator verifies them. Equal limits do not imply identical realized batches, encoded bytes or persistence protocols. The driver calls the local submit API; replicas use native transport, excluding a separate client RPC. The shared runner has 2 vCPU / 8.32 GB; three replicas and the driver contend within one JVM/host. This is neither cross-machine capacity nor proof of architectural superiority.

HyperRaft position 12 includes commit persistence; JRaft exposes no equivalent separate disk marker. Resource labels identify participants, not exclusive causes. GC/JVM pauses, CPU preemption and I/O contention can affect many positions; this run has no request-aligned pause evidence establishing GC as the cause of tails.


## Completion and reproduction evidence

[Evidence record](../../evidence/2026-11-05-commit-wakeup/README.md): all 63 samples and 215,040 measured requests are complete. Raw manifests, source/common-JAR invariance, actual settings and request correlations pass. The 50,998,387-byte artifact matches GitHub SHA-256; all five generated files reproduce byte for byte locally. This edition adds attribution and visual review.

Final source 7a8dd64 passes remote clean build in 16m38s: 764 standard JUnit tests, zero failures/errors, four skips, including 198 integration and 148 Runtime tests; six separate native probes, 87 analysis tests and all 153 gates pass. Four HyperRaft controls/candidate plus one aligned JRaft fixture each complete 128 requests. Compatibility fixtures are not full regression suites for every derived version.

The initial source check was deliberately cancelled before timing to fix a rejection path. A subsequent Gradle HTTP 500 occurred before Java compilation. The successful result is attempt 2 manually restarted on the same source; only this attempt executed timing. Failed evidence is retained, with no best-of repeated timing. All 13 prior reports/diagrams/data files retain their hashes. The [previous report](../2026-11-05-owner-progress/final-report.en.md) is preserved; do not attribute changes by subtracting absolute times across runners.

## Probe-free E2E

| Cell / variant | Mean / P99 / P99.9 ms | Mean / P99 Δ vs COMMIT_BASE | Round Mean ms |
|---|---:|---:|---|
| fixed-default/COMMIT_BASE | 20.407 / 61.973 / 71.079 | +0.00% / +0.00% | 20.742, 19.323, 21.156 |
| fixed-default/WAKE_ONLY | 19.964 / 55.597 / 69.531 | -2.17% / -10.29% | 21.389, 18.630, 19.872 |
| fixed-default/ORDER_ONLY | 20.557 / 57.196 / 67.538 | +0.74% / -7.71% | 20.874, 20.862, 19.935 |
| fixed-default/CANDIDATE_W1 | 20.198 / 56.407 / 77.637 | -1.02% / -8.98% | 20.246, 19.902, 20.446 |
| fixed-default/CANDIDATE_W2 | 18.642 / 49.990 / 67.445 | -8.65% / -19.34% | 19.997, 18.949, 16.980 |
| fixed-default/J_SHARED | 9.949 / 24.711 / 30.653 | -51.25% / -60.13% | 9.442, 10.493, 9.910 |
| fixed-default/J_W2 | 11.094 / 26.243 / 36.803 | -45.64% / -57.65% | 12.432, 10.728, 10.122 |
| fixed-history/COMMIT_BASE | 14.445 / 26.717 / 38.987 | +0.00% / +0.00% | 14.965, 13.904, 14.466 |
| fixed-history/WAKE_ONLY | 15.034 / 27.434 / 32.508 | +4.08% / +2.68% | 13.671, 15.478, 15.953 |
| fixed-history/ORDER_ONLY | 15.348 / 49.590 / 68.160 | +6.25% / +85.61% | 16.236, 15.375, 14.434 |
| fixed-history/CANDIDATE_W1 | 14.697 / 24.445 / 29.752 | +1.75% / -8.50% | 14.904, 14.949, 14.238 |
| fixed-history/CANDIDATE_W2 | 13.276 / 25.647 / 36.575 | -8.10% / -4.01% | 13.334, 13.044, 13.449 |
| fixed-history/J_SHARED | 7.499 / 15.672 / 27.861 | -48.08% / -41.34% | 9.272, 7.247, 5.979 |
| fixed-history/J_W2 | 6.801 / 16.845 / 20.257 | -52.92% / -36.95% | 6.807, 6.910, 6.685 |

## Twelve diagnostic positions

| Position | COMMIT_BASE | WAKE_ONLY | ORDER_ONLY | CANDIDATE W1 | JRaft W1 |
|---|---:|---:|---:|---:|---:|
| 1. Submission / admission queue | 9.502 / 51.645 | 9.860 / 42.632 | 10.567 / 68.016 | 8.905 / 55.844 | 1.172 / 7.467 |
| 2. Accepted to business Apply | 36.783 / 93.551 | 42.897 / 103.489 | 38.651 / 103.957 | 38.230 / 106.513 | 23.980 / 64.071 |
| 3. Business computation | 0.062 / 1.173 | 0.079 / 1.299 | 0.071 / 1.308 | 0.083 / 1.429 | 0.077 / 2.047 |
| 4. Immutable state installation | 0.048 / 0.979 | 0.061 / 1.114 | 0.058 / 1.054 | 0.055 / 1.009 | 0.065 / 1.906 |
| 5. Applied result to observed completion | 2.020 / 11.224 | 2.430 / 13.002 | 1.995 / 13.155 | 2.018 / 11.263 | 0.122 / 3.320 |
| 6. Storage setup / queue | 1.642 / 6.492 | 1.763 / 8.240 | 1.588 / 8.195 | 1.715 / 9.908 | 0.725 / 4.260 |
| 7. Leader synchronous log persistence | 4.754 / 12.046 | 5.602 / 12.944 | 5.282 / 15.434 | 4.274 / 9.502 | 1.416 / 5.058 |
| 8. First send to first successful ACK | 12.294 / 26.546 | 13.844 / 26.954 | 13.251 / 27.037 | 12.849 / 28.171 | 9.446 / 22.535 |
| 9. Accepted to commit dispatch | 25.456 / 49.153 | 29.346 / 66.022 | 27.041 / 59.492 | 25.692 / 48.357 | 11.846 / 27.058 |
| 10. Commit storage queue | 0.702 / 3.718 | 0.697 / 3.601 | 0.578 / 3.393 | 0.577 / 2.984 | N/A |
| 11. Commit metadata persistence | 2.437 / 6.030 | 2.592 / 7.196 | 2.705 / 6.844 | 2.286 / 6.511 | N/A |
| 12. Commit dispatch to business Apply | 11.328 / 63.320 | 13.551 / 71.156 | 11.610 / 60.775 | 12.537 / 76.518 | 12.134 / 48.810 |

![Stages](stages.en.svg)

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
[Rendered side-by-side flow](flow.en.svg)

Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

Cells are Mean/P99 ms. 2=9+12; other spans overlap. Do not sum twelve stages or percentiles. Resource labels are not exclusive causes; spikes are not automatically GC.

## Stages 1 and 9 decomposition (round means, ms)

| Variant / round | Local→runtime | Runtime→offer | Residence | Extract→reserve | Pre-send | Observed durable+ACK→dispatch |
|---|---:|---:|---:|---:|---:|---:|
| COMMIT_BASE/1 | 0.083 | 0.126 | 8.521 | 0.952 | 10.001 | 3.408 |
| WAKE_ONLY/1 | 0.117 | 0.165 | 8.652 | 0.879 | 11.657 | 3.318 |
| ORDER_ONLY/1 | 0.069 | 0.121 | 8.571 | 0.731 | 9.659 | 3.108 |
| CANDIDATE_W1/1 | 0.082 | 0.116 | 7.699 | 0.706 | 10.336 | 2.659 |
| CANDIDATE_W2/1 | 0.083 | 0.109 | 8.417 | 0.725 | 2.815 | 2.441 |
| CANDIDATE_W2/2 | 0.097 | 0.139 | 9.262 | 0.743 | 3.293 | 2.777 |
| CANDIDATE_W1/2 | 0.078 | 0.148 | 8.449 | 0.918 | 10.412 | 2.927 |
| ORDER_ONLY/2 | 0.081 | 0.155 | 7.861 | 0.722 | 11.103 | 3.368 |
| WAKE_ONLY/2 | 0.073 | 0.118 | 6.676 | 0.728 | 11.467 | 3.114 |
| COMMIT_BASE/2 | 0.055 | 0.096 | 7.475 | 0.755 | 8.930 | 2.380 |
| COMMIT_BASE/3 | 0.084 | 0.122 | 9.299 | 0.937 | 10.972 | 3.658 |
| WAKE_ONLY/3 | 0.127 | 0.191 | 10.442 | 1.413 | 12.288 | 4.662 |
| ORDER_ONLY/3 | 0.063 | 0.117 | 12.411 | 0.800 | 10.802 | 3.308 |
| CANDIDATE_W1/3 | 0.067 | 0.106 | 7.578 | 0.767 | 9.929 | 2.268 |
| CANDIDATE_W2/3 | 0.084 | 0.164 | 8.667 | 0.889 | 3.167 | 2.772 |

Raw intersections, windows, resources and complete requests are retained in artifact measurement/summary.json and sample files. Observed durability/ACK is not the exact future-publication instant; shorter spans do not prove a unique cause.

## Same-request joint waiting

| Variant | Diagnostic E2E Mean / P99 | 1+9+12 Mean / P99 |
|---|---:|---:|
| COMMIT_BASE | 48.415 / 126.164 | 46.285 / 124.806 |
| WAKE_ONLY | 55.327 / 131.829 | 52.757 / 124.922 |
| ORDER_ONLY | 51.344 / 243.288 | 49.219 / 239.537 |
| CANDIDATE_W1 | 49.291 / 132.162 | 47.134 / 126.459 |
| CANDIDATE_W2 | 47.496 / 139.295 | 44.625 / 133.686 |
| J_SHARED | 25.415 / 69.102 | 25.151 / 68.810 |
| J_W2 | 28.156 / 69.265 | 27.854 / 68.957 |

## Storage-slot intersections and resources

| Variant / round | Pre-send APPEND / COMMIT overlap ms | Admission outside slots ms | Peak flights |
|---|---:|---:|---:|
| COMMIT_BASE/1 | 7.099 / 0.917 | 3.471 | 1 |
| WAKE_ONLY/1 | 7.734 / 1.541 | 3.560 | 1 |
| ORDER_ONLY/1 | 6.733 / 1.141 | 3.046 | 1 |
| CANDIDATE_W1/1 | 7.077 / 1.091 | 2.981 | 1 |
| CANDIDATE_W2/1 | 1.706 / 0.175 | 2.917 | 2 |
| CANDIDATE_W2/2 | 1.958 / 0.114 | 3.681 | 2 |
| CANDIDATE_W1/2 | 6.711 / 1.222 | 4.201 | 1 |
| ORDER_ONLY/2 | 7.479 / 1.333 | 2.791 | 1 |
| WAKE_ONLY/2 | 8.168 / 1.210 | 2.532 | 1 |
| COMMIT_BASE/2 | 5.050 / 1.350 | 3.894 | 1 |
| COMMIT_BASE/3 | 7.278 / 1.166 | 3.649 | 1 |
| WAKE_ONLY/3 | 8.227 / 1.188 | 4.975 | 1 |
| ORDER_ONLY/3 | 7.331 / 1.069 | 3.789 | 1 |
| CANDIDATE_W1/3 | 5.835 / 1.141 | 3.955 | 1 |
| CANDIDATE_W2/3 | 1.929 / 0.088 | 3.499 | 2 |

| Cell / variant / round | TPS | CPU ms / success | Java allocation KiB / success | GC ms |
|---|---:|---:|---:|---:|
| fixed-default/COMMIT_BASE/1 | 3010.1 | 0.635 | 17.872 | 48 |
| fixed-default/WAKE_ONLY/1 | 2922.9 | 0.652 | 17.923 | 57 |
| fixed-default/ORDER_ONLY/1 | 2977.2 | 0.642 | 17.843 | 46 |
| fixed-default/CANDIDATE_W1/1 | 3068.2 | 0.623 | 18.111 | 58 |
| fixed-default/CANDIDATE_W2/1 | 3115.4 | 0.613 | 17.851 | 38 |
| fixed-default/J_SHARED/1 | 6246.1 | 0.312 | 15.691 | 19 |
| fixed-default/J_W2/1 | 4778.3 | 0.342 | 15.842 | 20 |
| fixed-default/J_W2/2 | 5508.8 | 0.359 | 15.870 | 22 |
| fixed-default/J_SHARED/2 | 5661.7 | 0.349 | 15.705 | 18 |
| fixed-default/CANDIDATE_W2/2 | 3289.2 | 0.579 | 17.749 | 40 |
| fixed-default/CANDIDATE_W1/2 | 3146.4 | 0.605 | 17.739 | 37 |
| fixed-default/ORDER_ONLY/2 | 2998.1 | 0.632 | 17.605 | 47 |
| fixed-default/WAKE_ONLY/2 | 3371.5 | 0.564 | 17.554 | 47 |
| fixed-default/COMMIT_BASE/2 | 3228.7 | 0.583 | 17.970 | 42 |
| fixed-default/J_SHARED/3 | 5988.3 | 0.322 | 15.740 | 19 |
| fixed-default/J_W2/3 | 5795.0 | 0.339 | 15.833 | 19 |
| fixed-default/COMMIT_BASE/3 | 2898.1 | 0.662 | 17.828 | 51 |
| fixed-default/WAKE_ONLY/3 | 3133.2 | 0.610 | 17.892 | 42 |
| fixed-default/ORDER_ONLY/3 | 3136.4 | 0.605 | 17.760 | 49 |
| fixed-default/CANDIDATE_W1/3 | 3059.9 | 0.623 | 17.975 | 38 |
| fixed-default/CANDIDATE_W2/3 | 3634.4 | 0.520 | 17.471 | 43 |
| fixed-history/COMMIT_BASE/1 | 4199.7 | 0.447 | 17.473 | 12 |
| fixed-history/WAKE_ONLY/1 | 4610.1 | 0.405 | 17.529 | 4 |
| fixed-history/ORDER_ONLY/1 | 3904.2 | 0.479 | 17.414 | 5 |
| fixed-history/CANDIDATE_W1/1 | 4236.3 | 0.444 | 17.491 | 17 |
| fixed-history/CANDIDATE_W2/1 | 4721.3 | 0.393 | 17.339 | 4 |
| fixed-history/J_SHARED/1 | 6575.0 | 0.300 | 15.457 | 17 |
| fixed-history/J_W2/1 | 8820.6 | 0.220 | 15.790 | 5 |
| fixed-history/J_W2/2 | 8525.8 | 0.227 | 15.901 | 9 |
| fixed-history/J_SHARED/2 | 8269.9 | 0.234 | 12.958 | 7 |
| fixed-history/CANDIDATE_W2/2 | 4851.0 | 0.386 | 17.103 | 7 |
| fixed-history/CANDIDATE_W1/2 | 4238.2 | 0.439 | 17.490 | 5 |
| fixed-history/ORDER_ONLY/2 | 4087.7 | 0.454 | 17.453 | 12 |
| fixed-history/WAKE_ONLY/2 | 4095.0 | 0.459 | 17.554 | 11 |
| fixed-history/COMMIT_BASE/2 | 4529.5 | 0.413 | 17.389 | 16 |
| fixed-history/J_SHARED/3 | 9969.3 | 0.198 | 11.559 | 11 |
| fixed-history/J_W2/3 | 8602.5 | 0.227 | 15.851 | 9 |
| fixed-history/COMMIT_BASE/3 | 4364.8 | 0.427 | 17.369 | 6 |
| fixed-history/WAKE_ONLY/3 | 3942.0 | 0.474 | 17.547 | 13 |
| fixed-history/ORDER_ONLY/3 | 4335.2 | 0.430 | 17.874 | 5 |
| fixed-history/CANDIDATE_W1/3 | 4400.7 | 0.427 | 17.825 | 5 |
| fixed-history/CANDIDATE_W2/3 | 4665.8 | 0.403 | 17.038 | 4 |
