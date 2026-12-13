# First paired-append trial · Empty history · 2026-12-13

[中文](final-report.zh-CN.md) · [Pipeline design](../../../engineering/Write-Pipeline-2026-12-13.md) · [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) · [Measured source changes](evidence/empty/source-changes.zip)

## Results at a glance

**Reject the first version on this workload.** Compared with the matched ordered-write control O, paired appends P reduced throughput by 5.33%, increased mean latency by 5.99% and increased P99 by 40.62%. P99 rose in both rounds, by 40.41% and 25.83%. Fewer data forces did not reduce the total force count.

**Performance target missed.** P completed 318.2 writes/s versus JRaft’s 488.8, leaving throughput 34.91% lower, mean latency 53.35% higher and P99 82.98% higher. Neither P nor O matched JRaft on both mean and P99 in either round. V beat both figures only in the second round. None reached half the mean with no worse P99.

**Integrity checks passed.** All 8,192 timed writes across eight cases succeeded with zero driver drops. Each case verified commit-index deltas, acknowledged receipts, full account history, agreement across all three replicas and computation placement. Four independent diagnostics produced 512 correlated traces.

The first version covered empty history only. Preloading 4,096 transfers, the formal 18-case comparison, cross-host traffic, sustained runs and remote client performance remain **NOT RUN**.

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| V | V2 standalone commits | `-Dhyperraft.experimental.journalV2=true` |
| O | V2 ordered writes | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` |
| P | V2 paired appends | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` |
| J | SOFA JRaft 1.4.1 | — |

All JVMs used the same 60 JARs. Actual JVM arguments, storage mode and three HyperRaft flags matched their plans. V is the control. The V1 production default was not measured. O enables ordered writes on V. P adds only the `writePipeline` switch to O. This switch jointly changes batching on both sides and successor reservation, leaving individual effects unknown.

P allows two consecutive logical batches, even partial ones, to share one local data force. Each logical batch and data RPC is limited to 32 entries and 48 KiB. The leader can reserve a successor early, then waits for predecessor durability before sending it. The two RPCs keep separate identities. Eligible adjacent requests at the follower queue head can persist together and receive separate acknowledgements after success. Configured extra waiting to fill a batch was zero. Requests could still queue.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per logical batch. A separate cluster warmed up 512 requests. A fresh cluster then started with empty history for 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Continuous occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measured and reported on 2026-12-13 in Singapore. Both measurement and report HEAD were `679fd74fd` with uncommitted changes. The baseline and archived source changes reconstructed all 789 production, build and harness inputs with SHA-256 `2600c74838a202be828d91b4ec782e5d27d8e3aad71e8c987e061beef969f190`. Subsequent production edits differ from this trial. These figures cover the first version only.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | V | 439.021 | 142.924 | 146.272 | 232.069 | 277.738 | 278.238 | 5.770 | 62.747 |
| Empty | O | 336.066 | 185.582 | 194.357 | 260.530 | 270.246 | 271.209 | 6.475 | 62.368 |
| Empty | P | 318.151 | 196.697 | 185.630 | 357.852 | 380.030 | 380.231 | 6.307 | 62.579 |
| Empty | J | 488.780 | 128.263 | 130.833 | 176.532 | 207.693 | 239.828 | 2.545 | 62.692 |

Each variant pools its two rounds. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

| History | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| Empty | P / V | -27.53% | +37.62% | +36.83% | +36.66% |
| Empty | P / J | -34.91% | +53.35% | +82.98% | +58.54% |
| Empty | V / J | -10.18% | +11.43% | +33.73% | +16.02% |
| Empty | O / V | -23.45% | +29.85% | -2.70% | -2.53% |
| Empty | O / J | -31.24% | +44.69% | +30.12% | +13.08% |
| Empty | P / O | -5.33% | +5.99% | +40.62% | +40.20% |

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

Diagnostics and timing used separate requests. Stage differences cannot apportion the gaps in the timed runs. These totals refer to the diagnostic samples only.

| ID | Probe case | Leader identity | Mean ms | P99 ms |
|---|---|---|---:|---:|
| V | 09-diag-before | node-1 | 181.082 | 304.129 |
| O | 11-diag-middle | node-1 | 183.081 | 249.827 |
| P | 12-diag-after | node-1 | 239.515 | 351.752 |
| J | 10-diag-jraft | 127.0.0.1:57784 | 160.379 | 216.288 |

![V / J](write-before.en.svg)

[V / J · Mermaid](write-before.en.mmd)

![O / J](write-middle.en.svg)

[O / J · Mermaid](write-middle.en.mmd)

![P / J](write-after.en.svg)

[P / J · Mermaid](write-after.en.mmd)

