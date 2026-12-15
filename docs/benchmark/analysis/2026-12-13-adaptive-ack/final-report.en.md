# Adaptive acknowledgement pacing vs JRaft · Revised · 2026-12-13

[中文](final-report.zh-CN.md) · [ACK pacing](../../../engineering/Adaptive-Publication-Credit-2026-12-13.md) · [Follower publication](../../../engineering/Follower-Publication-2026-12-13.md) · [Batching and polling](../../../engineering/Write-Tuning-2026-12-13.md)

[First trial regression](../2026-12-13-adaptive-first/final-report.en.md)

## Results at a glance

**Combined settings T beat JRaft on throughput, mean and P99 together in three of four pairs.** T beat the fixed wait pipeline P on all three in every pair. T lost all three to JRaft in the first empty-history round. Pooled CPU per write and P99.9 were still higher. With preload, T improved throughput and latency over JRaft in both rounds, with higher pooled CPU cost.

**Empty**  T completed 450.552 writes/s against JRaft’s 443.217. Relative changes were +1.65% in throughput, -1.29% in mean, -1.44% in P99, +8.12% in P99.9 and +116.74% in process CPU per write.

**4,096 preloaded**  T completed 678.788 writes/s against JRaft’s 423.780. Relative changes were +60.17% in throughput, -37.95% in mean, -40.21% in P99, -29.89% in P99.9 and +9.69% in process CPU per write.

**Data integrity checks passed.** All 16,384 timed writes succeeded with zero driver drops. Each case verified commit deltas, acknowledged receipts, account history, replica agreement and computation placement. Separate diagnostics produced 512 correlated traces.

**Performance target missed.** Count each round within its history. Individual latency and joint mean/P99 counts allow ties. A three-way win requires strictly higher throughput and lower mean and P99. Stretch requires at most half the control mean and no worse P99.

| Variant / control | Higher throughput | Mean | P99 | P99.9 | Mean + P99 | Three-way win | Stretch |
|---|---:|---:|---:|---:|---:|---:|---:|
| P / J | 3/4 | 3/4 | 3/4 | 3/4 | 3/4 | 3/4 | 0/4 |
| A / J | 2/4 | 3/4 | 1/4 | 1/4 | 1/4 | 1/4 | 0/4 |
| A / P | 1/4 | 1/4 | 2/4 | 2/4 | 1/4 | 1/4 | 0/4 |
| T / J | 3/4 | 3/4 | 3/4 | 3/4 | 3/4 | 3/4 | 1/4 |
| T / P | 4/4 | 4/4 | 4/4 | 4/4 | 4/4 | 4/4 | 0/4 |
| T / A | 3/4 | 3/4 | 4/4 | 3/4 | 3/4 | 3/4 | 1/4 |

