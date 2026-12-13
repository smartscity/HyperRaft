# Adaptive acknowledgement pacing vs JRaft · First trial · 2026-12-13

[中文](final-report.zh-CN.md) · [ACK pacing](../../../engineering/Adaptive-Publication-Credit-2026-12-13.md) · [Follower publication](../../../engineering/Follower-Publication-2026-12-13.md) · [Batching and polling](../../../engineering/Write-Tuning-2026-12-13.md)

## Results at a glance

**Reject the first waiting policy.** With empty history the adaptive-only variant A lost 16.55% throughput against the fixed pipeline P. Mean rose 21.01% and P99 rose 24.55%. A regressed in both rounds. Combined settings T also trailed P and JRaft on pooled empty-history throughput. With preload, T beat JRaft in pooled throughput while P99 remained 9.83% higher.

**Empty**  T completed 401.981 writes/s against JRaft’s 425.326. Relative changes were -5.49% in throughput, +6.11% in mean, +42.63% in P99, +44.11% in P99.9 and +124.71% in process CPU per write.

**4,096 preloaded**  T completed 515.029 writes/s against JRaft’s 454.389. Relative changes were +13.35% in throughput, -13.23% in mean, +9.83% in P99, +9.67% in P99.9 and +43.53% in process CPU per write.

**Data integrity checks passed.** All 16,384 timed writes succeeded with zero driver drops. Each case verified commit deltas, acknowledged receipts, account history, replica agreement and computation placement. Separate diagnostics produced 512 correlated traces.

**Performance target missed.** Count each round within its history. Individual latency and joint mean/P99 counts allow ties. A three-way win requires strictly higher throughput and lower mean and P99. Stretch requires at most half the control mean and no worse P99.

| Variant / control | Higher throughput | Mean | P99 | P99.9 | Mean + P99 | Three-way win | Stretch |
|---|---:|---:|---:|---:|---:|---:|---:|
| P / J | 3/4 | 3/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| A / J | 2/4 | 2/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| A / P | 0/4 | 0/4 | 1/4 | 1/4 | 0/4 | 0/4 | 0/4 |
| T / J | 1/4 | 1/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| T / P | 2/4 | 2/4 | 3/4 | 3/4 | 2/4 | 2/4 | 0/4 |
| T / A | 3/4 | 3/4 | 2/4 | 3/4 | 2/4 | 2/4 | 0/4 |