| Mean (ms) | V | O | P | J | V − J | O − J | P − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 57.996 | 79.916 | 64.183 | 1.832 | +56.164 (+3065.96%) | +78.085 (+4262.61%) | +62.351 (+3403.74%) |
| [2 · Admission to Apply](#p2) | 122.558 | 102.325 | 173.206 | 158.228 | -35.670 (-22.54%) | -55.903 (-35.33%) | +14.978 (+9.47%) |
| [3 · Computation](#p3) | 0.067 | 0.092 | 0.104 | 0.088 | -0.021 (-24.26%) | +0.004 (+5.04%) | +0.016 (+18.61%) |
| [4 · Install state](#p4) | 0.063 | 0.076 | 0.090 | 0.076 | -0.013 (-16.59%) | +0.000 (+0.02%) | +0.014 (+19.12%) |
| [5 · Result observed](#p5) | 0.399 | 0.671 | 1.931 | 0.155 | +0.244 (+157.05%) | +0.516 (+332.36%) | +1.776 (+1144.58%) |
| [6 · Before log I/O](#p6) | 1.324 | 6.941 | 11.610 | 19.921 | -18.597 (-93.35%) | -12.981 (-65.16%) | -8.311 (-41.72%) |
| [7 · Leader log sync](#p7) | 38.333 | 31.106 | 34.214 | 61.765 | -23.432 (-37.94%) | -30.659 (-49.64%) | -27.551 (-44.61%) |
| [8 · First send to first ACK](#p8) | 68.139 | 48.557 | 67.091 | 118.713 | -50.574 (-42.60%) | -70.156 (-59.10%) | -51.623 (-43.49%) |
| [9 · Admission to handoff](#p9) | 86.657 | 65.158 | 128.484 | 151.815 | -65.159 (-42.92%) | -86.658 (-57.08%) | -23.332 (-15.37%) |
| [10 · Handoff to commit I/O](#p10) | 0.203 | 0.215 | 0.461 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 29.128 | 25.571 | 29.247 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 35.901 | 37.167 | 44.723 | 6.413 | +29.489 (+459.84%) | +30.755 (+479.59%) | +38.310 (+597.40%) |

| P99 (ms) | V | O | P | J | V − J | O − J | P − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 189.854 | 148.723 | 209.706 | 6.452 | +183.402 (+2842.59%) | +142.271 (+2205.10%) | +203.254 (+3150.30%) |
| [2 · Admission to Apply](#p2) | 182.623 | 128.955 | 325.182 | 215.610 | -32.988 (-15.30%) | -86.655 (-40.19%) | +109.571 (+50.82%) |
| [3 · Computation](#p3) | 0.215 | 0.380 | 0.385 | 0.265 | -0.050 (-18.89%) | +0.114 (+43.08%) | +0.120 (+45.14%) |
| [4 · Install state](#p4) | 0.177 | 0.210 | 0.225 | 0.389 | -0.212 (-54.40%) | -0.179 (-45.95%) | -0.164 (-42.12%) |
| [5 · Result observed](#p5) | 1.602 | 2.404 | 31.010 | 0.743 | +0.859 (+115.62%) | +1.661 (+223.59%) | +30.267 (+4073.22%) |
| [6 · Before log I/O](#p6) | 12.575 | 20.094 | 24.481 | 54.714 | -42.139 (-77.02%) | -34.620 (-63.27%) | -30.232 (-55.26%) |
| [7 · Leader log sync](#p7) | 68.903 | 40.772 | 108.879 | 107.214 | -38.311 (-35.73%) | -66.442 (-61.97%) | +1.665 (+1.55%) |
| [8 · First send to first ACK](#p8) | 115.037 | 63.105 | 120.979 | 178.062 | -63.026 (-35.40%) | -114.958 (-64.56%) | -57.084 (-32.06%) |
| [9 · Admission to handoff](#p9) | 144.978 | 84.680 | 255.286 | 215.003 | -70.025 (-32.57%) | -130.322 (-60.61%) | +40.283 (+18.74%) |
| [10 · Handoff to commit I/O](#p10) | 0.267 | 0.352 | 0.994 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 72.085 | 38.535 | 37.690 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 73.077 | 52.353 | 158.782 | 17.409 | +55.669 (+319.78%) | +34.944 (+200.73%) | +141.373 (+812.09%) |

The next table uses per-request means in milliseconds. Both markers refers to local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission to first send mean ms | First send to ACK mean ms | Leader log ∩ replication ms |
|---|---:|---:|---:|
| V | 1.780 | 68.139 | 37.878 |
| O | 2.414 | 48.557 | 26.153 |
| P | 32.635 | 67.091 | 14.161 |
| J | 32.928 | 118.713 | 42.652 |

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| V | 49.864 | 37.878 | 16.738 | 16.738 | 16.026 |
| O | 63.910 | 26.153 | 14.187 | 9.518 | 8.253 |
| P | 52.894 | 14.161 | 28.758 | 28.758 | 22.679 |
| J | N/A | 42.652 | 0.175 | 0.175 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| V | 2 / 32 / 32 / 32 / 30 | 0 | 0 | 5 | 0 | 0 | 0 / 0 / 0 |
| O | 1 / 32 / 32 / 32 / 1 / 30 | 1 | 1 | 5 | 1 | 0 | 1 / 0 / 0 |
| P | 15 / 17 / 32 / 1 / 1 / 32 / 30 | 1 | 0 | 6 | 0 | 0 | 0 / 0 / 0 |

An early send precedes storage submission. The dispatcher hands off a standalone commit. For a shared commit the worker samples a qualified older prefix before the data force. This cannot commit the new batch itself. Matching uses storage thread and timing boundaries. Ambiguous matches are unknown.

### Logical batches, force calls and replication ranges

| ID | Leader | Logical batches | Data forces | Paired forces | Max entries/force | Coverage |
|---|---:|---:|---:|---:|---:|---:|
| V | node-1 | 5 | 5 | 0 | 32 | COMPLETE |
| O | node-1 | 6 | 6 | 0 | 32 | COMPLETE |
| P | node-1 | 7 | 4 | 3 | 62 | COMPLETE |

| ID | SENT count | Max entries | Max bytes | TRACK count | Max entries | Max bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|
| V | 10 | 32 | 928 | 10 | 32 | 928 | Yes |
| O | 12 | 32 | 928 | 12 | 32 | 928 | Yes |
| P | 14 | 32 | 928 | 14 | 32 | 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

| P leader logical ranges | Entries sharing a force | Peers tracking two requests |
|---|---:|---:|
| 2–16 + 17–33 | 32 | node-2, node-3 |
| 66–66 + 67–67 | 2 | node-2, node-3 |
| 68–99 + 100–129 | 62 | node-2, node-3 |

**One data force can still lead to two commits.** In P, seven logical batches used four data forces covering 32, 32, 2 and 62 entries. Single entries 66 and 67 shared one data force but committed separately through 66 and 67. The last pair also committed separately through 99 and 129. The trace recorded six standalone commits and no shared publication of an older prefix. Local savings can therefore coexist with an end-to-end regression. The 128 diagnostic requests cannot establish a sharing rate for the timing runs.

Reservation to first send averaged 32.635 ms in P and 2.414 ms in O. Leader log persistence overlapped replication by 14.161 ms in P versus 26.153 ms in O. Earlier reservation can shift waiting from step 1 to step 6 or 9. Test full-batch eligibility and send timing separately with unchanged commit conditions.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H waits for contiguous index reservation. J marks entry into the log manager. A prior I/O can overlap this step. Compare P with the matched control with bounded queues and contiguous indices to test whether waiting merely shifts to step 6. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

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

**7 · Leader log sync**  H V2 writes publication bounds with data. P can force two independent batches together. J can combine log tasks before a synchronous RocksDB write. Check force counts, maximum batch size, elapsed time and recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First acknowledgement includes follower persistence. H uses Aeron and J uses Bolt. Matched follower breakdowns are absent. Hold transport and window fixed, then test follower batching for shorter steps 8 and 9 without acknowledging early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to handoff**  H requires local durability, the current term and a valid quorum. J advances through quorum ballots. Shared H handoff occurs on the worker. Compare P with the matched control on step 2 and pre-handoff waiting to detect a shift into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for storage. Shared commits use the active worker. J has no equivalent separate task. Compare standalone waiting only, checking group fairness and shutdown draining. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit durability**  H publishes committed progress before Apply. V2 standalone commits still force data. J lacks an equivalent per-advance commit-index write. Compare P with its matched control with an eligible older prefix and matching crash recovery. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  The H state worker waits for publication. J can coalesce commit notifications. Hold durability fixed and compare wakeups for shorter publication-to-execution intervals with complete ordered Apply. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trial ledger and acceptance

Round one ran V → J → O → P. Round two reversed that order. V ranged from 341.941 to 613.080 writes/s and J from 435.572 to 556.795 writes/s. Both rounds are shown because the short samples varied widely.

### Leader and follower force counts

Each cell gives node, data forces / standalone commit forces / directory forces. The leader alone recorded all 1,024 appends and was checked against two sampled roles. Followers are sorted by node name. Counts are per-node deltas across the timed interval. Followers may still be catching up at the ending scrape. Final history is checked separately. Operations on different replicas can overlap and cannot be added to estimate latency.

| History | Case | Leader | Follower 1 | Follower 2 |
|---|---:|---:|---:|---:|
| Empty | 01-before | node-2 · 33 / 33 / 0 | node-1 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| Empty | 03-middle | node-2 · 45 / 31 / 0 | node-1 · 45 / 0 / 0 | node-3 · 45 / 1 / 0 |
| Empty | 04-after | node-2 · 35 / 43 / 0 | node-1 · 48 / 1 / 0 | node-3 · 48 / 1 / 0 |
| Empty | 05-after | node-1 · 35 / 38 / 0 | node-2 · 41 / 1 / 0 | node-3 · 41 / 1 / 0 |
| Empty | 06-middle | node-1 · 43 / 30 / 0 | node-2 · 43 / 1 / 0 | node-3 · 43 / 1 / 0 |
| Empty | 08-before | node-1 · 33 / 33 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | V | 341.941 | 183.451 | 277.751 | 278.238 | 1024 |
| 02-jraft | 1 | J | 435.572 | 145.458 | 189.303 | 189.450 | 1024 |
| 03-middle | 1 | O | 324.648 | 192.318 | 270.681 | 271.209 | 1024 |
| 04-after | 1 | P | 292.063 | 214.337 | 380.055 | 380.240 | 1024 |
| 05-after | 2 | P | 349.358 | 179.057 | 315.119 | 339.456 | 1024 |
| 06-middle | 2 | O | 348.316 | 178.846 | 250.425 | 250.518 | 1024 |
| 07-jraft | 2 | J | 556.795 | 111.067 | 239.602 | 239.839 | 1024 |
| 08-before | 2 | V | 613.080 | 102.398 | 172.922 | 172.959 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | P / V | -14.59% | +16.84% | +36.83% | +36.66% |
| 1 | P / J | -32.95% | +47.35% | +100.77% | +100.71% |
| 1 | V / J | -21.50% | +26.12% | +46.72% | +46.87% |
| 1 | O / V | -5.06% | +4.83% | -2.55% | -2.53% |
| 1 | O / J | -25.47% | +32.21% | +42.99% | +43.16% |
| 1 | P / O | -10.04% | +11.45% | +40.41% | +40.20% |
| 2 | P / V | -43.02% | +74.86% | +82.23% | +96.26% |
| 2 | P / J | -37.26% | +61.22% | +31.52% | +41.54% |
| 2 | V / J | +10.11% | -7.81% | -27.83% | -27.89% |
| 2 | O / V | -43.19% | +74.66% | +44.82% | +44.84% |
| 2 | O / J | -37.44% | +61.03% | +4.52% | +4.45% |
| 2 | P / O | +0.30% | +0.12% | +25.83% | +35.50% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 35.707 | 33 / 28.543 | 0 / N/A |
| 03-middle | node-2 | 45 / 32.345 | 31 / 28.337 | 0 / N/A |
| 04-after | node-2 | 35 / 30.923 | 43 / 34.242 | 0 / N/A |
| 05-after | node-1 | 35 / 27.305 | 38 / 28.723 | 0 / N/A |
| 06-middle | node-1 | 43 / 29.954 | 30 / 27.366 | 0 / N/A |
| 08-before | node-1 | 33 / 21.332 | 33 / 16.474 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| V | 19.135 | 0.370 | 66 / 28.520 | 66 / 22.508 | 0 / N/A |
| O | 69.554 | 0.116 | 88 / 31.177 | 61 / 27.860 | 0 / N/A |
| P | 28.161 | 0.165 | 70 / 29.114 | 81 / 31.653 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**Standalone commits offset the data-force savings.** Across both timed rounds, leader data and standalone commit forces numbered 66 and 66 for V, 88 and 61 for O, and 70 and 81 for P. P saved 18 data forces relative to O but needed 20 more standalone commits, increasing total forces from 149 to 151. Mean force time for a standalone commit was 31.653 ms in P and 27.860 ms in O. The counters do not isolate per-request waiting.

**O / V**  Pooled throughput changed by -23.45%, mean by +29.85% and P99 by -2.70%. In 0/2 rounds throughput rose without a worse mean or P99.

**P / O**  Pooled throughput changed by -5.33%, mean by +5.99% and P99 by +40.62%. In 0/2 rounds throughput rose without a worse mean or P99.

**P / V**  Pooled throughput changed by -27.53%, mean by +37.62% and P99 by +36.83%. In 0/2 rounds throughput rose without a worse mean or P99.

**Decision**  Reject the first pipeline version, which pairs even partial batches. Preserve contiguous indices, separate RPCs, current-term quorum and durability before Apply in further tests. Check whether both standalone commit counts and end-to-end P99 fall. Checkpoint tail latency, memory at high group counts, device power loss and cross-host performance remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-publication-journal/final-report.en.md)

**Empty · PASS**　2026-12-13T12:43:59+08:00 · 248.03 s · `2600c74838a2`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-pipeline-first/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from 2600c74838a202be828d91b4ec782e5d27d8e3aad71e8c987e061beef969f190 --history 0 --diagnostics all --with-ordered
```
