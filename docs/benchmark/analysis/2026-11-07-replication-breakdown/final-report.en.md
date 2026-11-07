# Normal writes: autonomous storage, capacity control and JRaft

**Breakdown refresh.** Positions 8, 9 and 12 are expanded from original Actions run 42376878427, not a new timed run. Production matches measured source 0f960e4; the pre-refresh HEAD is 11017ae. The previous report and its validation are preserved. New offline correlations, missing measurements and experiment plans are in [breakdown data](breakdown.json) and [refresh validation](verification.json). Stable performance adoption remains NOT_MET.

[Actions 42376878427](https://github.com/smartscity/HyperRaft/actions/runs/42376878427)

Report date (UTC): 2026-11-07

Measured candidate source: 0f960e471bb3db60445af70c0f5672224a79c46d

Measurement environment timestamps: ['2026-11-07T13:43:59.507517759Z', '2026-11-07T14:02:29.366027868Z']. HEAD when generated: 0f960e471bb3db60445af70c0f5672224a79c46d. Current production/build inputs versus measured source: MATCH. Analysis scripts: DRIFT. Worktree changes and file drift appear in review-data.json; final binary/artifact checks appear in verification.json. Report generation is not a new benchmark.

BASE: previous two-batch ahead admission, source fe916b7bbdf51114b9ca1ec04f26e2818710f8a6. WIDE changes only its pending capacity and keeps owner-driven dispatch. CANDIDATE adds bounded autonomous consumption, consumer coalescing and queued commit. J is JRaft 1.4.1.

72 samples, three rounds, replication windows W1/W2. Each probe-free case has 4096 requests; each diagnostic has 2048; each uses a separate 512-request warmup. Empty and 4096-record history are compared separately, with 64 requests in flight.

Three replicas and driver share a Java 21/1-GiB JVM on hosted hardware; not multi-machine capacity or an SLA. Environment: 2 vCPU, Intel(R) Xeon(R) Platinum 8370C CPU @ 2.80GHz, ext4, JDK 21.0.13+9-LTS.

Aligned: 32-entry admission batches, 49,152-byte message limits, windows 1/2, JRaft applyBatch=32 and pipeline/sync/syncMeta=true. JRaft has 4096 Disruptor slots (1024 in the prior report). Event slots differ from HyperRaft entry/byte credits; realized disk batches, force counts and maximum memory are not claimed equal.

HyperRaft uses 4096 entries / 64 MiB in probe-free cases and 256 entries / 1 MiB in diagnostics, consistently across its three variants within each case type. Diagnostic and probe-free capacities differ; never pool them or subtract them to estimate probe overhead.

WIDE bounds pending work plus one separate active batch; CANDIDATE bounds queued, running and uncollected work together. Input concurrency 64 is below the enlarged configured limits. This control helps distinguish capacity effects but does not isolate every internal change or justify exclusive method-level attribution.

## Overview: end-to-end and core resource positions

**Stable performance adoption: NOT_MET**. Review both workloads, means, P99/P99.9 and all three rounds; correctness is not performance acceptance.

**Empty-history workload.** Candidate E2E mean is 18.296 ms versus BASE 18.647 ms (-1.88%); P99 changes from 35.991 to 63.495 ms (+76.42%). JRaft mean / P99 is 10.055 / 26.701 ms.

**Preloaded-history workload.** Candidate E2E mean is 13.580 ms versus BASE 13.000 ms (+4.46%); P99 changes from 23.856 to 24.419 ms (+2.36%). JRaft mean / P99 is 7.708 / 18.962 ms.

| Workload / variant | Mean / P99 / P99.9 ms | TPS | Mean vs BASE |
|---|---:|---:|---:|
| fixed-default/BASE_W1 | 18.647 / 35.991 / 38.701 | 3346.2 | +0.00% |
| fixed-default/WIDE_W1 | 18.432 / 35.531 / 60.207 | 3381.8 | -1.15% |
| fixed-default/CANDIDATE_W1 | 18.296 / 63.495 / 70.701 | 3414.9 | -1.88% |
| fixed-default/J_SHARED | 10.055 / 26.701 / 38.158 | 5948.7 | -46.08% |
| fixed-default/BASE_W2 | 17.468 / 75.332 / 108.898 | 3566.8 | +0.00% |
| fixed-default/WIDE_W2 | 16.999 / 35.508 / 42.732 | 3631.8 | -2.68% |
| fixed-default/CANDIDATE_W2 | 20.817 / 72.531 / 78.256 | 3009.6 | +19.18% |
| fixed-default/J_W2 | 10.632 / 28.364 / 32.801 | 5554.5 | -39.13% |
| fixed-history/BASE_W1 | 13.000 / 23.856 / 29.602 | 4844.0 | +0.00% |
| fixed-history/WIDE_W1 | 12.829 / 21.570 / 24.169 | 4903.1 | -1.32% |
| fixed-history/CANDIDATE_W1 | 13.580 / 24.419 / 28.052 | 4645.6 | +4.46% |
| fixed-history/J_SHARED | 7.708 / 18.962 / 23.057 | 7912.4 | -40.71% |
| fixed-history/BASE_W2 | 12.235 / 25.019 / 30.750 | 5141.5 | +0.00% |
| fixed-history/WIDE_W2 | 12.191 / 24.492 / 29.902 | 5158.1 | -0.36% |
| fixed-history/CANDIDATE_W2 | 14.953 / 25.010 / 25.792 | 4226.6 | +22.21% |
| fixed-history/J_W2 | 6.801 / 14.983 / 17.026 | 8841.9 | -44.42% |

Negative deltas mean lower latency. TPS is total successes/total measured duration. Quantiles are recomputed from individual requests, never averaged.

The chart uses separately executed diagnostic cases. Their E2E and sequential path follow below; this is not a partition of the probe-free E2E above.

![Overview](overview.en.svg)

### Against BASE and capacity-only WIDE: three-round direction

| Control / workload / window | Mean / P99 / P99.9 change | Round 1 / 2 / 3 mean change |
|---|---:|---:|
| BASE/fixed-default/W1 | -1.88% / +76.42% / +82.68% | -0.67% / -5.26% / +0.87% |
| BASE/fixed-default/W2 | +19.18% / -3.72% / -28.14% | +8.74% / +26.28% / +23.77% |
| BASE/fixed-history/W1 | +4.46% / +2.36% / -5.23% | +3.74% / +7.46% / +2.23% |
| BASE/fixed-history/W2 | +22.21% / -0.04% / -16.12% | +23.64% / +18.05% / +25.18% |
| WIDE/fixed-default/W1 | -0.74% / +78.70% / +17.43% | -6.67% / +8.81% / -3.92% |
| WIDE/fixed-default/W2 | +22.46% / +104.26% / +83.13% | +17.63% / +36.86% / +14.32% |
| WIDE/fixed-history/W1 | +5.85% / +13.21% / +16.07% | +4.58% / +7.27% / +5.72% |
| WIDE/fixed-history/W2 | +22.66% / +2.11% / -13.74% | +27.01% / +25.80% / +15.61% |

### Same-request 1+9 and diagnostic E2E

| Variant | 1+9 Mean / P99 ms | Diagnostic E2E Mean / P99 ms |
|---|---:|---:|
| BASE_W1 | 39.949 / 85.840 | 53.744 / 135.989 |
| WIDE_W1 | 37.873 / 90.635 | 48.871 / 125.052 |
| CANDIDATE_W1 | 37.768 / 99.963 | 56.077 / 140.067 |
| J_SHARED | 14.091 / 40.549 | 25.800 / 82.824 |
| BASE_W2 | 36.246 / 101.990 | 50.997 / 140.568 |
| WIDE_W2 | 36.882 / 91.927 | 53.298 / 145.746 |
| CANDIDATE_W2 | 35.185 / 120.462 | 55.778 / 163.625 |
| J_W2 | 14.115 / 38.138 | 27.658 / 92.483 |

### Measured changes: less waiting or displaced waiting

| Diagnostic metric (mean) | BASE | WIDE | CANDIDATE |
|---|---:|---:|---:|
| 1. Admission ms | 4.850 | 3.698 | 5.347 |
| 6. Pre-I/O wait ms | 7.533 | 7.219 | 3.589 |
| 9. Before commit dispatch ms | 35.100 | 34.175 | 32.420 |
| 12. After commit dispatch ms | 10.979 | 8.929 | 15.699 |
| Reserved→storage submission initiated ms | 6.673 | 6.484 | 0.998 |
| Storage submission initiated→I/O ms | 0.860 | 0.735 | 2.591 |
| Total physical append batches | 412 | 419 | 590 |
| Mean entries per physical batch | 14.91 | 14.66 | 10.41 |

Diagnostic populations are equal; means weight requests equally and batches count complete DURABLE events. Parent/child spans must not be added.

**Confirmed mechanism.** Storage consumption no longer waits for per-batch owner collection; the decisive test establishes that structural change. CANDIDATE versus BASE measures the combined change. CANDIDATE versus WIDE tests beyond capacity alone, but does not isolate coalescing, queued commits and autonomous consumption individually.

**After observed commit prerequisites.** Per-round data follows. UNKNOWN preserves a race where durable state becomes visible before its marker; do not fabricate a nonnegative wait or discard that request.

| Variant / round | Durable + ACK → commit dispatch Mean ms | Signed observation offset Mean ms | Append marker races | Apply before commit-end marker |
|---|---:|---:|---:|---:|
| BASE_W1/1 | 4.078 | 4.078 | 0 | 0 |
| WIDE_W1/1 | 4.204 | 4.204 | 0 | 0 |
| CANDIDATE_W1/1 | 4.216 | 4.216 | 0 | 0 |
| BASE_W2/1 | 5.227 | 5.227 | 0 | 0 |
| WIDE_W2/1 | 3.842 | 3.842 | 0 | 0 |
| CANDIDATE_W2/1 | 3.888 | 3.888 | 0 | 0 |
| CANDIDATE_W2/2 | 3.514 | 3.514 | 0 | 0 |
| WIDE_W2/2 | 3.573 | 3.573 | 0 | 0 |
| BASE_W2/2 | 4.518 | 4.518 | 0 | 0 |
| CANDIDATE_W1/2 | 5.195 | 5.195 | 0 | 0 |
| WIDE_W1/2 | 4.102 | 4.102 | 0 | 0 |
| BASE_W1/2 | 4.854 | 4.854 | 0 | 0 |
| WIDE_W2/3 | 5.065 | 5.065 | 0 | 0 |
| CANDIDATE_W2/3 | 3.201 | 3.201 | 0 | 0 |
| BASE_W1/3 | 3.682 | 3.682 | 0 | 0 |
| WIDE_W1/3 | 2.790 | 2.790 | 0 | 0 |
| CANDIDATE_W1/3 | 2.900 | 2.900 | 0 | 0 |
| BASE_W2/3 | 3.375 | 3.375 | 0 | 0 |

Signed offsets retain every request and marker race. They are timestamp differences, not negative waits or exclusive owner-scheduling costs.


Position 2=9+12. Work in 6/7/8 overlaps 9; 10/11 overlaps 12. Post-publication markers can cross dispatch or business-start boundaries. Use per-request interval intersections, not unchecked subtraction, for residual waits. Never add overlapping spans or P99 values. Keep diagnostic and probe-free populations separate.

```mermaid
flowchart LR
  subgraph H["HyperRaft autonomous storage W1"]
    direction TB
    H1["1. Submission / admission queue<br/>5.347 / 52.386 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>32.420 / 74.330 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>15.699 / 68.348 ms<br/>Commit persistence / Apply scheduling"]
    H3["3. Business computation<br/>0.061 / 1.165 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.047 / 0.988 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>2.502 / 21.239 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>1.007 / 5.435 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>13.085 / 36.237 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>11.452 / 56.845 ms<br/>Prior Apply + retrieval + scheduling"]
    J3["3. Business computation<br/>0.079 / 2.359 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.064 / 1.952 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.114 / 3.321 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
```
Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

## Detail: twelve positions

### 1. Submission / admission queue

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 4.850 / 35.911 | 3.698 / 30.940 | 5.347 / 52.386 | 1.007 / 5.435 |

Mean change versus BASE / WIDE: +10.26% / +44.59%.
Versus JRaft: Mean +4.341 ms (+431.15%); P99 +46.950 ms (+863.83%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.

**Measured localization.** Four exact per-request parts of position 1, in mean milliseconds.

| Interval | BASE | WIDE | CANDIDATE |
|---|---:|---:|---:|
| Driver→server entry | 0.090 | 0.079 | 0.083 |
| Server entry→mailbox publication | 0.153 | 0.136 | 0.134 |
| Ingress mailbox residence | 3.878 | 2.933 | 4.387 |
| Extraction→reservation | 0.728 | 0.550 | 0.744 |

The candidate still mostly waits for owner-side ingress extraction: 4.387 ms, 82.04% of position 1. This residence alone exceeds JRaft’s entire 1.007-ms position 1, so differing endpoints cannot explain away the remaining ingress wait. Storage capacity was not exhausted: retained-entry peaks were 58/62/64 against 256. The fixed 29-byte payload plus record overhead for 64 inflight requests is also far below 1 MiB. More capacity is not supported as the remedy for this measured wait.

The busy path collects at most one storage receipt and one eligible ACK per owner pass; pending peer/control messages prevent drainAhead from extracting appends. The candidate produced 767 append receipts for 6144 requests, versus 412 append completion callbacks at physical-batch granularity in BASE. Autonomous I/O preserves these owner-side workloads and admission guards. Receipt counts and residence are measured; their individual millisecond contributions are not isolated. Record exact skip reasons, then separately test bounded completion collection and fair same-term ACK handling while preserving higher-term/control priority.


![admission](compare-admission.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 1 · 5.347 / 52.386 ms"]
    direction TB
    H0["Ingress Disruptor collects requests"]
    H1["Owner admits with remaining entry/byte credits"]
    H2["Reserve logical indices and bind requests<br/>RESERVED: position 1 ends"]
    H3["Immutable commands enter bounded storage queue"]
    H4["Shared storage worker takes, coalesces and persists next commands"]
    H5["Notify protocol owner<br/>Collection is not required for the next write"]
    H0 --> H1 --> H2 --> H3 --> H4
    H4 --> H5
    H4 -->|continue consuming| H4
  end
  subgraph J["JRaft · Position 1 · 1.007 / 5.435 ms"]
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
  class J0,J1,J2,J3,J4,J5 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H0,H1,H2,H3,H4,H5 hyper
  class H3,H4 focus
```

</details>


**What waits.** Ingress publication to owner-side index reservation and request binding. The bounded ingress Disruptor collects requests; it does not consume disk work.

**What changed.** The previous implementation reserved ahead but required owner collection before dispatching the next write. Immutable commands now enter a separate bounded queue. A shared storage worker consumes, coalesces and persists consecutive commands without per-batch owner collection. Admission can continue with entry/byte credits. Completed, uncollected receipts retain credits to bound backlog.

**JRaft’s corresponding path.** Its ingress consumer also hands batches to a log manager, which registers memory logs and publishes disk events; the disk consumer advances independently. That structure is now shared, but scheduling, credit release, realized batches and timing endpoints differ. JRaft position 1 ends at log-manager entry; HyperRaft includes reservation and binding.

**Decision and next experiment.** Compare this span, same-request 1+9 and probe-free E2E to detect waiting moved into position 6. WIDE tests capacity alone and has no autonomous consumption. Remaining delays need correlated ingress residence, exhausted credits and owner-consumption timestamps. Historical T1 wakeups shrank batches; more wakeups are not an established improvement.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 2. Accepted to business Apply

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 46.078 / 121.764 | 43.103 / 108.014 | 48.119 / 114.268 | 24.536 / 78.910 |

Mean change versus BASE / WIDE: +4.43% / +11.64%.
Versus JRaft: Mean +23.583 ms (+96.11%); P99 +35.358 ms (+44.81%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.


**What waits.** Admission completion to business start: positions 9+12, including replication, commit and execution dispatch. This is not exclusive CPU or device time.

**Cause and action.** JRaft aggregates persistence ballots and notifies its state machine; HyperRaft also persists commit metadata. Autonomous consumption removes per-batch handoffs, not quorum or commit semantics. Use positions 9 and 12 to locate changes. A lower position 1 with a higher position 2 can mean displaced waiting. WIDE controls capacity only. Separately test replication eligibility, commit queueing and Apply scheduling; never add this parent span to its children.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 3. Business computation

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 0.061 / 1.060 | 0.054 / 0.918 | 0.061 / 1.165 | 0.079 / 2.359 |

Mean change versus BASE / WIDE: +0.26% / +13.70%.
Versus JRaft: Mean -0.018 ms (-22.94%); P99 -1.194 ms (-50.62%).
HyperRaft has lower mean and P99 here; this position does not explain a JRaft lead in this run.
Root-cause status: UNKNOWN; this run does not isolate a computation or state-installation hotspot.


**What executes.** Account computation, primarily in-memory state access. The business workload is shared, but batching, cache state and preceding scheduling differ. JVM preemption or GC can inflate short spans.

**Evidence and action.** No account algorithm changed, so changes here cannot be attributed exclusively to the storage queue. JRaft uses its own state-machine consumer. Align computation, log retrieval and scheduling boundaries before attributing a gap. Optimize business hotspots only with repeatable CPU/allocation evidence; no business-algorithm alternative was tested or ruled out here.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 4. Immutable state installation

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 0.049 / 0.961 | 0.045 / 0.829 | 0.047 / 0.988 | 0.064 / 1.952 |

Mean change versus BASE / WIDE: -4.08% / +5.43%.
Versus JRaft: Mean -0.017 ms (-26.09%); P99 -0.964 ms (-49.38%).
HyperRaft has lower mean and P99 here; this position does not explain a JRaft lead in this run.
Root-cause status: UNKNOWN; this run does not isolate a computation or state-installation hotspot.


**What executes.** Immutable business-state installation: publishing the newly computed state, not client delivery.

**Why a gap may remain.** This is normally a short memory operation; preemption, allocations and cache state can affect observations. Both engines use the shared account state model, and its installation algorithm did not change. The gap cannot be attributed exclusively to the storage queue. Check boundaries across positions 3, 4 and 5, then correlate allocation and scheduling evidence per request. State-installation optimization has not been isolated here.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 5. Applied result to observed completion

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 2.706 / 14.517 | 1.971 / 11.609 | 2.502 / 21.239 | 0.114 / 3.321 |

Mean change versus BASE / WIDE: -7.51% / +26.97%.
Versus JRaft: Mean +2.388 ms (+2089.47%); P99 +17.919 ms (+539.63%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.


![delivery](compare-delivery.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Position 5 · 2.502 / 21.239 ms"]
    direction TB
    H0["Business state installed"]
    H1["Wait for driver poll<br/>and visible commit / Apply progress"]
    H2["Validate receipt identity + result codecs"]
    H3["Complete Future → driver observes it"]
    H0 --> H1 --> H2 --> H3
  end
  subgraph J["JRaft · Position 5 · 0.114 / 3.321 ms"]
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


**What waits.** Server result completion to driver observation: adapters, futures/callbacks and client scheduling. This is not purely network latency; driver and replicas share one JVM.

**JRaft difference.** Its callback delivery differs from HyperRaft client completion. A smaller span does not prove faster Raft networking. Autonomous storage did not directly change this path. Split result publication, client consumption and driver wakeup under a common delivery interface if this remains material. Earlier success semantics are not an acceptable optimization.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 6. Storage setup / queue

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 7.533 / 26.507 | 7.219 / 38.376 | 3.589 / 17.230 | 0.775 / 6.222 |

Mean change versus BASE / WIDE: -52.35% / -50.28%.
Versus JRaft: Mean +2.815 ms (+363.31%); P99 +11.008 ms (+176.94%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.

**Confirmed improvement.** Reservation to submission initiation fell from 6.673 to 0.998 ms; initiation to I/O rose from 0.860 to 2.591 ms. Their total still fell substantially: waiting both moved and decreased in position 6. The latter span includes preceding autonomous-queue work, not exclusively shared-executor delay.


**What waits.** Index reservation to append I/O start. Older controls wait for owner-driven dispatch; the candidate can wait inside its already-submitted command queue.

**How to distinguish it.** The partition table separates RESERVED→SUBMITTED and SUBMITTED→IO_BEGIN. A shorter first part and longer second part can simply relocate waiting. Judge their total, 1+9 and E2E. The second part includes preceding I/O, consumer batching and shared-worker scheduling, not exclusively executor queueing.

**JRaft difference and action.** Its independent disk consumer can coalesce multiple ingress events. The candidate now does likewise, bounded by existing entry/byte limits and intervening commit commands. WIDE controls capacity. Correlate realized batches, preceding command types and I/O intervals; unbounded queues would only hide pressure.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 7. Leader synchronous log persistence

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 5.234 / 14.223 | 4.877 / 15.298 | 5.191 / 12.887 | 1.422 / 6.849 |

Mean change versus BASE / WIDE: -0.83% / +6.43%.
Versus JRaft: Mean +3.769 ms (+265.02%); P99 +6.038 ms (+88.16%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.

**Realized batches.** For the same 6144 entries, HyperRaft physical appends increased from 412 to 590 (+43.20%), with 14.91→10.41 entries per batch. JRaft made 773 calls averaging 7.95 entries. Consumer coalescing did not preserve BASE’s realized batch size, so the per-batch persistence path executes more often. This establishes added work, not its exclusive contribution to all latency regressions. JRaft’s realized batches were smaller than the candidate’s; larger batches cannot explain its lower persistence latency here.


![storage](compare-storage.en.svg)

<details>
<summary>Mermaid</summary>

```mermaid
flowchart LR
  subgraph H["HyperRaft · Positions 6 and 7"]
    direction TB
    H0["Reserve and publish storage commands"]
    H1["6. Preparation / ordered queue / scheduling<br/>3.589 / 17.230 ms"]
    H2["Storage consumer coalesces within existing limits<br/>Not separately timed"]
    H3["7. Segment sync / metadata and directory sync<br/>5.191 / 12.887 ms"]
    H4["Publish completion; storage worker continues consuming"]
    H5["Owner later collects receipt and releases credits"]
    H0 --> H1 --> H2 --> H3 --> H4
    H4 --> H2
    H4 -.-> H5
  end
  subgraph J["JRaft · Positions 6 and 7"]
    direction TB
    J0["Batch incoming tasks"]
    J1["6. Log-manager / disk-consumer wait<br/>0.775 / 6.222 ms"]
    J2["Inside position 6: disk-consumer batching<br/>Subspan not separately timed"]
    J3["7. Synchronous RocksDB WriteBatch<br/>1.422 / 6.849 ms"]
    J0 --> J1 --> J2 --> J3
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  class J0,J1,J2,J3 jraft
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H0,H1,H2,H3,H4,H5 hyper
  class H1,H2,H4 focus
```

</details>


**What executes.** Append I/O entry to its completion marker: encoding, writes, synchronization and any intervening preemption, not pure device service.

**Confirmed path difference.** HyperRaft synchronizes segment data, writes and synchronizes a temporary metadata file, atomically replaces metadata, then synchronizes the directory. JRaft executes a synchronous RocksDB WriteBatch here. Autonomous queue consumption does not remove these persistence operations. Source confirms the sequence, but this run does not separately quantify data, metadata and directory synchronization contributions.

**Do not infer realized batches.** JRaft can coalesce ingress batches; HyperRaft physical appends remain capped at 32 entries. Use the measured batch table for both engines to determine which actually produced larger batches. The structure alone does not establish a JRaft batching advantage, and matching sync flags does not match force counts.

**Action.** If this dominates regressions, correlate entries/bytes per write and isolate consumer batching policy. Disabling durable synchronization or weakening success semantics is excluded. WIDE does not isolate storage-backend performance.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 8. First send to first successful ACK

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 13.746 / 26.537 | 13.599 / 30.263 | 13.797 / 33.328 | 10.605 / 32.044 |

Mean change versus BASE / WIDE: +0.37% / +1.46%.
Versus JRaft: Mean +3.192 ms (+30.10%); P99 +1.283 ms (+4.00%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.

**This is not pure network RTT.** It includes sending, follower processing/persistence, response transport and leader response consumption. HyperRaft’s first effective ACK is linked to its actual peer for all 6144 requests. JRaft SEND/ACK events omit peer identity; the fastest disk must not be substituted for the first successful ACK peer.

| Interval | HyperRaft Mean / P99 ms | JRaft |
| --- | ---: | --- |
| 8A First send marker→winning follower handler | 3.014 / 9.555 | UNKNOWN: ACK peer/intermediate markers missing |
| 8B Follower handler→storage operation | 0.574 / 2.824 | UNKNOWN: ACK peer/intermediate markers missing |
| 8C Follower operation→durable | 4.732 / 11.946 | UNKNOWN: ACK peer/intermediate markers missing |
| 8D Durable→ACK publication marker | 0.286 / 2.520 | UNKNOWN: ACK peer/intermediate markers missing |
| 8E ACK marker→leader ACK consumption | 5.192 / 16.785 | UNKNOWN: ACK peer/intermediate markers missing |

The five means sum to **13.797 ms**. 8A includes any later send to the winning peer, transport, receive queueing and handler entry. 8E includes publication, return transport, leader enqueueing and owner consumption. Neither is pure network time. For 7/6144 requests, follower receipt precedes the leader’s post-send marker; all are retained and intersected with the observed position-8 window instead of reporting negative latency.

![8](breakdown-8.en.svg)

[Mermaid](breakdown-8.en.mmd)

**Follower components available for both engines.** Observe both followers for every entry: 12288 request×follower samples, without selecting fast disks or discarding late followers. This compares follower work, not the selected ACK path, and cannot be added to reconstruct JRaft’s 10.605 ms.

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap H−J |
| --- | ---: | ---: | ---: |
| Follower entry→storage start | 0.612 / 2.890 | 1.057 / 6.644 | -0.445 |
| Follower synchronous storage operation | 5.144 / 13.382 | 1.721 / 5.741 | +3.423 |

Entry boundaries differ: HyperRaft starts at its follower handler; JRaft starts at LogManager.appendEntries, after earlier RPC validation. Even with that limitation, HyperRaft is **0.612 ms versus JRaft 1.057 ms**, so this evidence does not identify follower storage queueing as a confirmed slow segment. The storage-operation span is slower: **5.144 versus 1.721 ms, +3.423 ms**. HyperRaft validation/replaceSuffix and RocksDB appendEntries cover different operations; neither comparison proves an exclusive device-service gap.

**Inside HyperRaft 8C.** Same-thread force spans within the actual winning follower operation, in mean ms:

| Component | Mean ms |
| --- | ---: |
| Data-file force | 1.014 |
| Metadata-file force | 0.989 |
| Directory force | 0.359 |
| Other work and scheduling gaps | 2.370 |

The four means total **4.732 ms**. “Other” is not pure CPU: it includes validation, file/cache operations, metadata replacement and unsplit scheduling. Force calls can also be preempted. JRaft has no equivalent internal force observations, so corresponding independent costs are UNKNOWN.

**Prepared experiments.**

- **8C persistence: first optimization target.** Associate follower physical batch sizes/bytes and data/metadata/directory force counts. Isolate bounded coalescing or reuse of a proven durability boundary; ACK must still follow required persistence. Judge the all-follower distribution, actual force counts, position 8 and probe-free E2E, not just the fast selected peer. Coalescing metadata writes requires explicit recovery invariants and crash tests; disabling sync is forbidden.
- **8E return/leader consumption: split before changing.** Observe ACK publication, leader receive, enqueue and owner handling. If residence dominates, isolate bounded same-term successful ACK/receipt collection while preserving higher-term/conflict/control handling. Verify multi-Group fairness, low-load tails, stop and faults. If transport dominates, investigate encoding/send queues and actual packets instead of attributing it to the owner.
- **8A unresolved: establish identity.** Record peer, term, RPC/request identity and index range on both engines, with send entry/exit and follower receive/handler markers. Separate later sending from transport and receive queueing before selecting wakeup or batching changes.

**Tried versus untried.** Autonomy reduced winning-follower persistence from BASE’s 5.120 to 4.732 ms, but 8A rose 2.821→3.014 and 8E rose 4.978→5.192 ms. Position 8 stayed 13.746→13.797 ms; WIDE was 13.599 ms. The run rejects claiming that autonomous storage completed network/ACK optimization. The isolated proposals above remain NOT RUN.


### 9. Accepted to commit dispatch

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 35.100 / 72.332 | 34.175 / 78.881 | 32.420 / 74.330 | 13.085 / 36.237 |

Mean change versus BASE / WIDE: -7.63% / -5.13%.
Versus JRaft: Mean +19.336 ms (+147.78%); P99 +38.093 ms (+105.12%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.

**9 is a measurement-position label, not the ninth serial operation.** It runs from admission to commit dispatch and contains position 8. The serial path is **1 → 9 → 12 → 3 → 4 → 5**, with **2 = 9 + 12**. Never add 8 to 9.

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap H−J |
| --- | ---: | ---: | ---: |
| 9A Accepted→first send | 14.519 / 41.303 | 2.408 / 9.897 | +12.112 |
| 9B First send→first successful ACK (position 8) | 13.797 / 33.328 | 10.605 / 32.044 | +3.192 |
| 9C First successful ACK→commit dispatch | 4.104 / 31.632 | 0.072 / 1.394 | +4.032 |

The three means are additive: HyperRaft **14.519 + 13.797 + 4.104 = 32.420 ms**; JRaft **2.408 + 10.605 + 0.072 = 13.085 ms**, subject to display rounding. P99 values are not additive.

![9](breakdown-9.en.svg)

[Mermaid](breakdown-9.en.mmd)

**Inside 9A.** Intersect the pre-send window with time before, during and after local I/O. These are chronological intersections; concurrent I/O is not proof that every intersecting nanosecond causally blocked sending.

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap H−J |
| --- | ---: | ---: | ---: |
| Before local I/O within pre-send window | 3.576 / 17.230 | 0.619 / 4.206 | +2.958 |
| Local I/O overlap within pre-send window | 5.078 / 12.887 | 0.756 / 3.852 | +4.322 |
| After local I/O, before first send | 5.865 / 22.854 | 1.033 / 7.600 | +4.832 |

**Slow segments, causes and changes.** 9A contributes **12.112 ms** of the JRaft gap, the largest contribution. HyperRaft still spends **5.865 ms** before first send after local I/O has finished. Separate owner progress, peer-window availability and log preparation here. JRaft can replicate admitted memory logs; this HyperRaft version retains the durable-prefix guard. Correlate send eligibility→window availability→preparation→send, then isolate bounded receipt/ACK collection and coalesced replication scheduling. Replication of admitted memory prefixes requires term, truncation and failure-reclamation validation.

9C contributes **4.032 ms** of the gap. No additional local-durability marker wait follows the first ACK in these HyperRaft samples, so **4.104 ms** remains after both observed prerequisites. An uncollected previous commit receipt and owner progress still gate dispatch. JRaft updates BallotBox during response processing and notifies FSMCaller once eligible. Separate the receipt gate from scheduling before testing bounded receipt collection. Earlier dispatch followed by a larger position 12 is not an E2E gain. JRaft’s 0.072 ms is the observed ACK→onCommitted interval, not pure BallotBox CPU.

**Already tried.** Autonomy reduced 9A from 17.150 to 14.519 ms, but 9C only from 4.204 to 4.104 ms. Capacity-only WIDE measured 34.175 ms for position 9. This rules out claiming that the completed change eliminated dispatch waiting; it does not reject every batching or scheduling approach. Proposed follow-ups remain NOT RUN.


### 10. Commit storage queue

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 0.714 / 3.493 | 0.655 / 3.181 | 3.473 / 16.053 | N/A |

Mean change versus BASE / WIDE: +386.38% / +430.38%.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.


**What waits.** Commit enqueue to commit I/O start. Earlier enqueue can now include actual preceding append execution; growth does not necessarily mean a worse thread pool.

**Why JRaft is N/A.** No equivalent separate commit-metadata task is measured. N/A is neither zero milliseconds nor proof of faster execution of that task. Judge earlier dispatch with positions 9/12 and E2E.

**Next step.** Separate preceding commands, quantum yields and scheduling. Investigate reducing eligible commit backlog while preserving required log durability, ordering and cross-Group fairness. A commit-priority strategy has not been independently validated.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 11. Commit metadata persistence

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 2.655 / 8.007 | 2.390 / 7.454 | 2.667 / 7.630 | N/A |

Mean change versus BASE / WIDE: +0.43% / +11.56%.
Root-cause status: path mechanisms confirmed; exclusive contributions to cross-engine gaps remain unquantified.


**What executes.** Persistence of commit progress, including encoding, write/sync and preemption. JRaft is N/A, not a zero-cost equivalent.

**Evidence and action.** Persistent format and synchronization were unchanged. Autonomous consumption may change commit frequency and interleaving with appends; this mean alone cannot establish frequency. Measure indices covered per commit and actual metadata writes before testing bounded commit coalescing. Recovery and client-success guarantees must remain. That coalescing experiment is NOT RUN here.

[Source evidence](source-comparison.md) · [Raw statistics](review-data.json)

### 12. Commit dispatch to business Apply

| BASE Mean / P99 ms | WIDE Mean / P99 ms | CANDIDATE Mean / P99 ms | JRaft Mean / P99 ms |
|---:|---:|---:|---:|
| 10.979 / 70.764 | 8.929 / 49.979 | 15.699 / 68.348 | 11.452 / 56.845 |

Mean change versus BASE / WIDE: +42.99% / +75.82%.
Versus JRaft: Mean +4.247 ms (+37.09%); P99 +11.504 ms (+20.24%).
HyperRaft has higher mean and P99 here; the explanation separates confirmed dependencies from unquantified causal shares.

**Yes: HyperRaft position 12 contains 10 and 11; JRaft has no equivalent independent tasks.** Position 12 begins at commit dispatch and ends when this request’s computation begins. It excludes this request’s position-3 computation, but can include waiting while preceding requests compute. JRaft’s absence of this independent commit-index file update does not mean it omits durable Raft logs or term/vote persistence.

| HyperRaft sequential partition | Mean ms |
| --- | ---: |
| 12A = 10: commit storage queue | 3.473 |
| 12B = 11: commit metadata persistence | 2.667 |
| 12C: metadata completion→owner commit marker | 3.857 |
| 12D: owner marker→current computation | 5.702 |

The means sum to **3.473 + 2.667 + 3.857 + 5.702 = 15.699 ms**. These are intersections with each request’s window. An already-running Apply can observe published durable state without waiting for each owner callback, so markers are not universally exclusive per-request prerequisites.

**What makes up JRaft’s 11.452 ms?** Source flow: onCommitted publishes to the FSMCaller Disruptor → consumer processes/coalesces committed progress → log reads, iterator advancement and preceding requests → current request begins. Log lookup may use memory or storage; this recording does not distinguish them. Two exact time categories are available, but they are not two fixed consecutive operations:

| Interval | HyperRaft Mean / P99 ms | JRaft Mean / P99 ms | Mean gap H−J |
| --- | ---: | ---: | ---: |
| Overlap with preceding business computation/install | 2.415 / 19.826 | 4.665 / 26.488 | -2.250 |
| Other: queues/reads/framework/scheduling, unsplit | 13.284 / 52.577 | 6.787 / 36.186 | +6.497 |
| Position 12 total | 15.699 / 68.348 | 11.452 / 56.845 | +4.247 |

JRaft **4.665 + 6.787 = 11.452 ms**. The first value is overlap with other requests’ business work, not this request’s computation. The 6.787 ms cannot all be attributed to queueing or disk. The same categories give HyperRaft **2.415 + 13.284 = 15.699 ms**. This alternative partition must not be added to 10/11/12C/12D. HyperRaft’s other category is 6.497 ms larger, while prior-business overlap is smaller, leaving a total gap of 4.247 ms.

![12](breakdown-12.en.svg)

[Mermaid](breakdown-12.en.mmd)

**Specific slow segments and prepared changes.**

- **HyperRaft 12A: 3.473 ms**, up from 0.714 ms. FIFO commits may follow queued appends. Record preceding command counts/entries/types, then isolate bounded coalescing or a bounded consecutive-append quantum. Commit must not overtake dependent appends; preserve index/term and durability ordering.
- **HyperRaft 12B: 2.667 ms**, versus 2.655 ms previously: little regression. JRaft has no equivalent independent update. Safe commit-metadata coalescing is a candidate requiring recovery design and crash validation, not permission to delete persistence. A removed operation’s theoretical duration is not a guaranteed E2E saving.
- **HyperRaft 12C: 3.857 ms**, up from 1.234 ms. Publication/owner collection after completion grew. Isolate bounded ready-receipt collection and coalesced checks; judge this span together with admission, 9C and E2E.
- **HyperRaft 12D and JRaft’s unsplit category: add matched events first.** Observe state-machine event publication/consumption, coalesced maximum index, log-read entry/exit and iterator entry for the current request on both engines. Preserve event-to-index-range mapping; one batch queue wait must not become several additive stages. Test scheduling fairness if residence dominates, batch quantum if preceding work dominates, and cache behavior if reads dominate. Those individual causes are not established yet.

**Tried/rejected scope.** Autonomy increased position 12 from 10.979 to 15.699 ms; WIDE was 8.929 ms. Metadata I/O barely changed; regression lies mainly in commit queueing and completion collection. “Autonomous storage necessarily improves post-commit latency” is unsupported. ACK/collection quotas, commit queue policy and metadata coalescing have not been isolated: NOT RUN.

[Source and observation boundaries](breakdown-method.md) · [Per-request correlation](request-correlation.jsonl.gz) · [Statistics](breakdown.json)


## Physical append batches and position-6 partition

| Variant / round | Durable append batches / entries per batch | Reserved → submitted Mean ms | Submitted → I/O Mean ms |
|---|---:|---:|---:|
| BASE_W1/1 | 131 / 15.63 | 7.076 | 0.738 |
| WIDE_W1/1 | 148 / 13.84 | 6.812 | 0.667 |
| CANDIDATE_W1/1 | 212 / 9.66 | 0.865 | 2.531 |
| BASE_W2/1 | 128 / 16.00 | 7.231 | 0.966 |
| WIDE_W2/1 | 131 / 15.63 | 6.998 | 0.884 |
| CANDIDATE_W2/1 | 153 / 13.39 | 1.347 | 1.925 |
| CANDIDATE_W2/2 | 183 / 11.19 | 1.136 | 1.892 |
| WIDE_W2/2 | 110 / 18.62 | 6.611 | 0.899 |
| BASE_W2/2 | 112 / 18.29 | 8.160 | 0.750 |
| CANDIDATE_W1/2 | 186 / 11.01 | 1.122 | 3.426 |
| WIDE_W1/2 | 150 / 13.65 | 6.862 | 0.897 |
| BASE_W1/2 | 144 / 14.22 | 7.245 | 1.001 |
| WIDE_W2/3 | 118 / 17.36 | 8.970 | 1.149 |
| CANDIDATE_W2/3 | 197 / 10.40 | 0.610 | 2.916 |
| BASE_W1/3 | 137 / 14.95 | 5.699 | 0.840 |
| WIDE_W1/3 | 121 / 16.93 | 5.779 | 0.641 |
| CANDIDATE_W1/3 | 192 / 10.67 | 1.008 | 1.817 |
| BASE_W2/3 | 125 / 16.38 | 5.606 | 0.702 |
| J_SHARED/1 | 285 / 7.19 | N/A | N/A |
| J_W2/1 | 250 / 8.19 | N/A | N/A |
| J_W2/2 | 255 / 8.03 | N/A | N/A |
| J_SHARED/2 | 261 / 7.85 | N/A | N/A |
| J_W2/3 | 210 / 9.75 | N/A | N/A |
| J_SHARED/3 | 227 / 9.02 | N/A | N/A |

JRaft batches count leader RocksDB appendEntries IO events with exact once-only measured-index coverage. Its disk batcher can accumulate multiple ingress events (source capacity: 256 callback batches, also limited by buffer thresholds and end-of-consumer-batch). HyperRaft physical appends cap at 32 entries / 49,152 bytes. Matching ingress applyBatch=32 does not equalize these physical limits. Observed batches establish whether that difference materialized in this run, not force counts.


### Process resource evidence (probe-free)

| Workload / variant | CPU ms / request | Allocated KiB / request | GC count / ms |
|---|---:|---:|---:|
| fixed-default/BASE_W1 | 0.573 | 18.98 | 5 / 57 |
| fixed-default/WIDE_W1 | 0.567 | 18.86 | 4 / 36 |
| fixed-default/CANDIDATE_W1 | 0.561 | 18.17 | 6 / 173 |
| fixed-default/J_SHARED | 0.333 | 15.68 | 6 / 69 |
| fixed-default/BASE_W2 | 0.535 | 18.46 | 3 / 14 |
| fixed-default/WIDE_W2 | 0.526 | 18.50 | 5 / 45 |
| fixed-default/CANDIDATE_W2 | 0.632 | 19.18 | 6 / 182 |
| fixed-default/J_W2 | 0.354 | 15.86 | 6 / 66 |
| fixed-history/BASE_W1 | 0.388 | 18.50 | 5 / 42 |
| fixed-history/WIDE_W1 | 0.383 | 18.33 | 3 / 18 |
| fixed-history/CANDIDATE_W1 | 0.403 | 18.24 | 6 / 46 |
| fixed-history/J_SHARED | 0.246 | 15.62 | 3 / 18 |
| fixed-history/BASE_W2 | 0.368 | 18.04 | 4 / 42 |
| fixed-history/WIDE_W2 | 0.367 | 17.82 | 3 / 29 |
| fixed-history/CANDIDATE_W2 | 0.444 | 18.66 | 6 / 39 |
| fixed-history/J_W2 | 0.223 | 15.82 | 3 / 17 |

These counters cover the whole JVM during measurement, including all replicas and the driver. GC totals, CPU and allocations are clues; without request-aligned events they do not explain individual P99 spikes.


HyperRaft batches come from complete leader DURABLE events, not force counts. SUBMITTED marks initiation, before actual enqueue. The two spans exactly partition each request’s position 6, but percentiles are not additive. The second span includes enqueue preparation, ordered queue residence, prior I/O and shared scheduling; it is not exclusively executor wait. Older controls retain more waiting before submission.

## Evidence limits, tried scope and next steps

Implemented and tested: continuous persistence without per-batch owner collection, cross-admission coalescing, ordered commit commands, admission using remaining credits and bounded shared-worker yielding, with terminal failure/shutdown receipts. WIDE tests capacity; it does not separately quantify coalescing versus commit-queue contributions.

Choose subsequent isolated experiments from the largest measured regressions: admission scheduling, realized disk batches, persistence operations, replication eligibility or result delivery. Untested proposals remain NOT RUN. Mean gains cannot erase P99 regressions; JVM/network/disk labels are not exclusive attribution. Low-load, cross-Group latency and dedicated multi-machine capacity are not timed here.

The queue model unions overlapping receipt lifetimes; old single-slot categories cannot be added. If commit dispatch precedes the post-append observation marker, preserve the skew and mark that nonnegative wait statistic UNKNOWN; actual commit I/O must still follow the append marker. All requests remain, including slow requests and marker races.

Raw evidence resides in the Actions artifact measurement, compatibility and provenance directories; verification.json records final checks.

### Next isolated experiments, in order (all NOT RUN)

1. Address owner completion collection and ingress consumption first: record each admission-skip reason, test bounded collection of ready receipts and coalesced commit/replication checks. Evaluate position-1 residence, residual position-9 dispatch and position-12 collection, preserving every receipt and term/failure boundary.

2. Independently stabilize realized consumer batches within existing entry/byte limits. Count physical calls and entries per batch; deeper queues are not a substitute. Check low-load P99, commit queueing and other Groups’ fairness.

3. Separate first-send eligibility: correlate available windows, realized message batches, durable prefixes and owner scheduling before exposing admitted memory logs to replication. Define term changes, truncation, failure and reclamation ownership before changing send guards.

4. Measure segment-data, metadata-file and directory synchronization separately before reducing repeated persistence work. JRaft has lower observed persistence latency despite smaller realized batches here, so larger batches are not the explanation. Preserve recovery/durability guarantees. Compare each isolated change against BASE, WIDE and JRaft and retain probe-free E2E Mean/P99/P99.9 acceptance.

[Preserved previous report](../2026-11-07-pipelined-admission/final-report.en.md). Historical T1/T3/T6 rejection scopes remain limited to their original runs.
