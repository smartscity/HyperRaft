# HyperRaft V2 publication journal vs JRaft · 2026-12-13

[中文](final-report.zh-CN.md) · [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) · [Design and verification](../../../engineering/Write-Publication-2026-12-13.md) · [V2 disk layout](../../../05-Code-Level-Design/05-Storage/08-Publication-Journal.md)

## Results at a glance

**V2 substantially reduced latency. It still fell short of JRaft on the joint mean and P99 target.** With empty history, V2 standalone commits reached 451.7 writes/s against JRaft’s 454.3, a 0.58% throughput gap. P99 remained 23.72% higher. With 4,096 preloaded transfers, ordered writes delivered the higher V2 throughput, still 12.45% below JRaft with a 40.21% higher P99.

**Data integrity checks passed.** All 16,384 timed requests across 16 cases succeeded with zero driver drops. Each case verified the commit-index delta, acknowledged receipts, complete account history, agreement across three replicas and computation placement. Four separate diagnostic cases produced 512 correlated traces.

**Performance target missed.** Each HyperRaft configuration had four matched pairs. None matched JRaft on both mean and P99. None reached half the mean with no worse P99. Two rounds in opposite orders provide directional evidence. The formal 18-case comparison, separate hosts, sustained runs and remote clients remain **NOT RUN**.

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| D | V1 default | — |
| V | V2 standalone commits | `-Dhyperraft.experimental.journalV2=true` |
| O | V2 ordered writes | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` |
| J | SOFA JRaft 1.4.1 | — |

D, V, O and J used the same set of 60 JARs. V changes the storage backend relative to D. O adds both early reservation and shared commit publication to V. V1 with ordered writes was not measured. The individual contributions of the two scheduling changes remain unknown. J uses native JRaft.

Actual JVM arguments and `storageSyncMode` were checked in every case. D reported `segmented-wal-force-and-atomic-durable-metadata-v1`, V and O reported `checksummed-publication-journal-v2`, and J reported `rocksdb-sync-log-and-sync-meta`. Both native HyperRaft flags matched the table. These were fresh directories. The switch does not upgrade existing V1 replicas.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per batch. A separate cluster warmed up 512 requests. A fresh cluster ran the planned preload followed by 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measurement began 2026-12-13 in Singapore. Reported 2026-12-13. Measured HEAD `6ae460649`, report HEAD `6ae460649`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `db9e69e0bd02c0edacc55469bd0e768baeb7eeed32c84b8f9eee784902271216` matched the checkout at report time. Each JVM used the same JAR set. Manifests retain individual hashes, arguments and source changes.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | D | 160.355 | 389.614 | 373.703 | 613.643 | 710.484 | 834.293 | 4.118 | 62.477 |
| Empty | V | 451.675 | 140.363 | 130.914 | 186.062 | 278.986 | 278.996 | 2.034 | 63.399 |
| Empty | O | 438.225 | 141.338 | 148.710 | 208.169 | 239.371 | 244.675 | 2.129 | 61.938 |
| Empty | J | 454.330 | 138.543 | 134.194 | 199.993 | 225.506 | 225.794 | 1.448 | 62.944 |
| 4,096 preloaded | D | 175.871 | 359.345 | 345.527 | 448.783 | 681.777 | 681.778 | 3.591 | 63.198 |
| 4,096 preloaded | V | 446.889 | 141.894 | 139.394 | 169.853 | 273.605 | 273.611 | 1.601 | 63.411 |
| 4,096 preloaded | O | 469.119 | 134.197 | 132.237 | 203.137 | 233.439 | 233.446 | 1.552 | 62.954 |
| 4,096 preloaded | J | 535.805 | 116.202 | 129.504 | 151.280 | 166.490 | 171.273 | 0.657 | 62.262 |

Each history pools two rounds separately. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

### Pooled changes against matched controls

Higher throughput and lower latency indicate improvement. Each denominator is the right-hand control with the same history.

| History | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| Empty | V / D | +181.67% | -63.97% | -60.73% | -66.56% |
| Empty | O / D | +173.28% | -63.72% | -66.31% | -70.67% |
| Empty | V / J | -0.58% | +1.31% | +23.72% | +23.56% |
| Empty | O / J | -3.54% | +2.02% | +6.15% | +8.36% |
| Empty | O / V | -2.98% | +0.69% | -14.20% | -12.30% |
| 4,096 preloaded | V / D | +154.10% | -60.51% | -59.87% | -59.87% |
| 4,096 preloaded | O / D | +166.74% | -62.66% | -65.76% | -65.76% |
| 4,096 preloaded | V / J | -16.59% | +22.11% | +64.34% | +59.75% |
| 4,096 preloaded | O / J | -12.45% | +15.49% | +40.21% | +36.30% |
| 4,096 preloaded | O / V | +4.97% | -5.42% | -14.68% | -14.68% |

With empty history, V improved throughput by 181.67% and reduced mean latency by 63.97% over the default. O reduced P99 by 14.20% against V while throughput fell 2.98%. With preload, O gained 166.74% in throughput and reduced mean latency by 62.66% against the default. O’s pooled P99 fell 14.68% against V, but the separate rounds moved by −24.89% and +37.44%. Tail improvement was inconsistent.

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

| ID | Probe case | Leader identity | Probe mean ms | Probe P99 ms |
|---|---:|---:|---:|---:|
| D | 09-diag-before | node-2 | 392.394 | 730.783 |
| V | 11-diag-middle | node-2 | 204.981 | 355.290 |
| O | 12-diag-after | node-1 | 221.712 | 287.619 |
| J | 10-diag-jraft | 127.0.0.1:59228 | 107.533 | 128.183 |

Diagnostics and timing use different requests. Stage gaps cannot apportion the timing-run gap. Leader identities apply only within their JVMs. J uses its loopback endpoint in the trace.

![D / J](write-before.en.svg)

[D / J · Mermaid](write-before.en.mmd)

![V / J](write-middle.en.svg)

[V / J · Mermaid](write-middle.en.mmd)

![O / J](write-after.en.svg)

[O / J · Mermaid](write-after.en.mmd)

| Mean (ms) | D | V | O | J | D − J | V − J | O − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 81.441 | 60.052 | 97.298 | 0.663 | +80.777 (+12179.35%) | +59.388 (+8954.38%) | +96.635 (+14570.36%) |
| [2 · Admission to Apply](#p2) | 310.790 | 144.784 | 124.275 | 106.801 | +203.989 (+191.00%) | +37.983 (+35.56%) | +17.474 (+16.36%) |
| [3 · Computation](#p3) | 0.015 | 0.017 | 0.015 | 0.022 | -0.007 (-31.98%) | -0.005 (-23.41%) | -0.007 (-32.58%) |
| [4 · Install state](#p4) | 0.012 | 0.011 | 0.012 | 0.018 | -0.006 (-32.42%) | -0.007 (-37.95%) | -0.006 (-30.95%) |
| [5 · Result observed](#p5) | 0.137 | 0.118 | 0.112 | 0.029 | +0.108 (+374.39%) | +0.089 (+308.45%) | +0.083 (+287.61%) |
| [6 · Before log I/O](#p6) | 1.381 | 0.462 | 4.836 | 17.578 | -16.198 (-92.15%) | -17.117 (-97.37%) | -12.743 (-72.49%) |
| [7 · Leader log sync](#p7) | 130.242 | 45.362 | 46.138 | 36.659 | +93.583 (+255.28%) | +8.703 (+23.74%) | +9.479 (+25.86%) |
| [8 · First send to first ACK](#p8) | 162.579 | 73.342 | 56.379 | 77.447 | +85.132 (+109.92%) | -4.105 (-5.30%) | -21.068 (-27.20%) |
| [9 · Admission to handoff](#p9) | 249.179 | 105.853 | 88.803 | 105.430 | +143.749 (+136.35%) | +0.424 (+0.40%) | -16.627 (-15.77%) |
| [10 · Handoff to commit I/O](#p10) | 0.054 | 0.064 | 0.048 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 59.409 | 36.929 | 33.364 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 61.611 | 38.930 | 35.472 | 1.371 | +60.240 (+4393.75%) | +37.559 (+2739.50%) | +34.101 (+2487.24%) |

| P99 (ms) | D | V | O | J | D − J | V − J | O − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 387.992 | 189.888 | 173.807 | 1.849 | +386.143 (+20888.27%) | +188.039 (+10171.91%) | +171.958 (+9302.01%) |
| [2 · Admission to Apply](#p2) | 353.347 | 170.734 | 168.520 | 128.046 | +225.301 (+175.95%) | +42.689 (+33.34%) | +40.475 (+31.61%) |
| [3 · Computation](#p3) | 0.076 | 0.119 | 0.135 | 0.100 | -0.024 (-23.77%) | +0.019 (+19.51%) | +0.035 (+35.42%) |
| [4 · Install state](#p4) | 0.093 | 0.060 | 0.060 | 0.056 | +0.037 (+66.55%) | +0.004 (+6.46%) | +0.004 (+7.19%) |
| [5 · Result observed](#p5) | 0.326 | 0.259 | 0.275 | 0.103 | +0.223 (+217.17%) | +0.157 (+152.32%) | +0.172 (+167.32%) |
| [6 · Before log I/O](#p6) | 5.825 | 5.203 | 18.018 | 20.332 | -14.507 (-71.35%) | -15.129 (-74.41%) | -2.315 (-11.38%) |
| [7 · Leader log sync](#p7) | 169.862 | 72.547 | 72.443 | 38.312 | +131.550 (+343.37%) | +34.235 (+89.36%) | +34.131 (+89.09%) |
| [8 · First send to first ACK](#p8) | 208.824 | 108.120 | 107.441 | 90.911 | +117.913 (+129.70%) | +17.209 (+18.93%) | +16.530 (+18.18%) |
| [9 · Admission to handoff](#p9) | 264.836 | 144.394 | 143.593 | 127.835 | +137.001 (+107.17%) | +16.559 (+12.95%) | +15.757 (+12.33%) |
| [10 · Handoff to commit I/O](#p10) | 0.069 | 0.086 | 0.091 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 93.385 | 71.074 | 56.292 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 97.240 | 73.744 | 58.906 | 3.568 | +93.672 (+2625.43%) | +70.176 (+1966.89%) | +55.338 (+1551.02%) |

**Admission and the wait after handoff remain prominent.** In O, issue to reservation averaged 97.298 ms, of which 93.395 ms overlapped leader storage work. J measured 0.663 ms to log-manager entry. The endpoints differ. In O, handoff to Apply averaged 35.472 ms including 33.364 ms of commit persistence. The full interval took 1.371 ms for J. O’s mean time to the first successful acknowledgement was 21.068 ms lower than J’s. These observations prioritize serialized waiting. They do not isolate device or network cost.

The next table uses per-request means in milliseconds. The two markers are local log durability and the first successful acknowledgement. These alone cannot establish term or quorum eligibility. The final column measures overlap with other storage operations between the later marker and handoff.

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| D | 78.605 | 130.098 | 85.075 | 85.075 | 84.812 |
| V | 56.484 | 45.232 | 31.920 | 31.920 | 31.698 |
| O | 93.395 | 32.773 | 31.929 | 18.663 | 18.321 |
| J | N/A | 21.576 | 0.051 | 0.051 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| D | 23 / 32 / 32 / 32 / 9 | 0 | 0 | 5 | 0 | 0 | 0 / 0 / 0 |
| V | 2 / 32 / 32 / 32 / 30 | 0 | 0 | 5 | 0 | 0 | 0 / 0 / 0 |
| O | 1 / 32 / 32 / 32 / 1 / 30 | 1 | 1 | 5 | 1 | 0 | 1 / 0 / 0 |

An early send precedes storage submission for that batch. A standalone handoff is dispatcher submission. A shared commit requires the same storage worker to mark handoff, I/O start and durability for the older prefix within a later append. V2 samples before the later data force, V1 optional sharing samples after it. Phase is unknown without one matching DATA force on that worker. In V2 sharing, step 11 overlaps the successor’s step 7.

**A shared publication.** Diagnostic case 12 (O) appended indices 67–98 while publishing the already eligible commit through 66. The worker recorded the data force completion event about 20.074 ms after the handoff marker. This publication could only commit the earlier prefix. Indices 67–98 still needed their own qualification. The same trace contained five standalone commits and two one-entry batches. It cannot establish a sharing rate for the uninstrumented runs.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H waits for contiguous index reservation. J marks entry into the log manager. A prior I/O can overlap this step. Compare O and V with bounded queues and contiguous indices to test whether waiting merely shifts to step 6. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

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

**7 · Leader log sync**  H V1 forces records and atomically updates metadata. V2 writes publication information with data. J uses synchronous RocksDB. Compare V to D for operation counts and durations, then check recovery at each durability boundary. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First acknowledgement includes follower persistence. H uses Aeron and J uses Bolt. Matched follower breakdowns are absent. Hold transport and window fixed, then test follower batching for shorter steps 8 and 9 without acknowledging early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to handoff**  H requires local durability, the current term and a valid quorum. J advances through quorum ballots. Shared H handoff occurs on the worker. Compare O and V on step 2 and pre-handoff waiting to detect a shift into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for storage. Shared commits use the active worker. J has no equivalent separate task. Compare standalone waiting only, checking group fairness and shutdown draining. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit durability**  H publishes committed progress before Apply. V2 standalone commits still force data. J lacks an equivalent per-advance commit-index write. Compare V and O with an eligible older prefix and matching crash recovery. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  The H state worker waits for publication. J can coalesce commit notifications. Hold durability fixed and compare wakeups for shorter publication-to-execution intervals with complete ordered Apply. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trial ledger and acceptance

Each history ran D → J → V → O, then reversed the order. For all 12 timed HyperRaft cases, the leader observed before and after measurement matched the unique node recording all 1,024 appends. These are two snapshots, without continuous term tracking. Equivalent timing-run leader and force counters for JRaft are N/A.

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | D | 170.235 | 367.130 | 763.902 | 834.297 | 1024 |
| 02-jraft | 1 | J | 475.257 | 132.518 | 192.055 | 192.123 | 1024 |
| 03-middle | 1 | V | 443.899 | 143.515 | 200.217 | 200.226 | 1024 |
| 04-after | 1 | O | 464.147 | 135.066 | 213.394 | 213.395 | 1024 |
| 05-after | 2 | O | 415.045 | 147.609 | 239.511 | 244.675 | 1024 |
| 06-middle | 2 | V | 459.729 | 137.212 | 278.990 | 278.998 | 1024 |
| 07-jraft | 2 | J | 435.168 | 144.568 | 225.734 | 225.817 | 1024 |
| 08-before | 2 | D | 151.559 | 412.097 | 710.469 | 710.484 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | O / D | +172.65% | -63.21% | -72.07% | -74.42% |
| 1 | O / J | -2.34% | +1.92% | +11.11% | +11.07% |
| 1 | D / J | -64.18% | +177.04% | +297.75% | +334.25% |
| 1 | V / D | +160.76% | -60.91% | -73.79% | -76.00% |
| 1 | V / J | -6.60% | +8.30% | +4.25% | +4.22% |
| 1 | O / V | +4.56% | -5.89% | +6.58% | +6.58% |
| 2 | O / D | +173.85% | -64.18% | -66.29% | -65.56% |
| 2 | O / J | -4.62% | +2.10% | +6.10% | +8.35% |
| 2 | D / J | -65.17% | +185.06% | +214.74% | +214.63% |
| 2 | V / D | +203.33% | -66.70% | -60.73% | -60.73% |
| 2 | V / J | +5.64% | -5.09% | +23.59% | +23.55% |
| 2 | O / V | -9.72% | +7.58% | -14.15% | -12.30% |

| Case | Write leader | Data | Commit or metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 33 / 29.233 | 64 / 29.721 | 64 / 27.128 |
| 03-middle | node-1 | 32 / 32.159 | 32 / 30.452 | 0 / N/A |
| 04-after | node-3 | 36 / 30.848 | 25 / 29.444 | 0 / N/A |
| 05-after | node-2 | 39 / 31.182 | 27 / 30.117 | 0 / N/A |
| 06-middle | node-1 | 33 / 27.666 | 33 / 27.595 | 0 / N/A |
| 08-before | node-1 | 35 / 27.661 | 67 / 32.375 | 67 / 27.314 |

| ID | Append ms/request | Queue ms/task | Data | Commit or metadata | Directory |
|---|---:|---:|---:|---:|---:|
| D | 91.424 | 0.028 | 68 / 28.424 | 131 / 31.078 | 131 / 27.223 |
| V | 19.975 | 0.028 | 65 / 29.878 | 65 / 29.001 | 0 / N/A |
| O | 34.821 | 0.029 | 75 / 31.022 | 52 / 29.793 | 0 / N/A |

Force cells give count / mean ms per operation. Per-node counter deltas identify the one leader recording 1,024 appends. `METADATA` covers metadata files on V1 and standalone commit records on V2. Shared commits use the successor `DATA` force. Zero counts have no mean. Missing data is UNKNOWN. Queue means divide elapsed counter deltas across nodes by corresponding counts. Force durations include scheduling waits, so exclusive device time remains unknown.

**Leader force counts fell from 330 to 130 or 127.** In data, commit or metadata, and directory order, D recorded 68 + 131 + 131, V recorded 65 + 65 + 0 and O recorded 75 + 52 + 0. O saved 13 standalone commit forces against V but added 10 data forces, saving just three overall. Mean data force duration was 31.022 ms for O and 29.878 ms for V. Counts alone cannot predict speedup. Zero directory forces applies to the measured window only. Creation, reopening and checkpointing still require directory durability.

**V / D**  Pooled throughput changed by +181.67%, mean by -63.97% and P99 by -60.73%. In 2/2 rounds throughput rose without a worse mean or P99.

**O / V**  Pooled throughput changed by -2.98%, mean by +0.69% and P99 by -14.20%. In 0/2 rounds throughput rose without a worse mean or P99.

**O / D**  Pooled throughput changed by +173.28%, mean by -63.72% and P99 by -66.31%. In 2/2 rounds throughput rose without a worse mean or P99.

### 4,096 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | D | 174.183 | 364.978 | 452.063 | 452.068 | 5120 |
| 02-jraft | 1 | J | 536.880 | 115.216 | 150.290 | 171.279 | 5120 |
| 03-middle | 1 | V | 442.090 | 142.777 | 273.608 | 273.611 | 5120 |
| 04-after | 1 | O | 476.688 | 130.532 | 205.519 | 205.527 | 5120 |
| 05-after | 2 | O | 461.786 | 137.861 | 233.443 | 233.446 | 5120 |
| 06-middle | 2 | V | 451.792 | 141.011 | 169.854 | 169.862 | 5120 |
| 07-jraft | 2 | J | 534.734 | 117.189 | 166.549 | 169.241 | 5120 |
| 08-before | 2 | D | 177.592 | 353.712 | 681.778 | 681.779 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | O / D | +173.67% | -64.24% | -54.54% | -54.54% |
| 1 | O / J | -11.21% | +13.29% | +36.75% | +20.00% |
| 1 | D / J | -67.56% | +216.78% | +200.79% | +163.94% |
| 1 | V / D | +153.81% | -60.88% | -39.48% | -39.48% |
| 1 | V / J | -17.66% | +23.92% | +82.05% | +59.75% |
| 1 | O / V | +7.83% | -8.58% | -24.89% | -24.88% |
| 2 | O / D | +160.03% | -61.02% | -65.76% | -65.76% |
| 2 | O / J | -13.64% | +17.64% | +40.16% | +37.94% |
| 2 | D / J | -66.79% | +201.83% | +309.36% | +302.85% |
| 2 | V / D | +154.40% | -60.13% | -75.09% | -75.09% |
| 2 | V / J | -15.51% | +20.33% | +1.98% | +0.37% |
| 2 | O / V | +2.21% | -2.23% | +37.44% | +37.43% |

| Case | Write leader | Data | Commit or metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 32 / 26.879 | 61 / 30.672 | 61 / 26.236 |
| 03-middle | node-3 | 33 / 32.442 | 33 / 34.925 | 0 / N/A |
| 04-after | node-2 | 34 / 31.472 | 24 / 27.049 | 0 / N/A |
| 05-after | node-1 | 32 / 36.282 | 22 / 28.502 | 0 / N/A |
| 06-middle | node-3 | 32 / 31.358 | 32 / 31.618 | 0 / N/A |
| 08-before | node-1 | 33 / 30.614 | 66 / 30.786 | 66 / 23.697 |

| ID | Append ms/request | Queue ms/task | Data | Commit or metadata | Directory |
|---|---:|---:|---:|---:|---:|
| D | 77.946 | 0.020 | 65 / 28.775 | 127 / 30.731 | 127 / 24.917 |
| V | 21.150 | 0.022 | 65 / 31.908 | 65 / 33.297 | 0 / N/A |
| O | 17.840 | 0.023 | 66 / 33.804 | 46 / 27.744 | 0 / N/A |

Force cells give count / mean ms per operation. Per-node counter deltas identify the one leader recording 1,024 appends. `METADATA` covers metadata files on V1 and standalone commit records on V2. Shared commits use the successor `DATA` force. Zero counts have no mean. Missing data is UNKNOWN. Queue means divide elapsed counter deltas across nodes by corresponding counts. Force durations include scheduling waits, so exclusive device time remains unknown.

**V / D**  Pooled throughput changed by +154.10%, mean by -60.51% and P99 by -59.87%. In 2/2 rounds throughput rose without a worse mean or P99.

**O / V**  Pooled throughput changed by +4.97%, mean by -5.42% and P99 by -14.68%. In 1/2 rounds throughput rose without a worse mean or P99.

**O / D**  Pooled throughput changed by +166.74%, mean by -62.66% and P99 by -65.76%. In 2/2 rounds throughput rose without a worse mean or P99.

## Adoption and verification limits

**Keep V1 as the default and V2 opt-in.** Both V2 variants improved throughput and latency over D in all four comparisons. O’s gains over V varied with history and order. Preloaded runs still recorded 65 standalone commit forces for V and 46 for O. Next, hold the V2 backend and window fixed, then test early reservation and shared publication separately. Check whether small batches, standalone commits and P99 all decline while preserving current-term quorums, durability before Apply and receipt order.

Checkpoint tail latency, heap usage at high group counts and actual cross-host traffic were not measured. Process death can leave the OS page cache intact. Recovery from device power loss remains unverified. V2 requires explicit opt-in on creation in a fresh directory and again on restart. Upgrade, downgrade and deployment remain outside this check.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-ordered-write-default/final-report.en.md)

**Empty · PASS**　2026-12-13T10:17:21+08:00 · 208.69 s · `db9e69e0bd02`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

**4,096 preloaded · PASS**　2026-12-13T10:20:55+08:00 · 242.95 s · `db9e69e0bd02`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

All 8,192 timed writes passed. Each case loaded and verified 4,096 transfers, timed 1,024 and checked the resulting 5,120 records. Preloaded diagnostics were not run.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB JVM heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-publication-journal/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from db9e69e0bd02c0edacc55469bd0e768baeb7eeed32c84b8f9eee784902271216 --history 0 --diagnostics all --middle=-Dhyperraft.experimental.journalV2=true --after=-Dhyperraft.experimental.journalV2=true --after=-Dhyperraft.experimental.orderedWrites=true
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from db9e69e0bd02c0edacc55469bd0e768baeb7eeed32c84b8f9eee784902271216 --history 4096 --diagnostics none --middle=-Dhyperraft.experimental.journalV2=true --after=-Dhyperraft.experimental.journalV2=true --after=-Dhyperraft.experimental.orderedWrites=true --against "$OUT/empty"
```