Short directional checks only. Both history sizes require the full paired comparison. The formal 18-case matrix, multi-host, sustained and remote-entry measurements are **NOT RUN**. [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| P | Fixed wait pipeline | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` |
| A | Adaptive wait | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` |
| T | Combined settings | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` `-Dhyperraft.experimental.efficientDispatch=true` `-Dhyperraft.experimental.followerCoalescing=true` `-Dhyperraft.experimental.batchPolicy=true` |
| J | SOFA JRaft 1.4.1 | — |

P is the same-build control with the prior fixed waiting policy. All HyperRaft variants enable V2 on fresh logs, ordered writes and the pipeline. V1 default was not measured. Each case checked actual JVM arguments, all seven native flags and storage mode.

P caps the wait at the shorter of one heartbeat interval and 64 ms. A and T also require a feasible quorum from existing voter progress and contiguous outstanding requests whose local offers succeeded. An offer informs scheduling only. It cannot stand in for a durable acknowledgement. Qualified commits proceed without waiting for future client traffic.

The first policy updates the next budget for every timely qualifying acknowledgement. Its upper estimate decays by one eighth per sample with a 50% margin. On expiry only the next budget widens by half up to the cap. Later edits change the shrink and expiry rules. This report covers the first trial only.

T adds three changes together. Aeron backs off on idle peer polling and disconnected client ingress. A follower may persist adjacent commit-advancing empty and data requests together with separate replies. A due successor at least three quarters full by entries or bytes may carry an eligible older commit. Lookahead and paired writes still require full batches. T versus A measures the combined effect only.

Each logical batch and RPC remains capped at 32 entries and 48 KiB. Configured extra waiting to fill a batch is zero. Waiting for an in-flight acknowledgement and storage queueing can still occur.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per logical batch. A separate cluster warmed up 512 requests. A fresh cluster ran the planned preload followed by 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measurement began 2026-12-13 in Singapore. Reported 2026-12-13. Measured HEAD `cc64a96b0`, report HEAD `cc64a96b0`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `ca620077d42be384faf2ce47f15047ad8b4acc9b7d42bbe1caf0626323bc5af1` differed from the checkout at report time. All JVMs used the same set of 60 JARs. Manifests retain individual hashes, arguments and source changes.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | P | 421.013 | 147.184 | 131.833 | 252.235 | 288.053 | 288.538 | 3.826 | 61.967 |
| Empty | A | 351.354 | 178.104 | 164.452 | 289.264 | 358.781 | 359.262 | 5.605 | 62.577 |
| Empty | T | 401.981 | 157.457 | 156.160 | 245.362 | 273.045 | 282.216 | 4.517 | 63.295 |
| Empty | J | 425.326 | 148.396 | 149.539 | 184.964 | 191.432 | 195.829 | 2.010 | 63.117 |
| 4,096 preloaded | P | 470.645 | 129.898 | 114.476 | 223.640 | 289.197 | 313.281 | 3.197 | 61.136 |
| 4,096 preloaded | A | 464.069 | 134.317 | 126.433 | 206.919 | 239.659 | 282.303 | 3.270 | 62.332 |
| 4,096 preloaded | T | 515.029 | 119.691 | 114.025 | 183.393 | 240.401 | 240.404 | 1.848 | 61.644 |
| 4,096 preloaded | J | 454.389 | 137.933 | 133.181 | 204.500 | 218.892 | 219.201 | 1.288 | 62.675 |

Each history pools two rounds separately. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

| History | Variant / control | Throughput | Mean | P99 | P99.9 | CPU/write |
|---|---:|---:|---:|---:|---:|---:|
| Empty | T / P | -4.52% | +6.98% | -5.21% | -2.19% | +18.05% |
| Empty | T / J | -5.49% | +6.11% | +42.63% | +44.11% | +124.71% |
| Empty | P / J | -1.01% | -0.82% | +50.47% | +47.34% | +90.36% |
| Empty | A / P | -16.55% | +21.01% | +24.55% | +24.51% | +46.49% |
| Empty | A / J | -17.39% | +20.02% | +87.42% | +83.46% | +178.86% |
| Empty | T / A | +14.41% | -11.59% | -23.90% | -21.45% | -19.42% |
| 4,096 preloaded | T / P | +9.43% | -7.86% | -16.87% | -23.26% | -42.18% |
| 4,096 preloaded | T / J | +13.35% | -13.23% | +9.83% | +9.67% | +43.53% |
| 4,096 preloaded | P / J | +3.58% | -5.83% | +32.12% | +42.92% | +148.22% |
| 4,096 preloaded | A / P | -1.40% | +3.40% | -17.13% | -9.89% | +2.28% |
| 4,096 preloaded | A / J | +2.13% | -2.62% | +9.49% | +28.79% | +153.87% |
| 4,096 preloaded | T / A | +10.98% | -10.89% | +0.31% | -14.84% | -43.46% |

CPU per success divides the measured process CPU delta by completed requests. It includes the driver, three replicas and transport workers in one JVM. Warmup and independent profiles are excluded. These counters cannot assign cost to a thread. Both histories ran P → J → A → T, then reversed order. Host CPU and disk were shared and load varied over time.

Preloaded T throughput exceeded J in aggregate. Its two rounds moved by +34.28% and −5.52%. P99 was higher than J in both rounds. The throughput gain does not establish acceptance.

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

These totals use diagnostic requests only. Probes and timing ran separately. Their stage differences cannot apportion the latency gap in the timed runs.

| ID | Probe case | Leader identity | Probe mean ms | Probe P99 ms |
|---|---:|---:|---:|---:|
| P | 09-diag-before | node-3 | 274.130 | 391.531 |
| A | 11-diag-middle | node-3 | 141.054 | 190.875 |
| T | 12-diag-after | node-1 | 160.929 | 253.073 |
| J | 10-diag-jraft | 127.0.0.1:50150 | 117.558 | 130.951 |

![P / J](write-before.en.svg)

[P / J · Mermaid](write-before.en.mmd)

![A / J](write-middle.en.svg)

[A / J · Mermaid](write-middle.en.mmd)

![T / J](write-after.en.svg)

[T / J · Mermaid](write-after.en.mmd)

| Mean (ms) | P | A | T | J | P − J | A − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 83.701 | 37.087 | 22.733 | 1.848 | +81.853 (+4429.70%) | +35.239 (+1907.05%) | +20.885 (+1130.26%) |
| [2 · Admission to Apply](#p2) | 190.194 | 103.635 | 137.649 | 115.560 | +74.635 (+64.59%) | -11.925 (-10.32%) | +22.089 (+19.12%) |
| [3 · Computation](#p3) | 0.031 | 0.044 | 0.076 | 0.044 | -0.013 (-29.71%) | +0.000 (+0.23%) | +0.032 (+74.12%) |
| [4 · Install state](#p4) | 0.027 | 0.039 | 0.068 | 0.041 | -0.013 (-33.15%) | -0.002 (-5.40%) | +0.028 (+67.71%) |
| [5 · Result observed](#p5) | 0.177 | 0.249 | 0.402 | 0.066 | +0.111 (+168.69%) | +0.183 (+278.46%) | +0.336 (+510.08%) |
| [6 · Before log I/O](#p6) | 25.036 | 17.819 | 26.297 | 20.542 | +4.494 (+21.88%) | -2.723 (-13.26%) | +5.755 (+28.01%) |
| [7 · Leader log sync](#p7) | 24.855 | 25.743 | 27.160 | 41.827 | -16.973 (-40.58%) | -16.085 (-38.45%) | -14.668 (-35.07%) |
| [8 · First send to first ACK](#p8) | 92.717 | 47.024 | 62.407 | 79.081 | +13.637 (+17.24%) | -32.057 (-40.54%) | -16.673 (-21.08%) |
| [9 · Admission to handoff](#p9) | 137.186 | 65.619 | 98.726 | 112.333 | +24.853 (+22.12%) | -46.714 (-41.59%) | -13.607 (-12.11%) |
| [10 · Handoff to commit I/O](#p10) | 0.065 | 0.082 | 0.317 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 43.644 | 33.213 | 31.342 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 53.008 | 38.016 | 38.923 | 3.226 | +49.782 (+1543.00%) | +34.790 (+1078.31%) | +35.697 (+1106.43%) |

| P99 (ms) | P | A | T | J | P − J | A − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 195.311 | 82.019 | 113.015 | 4.920 | +190.392 (+3870.14%) | +77.100 (+1567.23%) | +108.096 (+2197.29%) |
| [2 · Admission to Apply](#p2) | 310.223 | 133.623 | 225.838 | 130.691 | +179.533 (+137.37%) | +2.932 (+2.24%) | +95.147 (+72.80%) |
| [3 · Computation](#p3) | 0.096 | 0.173 | 0.272 | 0.185 | -0.089 (-48.22%) | -0.012 (-6.52%) | +0.087 (+47.02%) |
| [4 · Install state](#p4) | 0.117 | 0.114 | 0.250 | 0.271 | -0.154 (-56.94%) | -0.156 (-57.73%) | -0.021 (-7.59%) |
| [5 · Result observed](#p5) | 0.473 | 0.802 | 1.341 | 0.284 | +0.188 (+66.17%) | +0.518 (+182.10%) | +1.056 (+371.41%) |
| [6 · Before log I/O](#p6) | 44.089 | 41.543 | 46.409 | 32.912 | +11.177 (+33.96%) | +8.631 (+26.23%) | +13.496 (+41.01%) |
| [7 · Leader log sync](#p7) | 36.196 | 38.712 | 32.722 | 54.889 | -18.694 (-34.06%) | -16.177 (-29.47%) | -22.167 (-40.38%) |
| [8 · First send to first ACK](#p8) | 151.304 | 60.399 | 107.101 | 91.382 | +59.922 (+65.57%) | -30.984 (-33.91%) | +15.719 (+17.20%) |
| [9 · Admission to handoff](#p9) | 217.675 | 84.569 | 171.669 | 129.959 | +87.716 (+67.50%) | -45.390 (-34.93%) | +41.710 (+32.09%) |
| [10 · Handoff to commit I/O](#p10) | 0.091 | 0.171 | 0.787 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 63.398 | 38.415 | 38.316 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 92.548 | 49.054 | 54.169 | 8.670 | +83.878 (+967.43%) | +40.384 (+465.78%) | +45.498 (+524.77%) |

The next table uses per-request means in milliseconds. The two markers are local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission to first send mean ms | First send to ACK mean ms | Leader log ∩ replication ms |
|---|---:|---:|---:|
| P | 24.686 | 92.717 | 24.750 |
| A | 17.991 | 47.024 | 25.570 |
| T | 26.714 | 62.407 | 26.742 |
| J | 33.152 | 79.081 | 24.297 |

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| P | 46.619 | 24.750 | 19.783 | 19.783 | 19.172 |
| A | 20.123 | 25.570 | 0.605 | 0.605 | 0.036 |
| T | 11.058 | 26.742 | 9.604 | 9.604 | 8.527 |
| J | N/A | 24.297 | 0.101 | 0.101 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 3 / 32 / 32 / 32 / 1 / 28 | 0 | 0 | 4 | 2 | 0 | 2 / 0 / 0 |
| A | 2 / 32 / 32 / 32 / 30 | 0 | 0 | 2 | 3 | 0 | 3 / 0 / 0 |
| T | 22 / 32 / 32 / 32 / 10 | 1 | 0 | 4 | 1 | 0 | 1 / 0 / 0 |

An early send precedes storage submission. The dispatcher hands off a standalone commit. For a shared commit the worker samples a qualified older prefix before the data force. This cannot commit the new batch itself. Matching uses storage thread and timing boundaries. Ambiguous matches are unknown.

A averaged 17.991 ms from admission to first send versus 24.686 ms for P. A also had a lower mean in this diagnostic, yet recorded a higher mean in both empty-history timing rounds with probes off. Only the separate timing cases determine the comparison.

### Logical batches, force calls and replication ranges

| ID | Leader | Logical batches | Data forces | Paired forces | Max entries/force | Coverage |
|---|---:|---:|---:|---:|---:|---:|
| P | node-3 | 6 | 6 | 0 | 32 | COMPLETE |
| A | node-3 | 5 | 5 | 0 | 32 | COMPLETE |
| T | node-1 | 5 | 5 | 0 | 32 | COMPLETE |

| ID | SENT count | Max entries | Max bytes | TRACK count | Max entries | Max bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 12 | 32 | 928 | 12 | 32 | 928 | Yes |
| A | 10 | 32 | 928 | 10 | 32 | 928 | Yes |
| T | 10 | 32 | 928 | 10 | 32 | 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

The diagnostic did not identify two batches sharing a force.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H waits for contiguous index reservation. J marks entry into the log manager. A prior I/O can overlap this step. Compare A with P with bounded queues and contiguous indices to test whether waiting merely shifts to step 6. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

**2 · Admission to Apply**  Both wait for committed commands to reach Apply. H and J use different handoff markers. Compare the full interval and require earlier execution with no premature Apply. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

**3 · Computation**  Both calculate the same transfer. The cause of any difference is unknown. Profile temporary allocations and test for a lower computation P99 with identical results. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p4"></a>

**4 · Install state**  Both install immutable state with receipts and outbox. Preserve atomic publication, vary only the history layout, and check installation time and replay with preloaded data. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p5"></a>

**5 · Result observed**  H polls commit, Apply and receipts. J uses a state-machine callback. This distinction is adapter-specific. Compare bounded notification to polling at the same success boundary, checking missed signals, CPU and tails. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

**6 · Before log I/O**  H waits from reservation until the worker begins log I/O. J can coalesce tasks on the disk worker. Measure both sides of storage submission to check step 1 gains while preserving one writer per log. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

**7 · Leader log sync**  H V2 writes publication bounds with data. HyperRaft can force two full batches together. J can combine log tasks before a synchronous RocksDB write. Check force counts, maximum batch size, elapsed time and recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First acknowledgement includes follower persistence. H uses Aeron and J uses Bolt. Matched follower breakdowns are absent. Hold transport and window fixed, then test follower batching for shorter steps 8 and 9 without acknowledging early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to handoff**  H requires local durability, the current term and a valid quorum. J advances through quorum ballots. Shared H handoff occurs on the worker. Compare A with P on step 2 and pre-handoff waiting to detect a shift into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for storage. Shared commits use the active worker. J has no equivalent separate task. Compare standalone waiting only, checking group fairness and shutdown draining. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit durability**  H publishes committed progress before Apply. V2 standalone commits still force data. J lacks an equivalent per-advance commit-index write. Compare T with A with an eligible older prefix and matching crash recovery. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  The H state worker waits for publication. J can coalesce commit notifications. Hold durability fixed and compare wakeups for shorter publication-to-execution intervals with complete ordered Apply. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trial ledger and acceptance

### Leader and follower force counts

Each cell gives node, data forces / standalone commit forces / directory forces. The leader alone recorded all 1,024 appends and was checked against two sampled roles. Followers are sorted by node name. Counts are per-node deltas across the timed interval. Followers may still be catching up at the ending scrape. Final history is checked separately. Operations on different replicas can overlap and cannot be added to estimate latency.

| History | Case | Leader | Follower 1 | Follower 2 |
|---|---:|---:|---:|---:|
| Empty | 01-before | node-2 · 33 / 6 / 0 | node-1 · 33 / 4 / 0 | node-3 · 33 / 5 / 0 |
| Empty | 03-middle | node-1 · 34 / 13 / 0 | node-2 · 33 / 6 / 0 | node-3 · 34 / 6 / 0 |
| Empty | 04-after | node-3 · 31 / 14 / 0 | node-1 · 32 / 2 / 0 | node-2 · 31 / 1 / 0 |
| Empty | 05-after | node-1 · 33 / 10 / 0 | node-2 · 33 / 6 / 0 | node-3 · 33 / 7 / 0 |
| Empty | 06-middle | node-1 · 34 / 16 / 0 | node-2 · 34 / 6 / 0 | node-3 · 34 / 6 / 0 |
| Empty | 08-before | node-1 · 33 / 8 / 0 | node-2 · 33 / 3 / 0 | node-3 · 33 / 4 / 0 |
| 4,096 preloaded | 01-before | node-2 · 33 / 7 / 0 | node-1 · 33 / 7 / 0 | node-3 · 33 / 8 / 0 |
| 4,096 preloaded | 03-middle | node-2 · 33 / 17 / 0 | node-1 · 33 / 1 / 0 | node-3 · 32 / 2 / 0 |
| 4,096 preloaded | 04-after | node-2 · 31 / 11 / 0 | node-1 · 32 / 2 / 0 | node-3 · 32 / 3 / 0 |
| 4,096 preloaded | 05-after | node-3 · 33 / 12 / 0 | node-1 · 33 / 3 / 0 | node-2 · 33 / 3 / 0 |
| 4,096 preloaded | 06-middle | node-2 · 31 / 13 / 0 | node-1 · 31 / 4 / 0 | node-3 · 31 / 5 / 0 |
| 4,096 preloaded | 08-before | node-3 · 33 / 7 / 0 | node-1 · 33 / 4 / 0 | node-2 · 33 / 5 / 0 |

These are V2 standalone commit forces (`METADATA`). Each cell shows the first round plus the second round and the total. An older commit published with an append counts only once as a data force (`DATA`).

| History | ID | Leader standalone commit forces | Both followers combined |
|---|---:|---:|---:|
| Empty | P | 6 + 8 = 14 | 9 + 7 = 16 |
| Empty | A | 13 + 16 = 29 | 12 + 12 = 24 |
| Empty | T | 14 + 10 = 24 | 3 + 13 = 16 |
| 4,096 preloaded | P | 7 + 7 = 14 | 15 + 9 = 24 |
| 4,096 preloaded | A | 17 + 13 = 30 | 3 + 9 = 12 |
| 4,096 preloaded | T | 11 + 12 = 23 | 5 + 6 = 11 |

On empty history A recorded 13 + 16 standalone leader commit forces versus 6 + 8 for P. A needed more separate commits and lost throughput in both rounds. Early budget contraction could reduce sharing opportunities. The counters do not capture actual timeout causes. With preload T’s followers recorded 11 forces versus P’s 24. That difference cannot account for the entire throughput gain.

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 389.699 | 159.233 | 279.913 | 279.939 | 4.615 | 1024 |
| 02-jraft | 1 | J | 427.936 | 147.958 | 189.470 | 189.663 | 2.188 | 1024 |
| 03-middle | 1 | A | 361.378 | 174.863 | 359.133 | 359.262 | 5.524 | 1024 |
| 04-after | 1 | T | 421.500 | 149.818 | 219.649 | 219.908 | 4.598 | 1024 |
| 05-after | 2 | T | 384.190 | 165.096 | 282.073 | 282.230 | 4.436 | 1024 |
| 06-middle | 2 | A | 341.870 | 181.345 | 313.701 | 313.866 | 5.687 | 1024 |
| 07-jraft | 2 | J | 422.748 | 148.833 | 195.753 | 195.836 | 1.832 | 1024 |
| 08-before | 2 | P | 457.801 | 135.136 | 288.538 | 288.538 | 3.037 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +8.16% | -5.91% | -21.53% | -21.44% |
| 1 | T / J | -1.50% | +1.26% | +15.93% | +15.95% |
| 1 | P / J | -8.94% | +7.62% | +47.73% | +47.60% |
| 1 | A / P | -7.27% | +9.82% | +28.30% | +28.34% |
| 1 | A / J | -15.55% | +18.18% | +89.55% | +89.42% |
| 1 | T / A | +16.64% | -14.32% | -38.84% | -38.79% |
| 2 | T / P | -16.08% | +22.17% | -2.24% | -2.19% |
| 2 | T / J | -9.12% | +10.93% | +44.10% | +44.12% |
| 2 | P / J | +8.29% | -9.20% | +47.40% | +47.34% |
| 2 | A / P | -25.32% | +34.19% | +8.72% | +8.78% |
| 2 | A / J | -19.13% | +21.84% | +60.25% | +60.27% |
| 2 | T / A | +12.38% | -8.96% | -10.08% | -10.08% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 28.228 | 6 / 27.681 | 0 / N/A |
| 03-middle | node-1 | 34 / 33.399 | 13 / 32.285 | 0 / N/A |
| 04-after | node-3 | 31 / 29.600 | 14 / 23.958 | 0 / N/A |
| 05-after | node-1 | 33 / 34.615 | 10 / 29.667 | 0 / N/A |
| 06-middle | node-1 | 34 / 32.754 | 16 / 40.704 | 0 / N/A |
| 08-before | node-1 | 33 / 27.315 | 8 / 21.183 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 2.472 | 0.397 | 66 / 27.771 | 14 / 23.968 | 0 / N/A |
| A | 7.942 | 0.234 | 68 / 33.077 | 29 / 36.930 | 0 / N/A |
| T | 2.639 | 0.335 | 64 / 32.186 | 24 / 26.337 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**A / P**  Pooled throughput changed by -16.55%, mean by +21.01% and P99 by +24.55%. In 0/2 rounds throughput rose without a worse mean or P99.

**T / A**  Pooled throughput changed by +14.41%, mean by -11.59% and P99 by -23.90%. In 2/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by -4.52%, mean by +6.98% and P99 by -5.21%. In 1/2 rounds throughput rose without a worse mean or P99.

### 4,096 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 408.066 | 148.736 | 289.209 | 313.282 | 4.204 | 5120 |
| 02-jraft | 1 | J | 404.571 | 155.962 | 218.898 | 219.984 | 1.679 | 5120 |
| 03-middle | 1 | A | 405.595 | 151.963 | 239.669 | 282.304 | 4.031 | 5120 |
| 04-after | 1 | T | 543.258 | 116.510 | 240.403 | 240.404 | 1.830 | 5120 |
| 05-after | 2 | T | 489.588 | 122.872 | 237.349 | 237.361 | 1.867 | 5120 |
| 06-middle | 2 | A | 542.244 | 116.671 | 208.956 | 209.003 | 2.508 | 5120 |
| 07-jraft | 2 | J | 518.198 | 119.903 | 170.155 | 170.222 | 0.897 | 5120 |
| 08-before | 2 | P | 555.895 | 111.060 | 188.936 | 188.952 | 2.190 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +33.13% | -21.67% | -16.88% | -23.26% |
| 1 | T / J | +34.28% | -25.30% | +9.82% | +9.28% |
| 1 | P / J | +0.86% | -4.63% | +32.12% | +42.41% |
| 1 | A / P | -0.61% | +2.17% | -17.13% | -9.89% |
| 1 | A / J | +0.25% | -2.56% | +9.49% | +28.33% |
| 1 | T / A | +33.94% | -23.33% | +0.31% | -14.84% |
| 2 | T / P | -11.93% | +10.64% | +25.62% | +25.62% |
| 2 | T / J | -5.52% | +2.48% | +39.49% | +39.44% |
| 2 | P / J | +7.27% | -7.38% | +11.04% | +11.00% |
| 2 | A / P | -2.46% | +5.05% | +10.60% | +10.61% |
| 2 | A / J | +4.64% | -2.70% | +22.80% | +22.78% |
| 2 | T / A | -9.71% | +5.32% | +13.59% | +13.57% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 33.867 | 7 / 27.562 | 0 / N/A |
| 03-middle | node-2 | 33 / 31.255 | 17 / 28.656 | 0 / N/A |
| 04-after | node-2 | 31 / 23.141 | 11 / 27.406 | 0 / N/A |
| 05-after | node-3 | 33 / 27.406 | 12 / 27.756 | 0 / N/A |
| 06-middle | node-2 | 31 / 22.621 | 13 / 25.793 | 0 / N/A |
| 08-before | node-3 | 33 / 24.839 | 7 / 18.825 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 1.627 | 0.141 | 66 / 29.353 | 14 / 23.193 | 0 / N/A |
| A | 0.495 | 0.064 | 64 / 27.073 | 30 / 27.415 | 0 / N/A |
| T | 0.660 | 0.037 | 64 / 25.340 | 23 / 27.588 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**A / P**  Pooled throughput changed by -1.40%, mean by +3.40% and P99 by -17.13%. In 0/2 rounds throughput rose without a worse mean or P99.

**T / A**  Pooled throughput changed by +10.98%, mean by -10.89% and P99 by +0.31%. In 0/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by +9.43%, mean by -7.86% and P99 by -16.87%. In 1/2 rounds throughput rose without a worse mean or P99.

**Decision**  Reject the first policy. Test whether shrinking too early increased standalone commits. Counters cannot establish how often a deadline expired. Later revisions have separate records and exclude this attempt.

Checkpoint tails, high group-count memory cost, device power loss and true cross-host networking remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-write-pipeline/final-report.en.md)

**Empty · PASS**　2026-12-13T15:36:57+08:00 · 226.98 s · `ca620077d42b`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

**4,096 preloaded · PASS**　2026-12-13T15:40:54+08:00 · 225.29 s · `ca620077d42b`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

All 8,192 timed writes passed. Each case verified 4,096 preloaded transfers before timing 1,024 more and checking all 5,120 records. Preloaded diagnostics were not run.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-adaptive-first/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from ca620077d42be384faf2ce47f15047ad8b4acc9b7d42bbe1caf0626323bc5af1 --history 0 --diagnostics all --features dispatch,follower,batch
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from ca620077d42be384faf2ce47f15047ad8b4acc9b7d42bbe1caf0626323bc5af1 --history 4096 --diagnostics none --features dispatch,follower,batch --against "$OUT/empty"
```