Short directional checks only. Both history sizes require the full paired comparison. The formal 18-case matrix, multi-host, sustained and remote-entry measurements are **NOT RUN**. [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| P | Fixed wait pipeline | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` |
| A | Adaptive wait | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` |
| T | Combined settings | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` `-Dhyperraft.experimental.efficientDispatch=true` `-Dhyperraft.experimental.followerCoalescing=true` `-Dhyperraft.experimental.batchPolicy=true` |
| J | SOFA JRaft 1.4.1 | — |

P is the same-build control with the prior fixed waiting policy. All HyperRaft variants enable V2 on fresh logs, ordered writes and the pipeline. V1 default was not measured. Each case checked actual JVM arguments, all seven native flags and storage mode.

P caps the wait at the shorter of one heartbeat interval and 64 ms. A and T also require a feasible quorum from existing voter progress and contiguous outstanding requests whose local offers succeeded. An offer informs scheduling only. It cannot stand in for a durable acknowledgement. Qualified commits proceed without waiting for future client traffic.

The revision changes only how the next wait budget is updated. Four timely quorum acknowledgements for their respective tails are required before shrinking. A reduction is limited to one eighth and retains twice the largest sample subject to the original cap. Slow samples can expand the next budget immediately. Expiry restores the cap and clears the samples. Each trial uses its own controls.

T adds three changes together. Aeron backs off on idle peer polling and disconnected client ingress. A follower may persist adjacent commit-advancing empty and data requests together with separate replies. A due successor at least three quarters full by entries or bytes may carry an eligible older commit. Lookahead and paired writes still require full batches. T versus A measures the combined effect only.

Each logical batch and RPC remains capped at 32 entries and 48 KiB. Configured extra waiting to fill a batch is zero. Waiting for an in-flight acknowledgement and storage queueing can still occur.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per logical batch. A separate cluster warmed up 512 requests. A fresh cluster ran the planned preload followed by 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measurement began 2026-12-13 in Singapore. Reported 2026-12-13. Measured HEAD `cc64a96b0`, report HEAD `cc64a96b0`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `9143f19fa9a419e7e75f9e960b8ad65570c0f6605a752a60394233461b8409b2` matched the checkout at report time. All JVMs used the same set of 60 JARs. Manifests retain individual hashes, arguments and source changes.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | P | 431.693 | 145.719 | 134.374 | 239.034 | 330.056 | 330.542 | 6.245 | 62.906 |
| Empty | A | 456.112 | 137.180 | 122.232 | 205.441 | 416.898 | 417.111 | 4.638 | 62.569 |
| Empty | T | 450.552 | 139.829 | 133.782 | 196.025 | 217.553 | 238.734 | 5.017 | 63.000 |
| Empty | J | 443.217 | 141.653 | 145.351 | 187.251 | 220.728 | 220.801 | 2.315 | 62.783 |
| 4,096 preloaded | P | 488.392 | 128.321 | 119.396 | 205.382 | 255.891 | 255.893 | 4.126 | 62.671 |
| 4,096 preloaded | A | 438.149 | 142.225 | 129.625 | 256.681 | 309.699 | 309.713 | 4.208 | 62.316 |
| 4,096 preloaded | T | 678.788 | 90.526 | 93.901 | 135.000 | 153.608 | 201.607 | 1.887 | 61.448 |
| 4,096 preloaded | J | 423.780 | 145.901 | 137.706 | 231.464 | 256.896 | 287.553 | 1.721 | 61.830 |

Each history pools two rounds separately. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

| History | Variant / control | Throughput | Mean | P99 | P99.9 | CPU/write |
|---|---:|---:|---:|---:|---:|---:|
| Empty | T / P | +4.37% | -4.04% | -34.09% | -27.78% | -19.66% |
| Empty | T / J | +1.65% | -1.29% | -1.44% | +8.12% | +116.74% |
| Empty | P / J | -2.60% | +2.87% | +49.53% | +49.70% | +169.78% |
| Empty | A / P | +5.66% | -5.86% | +26.31% | +26.19% | -25.73% |
| Empty | A / J | +2.91% | -3.16% | +88.87% | +88.91% | +100.37% |
| Empty | T / A | -1.22% | +1.93% | -47.82% | -42.76% | +8.17% |
| 4,096 preloaded | T / P | +38.98% | -29.45% | -39.97% | -21.21% | -54.26% |
| 4,096 preloaded | T / J | +60.17% | -37.95% | -40.21% | -29.89% | +9.69% |
| 4,096 preloaded | P / J | +15.25% | -12.05% | -0.39% | -11.01% | +139.81% |
| 4,096 preloaded | A / P | -10.29% | +10.84% | +21.03% | +21.03% | +1.99% |
| 4,096 preloaded | A / J | +3.39% | -2.52% | +20.55% | +7.71% | +144.57% |
| 4,096 preloaded | T / A | +54.92% | -36.35% | -50.40% | -34.91% | -55.15% |

CPU per success divides the measured process CPU delta by completed requests. It includes the driver, three replicas and transport workers in one JVM. Warmup and independent profiles are excluded. These counters cannot assign cost to a thread. Both histories ran P → J → A → T, then reversed order. Host CPU and disk were shared and load varied over time.

On empty history, T delivered 432.425 writes/s versus 480.305 for J in round one, then 470.264 versus 411.447. Against A, pooled T throughput fell 1.22%, mean rose 1.93% and P99 fell 47.82%. With preload T varied from 874.333 to 554.723 writes/s. Its pooled P99 of 153.608 ms is the 21st slowest of 2,048 observations. All 20 slower transfers came from the first round. P99.9 was 201.607 ms.

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

These totals use diagnostic requests only. Probes and timing ran separately. Their stage differences cannot apportion the latency gap in the timed runs.

| ID | Probe case | Leader identity | Probe mean ms | Probe P99 ms |
|---|---:|---:|---:|---:|
| P | 09-diag-before | node-2 | 172.197 | 247.856 |
| A | 11-diag-middle | node-2 | 146.649 | 209.407 |
| T | 12-diag-after | node-1 | 149.947 | 213.891 |
| J | 10-diag-jraft | 127.0.0.1:51462 | 118.479 | 134.891 |

![P / J](write-before.en.svg)

[P / J · Mermaid](write-before.en.mmd)

![A / J](write-middle.en.svg)

[A / J · Mermaid](write-middle.en.mmd)

![T / J](write-after.en.svg)

[T / J · Mermaid](write-after.en.mmd)

| Mean (ms) | P | A | T | J | P − J | A − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 41.788 | 22.478 | 24.586 | 1.618 | +40.170 (+2483.01%) | +20.860 (+1289.43%) | +22.969 (+1419.75%) |
| [2 · Admission to Apply](#p2) | 129.822 | 122.406 | 124.936 | 116.625 | +13.196 (+11.31%) | +5.781 (+4.96%) | +8.311 (+7.13%) |
| [3 · Computation](#p3) | 0.069 | 0.090 | 0.058 | 0.067 | +0.002 (+3.15%) | +0.022 (+33.42%) | -0.009 (-13.73%) |
| [4 · Install state](#p4) | 0.066 | 0.076 | 0.049 | 0.060 | +0.006 (+10.66%) | +0.017 (+27.66%) | -0.011 (-18.56%) |
| [5 · Result observed](#p5) | 0.452 | 1.599 | 0.318 | 0.109 | +0.343 (+316.32%) | +1.490 (+1372.89%) | +0.209 (+192.64%) |
| [6 · Before log I/O](#p6) | 16.150 | 27.335 | 29.350 | 14.334 | +1.816 (+12.67%) | +13.001 (+90.70%) | +15.016 (+104.76%) |
| [7 · Leader log sync](#p7) | 37.612 | 24.193 | 30.358 | 42.076 | -4.464 (-10.61%) | -17.883 (-42.50%) | -11.718 (-27.85%) |
| [8 · First send to first ACK](#p8) | 63.477 | 42.776 | 43.233 | 82.981 | -19.504 (-23.50%) | -40.205 (-48.45%) | -39.748 (-47.90%) |
| [9 · Admission to handoff](#p9) | 81.154 | 72.688 | 76.803 | 111.599 | -30.444 (-27.28%) | -38.911 (-34.87%) | -34.795 (-31.18%) |
| [10 · Handoff to commit I/O](#p10) | 0.125 | 0.116 | 0.126 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 41.642 | 40.974 | 41.913 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 48.667 | 49.718 | 48.133 | 5.027 | +43.640 (+868.15%) | +44.691 (+889.05%) | +43.106 (+857.52%) |

| P99 (ms) | P | A | T | J | P − J | A − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 93.223 | 109.604 | 107.534 | 4.251 | +88.972 (+2092.79%) | +105.353 (+2478.10%) | +103.282 (+2429.39%) |
| [2 · Admission to Apply](#p2) | 175.768 | 156.327 | 161.095 | 134.521 | +41.247 (+30.66%) | +21.807 (+16.21%) | +26.574 (+19.75%) |
| [3 · Computation](#p3) | 0.291 | 0.235 | 0.184 | 0.212 | +0.079 (+37.41%) | +0.023 (+10.79%) | -0.028 (-13.10%) |
| [4 · Install state](#p4) | 0.327 | 0.293 | 0.197 | 0.268 | +0.059 (+22.17%) | +0.025 (+9.24%) | -0.071 (-26.46%) |
| [5 · Result observed](#p5) | 2.106 | 9.605 | 0.944 | 0.289 | +1.818 (+629.76%) | +9.316 (+3227.48%) | +0.655 (+226.99%) |
| [6 · Before log I/O](#p6) | 44.130 | 47.924 | 45.682 | 20.449 | +23.681 (+115.80%) | +27.475 (+134.36%) | +25.233 (+123.40%) |
| [7 · Leader log sync](#p7) | 72.321 | 29.398 | 70.684 | 57.598 | +14.724 (+25.56%) | -28.200 (-48.96%) | +13.086 (+22.72%) |
| [8 · First send to first ACK](#p8) | 91.896 | 65.512 | 48.587 | 96.394 | -4.499 (-4.67%) | -30.882 (-32.04%) | -47.807 (-49.60%) |
| [9 · Admission to handoff](#p9) | 107.441 | 82.240 | 82.413 | 134.029 | -26.589 (-19.84%) | -51.789 (-38.64%) | -51.617 (-38.51%) |
| [10 · Handoff to commit I/O](#p10) | 0.230 | 0.179 | 0.256 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 72.092 | 75.395 | 70.125 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 87.084 | 88.051 | 78.682 | 12.467 | +74.617 (+598.50%) | +75.584 (+606.26%) | +66.214 (+531.11%) |

The next table uses per-request means in milliseconds. The two markers are local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission to first send mean ms | First send to ACK mean ms | Leader log ∩ replication ms |
|---|---:|---:|---:|
| P | 16.516 | 63.477 | 37.247 |
| A | 28.071 | 42.776 | 23.431 |
| T | 29.715 | 43.233 | 27.291 |
| J | 28.474 | 82.981 | 23.725 |

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| P | 19.066 | 37.247 | 1.162 | 1.162 | 0.035 |
| A | 14.383 | 23.431 | 1.841 | 1.841 | 0.036 |
| T | 15.551 | 27.291 | 3.855 | 1.154 | 0.030 |
| J | N/A | 23.725 | 0.144 | 0.144 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 5 / 32 / 32 / 32 / 27 | 0 | 0 | 2 | 3 | 0 | 3 / 0 / 0 |
| A | 23 / 32 / 32 / 32 / 9 | 1 | 0 | 3 | 2 | 0 | 2 / 0 / 0 |
| T | 21 / 32 / 32 / 32 / 11 | 1 | 0 | 3 | 2 | 0 | 2 / 0 / 0 |

An early send precedes storage submission. The dispatcher hands off a standalone commit. For a shared commit the worker samples a qualified older prefix before the data force. This cannot commit the new batch itself. Matching uses storage thread and timing boundaries. Ambiguous matches are unknown.

Admission to first send averaged 29.715 ms in T and 16.516 ms in P. First send to first successful ACK averaged 43.233 ms in T and 63.477 ms in P. Two of T’s five commit advances shared an append. Three were standalone. These traces cannot establish the timer expiry rate or explain individual tail requests.

### Logical batches, force calls and replication ranges

| ID | Leader | Logical batches | Data forces | Paired forces | Max entries/force | Coverage |
|---|---:|---:|---:|---:|---:|---:|
| P | node-2 | 5 | 5 | 0 | 32 | COMPLETE |
| A | node-2 | 5 | 5 | 0 | 32 | COMPLETE |
| T | node-1 | 5 | 5 | 0 | 32 | COMPLETE |

| ID | SENT count | Max entries | Max bytes | TRACK count | Max entries | Max bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 10 | 32 | 928 | 10 | 32 | 928 | Yes |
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
| Empty | 01-before | node-3 · 34 / 11 / 0 | node-1 · 34 / 9 / 0 | node-2 · 34 / 10 / 0 |
| Empty | 03-middle | node-2 · 33 / 7 / 0 | node-1 · 33 / 9 / 0 | node-3 · 33 / 10 / 0 |
| Empty | 04-after | node-1 · 33 / 8 / 0 | node-2 · 33 / 6 / 0 | node-3 · 33 / 5 / 0 |
| Empty | 05-after | node-1 · 33 / 9 / 0 | node-2 · 33 / 4 / 0 | node-3 · 33 / 3 / 0 |
| Empty | 06-middle | node-2 · 34 / 13 / 0 | node-1 · 34 / 3 / 0 | node-3 · 34 / 4 / 0 |
| Empty | 08-before | node-1 · 33 / 13 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| 4,096 preloaded | 01-before | node-2 · 33 / 6 / 0 | node-1 · 33 / 8 / 0 | node-3 · 33 / 9 / 0 |
| 4,096 preloaded | 03-middle | node-1 · 33 / 9 / 0 | node-2 · 33 / 8 / 0 | node-3 · 32 / 8 / 0 |
| 4,096 preloaded | 04-after | node-2 · 34 / 8 / 0 | node-1 · 34 / 2 / 0 | node-3 · 34 / 3 / 0 |
| 4,096 preloaded | 05-after | node-1 · 32 / 11 / 0 | node-2 · 32 / 1 / 0 | node-3 · 32 / 1 / 0 |
| 4,096 preloaded | 06-middle | node-2 · 32 / 13 / 0 | node-1 · 32 / 5 / 0 | node-3 · 32 / 6 / 0 |
| 4,096 preloaded | 08-before | node-2 · 33 / 10 / 0 | node-1 · 33 / 1 / 0 | node-3 · 33 / 2 / 0 |

These are V2 standalone commit forces (`METADATA`). Each cell shows the first round plus the second round and the total. An older commit published with an append counts only once as a data force (`DATA`).

| History | ID | Leader standalone commit forces | Both followers combined |
|---|---:|---:|---:|
| Empty | P | 11 + 13 = 24 | 19 + 2 = 21 |
| Empty | A | 7 + 13 = 20 | 19 + 7 = 26 |
| Empty | T | 8 + 9 = 17 | 11 + 7 = 18 |
| 4,096 preloaded | P | 6 + 10 = 16 | 17 + 3 = 20 |
| 4,096 preloaded | A | 9 + 13 = 22 | 16 + 11 = 27 |
| 4,096 preloaded | T | 8 + 11 = 19 | 5 + 2 = 7 |

With empty history T recorded 17 leader commit forces versus P’s 24. With preload T recorded 19 versus P’s 16, while combined follower forces fell from 20 to seven. Preloaded followers also recorded seven for T versus 27 for A. T changes three settings together, so these counts alone cannot identify individual activations or attribute gains.

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 406.761 | 154.634 | 330.304 | 330.547 | 5.095 | 1024 |
| 02-jraft | 1 | J | 480.305 | 131.263 | 185.078 | 185.132 | 2.192 | 1024 |
| 03-middle | 1 | A | 479.443 | 130.633 | 221.746 | 221.949 | 4.398 | 1024 |
| 04-after | 1 | T | 432.425 | 145.020 | 217.567 | 238.736 | 4.630 | 1024 |
| 05-after | 2 | T | 470.264 | 134.638 | 190.512 | 190.719 | 5.404 | 1024 |
| 06-middle | 2 | A | 434.946 | 143.726 | 416.920 | 417.114 | 4.879 | 1024 |
| 07-jraft | 2 | J | 411.447 | 152.042 | 220.769 | 220.823 | 2.438 | 1024 |
| 08-before | 2 | P | 459.881 | 136.803 | 213.284 | 213.581 | 7.395 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +6.31% | -6.22% | -34.13% | -27.78% |
| 1 | T / J | -9.97% | +10.48% | +17.55% | +28.95% |
| 1 | P / J | -15.31% | +17.81% | +78.47% | +78.55% |
| 1 | A / P | +17.87% | -15.52% | -32.87% | -32.85% |
| 1 | A / J | -0.18% | -0.48% | +19.81% | +19.89% |
| 1 | T / A | -9.81% | +11.01% | -1.88% | +7.56% |
| 2 | T / P | +2.26% | -1.58% | -10.68% | -10.70% |
| 2 | T / J | +14.30% | -11.45% | -13.71% | -13.63% |
| 2 | P / J | +11.77% | -10.02% | -3.39% | -3.28% |
| 2 | A / P | -5.42% | +5.06% | +95.48% | +95.30% |
| 2 | A / J | +5.71% | -5.47% | +88.85% | +88.89% |
| 2 | T / A | +8.12% | -6.32% | -54.30% | -54.28% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 34 / 29.121 | 11 / 25.671 | 0 / N/A |
| 03-middle | node-2 | 33 / 23.464 | 7 / 19.263 | 0 / N/A |
| 04-after | node-1 | 33 / 30.010 | 8 / 31.320 | 0 / N/A |
| 05-after | node-1 | 33 / 29.610 | 9 / 24.023 | 0 / N/A |
| 06-middle | node-2 | 34 / 26.206 | 13 / 32.115 | 0 / N/A |
| 08-before | node-1 | 33 / 28.625 | 13 / 19.631 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 5.781 | 0.094 | 67 / 28.876 | 24 / 22.399 | 0 / N/A |
| A | 7.869 | 0.114 | 67 / 24.855 | 20 / 27.617 | 0 / N/A |
| T | 4.794 | 0.148 | 66 / 29.810 | 17 / 27.457 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**A / P**  Pooled throughput changed by +5.66%, mean by -5.86% and P99 by +26.31%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / A**  Pooled throughput changed by -1.22%, mean by +1.93% and P99 by -47.82%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by +4.37%, mean by -4.04% and P99 by -34.09%. In 2/2 rounds throughput rose without a worse mean or P99.

### 4,096 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 455.187 | 137.896 | 255.892 | 255.896 | 3.807 | 5120 |
| 02-jraft | 1 | J | 384.059 | 160.721 | 257.407 | 287.569 | 2.449 | 5120 |
| 03-middle | 1 | A | 413.566 | 151.108 | 229.516 | 229.524 | 5.459 | 5120 |
| 04-after | 1 | T | 874.333 | 70.974 | 201.591 | 201.609 | 1.809 | 5120 |
| 05-after | 2 | T | 554.723 | 110.077 | 153.550 | 153.566 | 1.966 | 5120 |
| 06-middle | 2 | A | 465.840 | 133.342 | 309.709 | 309.713 | 2.957 | 5120 |
| 07-jraft | 2 | J | 472.666 | 131.081 | 211.491 | 211.778 | 0.992 | 5120 |
| 08-before | 2 | P | 526.822 | 118.746 | 173.324 | 174.804 | 4.445 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +92.08% | -48.53% | -21.22% | -21.21% |
| 1 | T / J | +127.66% | -55.84% | -21.68% | -29.89% |
| 1 | P / J | +18.52% | -14.20% | -0.59% | -11.01% |
| 1 | A / P | -9.14% | +9.58% | -10.31% | -10.31% |
| 1 | A / J | +7.68% | -5.98% | -10.84% | -20.18% |
| 1 | T / A | +111.41% | -53.03% | -12.17% | -12.16% |
| 2 | T / P | +5.30% | -7.30% | -11.41% | -12.15% |
| 2 | T / J | +17.36% | -16.02% | -27.40% | -27.49% |
| 2 | P / J | +11.46% | -9.41% | -18.05% | -17.46% |
| 2 | A / P | -11.58% | +12.29% | +78.69% | +77.18% |
| 2 | A / J | -1.44% | +1.72% | +46.44% | +46.24% |
| 2 | T / A | +19.08% | -17.45% | -50.42% | -50.42% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 26.754 | 6 / 22.286 | 0 / N/A |
| 03-middle | node-1 | 33 / 31.226 | 9 / 22.719 | 0 / N/A |
| 04-after | node-2 | 34 / 13.103 | 8 / 8.057 | 0 / N/A |
| 05-after | node-1 | 32 / 23.830 | 11 / 19.115 | 0 / N/A |
| 06-middle | node-2 | 32 / 23.193 | 13 / 27.635 | 0 / N/A |
| 08-before | node-2 | 33 / 24.058 | 10 / 23.544 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 4.107 | 0.086 | 66 / 25.406 | 16 / 23.072 | 0 / N/A |
| A | 4.631 | 0.088 | 65 / 27.271 | 22 / 25.624 | 0 / N/A |
| T | 2.344 | 0.056 | 66 / 18.304 | 19 / 14.459 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**A / P**  Pooled throughput changed by -10.29%, mean by +10.84% and P99 by +21.03%. In 0/2 rounds throughput rose without a worse mean or P99.

**T / A**  Pooled throughput changed by +54.92%, mean by -36.35% and P99 by -50.40%. In 2/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by +38.98%, mean by -29.45% and P99 by -39.97%. In 2/2 rounds throughput rose without a worse mean or P99.

**Decision**  Keep the options experimental. On empty history T still used more CPU and had higher P99.9 than J. With preload pooled CPU remained higher than J and throughput varied by round. Isolate idle backoff, follower publication and successor eligibility, checking first-request latency, standalone commits, CPU and P99.9.

Checkpoint tails, high group-count memory cost, device power loss and true cross-host networking remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-write-pipeline/final-report.en.md)

**Empty · PASS**　2026-12-13T15:47:02+08:00 · 230.07 s · `9143f19fa9a4`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

**4,096 preloaded · PASS**　2026-12-13T15:51:02+08:00 · 229.75 s · `9143f19fa9a4`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

All 8,192 timed writes passed. Each case verified 4,096 preloaded transfers before timing 1,024 more and checking all 5,120 records. Preloaded diagnostics were not run.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-adaptive-ack/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from 9143f19fa9a419e7e75f9e960b8ad65570c0f6605a752a60394233461b8409b2 --history 0 --diagnostics all --features dispatch,follower,batch
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from 9143f19fa9a419e7e75f9e960b8ad65570c0f6605a752a60394233461b8409b2 --history 4096 --diagnostics none --features dispatch,follower,batch --against "$OUT/empty"
```
