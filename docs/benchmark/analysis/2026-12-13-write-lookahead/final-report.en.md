# Write reservation, commit sharing and wakeups · Short local comparison · 2026-12-13

[中文](final-report.zh-CN.md) · [Write design](../../../engineering/Write-Lookahead-2026-12-13.md) · [Dispatcher](../../../engineering/Replica-Idle-2026-12-13.md) · [State execution](../../../engineering/Apply-Wakeup-2026-12-13.md)

## Results at a glance

**T beat JRaft on throughput, mean and P99 together in 2/4 pairs, and beat control P on all three in 0/4.** P retains the previous seven options. M adds two write-path options and T adds two scheduling options on top of M. T had higher pooled throughput than JRaft for both histories. Gains over P were 0.28% and 9.53%, with P99 up 4.81% and 0.16%. T also used more CPU per write than JRaft. Keep all four options experimental and leave defaults unchanged.

**Empty**  T completed 568.367 writes/s against JRaft’s 441.067. Relative changes were +28.86% in throughput, -23.59% in mean, -8.61% in P99, -14.29% in P99.9 and +60.49% in process CPU per write.

**4,096 preloaded**  T completed 516.487 writes/s against JRaft’s 446.680. Relative changes were +15.63% in throughput, -14.50% in mean, +12.74% in P99, +12.77% in P99.9 and +22.77% in process CPU per write.

**Data integrity checks passed.** All 16,384 timed writes succeeded with zero driver drops. Each case verified commit deltas, acknowledged receipts, account history, replica agreement and computation placement. Separate diagnostics produced 512 correlated traces.

**Round-by-round checks.** Count each round within its history. Individual latency and joint mean/P99 counts allow ties. A three-way win requires strictly higher throughput and lower mean and P99. Stretch requires at most half the control mean and no worse P99.

| Variant / control | Higher throughput | Mean | P99 | P99.9 | Mean + P99 | Three-way win | Stretch |
|---|---:|---:|---:|---:|---:|---:|---:|
| P / J | 3/4 | 3/4 | 3/4 | 3/4 | 2/4 | 2/4 | 1/4 |
| M / J | 3/4 | 3/4 | 2/4 | 2/4 | 2/4 | 2/4 | 1/4 |
| M / P | 3/4 | 3/4 | 2/4 | 2/4 | 2/4 | 2/4 | 1/4 |
| T / J | 3/4 | 3/4 | 3/4 | 3/4 | 2/4 | 2/4 | 1/4 |
| T / P | 3/4 | 3/4 | 0/4 | 1/4 | 0/4 | 0/4 | 0/4 |
| T / M | 2/4 | 2/4 | 2/4 | 2/4 | 2/4 | 2/4 | 1/4 |

