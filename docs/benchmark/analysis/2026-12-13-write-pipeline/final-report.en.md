# Revised V2 write pipeline vs JRaft · 2026-12-13

[中文](final-report.zh-CN.md) · [Design and verification](../../../engineering/Write-Pipeline-2026-12-13.md) · [First trial regression](../2026-12-13-pipeline-first/final-report.en.md) · [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

## Results at a glance

**The revision beat JRaft on pooled throughput with both history sizes. Mean and P99 parity was inconsistent.** Pipeline P met both conditions in two of four matched pairs. None reached half the mean with no worse P99.

- **Empty history**  P reached 442.119 writes/s versus 396.850 for JRaft. Throughput was 11.41% higher, mean 11.27% lower and P99 5.39% lower. P gained 30.89% throughput in round one but lost 4.47% in reverse order, with a 2.79% higher mean in round two.
- **4,096 preloaded transfers**  P reached 560.335 writes/s versus 481.370 for JRaft. Throughput was 16.40% higher and mean 14.83% lower. P99 was 36.40% higher overall, rising 40.18% in one round and falling 30.86% in the other.
- **Same-build controls**  Compared with ordered writes O, P gained 45.13% throughput with empty history and 36.86% with preload. Against standalone commits V, P lost 30.79% on empty history and gained 36.91% with preload. V was faster than P on empty history at 638.820 writes/s.

**Data integrity checks passed.** All 16,384 timed writes across 16 cases succeeded with zero driver drops. Each case verified commit deltas, receipts, account history, replica agreement and computation placement. Separate diagnostics correlated 512 requests.

**Performance target missed.** V, O and P met both JRaft mean and P99 targets in one, zero and two of four pairs respectively. The formal 18 cases, multiple hosts, sustained runs and remote clients remain **NOT RUN**.

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| V | V2 standalone commits | `-Dhyperraft.experimental.journalV2=true` |
| O | V2 ordered writes | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` |
| P | V2 revised pipeline | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` |
| J | SOFA JRaft 1.4.1 | — |

The 60 JARs, actual JVM arguments, all three native flags and storage modes were checked. Every HyperRaft case used a fresh V2 journal. V is the control. The V1 default was not measured. O adds ordered writes to V. **Relative to O, P changes in-flight scheduling, the acknowledgement wait limit and the criteria for pairing batches together.**

The first version allowed partial pairs. It lost 5.33% throughput and raised P99 by 40.62% against its own O control and was rejected. This revision pairs batches on the Leader only if the first reaches its entry limit and the second is already full under the mailbox rules. A follower may combine two contiguous, same-term data requests at the queue head. Each batch and replication RPC remains limited to 32 entries and 48 KiB. RPC identities stay separate. The first trial was excluded from these data.

The configured `batchWaitNanos=0` means zero extra waiting to fill batches. With a locally durable current-term tail, unresolved quorum and a real tail RPC in flight, P may wait for an acknowledgement before starting the next physical write. The [limit](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PublicationCredit.java) is the shorter of one heartbeat interval and 64 ms. Control work or an ineligible queue head can end the wait early. A qualified commit never waits for future client traffic.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per logical batch. A separate cluster warmed up 512 requests. A fresh cluster ran the planned preload followed by 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measurement began 2026-12-13 in Singapore. Reported 2026-12-13. Measured HEAD `679fd74fd`, report HEAD `679fd74fd`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `10461e3a9b5b44fec57117c57b545ef2822628e3b808077f70bce179bf5b0f29` matched the checkout at report time. Each JVM used the same JAR set. Manifests retain individual hashes, arguments and source changes.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | V | 638.820 | 98.704 | 86.427 | 172.932 | 238.425 | 239.174 | 5.524 | 63.054 |
| Empty | O | 304.628 | 205.424 | 209.096 | 290.110 | 318.064 | 320.760 | 6.241 | 62.578 |
| Empty | P | 442.119 | 141.038 | 134.651 | 213.251 | 224.642 | 224.685 | 6.096 | 62.356 |
| Empty | J | 396.850 | 158.949 | 155.220 | 206.829 | 237.444 | 237.620 | 2.441 | 63.079 |
| 4,096 preloaded | V | 409.274 | 153.472 | 148.548 | 209.249 | 350.083 | 350.085 | 3.458 | 62.812 |
| 4,096 preloaded | O | 409.435 | 152.353 | 154.470 | 221.776 | 261.927 | 262.110 | 3.492 | 62.379 |
| 4,096 preloaded | P | 560.335 | 111.915 | 110.996 | 166.534 | 258.520 | 258.562 | 2.589 | 62.710 |
| 4,096 preloaded | J | 481.370 | 131.404 | 132.548 | 171.231 | 189.527 | 189.755 | 0.961 | 63.254 |

Each history pools two rounds separately. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

| History | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| Empty | P / V | -30.79% | +42.89% | -5.78% | -6.06% |
| Empty | P / J | +11.41% | -11.27% | -5.39% | -5.44% |
| Empty | V / J | +60.97% | -37.90% | +0.41% | +0.65% |
| Empty | O / V | -52.31% | +108.12% | +33.40% | +34.11% |
| Empty | O / J | -23.24% | +29.24% | +33.95% | +34.99% |
| Empty | P / O | +45.13% | -31.34% | -29.37% | -29.95% |
| 4,096 preloaded | P / V | +36.91% | -27.08% | -26.15% | -26.14% |
| 4,096 preloaded | P / J | +16.40% | -14.83% | +36.40% | +36.26% |
| 4,096 preloaded | V / J | -14.98% | +16.79% | +84.71% | +84.49% |
| 4,096 preloaded | O / V | +0.04% | -0.73% | -25.18% | -25.13% |
| 4,096 preloaded | O / J | -14.94% | +15.94% | +38.20% | +38.13% |
| 4,096 preloaded | P / O | +36.86% | -26.54% | -1.30% | -1.35% |

Each history ran V → J → O → P, then reversed that order. All cases shared host CPU and disk. Load can vary over time. V reached 671.943 and 608.809 writes/s with empty history, then 365.531 and 464.909 with preload. The order was not randomized and neither external load nor heartbeats were aligned to requests. These observations cannot isolate the cost of history size or any individual scheduling change.

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

These totals use diagnostic requests only. Probes and timing ran separately. Their stage differences cannot apportion the latency gap in the timed runs.

| ID | Probe case | Leader identity | Probe mean ms | Probe P99 ms |
|---|---:|---:|---:|---:|
| V | 09-diag-before | node-3 | 217.527 | 270.894 |
| O | 11-diag-middle | node-3 | 218.309 | 299.100 |
| P | 12-diag-after | node-2 | 181.304 | 237.318 |
| J | 10-diag-jraft | 127.0.0.1:58954 | 133.626 | 172.269 |

![V / J](write-before.en.svg)

[V / J · Mermaid](write-before.en.mmd)

![O / J](write-middle.en.svg)

[O / J · Mermaid](write-middle.en.mmd)

![P / J](write-after.en.svg)

[P / J · Mermaid](write-after.en.mmd)

| Mean (ms) | V | O | P | J | V − J | O − J | P − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 53.557 | 92.510 | 35.112 | 1.616 | +51.941 (+3214.92%) | +90.895 (+5625.96%) | +33.496 (+2073.27%) |
| [2 · Admission to Apply](#p2) | 162.682 | 125.394 | 145.811 | 131.673 | +31.010 (+23.55%) | -6.279 (-4.77%) | +14.138 (+10.74%) |
| [3 · Computation](#p3) | 0.143 | 0.057 | 0.049 | 0.115 | +0.028 (+24.50%) | -0.058 (-50.07%) | -0.066 (-57.34%) |
| [4 · Install state](#p4) | 0.070 | 0.054 | 0.046 | 0.076 | -0.006 (-7.99%) | -0.022 (-28.44%) | -0.030 (-39.92%) |
| [5 · Result observed](#p5) | 1.075 | 0.293 | 0.287 | 0.147 | +0.928 (+633.19%) | +0.147 (+100.04%) | +0.140 (+95.71%) |
| [6 · Before log I/O](#p6) | 2.949 | 5.728 | 17.763 | 28.125 | -25.176 (-89.51%) | -22.398 (-79.64%) | -10.363 (-36.84%) |
| [7 · Leader log sync](#p7) | 49.254 | 47.131 | 54.249 | 68.460 | -19.207 (-28.05%) | -21.329 (-31.16%) | -14.211 (-20.76%) |
| [8 · First send to first ACK](#p8) | 69.098 | 53.711 | 75.081 | 108.847 | -39.749 (-36.52%) | -55.135 (-50.65%) | -33.766 (-31.02%) |
| [9 · Admission to handoff](#p9) | 109.569 | 85.162 | 94.068 | 125.706 | -16.137 (-12.84%) | -40.544 (-32.25%) | -31.638 (-25.17%) |
| [10 · Handoff to commit I/O](#p10) | 0.237 | 0.111 | 0.100 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 43.809 | 33.809 | 45.958 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 53.114 | 40.232 | 51.743 | 5.967 | +47.147 (+790.17%) | +34.265 (+574.27%) | +45.776 (+767.20%) |

| P99 (ms) | V | O | P | J | V − J | O − J | P − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 144.068 | 173.170 | 76.795 | 4.602 | +139.466 (+3030.87%) | +168.568 (+3663.31%) | +72.193 (+1568.89%) |
| [2 · Admission to Apply](#p2) | 247.261 | 172.364 | 165.118 | 168.695 | +78.565 (+46.57%) | +3.669 (+2.18%) | -3.577 (-2.12%) |
| [3 · Computation](#p3) | 1.111 | 0.237 | 0.169 | 0.419 | +0.692 (+165.38%) | -0.182 (-43.36%) | -0.250 (-59.69%) |
| [4 · Install state](#p4) | 0.203 | 0.295 | 0.195 | 0.348 | -0.145 (-41.66%) | -0.053 (-15.28%) | -0.153 (-43.88%) |
| [5 · Result observed](#p5) | 4.760 | 0.952 | 0.713 | 0.472 | +4.288 (+908.68%) | +0.480 (+101.64%) | +0.241 (+51.16%) |
| [6 · Before log I/O](#p6) | 12.570 | 18.324 | 42.214 | 85.854 | -73.284 (-85.36%) | -67.530 (-78.66%) | -43.641 (-50.83%) |
| [7 · Leader log sync](#p7) | 106.835 | 74.429 | 90.690 | 85.652 | +21.184 (+24.73%) | -11.222 (-13.10%) | +5.039 (+5.88%) |
| [8 · First send to first ACK](#p8) | 164.525 | 89.586 | 109.918 | 127.187 | +37.338 (+29.36%) | -37.601 (-29.56%) | -17.268 (-13.58%) |
| [9 · Admission to handoff](#p9) | 201.754 | 129.841 | 117.417 | 167.490 | +34.264 (+20.46%) | -37.649 (-22.48%) | -50.072 (-29.90%) |
| [10 · Handoff to commit I/O](#p10) | 0.391 | 0.174 | 0.194 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 91.544 | 56.910 | 90.446 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 101.038 | 62.153 | 98.754 | 18.128 | +82.910 (+457.37%) | +44.026 (+242.86%) | +80.626 (+444.77%) |

The next table uses per-request means in milliseconds. Both markers refers to local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission to first send mean ms | First send to ACK mean ms | Leader log ∩ replication ms |
|---|---:|---:|---:|
| V | 3.301 | 69.098 | 44.188 |
| O | 1.747 | 53.711 | 33.584 |
| P | 18.033 | 75.081 | 53.979 |
| J | 16.711 | 108.847 | 63.922 |

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| V | 45.178 | 44.188 | 37.169 | 32.455 | 31.599 |
| O | 83.241 | 33.584 | 29.704 | 16.379 | 15.106 |
| P | 20.214 | 53.979 | 0.955 | 0.955 | 0.039 |
| J | N/A | 63.922 | 0.149 | 0.149 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| V | 21 / 32 / 32 / 23 / 20 | 0 | 0 | 5 | 0 | 0 | 0 / 0 / 0 |
| O | 2 / 32 / 32 / 32 / 1 / 29 | 1 | 1 | 5 | 1 | 0 | 1 / 0 / 0 |
| P | 2 / 32 / 32 / 32 / 30 | 0 | 0 | 2 | 3 | 0 | 3 / 0 / 0 |

An early send precedes storage submission. The dispatcher hands off a standalone commit. For a shared commit the worker samples a qualified older prefix before the data force. This cannot commit the new batch itself. Matching uses storage thread and timing boundaries. Ambiguous matches are unknown.

### Logical batches, force calls and replication ranges

| ID | Leader | Logical batches | Data forces | Paired forces | Max entries/force | Coverage |
|---|---:|---:|---:|---:|---:|---:|
| V | node-3 | 5 | 5 | 0 | 32 | COMPLETE |
| O | node-3 | 6 | 6 | 0 | 32 | COMPLETE |
| P | node-2 | 5 | 5 | 0 | 32 | COMPLETE |

| ID | SENT count | Max entries | Max bytes | TRACK count | Max entries | Max bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|
| V | 10 | 32 | 928 | 10 | 32 | 928 | Yes |
| O | 12 | 32 | 928 | 12 | 32 | 928 | Yes |
| P | 10 | 32 | 928 | 10 | 32 | 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

**Sharing a commit differs from sharing a data force between two batches.** The P trace contained five logical batches and five data forces. It showed no two batches sharing a data force. Three of five commit advances shared the next append. Appends ending at 35, 67 and 99 published commits through 3, 35 and 67 respectively. The remaining advances through 99 and 129 were standalone. Sharing covered only an eligible older prefix.

Admission to first send averaged 18.033 ms for P, 1.747 ms for O and 3.301 ms for V. From the later of local durability and first ACK to handoff, P averaged 0.955 ms and O 16.379 ms. The waits moved in opposite directions. The three shared publications out of five belong to the diagnostic run only. They cannot establish the timing-run sharing rate or attribute pooled gains to pairing, an ACK or a heartbeat.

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

### Leader and follower force counts

Each cell gives node, data forces / standalone commit forces / directory forces. The leader alone recorded all 1,024 appends and was checked against two sampled roles. Followers are sorted by node name. Counts are per-node deltas across the timed interval. Followers may still be catching up at the ending scrape. Final history is checked separately. Operations on different replicas can overlap and cannot be added to estimate latency.

| History | Case | Leader | Follower 1 | Follower 2 |
|---|---:|---:|---:|---:|
| Empty | 01-before | node-2 · 33 / 33 / 0 | node-1 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| Empty | 03-middle | node-1 · 43 / 30 / 0 | node-2 · 43 / 1 / 0 | node-3 · 43 / 1 / 0 |
| Empty | 04-after | node-2 · 33 / 13 / 0 | node-1 · 33 / 0 / 0 | node-3 · 33 / 1 / 0 |
| Empty | 05-after | node-3 · 33 / 5 / 0 | node-1 · 33 / 13 / 0 | node-2 · 33 / 14 / 0 |
| Empty | 06-middle | node-2 · 44 / 30 / 0 | node-1 · 44 / 1 / 0 | node-3 · 44 / 1 / 0 |
| Empty | 08-before | node-1 · 34 / 33 / 0 | node-2 · 34 / 2 / 0 | node-3 · 34 / 2 / 0 |
| 4,096 preloaded | 01-before | node-3 · 33 / 33 / 0 | node-1 · 33 / 0 / 0 | node-2 · 33 / 1 / 0 |
| 4,096 preloaded | 03-middle | node-1 · 39 / 27 / 0 | node-2 · 39 / 1 / 0 | node-3 · 39 / 1 / 0 |
| 4,096 preloaded | 04-after | node-1 · 33 / 10 / 0 | node-2 · 33 / 3 / 0 | node-3 · 33 / 4 / 0 |
| 4,096 preloaded | 05-after | node-3 · 31 / 11 / 0 | node-1 · 32 / 2 / 0 | node-2 · 32 / 3 / 0 |
| 4,096 preloaded | 06-middle | node-2 · 38 / 26 / 0 | node-1 · 38 / 0 / 0 | node-3 · 38 / 1 / 0 |
| 4,096 preloaded | 08-before | node-3 · 33 / 33 / 0 | node-1 · 33 / 0 / 0 | node-2 · 33 / 0 / 0 |

**Followers can perform separate commit forces too.** P’s leader performed 13 and five standalone commit forces in the two empty-history rounds. Its followers recorded 13 and 14 in round two, up from zero and one in round one. With preload, P’s leader recorded 10 and 11. Followers recorded three and four, then two and three. Leader-only counters miss this work. The two role snapshots cannot establish uninterrupted term continuity.

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | V | 671.943 | 93.753 | 180.592 | 180.761 | 1024 |
| 02-jraft | 1 | J | 376.185 | 167.667 | 224.359 | 224.580 | 1024 |
| 03-middle | 1 | O | 314.141 | 198.489 | 318.003 | 318.064 | 1024 |
| 04-after | 1 | P | 492.390 | 127.646 | 173.071 | 173.091 | 1024 |
| 05-after | 2 | P | 401.162 | 154.430 | 224.678 | 224.767 | 1024 |
| 06-middle | 2 | O | 295.675 | 212.360 | 320.541 | 320.762 | 1024 |
| 07-jraft | 2 | J | 419.917 | 150.232 | 237.525 | 237.676 | 1024 |
| 08-before | 2 | V | 608.809 | 103.655 | 238.811 | 239.176 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | P / V | -26.72% | +36.15% | -4.16% | -4.24% |
| 1 | P / J | +30.89% | -23.87% | -22.86% | -22.93% |
| 1 | V / J | +78.62% | -44.08% | -19.51% | -19.51% |
| 1 | O / V | -53.25% | +111.71% | +76.09% | +75.96% |
| 1 | O / J | -16.49% | +18.38% | +41.74% | +41.63% |
| 1 | P / O | +56.74% | -35.69% | -45.58% | -45.58% |
| 2 | P / V | -34.11% | +48.99% | -5.92% | -6.02% |
| 2 | P / J | -4.47% | +2.79% | -5.41% | -5.43% |
| 2 | V / J | +44.98% | -31.00% | +0.54% | +0.63% |
| 2 | O / V | -51.43% | +104.87% | +34.22% | +34.11% |
| 2 | O / J | -29.59% | +41.35% | +34.95% | +34.96% |
| 2 | P / O | +35.68% | -27.28% | -29.91% | -29.93% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 14.479 | 33 / 17.078 | 0 / N/A |
| 03-middle | node-1 | 43 / 35.842 | 30 / 31.714 | 0 / N/A |
| 04-after | node-2 | 33 / 26.781 | 13 / 19.201 | 0 / N/A |
| 05-after | node-3 | 33 / 29.025 | 5 / 19.404 | 0 / N/A |
| 06-middle | node-2 | 44 / 37.222 | 30 / 29.945 | 0 / N/A |
| 08-before | node-1 | 34 / 18.348 | 33 / 17.158 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| V | 15.729 | 0.388 | 67 / 16.442 | 66 / 17.118 | 0 / N/A |
| O | 74.835 | 0.252 | 87 / 36.540 | 60 / 30.829 | 0 / N/A |
| P | 3.186 | 0.115 | 66 / 27.903 | 18 / 19.257 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**O / V**  Pooled throughput changed by -52.31%, mean by +108.12% and P99 by +33.40%. In 0/2 rounds throughput rose without a worse mean or P99.

**P / O**  Pooled throughput changed by +45.13%, mean by -31.34% and P99 by -29.37%. In 2/2 rounds throughput rose without a worse mean or P99.

**P / V**  Pooled throughput changed by -30.79%, mean by +42.89% and P99 by -5.78%. In 0/2 rounds throughput rose without a worse mean or P99.

### 4,096 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | V | 365.531 | 172.704 | 350.083 | 350.085 | 5120 |
| 02-jraft | 1 | J | 507.534 | 125.333 | 184.445 | 184.515 | 5120 |
| 03-middle | 1 | O | 382.725 | 163.693 | 262.086 | 262.111 | 5120 |
| 04-after | 1 | P | 537.424 | 117.002 | 258.555 | 258.563 | 5120 |
| 05-after | 2 | P | 585.287 | 106.829 | 131.122 | 131.243 | 5120 |
| 06-middle | 2 | O | 440.153 | 141.012 | 221.777 | 221.821 | 5120 |
| 07-jraft | 2 | J | 457.772 | 137.475 | 189.661 | 189.759 | 5120 |
| 08-before | 2 | V | 464.909 | 134.239 | 217.290 | 217.307 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | P / V | +47.03% | -32.25% | -26.14% | -26.14% |
| 1 | P / J | +5.89% | -6.65% | +40.18% | +40.13% |
| 1 | V / J | -27.98% | +37.80% | +89.80% | +89.73% |
| 1 | O / V | +4.70% | -5.22% | -25.14% | -25.13% |
| 1 | O / J | -24.59% | +30.61% | +42.09% | +42.05% |
| 1 | P / O | +40.42% | -28.52% | -1.35% | -1.35% |
| 2 | P / V | +25.89% | -20.42% | -39.66% | -39.60% |
| 2 | P / J | +27.86% | -22.29% | -30.86% | -30.84% |
| 2 | V / J | +1.56% | -2.35% | +14.57% | +14.52% |
| 2 | O / V | -5.32% | +5.05% | +2.06% | +2.08% |
| 2 | O / J | -3.85% | +2.57% | +16.93% | +16.90% |
| 2 | P / O | +32.97% | -24.24% | -40.88% | -40.83% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 33 / 35.168 | 33 / 33.348 | 0 / N/A |
| 03-middle | node-1 | 39 / 34.801 | 27 / 30.741 | 0 / N/A |
| 04-after | node-1 | 33 / 23.474 | 10 / 24.417 | 0 / N/A |
| 05-after | node-3 | 31 / 21.683 | 11 / 18.989 | 0 / N/A |
| 06-middle | node-2 | 38 / 31.074 | 26 / 28.767 | 0 / N/A |
| 08-before | node-3 | 33 / 27.426 | 33 / 28.179 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| V | 24.113 | 0.082 | 66 / 31.297 | 66 / 30.764 | 0 / N/A |
| O | 39.548 | 0.048 | 77 / 32.961 | 53 / 29.773 | 0 / N/A |
| P | 1.880 | 0.039 | 64 / 22.607 | 21 / 21.574 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**O / V**  Pooled throughput changed by +0.04%, mean by -0.73% and P99 by -25.18%. In 1/2 rounds throughput rose without a worse mean or P99.

**P / O**  Pooled throughput changed by +36.86%, mean by -26.54% and P99 by -1.30%. In 2/2 rounds throughput rose without a worse mean or P99.

**P / V**  Pooled throughput changed by +36.91%, mean by -27.08% and P99 by -26.15%. In 2/2 rounds throughput rose without a worse mean or P99.

**Decision**  Keep the revision opt-in. P improved throughput, mean and P99 against O in all four comparisons. On empty history it still trailed V on throughput and mean. With preload it still trailed J on pooled P99. Isolate acknowledgement waiting from batch pairing under matched load and compare admission-to-send time, standalone commits and P99. Preserve current-term quorum, durability before Apply and receipt order. Checkpoint tails, memory at high group counts, device power loss and cross-host performance remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-publication-journal/final-report.en.md)

**Empty · PASS**　2026-12-13T12:53:57+08:00 · 240.78 s · `10461e3a9b5b`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

**4,096 preloaded · PASS**　2026-12-13T12:58:01+08:00 · 225.51 s · `10461e3a9b5b`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

All 8,192 timed requests passed. Each case verified 4,096 preloaded transfers before timing 1,024 more and checking all 5,120 records. Preloaded diagnostics were not run.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-write-pipeline/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from 10461e3a9b5b44fec57117c57b545ef2822628e3b808077f70bce179bf5b0f29 --history 0 --diagnostics all --with-ordered
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from 10461e3a9b5b44fec57117c57b545ef2822628e3b808077f70bce179bf5b0f29 --history 4096 --diagnostics none --with-ordered --against "$OUT/empty"
```