Short directional checks only. Both history sizes require the full paired comparison. The formal 18-case matrix, multi-host, sustained and remote-entry measurements are **NOT RUN**. [Criteria](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

| ID | Variant | Additional JVM arguments |
|---|---:|---:|
| P | Prior settings | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` `-Dhyperraft.experimental.efficientDispatch=true` `-Dhyperraft.experimental.followerCoalescing=true` `-Dhyperraft.experimental.batchPolicy=true` |
| M | Reservation and sharing | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` `-Dhyperraft.experimental.efficientDispatch=true` `-Dhyperraft.experimental.followerCoalescing=true` `-Dhyperraft.experimental.batchPolicy=true` `-Dhyperraft.experimental.multiReserve=true` `-Dhyperraft.experimental.commitSharing=true` |
| T | All four enabled | `-Dhyperraft.experimental.journalV2=true` `-Dhyperraft.experimental.orderedWrites=true` `-Dhyperraft.experimental.writePipeline=true` `-Dhyperraft.experimental.adaptiveAck=true` `-Dhyperraft.experimental.efficientDispatch=true` `-Dhyperraft.experimental.followerCoalescing=true` `-Dhyperraft.experimental.batchPolicy=true` `-Dhyperraft.experimental.multiReserve=true` `-Dhyperraft.experimental.commitSharing=true` `-Dhyperraft.experimental.replicaIdle=true` `-Dhyperraft.experimental.applyWakeup=true` |
| J | SOFA JRaft 1.4.1 | — |

P, M and T use the same build. P enables the seven previous options from 0fb9972 on the new common code, covering V2 storage, ordered writes, write pipelining, adaptive acknowledgement pacing, Aeron idle scheduling, follower pairing and successor eligibility. Each node starts with a fresh directory. Default V1 was not measured. J uses JRaft 1.4.1.

The control shares two changes with the other H variants. The dispatcher indexes its immutable roster to avoid a new iterator on each pass. A wide correctness test in the initial clean build encountered a loopback UDP collision before issuing requests. [BenchmarkListeners](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkListeners.java) now reserves H listeners at setup and releases each immediately before starting its server. Another process could still claim a port during handoff. Setup precedes timing. These common changes have no separate switch contrast.

M adds multiple reservations and commit sharing to P. A leader can retain two adjacent logical batches behind an append while its prefix becomes durable. During a commit of an already durable tail it can offer data to peers before local submission. To publish an eligible older commit, P allows a full batch or a due batch at least three quarters full. M also permits smaller due batches. After a commit, M rechecks acknowledgements received during that operation without waiting for future arrivals.

T adds dispatcher idle control and state-worker wakeups to M. The dispatcher can extend an idle pause only when all hosted groups are waiting for follower replication I/O on that worker. Storage completion can wake it. State workers receive a coalescible signal after publication. M against P and T against M each test two changes together. Neither comparison isolates one option.

All differences use controls measured within this study. P matches the options of the previous report’s full configuration. No prior measurements enter the comparison.

Every case checked the actual JVM arguments, storage mode and all eleven HyperRaft options where applicable. Settings establish configuration only. Activation needs event evidence. A shared publication may include only a previously durable prefix with a valid majority. One local publication on the leader remains limited to two logical batches, 64 entries and 96 KiB.

Each logical batch and RPC remains capped at 32 entries and 48 KiB. Configured extra waiting to fill a batch is zero. Waiting for an in-flight acknowledgement and storage queueing can still occur.

One JVM per case, three replicas, one group, 64 in flight, at most 32 entries per logical batch. A separate cluster warmed up 512 requests. A fresh cluster ran the planned preload followed by 1,024 closed-loop 29-byte transfers with shared immutable history and one log entry per request. Timing covers embedded issue through observation after commit and leader Apply. Stage probes were off and resource observation on.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

Measurement began 2026-12-13 in Singapore. Reported 2026-12-13. Measured HEAD `0fb997212`, report HEAD `0fb997212`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `ea6f624bd3538dcd24a344fd0cde4870b36fbd64f63fdb7734a3920d1126ca7a` matched the checkout at report time. All JVMs used the same set of 60 JARs. Manifests retain individual hashes, arguments and source changes.

| History | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Empty | P | 566.771 | 110.845 | 98.815 | 183.939 | 202.051 | 202.794 | 4.435 | 62.823 |
| Empty | M | 560.191 | 111.577 | 91.623 | 252.669 | 305.418 | 305.529 | 4.734 | 62.504 |
| Empty | T | 568.367 | 109.079 | 110.576 | 168.892 | 211.766 | 212.230 | 5.695 | 61.997 |
| Empty | J | 441.067 | 142.754 | 148.845 | 218.719 | 231.710 | 247.612 | 3.549 | 62.964 |
| 4,096 preloaded | P | 471.555 | 131.029 | 123.611 | 189.660 | 235.621 | 235.657 | 3.816 | 61.787 |
| 4,096 preloaded | M | 516.330 | 120.629 | 115.796 | 177.427 | 232.257 | 232.289 | 2.083 | 62.284 |
| 4,096 preloaded | T | 516.487 | 120.781 | 115.160 | 190.419 | 236.004 | 236.428 | 1.863 | 62.382 |
| 4,096 preloaded | J | 446.680 | 141.260 | 139.993 | 177.115 | 209.330 | 209.648 | 1.518 | 63.098 |

Each history pools two rounds separately. Throughput divides 2,048 by summed driver seconds. The nearest-rank P99.9 is the third slowest raw request. Mean in flight divides the sum of response times by total elapsed time.

| History | Variant / control | Throughput | Mean | P99 | P99.9 | CPU/write |
|---|---:|---:|---:|---:|---:|---:|
| Empty | T / P | +0.28% | -1.59% | +4.81% | +4.65% | +28.40% |
| Empty | T / J | +28.86% | -23.59% | -8.61% | -14.29% | +60.49% |
| Empty | P / J | +28.50% | -22.35% | -12.80% | -18.10% | +24.99% |
| Empty | M / P | -1.16% | +0.66% | +51.16% | +50.66% | +6.73% |
| Empty | M / J | +27.01% | -21.84% | +31.81% | +23.39% | +33.40% |
| Empty | T / M | +1.46% | -2.24% | -30.66% | -30.54% | +20.30% |
| 4,096 preloaded | T / P | +9.53% | -7.82% | +0.16% | +0.33% | -51.17% |
| 4,096 preloaded | T / J | +15.63% | -14.50% | +12.74% | +12.77% | +22.77% |
| 4,096 preloaded | P / J | +5.57% | -7.24% | +12.56% | +12.41% | +151.45% |
| 4,096 preloaded | M / P | +9.50% | -7.94% | -1.43% | -1.43% | -45.42% |
| 4,096 preloaded | M / J | +15.59% | -14.61% | +10.95% | +10.80% | +37.25% |
| 4,096 preloaded | T / M | +0.03% | +0.13% | +1.61% | +1.78% | -10.55% |

CPU per success divides the process CPU delta by the completed count. It includes the driver, three replicas and transport threads in one JVM. Individual thread costs remain unknown. Both histories ran P → J → M → T, then reversed order. Runs shared host CPU and disk. Reversing the order cannot remove time effects on adjacent T cases or other changes in host load.

On empty history, M dropped from 1,018.677 to 386.318 writes/s while T rose from 428.415 to 844.117. All 20 T requests above its pooled P99 came from the first round on empty history and from the second on preloaded history. The pooled figures hide reversals in rank.

Before the runs at 19:44 Singapore time on December 13, this 12-logical-CPU host had a one-minute load average of 366.33. Four two-second samples recorded 16%–36% idle CPU and about 7,440 MB of swap in use. This indicates a busy host. The samples were not aligned to requests and cannot explain any particular request or variant.

### Directional targets for this study

Each target compares pooled T with J from the same build. The table also counts individual rounds that reached it. CPU near parity has no agreed tolerance, so the CPU column above reports the measured gap. These directional goals are distinct from the paired acceptance criteria.

| History | Metric | Target change | T vs J | Pooled hit | Rounds at target |
|---|---:|---:|---:|---:|---:|
| Empty | Throughput | ≥+30% | +28.86% | No | 1/2 |
| Empty | P99 | ≤-25% | -8.61% | No | 1/2 |
| 4,096 preloaded | Throughput | ≥+80% | +15.63% | No | 0/2 |
| 4,096 preloaded | P99 | ≤-50% | +12.74% | No | 0/2 |

### Twelve positions in separate diagnostic runs

Independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

#### Resource boundaries and comparability

| Resource | Steps | Included work and limits |
|---|---:|---:|
| Admission and preparation | [1](#p1), [6](#p6) | Admission markers differ. Compare issue to I/O start. Earlier storage work may overlap admission. |
| Replication and network | [8](#p8), [9](#p9) | First successful reply includes follower storage, queueing and transport. Exclusive network time is unknown. |
| Leader log | [7](#p7), [9](#p9) | Storage operation through durability. Can overlap replication. |
| Commit handoff and persistence | [9](#p9)–[12](#p12) | H may share publication. Separate commit persistence markers are unavailable for J. |
| State worker and Apply | [2](#p2), [12](#p12) | Includes earlier commands and waiting for Apply. Exclusive scheduling delay is unknown. |
| Computation and installation | [3](#p3), [4](#p4) | Wall time for the same transfer. Exclusive application CPU is unknown. |
| Result observation | [5](#p5) | Through adapter observation. No remote client. |

These totals use diagnostic requests only. Probes and timing ran separately. Their stage differences cannot apportion the latency gap in the timed runs.

| ID | Probe case | Leader identity | Probe mean ms | Probe P99 ms |
|---|---:|---:|---:|---:|
| P | 09-diag-before | node-1 | 185.752 | 258.100 |
| M | 11-diag-middle | node-2 | 194.577 | 252.634 |
| T | 12-diag-after | node-1 | 129.394 | 184.082 |
| J | 10-diag-jraft | 127.0.0.1:62002 | 181.145 | 236.195 |

![P / J](write-before.en.svg)

[P / J · Mermaid](write-before.en.mmd)

![M / J](write-middle.en.svg)

[M / J · Mermaid](write-middle.en.mmd)

![T / J](write-after.en.svg)

[T / J · Mermaid](write-after.en.mmd)

| Mean (ms) | P | M | T | J | P − J | M − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 49.668 | 16.517 | 35.098 | 3.794 | +45.874 (+1209.06%) | +12.723 (+335.33%) | +31.304 (+825.05%) |
| [2 · Admission to Apply](#p2) | 133.537 | 176.902 | 92.951 | 176.842 | -43.305 (-24.49%) | +0.060 (+0.03%) | -83.892 (-47.44%) |
| [3 · Computation](#p3) | 0.175 | 0.124 | 0.134 | 0.132 | +0.043 (+32.83%) | -0.008 (-6.04%) | +0.003 (+1.92%) |
| [4 · Install state](#p4) | 0.187 | 0.125 | 0.138 | 0.119 | +0.068 (+56.99%) | +0.005 (+4.35%) | +0.019 (+15.96%) |
| [5 · Result observed](#p5) | 2.185 | 0.909 | 1.073 | 0.257 | +1.927 (+749.03%) | +0.652 (+253.37%) | +0.816 (+317.02%) |
| [6 · Before log I/O](#p6) | 28.472 | 27.136 | 17.020 | 40.409 | -11.937 (-29.54%) | -13.273 (-32.85%) | -23.389 (-57.88%) |
| [7 · Leader log sync](#p7) | 25.068 | 38.552 | 22.946 | 92.993 | -67.924 (-73.04%) | -54.441 (-58.54%) | -70.046 (-75.32%) |
| [8 · First send to first ACK](#p8) | 53.681 | 83.064 | 36.090 | 139.680 | -85.999 (-61.57%) | -56.617 (-40.53%) | -103.590 (-74.16%) |
| [9 · Admission to handoff](#p9) | 84.269 | 112.776 | 55.556 | 167.623 | -83.354 (-49.73%) | -54.848 (-32.72%) | -112.067 (-66.86%) |
| [10 · Handoff to commit I/O](#p10) | 0.290 | 0.140 | 0.420 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 29.794 | 49.255 | 20.689 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 49.267 | 64.126 | 37.394 | 9.219 | +40.049 (+434.43%) | +54.908 (+595.62%) | +28.176 (+305.64%) |

| P99 (ms) | P | M | T | J | P − J | M − J | T − J |
|---|---:|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 112.148 | 35.276 | 86.854 | 11.142 | +101.006 (+906.53%) | +24.134 (+216.60%) | +75.712 (+679.51%) |
| [2 · Admission to Apply](#p2) | 188.309 | 238.768 | 144.349 | 231.230 | -42.921 (-18.56%) | +7.538 (+3.26%) | -86.881 (-37.57%) |
| [3 · Computation](#p3) | 0.762 | 0.343 | 0.544 | 0.334 | +0.428 (+128.07%) | +0.009 (+2.69%) | +0.210 (+62.71%) |
| [4 · Install state](#p4) | 3.103 | 0.376 | 1.575 | 0.438 | +2.665 (+608.38%) | -0.062 (-14.05%) | +1.137 (+259.57%) |
| [5 · Result observed](#p5) | 9.611 | 2.673 | 3.647 | 0.648 | +8.963 (+1382.18%) | +2.024 (+312.16%) | +2.998 (+462.37%) |
| [6 · Before log I/O](#p6) | 67.590 | 47.000 | 46.553 | 74.009 | -6.420 (-8.67%) | -27.009 (-36.49%) | -27.456 (-37.10%) |
| [7 · Leader log sync](#p7) | 31.164 | 71.759 | 31.305 | 98.773 | -67.609 (-68.45%) | -27.014 (-27.35%) | -67.468 (-68.31%) |
| [8 · First send to first ACK](#p8) | 58.453 | 113.878 | 47.707 | 150.908 | -92.454 (-61.27%) | -37.029 (-24.54%) | -103.201 (-68.39%) |
| [9 · Admission to handoff](#p9) | 123.179 | 145.217 | 81.236 | 217.459 | -94.280 (-43.36%) | -72.242 (-33.22%) | -136.223 (-62.64%) |
| [10 · Handoff to commit I/O](#p10) | 0.460 | 0.322 | 1.293 | N/A | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 35.443 | 73.547 | 30.779 | N/A | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 70.251 | 101.444 | 63.113 | 20.009 | +50.242 (+251.10%) | +81.435 (+407.00%) | +43.104 (+215.42%) |

#### Did the two waits get shorter?

Each cell reports **mean / P99 in ms**. We join application events by request ID and storage events by log index. The analysis subtracts timestamps for each request before sorting. Issue to start of log I/O matches [1](#p1) + [6](#p6) per request. Durable commit to business computation matches [12](#p12) − [10](#p10) − [11](#p11) per request. J has no corresponding standalone durable-commit marker.

| Interval | P | M | T | J |
|---|---:|---:|---:|---:|
| Issue → start of log I/O | 78.140 / 134.728 | 43.654 / 70.997 | 52.118 / 99.117 | 44.203 / 74.291 |
| Included · reservation → submission | 28.029 / 67.178 | 26.765 / 46.659 | 16.565 / 46.107 | N/A |
| Included · submission → I/O | 0.443 / 0.584 | 0.371 / 0.524 | 0.455 / 1.113 | N/A |
| Durable commit → computation | 19.184 / 35.460 | 14.731 / 31.748 | 16.286 / 37.989 | N/A |
| Included · durability → notification | 0.444 / 0.695 | 0.435 / 0.704 | 0.570 / 0.735 | N/A |
| Included · notification → computation | 18.740 / 35.082 | 14.296 / 31.335 | 15.716 / 37.505 | N/A |
| Issue → computation | 183.205 / 256.448 | 193.419 / 251.744 | 128.048 / 183.208 | 180.636 / 235.800 |

Issue to I/O includes queueing and preparation. J marks entry into local log storage. H marks append entry on the storage worker. Both precede device sync. H records COMMITTED immediately before requesting Apply. The remaining interval includes earlier commands in the same batch, log reads and state-machine entry. Wakeup time alone is unknown. A running worker can see new durable progress before the notification marker. Intervals with incomplete or reversed markers are UNKNOWN.

From issue to local log I/O, T beat P on mean and P99 but trailed M and J. From durable commit to computation, T cut the mean by 2.898 ms against P while P99 rose from 35.460 to 37.989 ms. M had a lower mean and P99 than T in both intervals. T still averaged 15.716 ms from notification to business execution. These traces cannot separate scheduling delay, queueing and prior work.

Although M began local log I/O earliest on average, computation began at 193.419 ms versus 183.205 ms for P. M waited longer than P both from admission to commit handoff and from handoff to computation. Earlier admission alone cannot guarantee an earlier receipt.

Absolute timestamps were cross-checked against stage records. The [offline verifier](evidence/check-intervals.py.txt) recomputes the two target intervals from individual requests.

#### Replication and local log overlap

The next table uses per-request means in milliseconds. The two markers are local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission to first send mean ms | First send to ACK mean ms | Leader log ∩ replication ms |
|---|---:|---:|---:|
| P | 29.346 | 53.681 | 24.194 |
| M | 27.871 | 83.064 | 37.818 |
| T | 17.659 | 36.090 | 22.308 |
| J | 27.670 | 139.680 | 81.329 |

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| P | 22.512 | 24.194 | 1.242 | 1.242 | 0.038 |
| M | 1.321 | 37.818 | 1.842 | 1.842 | 0.128 |
| T | 18.445 | 22.308 | 1.807 | 1.807 | 0.117 |
| J | N/A | 81.329 | 0.273 | 0.273 | N/A |

| ID | Reservation sizes | During commit | Early sends | Standalone | Shared | Unknown | Pre / post / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 1 / 32 / 32 / 32 / 31 | 1 | 0 | 3 | 2 | 0 | 2 / 0 / 0 |
| M | 32 / 32 / 32 / 32 | 0 | 0 | 1 | 3 | 0 | 3 / 0 / 0 |
| T | 1 / 32 / 32 / 16 / 32 / 15 | 0 | 0 | 2 | 4 | 0 | 4 / 0 / 0 |

An early send precedes storage submission for its own batch. The dispatcher hands off a standalone commit. For a shared commit the worker samples a qualified older prefix before the data force. This cannot commit the new batch itself. Matching uses storage thread and timing boundaries. Ambiguous matches are unknown.

| ID | Reservations | Peak reserved before submission | Reserved during prior append | Shared / all commit advances |
|---|---:|---:|---:|---:|
| P | 5 | 1 | 1 | 2 / 5 |
| M | 4 | 1 | 1 | 3 / 4 |
| T | 6 | 1 | 2 | 4 / 6 |

The peak includes the new reservation and any older reservations still awaiting submission. It can include an adjacent batch bound in the same publication. Peak count alone cannot distinguish deeper lookahead from ordinary pairing. The prior-append count requires a reservation marker within the I/O interval of an older range.

All three H variants peaked at one reservation and recorded zero early sends. Two full batches of 32 can consume all 64 outstanding slots. The profiles never captured two reservations simultaneously awaiting storage submission. T shared 4 of 6 commit advances, P shared 2 of 5 and M shared 3 of 4. This sample cannot establish a throughput benefit from deeper reservations. [Separate correctness tests](../../../engineering/Write-Lookahead-2026-12-13.md#correctness-checks) cover two reservations and receipt validation with 128 outstanding requests.

### Logical batches, force calls and replication ranges

| ID | Leader | Logical batches | Data forces | Paired forces | Max entries/force | Coverage |
|---|---:|---:|---:|---:|---:|---:|
| P | node-1 | 5 | 5 | 0 | 32 | COMPLETE |
| M | node-2 | 4 | 4 | 0 | 32 | COMPLETE |
| T | node-1 | 6 | 6 | 0 | 32 | COMPLETE |

| ID | SENT count | Max entries | Max bytes | TRACK count | Max entries | Max bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|
| P | 10 | 32 | 928 | 10 | 32 | 928 | Yes |
| M | 8 | 32 | 928 | 8 | 32 | 928 | Yes |
| T | 12 | 32 | 928 | 12 | 32 | 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

The diagnostic did not identify two batches sharing a force.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

S1 through S5 link to the pinned JRaft source review. That review predates the current HyperRaft [leader scheduling](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java), [commit path](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) and [state worker](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java). Each step ends with mean and P99 changes for M against P and T against M in this study’s independent diagnostic cases. Positive changes indicate longer intervals.

<a id="p1"></a>

**1 · Admission**  H waits for a contiguous index reservation and binding. J marks log-manager entry before index assignment and can accept work while earlier I/O is pending if capacity remains. H must preserve prefix, control priority and credit limits. Isolate reservation depth and require a shorter issue-to-I/O interval with safe failure cleanup. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

Mean / P99  M/P -66.74% / -68.55% · T/M +112.49% / +146.21%

<a id="p2"></a>

**2 · Admission to Apply**  Computation needs local durability, a voting majority and the state worker. Admission and handoff markers differ across engines. Compare this interval with issue through computation start and require ordered execution only after commitment. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  M/P +32.47% / +26.80% · T/M -47.46% / -39.54%

<a id="p3"></a>

**3 · Computation**  Both execute the same transfer logic. Computation was unchanged and the cause of variation is unknown. Vary temporary allocations alone and check computation P99 and exact receipts. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  M/P -29.26% / -54.97% · T/M +8.47% / +58.45%

<a id="p4"></a>

**4 · Install state**  Both install immutable state with receipts and an outbox. Empty-history probes cannot reveal the cost of large histories. Preserve atomic visibility and vary the history layout alone, then test installation and replay after the same preload. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  M/P -33.53% / -87.87% · T/M +11.12% / +318.36%

<a id="p5"></a>

**5 · Result observed**  H polls commit, Apply and receipts. J completes from a state-machine callback. Both need driver observation. At the same success boundary, test bounded notification alone for lower CPU and delivery tails while checking missed signals and stop. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

Mean / P99  M/P -58.38% / -72.19% · T/M +18.01% / +36.45%

<a id="p6"></a>

**6 · Before log I/O**  H waits from reservation until a storage worker starts. The prior operation can still own the log. J can combine several tasks on the disk consumer. Compare reservation to submission with submission to I/O and prioritize the longer interval while preserving one writer and backpressure. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  M/P -4.69% / -30.46% · T/M -37.28% / -0.95%

<a id="p7"></a>

**7 · Leader log sync**  H V2 writes publication bounds and records together. Two logical batches may share one force. J uses synchronous RocksDB batches. The same request cap allows different physical batch sizes. Check force counts, elapsed times, range coverage and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  M/P +53.79% / +130.26% · T/M -40.48% / -56.38%

<a id="p8"></a>

**8 · First send to first ACK**  The first successful reply includes sending, transport, follower persistence and return dispatch. H uses Aeron and J uses Bolt. A reply alone cannot prove quorum. Hold window and transport fixed to test follower idle policy for CPU savings without later processing or premature acknowledgement. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  M/P +54.74% / +94.82% · T/M -56.55% / -58.11%

<a id="p9"></a>

**9 · Admission to handoff**  H checks effective quorum in the current term under the local durable bound. A shared commit marks the handoff on the worker. J advances via BallotBox. Check step 2 to determine whether overlapping offers with local I/O shortened the wait for business work. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  M/P +33.83% / +17.89% · T/M -50.74% / -44.06%

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone H commits need a storage task. Shared commits reuse an active task. J lacks an equivalent standalone task. Hold the sharing fraction fixed when comparing worker queues, group fairness and drain on close. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  M/P -51.58% / -30.10% · T/M +199.04% / +301.77%

<a id="p11"></a>

**11 · Commit durability**  H persists committed progress before business execution. Sharing can avoid a separate force while still incurring the shared write. J has no independent commit-index force per normal advance, though it persists logs and term data. Isolate commit sharing and check standalone forces, computation start and replay bounds. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  M/P +65.32% / +107.51% · T/M -58.00% / -58.15%

<a id="p12"></a>

**12 · Handoff to Apply**  H uses a shared state worker after publication. J can coalesce commit notifications in FSMCaller. Persistence already falls inside the H interval. Hold commit policy fixed and isolate wakeups. Check durability to computation, missed signals and execution order. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  M/P +30.16% / +44.40% · T/M -41.69% / -37.79%

## Trial ledger and acceptance

### Leader and follower force counts

Each cell gives node, data forces / standalone commit forces / directory forces. The leader alone recorded all 1,024 appends and was checked against two sampled roles. Followers are sorted by node name. Counts are per-node deltas across the timed interval. Followers may still be catching up at the ending scrape. Final history is checked separately. Operations on different replicas can overlap and cannot be added to estimate latency.

| History | Case | Leader | Follower 1 | Follower 2 |
|---|---:|---:|---:|---:|
| Empty | 01-before | node-3 · 33 / 11 / 0 | node-1 · 33 / 2 / 0 | node-2 · 33 / 2 / 0 |
| Empty | 03-middle | node-2 · 37 / 4 / 0 | node-1 · 37 / 3 / 0 | node-3 · 37 / 3 / 0 |
| Empty | 04-after | node-1 · 34 / 5 / 0 | node-2 · 34 / 8 / 0 | node-3 · 34 / 6 / 0 |
| Empty | 05-after | node-1 · 33 / 7 / 0 | node-2 · 33 / 3 / 0 | node-3 · 33 / 3 / 0 |
| Empty | 06-middle | node-1 · 40 / 2 / 0 | node-2 · 40 / 5 / 0 | node-3 · 40 / 5 / 0 |
| Empty | 08-before | node-2 · 33 / 10 / 0 | node-1 · 33 / 1 / 0 | node-3 · 33 / 2 / 0 |
| 4,096 preloaded | 01-before | node-1 · 33 / 9 / 0 | node-2 · 33 / 3 / 0 | node-3 · 33 / 4 / 0 |
| 4,096 preloaded | 03-middle | node-1 · 34 / 7 / 0 | node-2 · 35 / 2 / 0 | node-3 · 35 / 2 / 0 |
| 4,096 preloaded | 04-after | node-1 · 33 / 5 / 0 | node-2 · 33 / 3 / 0 | node-3 · 33 / 3 / 0 |
| 4,096 preloaded | 05-after | node-2 · 33 / 3 / 0 | node-1 · 33 / 4 / 0 | node-3 · 33 / 5 / 0 |
| 4,096 preloaded | 06-middle | node-2 · 31 / 9 / 0 | node-1 · 32 / 1 / 0 | node-3 · 32 / 2 / 0 |
| 4,096 preloaded | 08-before | node-3 · 33 / 6 / 0 | node-1 · 33 / 7 / 0 | node-2 · 33 / 6 / 0 |

These are V2 standalone commit forces (`METADATA`). Each cell shows the first round plus the second round and the total. An older commit published with an append counts only once as a data force (`DATA`).

| History | ID | Leader standalone commit forces | Both followers combined |
|---|---:|---:|---:|
| Empty | P | 11 + 10 = 21 | 4 + 3 = 7 |
| Empty | M | 4 + 2 = 6 | 6 + 10 = 16 |
| Empty | T | 5 + 7 = 12 | 14 + 6 = 20 |
| 4,096 preloaded | P | 9 + 6 = 15 | 7 + 13 = 20 |
| 4,096 preloaded | M | 7 + 9 = 16 | 4 + 3 = 7 |
| 4,096 preloaded | T | 5 + 3 = 8 | 6 + 9 = 15 |

On empty history, T reduced standalone leader commit forces from 21 in P to 12, while the two followers combined went from 7 to 20. With preload, leader counts fell from 15 to 8 and follower counts from 20 to 15. Commit frequency and batch sizes also affect these counters. Counts alone cannot recover the sharing rate or latency saved.

### Empty

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 412.448 | 151.980 | 202.105 | 202.796 | 4.836 | 1024 |
| 02-jraft | 1 | J | 473.177 | 133.518 | 231.519 | 231.710 | 3.273 | 1024 |
| 03-middle | 1 | M | 1018.677 | 60.338 | 130.113 | 182.945 | 3.265 | 1024 |
| 04-after | 1 | T | 428.415 | 145.132 | 212.020 | 212.232 | 6.053 | 1024 |
| 05-after | 2 | T | 844.117 | 73.026 | 167.936 | 168.596 | 5.337 | 1024 |
| 06-middle | 2 | M | 386.318 | 162.815 | 305.476 | 305.529 | 6.203 | 1024 |
| 07-jraft | 2 | J | 413.037 | 151.990 | 247.448 | 247.621 | 3.824 | 1024 |
| 08-before | 2 | P | 905.621 | 69.709 | 146.416 | 146.724 | 4.034 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +3.87% | -4.51% | +4.91% | +4.65% |
| 1 | T / J | -9.46% | +8.70% | -8.42% | -8.41% |
| 1 | P / J | -12.83% | +13.83% | -12.70% | -12.48% |
| 1 | M / P | +146.98% | -60.30% | -35.62% | -9.79% |
| 1 | M / J | +115.28% | -54.81% | -43.80% | -21.05% |
| 1 | T / M | -57.94% | +140.53% | +62.95% | +16.01% |
| 2 | T / P | -6.79% | +4.76% | +14.70% | +14.91% |
| 2 | T / J | +104.37% | -51.95% | -32.13% | -31.91% |
| 2 | P / J | +119.26% | -54.14% | -40.83% | -40.75% |
| 2 | M / P | -57.34% | +133.57% | +108.63% | +108.23% |
| 2 | M / J | -6.47% | +7.12% | +23.45% | +23.39% |
| 2 | T / M | +118.50% | -55.15% | -45.02% | -44.82% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 33 / 30.534 | 11 / 35.759 | 0 / N/A |
| 03-middle | node-2 | 37 / 13.171 | 4 / 10.345 | 0 / N/A |
| 04-after | node-1 | 34 / 31.493 | 5 / 49.829 | 0 / N/A |
| 05-after | node-1 | 33 / 14.560 | 7 / 21.543 | 0 / N/A |
| 06-middle | node-1 | 40 / 32.567 | 2 / 37.749 | 0 / N/A |
| 08-before | node-2 | 33 / 13.548 | 10 / 9.794 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 3.904 | 0.136 | 66 / 22.041 | 21 / 23.395 | 0 / N/A |
| M | 15.065 | 0.128 | 77 / 23.247 | 6 / 19.479 | 0 / N/A |
| T | 3.368 | 0.240 | 67 / 23.153 | 12 / 33.329 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**M / P**  Pooled throughput changed by -1.16%, mean by +0.66% and P99 by +51.16%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / M**  Pooled throughput changed by +1.46%, mean by -2.24% and P99 by -30.66%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by +0.28%, mean by -1.59% and P99 by +4.81%. In 0/2 rounds throughput rose without a worse mean or P99.

### 4,096 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | P | 465.960 | 130.808 | 189.656 | 197.690 | 4.420 | 5120 |
| 02-jraft | 1 | J | 448.076 | 140.412 | 209.406 | 209.660 | 2.065 | 5120 |
| 03-middle | 1 | M | 475.585 | 129.232 | 232.273 | 232.291 | 2.425 | 5120 |
| 04-after | 1 | T | 550.122 | 113.347 | 190.410 | 190.429 | 1.744 | 5120 |
| 05-after | 2 | T | 486.729 | 128.215 | 236.081 | 236.429 | 1.982 | 5120 |
| 06-middle | 2 | M | 564.711 | 112.025 | 159.338 | 159.343 | 1.741 | 5120 |
| 07-jraft | 2 | J | 445.293 | 142.108 | 186.408 | 204.987 | 0.971 | 5120 |
| 08-before | 2 | P | 477.286 | 131.250 | 235.642 | 235.659 | 3.212 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | T / P | +18.06% | -13.35% | +0.40% | -3.67% |
| 1 | T / J | +22.77% | -19.28% | -9.07% | -9.17% |
| 1 | P / J | +3.99% | -6.84% | -9.43% | -5.71% |
| 1 | M / P | +2.07% | -1.20% | +22.47% | +17.50% |
| 1 | M / J | +6.14% | -7.96% | +10.92% | +10.79% |
| 1 | T / M | +15.67% | -12.29% | -18.02% | -18.02% |
| 2 | T / P | +1.98% | -2.31% | +0.19% | +0.33% |
| 2 | T / J | +9.31% | -9.78% | +26.65% | +15.34% |
| 2 | P / J | +7.18% | -7.64% | +26.41% | +14.96% |
| 2 | M / P | +18.32% | -14.65% | -32.38% | -32.38% |
| 2 | M / J | +26.82% | -21.17% | -14.52% | -22.27% |
| 2 | T / M | -13.81% | +14.45% | +48.16% | +48.38% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 33 / 25.975 | 9 / 33.264 | 0 / N/A |
| 03-middle | node-1 | 34 / 34.144 | 7 / 31.023 | 0 / N/A |
| 04-after | node-1 | 33 / 28.579 | 5 / 37.618 | 0 / N/A |
| 05-after | node-2 | 33 / 30.028 | 3 / 43.635 | 0 / N/A |
| 06-middle | node-2 | 31 / 29.808 | 9 / 33.732 | 0 / N/A |
| 08-before | node-3 | 33 / 26.452 | 6 / 33.299 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| P | 2.026 | 0.081 | 66 / 26.214 | 15 / 33.278 | 0 / N/A |
| M | 4.119 | 0.071 | 65 / 32.076 | 16 / 32.547 | 0 / N/A |
| T | 1.868 | 0.041 | 66 / 29.304 | 8 / 39.874 | 0 / N/A |

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**M / P**  Pooled throughput changed by +9.50%, mean by -7.94% and P99 by -1.43%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / M**  Pooled throughput changed by +0.03%, mean by +0.13% and P99 by +1.61%. In 1/2 rounds throughput rose without a worse mean or P99.

**T / P**  Pooled throughput changed by +9.53%, mean by -7.82% and P99 by +0.16%. In 0/2 rounds throughput rose without a worse mean or P99.

**Decision**  Leave defaults unchanged and retain the seven-option P configuration as a control. CPU per write for T rose 28.40% against P on empty history and fell 51.17% with preload. T missed all four pooled targets against J. The targets were 30% more throughput and 25% less P99 on empty history, and 80% more throughput and 50% less P99 with preload. P99 for T trailed P on both histories. Higher pooled throughput is insufficient evidence of a stable benefit from these four changes.

Next, isolate each of the two differences between M and P and each of the two between T and M on a quiet dedicated host. Test wider concurrency separately and record concurrent pending reservations, actual commit sharing, worker wakeups and CPU per write. These individual comparisons, wider-window timings and sustained multi-host runs are **NOT RUN**.

Checkpoint tails, high group-count memory cost, device power loss and true cross-host networking remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-adaptive-ack/final-report.en.md)

**Empty · PASS**　2026-12-13T19:44:46+08:00 · 291.94 s · `ea6f624bd353`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 8,192 writes plus 512 separate diagnostic traces.

**4,096 preloaded · PASS**　2026-12-13T19:49:49+08:00 · 232.26 s · `ea6f624bd353`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

All 8,192 timed writes passed. Each case verified 4,096 preloaded transfers before timing 1,024 more and checking all 5,120 records. Preloaded diagnostics were not run.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-13-write-lookahead/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/check-intervals.py.txt"
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from ea6f624bd3538dcd24a344fd0cde4870b36fbd64f63fdb7734a3920d1126ca7a --history 0 --diagnostics all --features reserve,commit,idle,apply
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from ea6f624bd3538dcd24a344fd0cde4870b36fbd64f63fdb7734a3920d1126ca7a --history 4096 --diagnostics none --features reserve,commit,idle,apply --against "$OUT/empty"
```
