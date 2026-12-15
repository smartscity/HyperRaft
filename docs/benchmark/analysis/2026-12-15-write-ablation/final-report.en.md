# Isolating committed reads, replication encoding and paired acknowledgements · 2026-12-15

[中文](final-report.zh-CN.md) · [Committed reads](../../../engineering/Apply-Read-2026-12-14.md) · [Replication encoding](../../../engineering/Peer-Fanout-2026-12-14.md) · [Paired ACKs](../../../engineering/Paired-Acks-2026-12-14.md)

## Results at a glance

**Keep all three additions off by default. Prioritize a repeat of replication encoding reuse C in isolation.** With 64 outstanding, C had higher throughput, lower P99 and fewer allocated bytes per write than control B for both histories. Against JRaft, C delivered 28.32% more throughput but 21.93% higher P99 with fresh accounts. After preload, C had 2.44% lower P99 but 10.88% less throughput. The combined T led JRaft on throughput, mean and P99 together in two of eight pairs and led B in four. A sustained lead remains unproven.

**B** keeps the prior settings on this build. **A** adds only batched reads of committed entries, **C** only encoding reuse for identical replication bodies across peers and **W** only a larger reply budget after a paired write. **T** enables all three. **J** is SOFA JRaft 1.4.1. Cases ran sequentially on one shared host, in reverse order on the second pass. Two rounds per workload cannot establish sustained superiority.

**Matched timing**  One Group, three replicas, one JVM. Each case warmed up 512 transfers on a separate cluster. A fresh measured cluster started empty or preloaded and verified 4,096 transfers. The closed-loop driver issued 1,024 transfers of 29 bytes and measured issue to a committed, applied and observed result, including drain. Resource counters were on and stage probes off. Neither side used a remote client.

**Coverage**  All 40,960 timed writes passed with zero driver drops. Each case checked commit advancement, full history, agreement and calculation placement. The 3,840 diagnostic writes are excluded from timing rankings. The full 18 cases, multi-host, sustained and remote writes remain **NOT RUN**.

Measurement began 2026-12-15 in Singapore. Reported 2026-12-15. Measured HEAD `b111a0ca7`, report HEAD `b111a0ca7`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6` matched the checkout at report time. Each JVM used the same JAR set. Manifests retain individual hashes, arguments and source changes.

| Limit and history | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 fresh | B | 355.680 | 174.150 | 174.365 | 270.502 | 286.527 | 305.031 | 4.541 | 20263.738 | 61.942 |
| 64 fresh | A | 392.290 | 158.876 | 153.245 | 270.933 | 297.016 | 297.452 | 4.360 | 19984.613 | 62.326 |
| 64 fresh | C | 618.257 | 102.124 | 76.174 | 202.574 | 255.714 | 275.321 | 3.083 | 18131.660 | 63.139 |
| 64 fresh | W | 351.112 | 174.001 | 168.575 | 257.957 | 296.908 | 312.456 | 4.618 | 20346.652 | 61.094 |
| 64 fresh | T | 338.905 | 183.167 | 166.049 | 303.713 | 333.339 | 350.249 | 4.428 | 20528.059 | 62.076 |
| 64 fresh | J | 481.815 | 129.312 | 129.975 | 189.439 | 209.727 | 228.961 | 2.745 | 16583.297 | 62.304 |
| 64 preloaded | B | 434.107 | 144.661 | 145.067 | 207.219 | 237.972 | 238.006 | 1.989 | 18444.910 | 62.798 |
| 64 preloaded | A | 379.415 | 166.072 | 167.469 | 264.615 | 303.214 | 307.731 | 2.825 | 18877.512 | 63.010 |
| 64 preloaded | C | 548.386 | 114.070 | 112.887 | 181.959 | 201.919 | 201.961 | 2.004 | 17581.172 | 62.554 |
| 64 preloaded | W | 391.085 | 161.321 | 141.822 | 302.991 | 528.687 | 528.851 | 2.153 | 18809.902 | 63.090 |
| 64 preloaded | T | 637.794 | 98.754 | 70.478 | 221.411 | 241.018 | 241.102 | 1.545 | 17296.785 | 62.985 |
| 64 preloaded | J | 615.331 | 103.086 | 73.249 | 187.612 | 206.975 | 207.169 | 0.927 | 15481.520 | 63.432 |
| 128 fresh | B | 521.138 | 235.883 | 223.196 | 379.339 | 437.217 | 437.506 | 4.366 | 18132.695 | 122.928 |
| 128 fresh | W | 428.105 | 283.382 | 295.033 | 334.853 | 374.433 | 374.637 | 4.392 | 18786.082 | 121.317 |
| 128 fresh | T | 436.593 | 279.931 | 268.372 | 432.490 | 502.409 | 502.610 | 5.304 | 18779.102 | 122.216 |
| 128 fresh | J | 529.881 | 229.314 | 242.178 | 281.377 | 300.020 | 300.128 | 2.341 | 16243.762 | 121.509 |
| 256 fresh | B | 431.603 | 522.633 | 568.881 | 660.785 | 693.306 | 695.658 | 5.462 | 17871.402 | 225.570 |
| 256 fresh | W | 530.231 | 443.681 | 364.386 | 795.130 | 844.343 | 844.575 | 6.126 | 17532.957 | 235.254 |
| 256 fresh | T | 484.649 | 474.082 | 353.287 | 841.937 | 856.715 | 856.738 | 5.395 | 17918.645 | 229.764 |
| 256 fresh | J | 543.787 | 426.182 | 441.555 | 606.816 | 632.173 | 632.697 | 3.515 | 16271.480 | 231.752 |

Each workload pools two rounds separately. Throughput divides 2,048 by summed driver seconds. Nearest-rank P99.9 is the third slowest raw request. Mean in flight is the sum of request durations divided by total driver time. CPU time and allocation deltas include the driver, transport and all three replicas. They cannot isolate encoder cost.

### Resource positions in independent probes

At 64 outstanding, independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

| ID | Probe mean | Probe P99 | [1](#p1) Admit | [6](#p6) Before I/O | [8](#p8) Replicate | [7](#p7) Log | [9](#p9) Handoff | [10](#p10) Queue | [11](#p11) Commit I/O | [12](#p12) Apply | [3](#p3) Compute | [4](#p4) Install | [5](#p5) Observe |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| B | 152.408 | 214.465 | 24.433 | 26.963 | 54.888 | 35.320 | 82.313 | 0.115 | 34.919 | 44.705 | 0.131 | 0.155 | 0.672 |
| A | 264.782 | 368.290 | 47.912 | 51.267 | 79.807 | 67.632 | 127.346 | 0.570 | 81.848 | 88.875 | 0.068 | 0.054 | 0.528 |
| C | 277.178 | 417.833 | 70.889 | 49.961 | 83.302 | 81.365 | 134.116 | 0.228 | 64.433 | 71.647 | 0.064 | 0.064 | 0.398 |
| W | 209.967 | 307.028 | 50.436 | 16.153 | 62.152 | 59.819 | 81.407 | 0.053 | 72.026 | 77.551 | 0.070 | 0.065 | 0.437 |
| T | 273.502 | 373.117 | 71.317 | 49.520 | 69.182 | 73.764 | 127.358 | 0.054 | 70.741 | 74.452 | 0.043 | 0.047 | 0.285 |
| J | 176.090 | 207.363 | 1.821 | 50.180 | 152.302 | 92.967 | 169.512 | N/A | N/A | 4.545 | 0.062 | 0.054 | 0.095 |

| Resource | Steps | Included work and limits |
|---|---:|---:|
| Admission and preparation | [1](#p1), [6](#p6) | Admission markers differ. Compare issue to I/O start. Earlier storage work may overlap admission. |
| Replication and network | [8](#p8), [9](#p9) | First successful reply includes follower storage, queueing and transport. Exclusive network time is unknown. |
| Leader log | [7](#p7), [9](#p9) | Storage operation through durability. Can overlap replication. |
| Commit handoff and persistence | [9](#p9)–[12](#p12) | H may share publication. Separate commit persistence markers are unavailable for J. |
| State worker and Apply | [2](#p2), [12](#p12) | Includes earlier commands and waiting for Apply. Exclusive scheduling delay is unknown. |
| Computation and installation | [3](#p3), [4](#p4) | Wall time for the same transfer. Exclusive application CPU is unknown. |
| Result observation | [5](#p5) | Through adapter observation. No remote client. |

### Gaps against the matched controls

| Workload | Variant / control | Throughput | Mean | P99 | P99.9 | CPU/write | Allocation/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 fresh | B / J | -26.18% | +34.67% | +36.62% | +33.22% | +65.41% | +22.19% |
| 64 fresh | A / B | +10.29% | -8.77% | +3.66% | -2.48% | -3.99% | -1.38% |
| 64 fresh | A / J | -18.58% | +22.86% | +41.62% | +29.91% | +58.80% | +20.51% |
| 64 fresh | C / B | +73.82% | -41.36% | -10.75% | -9.74% | -32.11% | -10.52% |
| 64 fresh | C / J | +28.32% | -21.02% | +21.93% | +20.25% | +12.30% | +9.34% |
| 64 fresh | W / B | -1.28% | -0.09% | +3.62% | +2.43% | +1.70% | +0.41% |
| 64 fresh | W / J | -27.13% | +34.56% | +41.57% | +36.47% | +68.22% | +22.69% |
| 64 fresh | T / B | -4.72% | +5.18% | +16.34% | +14.82% | -2.49% | +1.30% |
| 64 fresh | T / J | -29.66% | +41.65% | +58.94% | +52.97% | +61.29% | +23.79% |
| 64 preloaded | B / J | -29.45% | +40.33% | +14.98% | +14.88% | +114.55% | +19.14% |
| 64 preloaded | A / B | -12.60% | +14.80% | +27.42% | +29.30% | +42.06% | +2.35% |
| 64 preloaded | A / J | -38.34% | +61.10% | +46.50% | +48.54% | +204.80% | +21.94% |
| 64 preloaded | C / B | +26.32% | -21.15% | -15.15% | -15.14% | +0.76% | -4.68% |
| 64 preloaded | C / J | -10.88% | +10.66% | -2.44% | -2.51% | +116.19% | +13.56% |
| 64 preloaded | W / B | -9.91% | +11.52% | +122.16% | +122.20% | +8.28% | +1.98% |
| 64 preloaded | W / J | -36.44% | +56.49% | +155.43% | +155.27% | +132.31% | +21.50% |
| 64 preloaded | T / B | +46.92% | -31.73% | +1.28% | +1.30% | -22.31% | -6.22% |
| 64 preloaded | T / J | +3.65% | -4.20% | +16.45% | +16.38% | +66.69% | +11.73% |
| 128 fresh | B / J | -1.65% | +2.86% | +45.73% | +45.77% | +86.48% | +11.63% |
| 128 fresh | W / B | -17.85% | +20.14% | -14.36% | -14.37% | +0.60% | +3.60% |
| 128 fresh | W / J | -19.21% | +23.58% | +24.80% | +24.83% | +87.60% | +15.65% |
| 128 fresh | T / B | -16.22% | +18.67% | +14.91% | +14.88% | +21.49% | +3.56% |
| 128 fresh | T / J | -17.61% | +22.07% | +67.46% | +67.47% | +126.55% | +15.61% |
| 256 fresh | B / J | -20.63% | +22.63% | +9.67% | +9.95% | +55.39% | +9.83% |
| 256 fresh | W / B | +22.85% | -15.11% | +21.79% | +21.41% | +12.17% | -1.89% |
| 256 fresh | W / J | -2.49% | +4.11% | +33.56% | +33.49% | +74.30% | +7.75% |
| 256 fresh | T / B | +12.29% | -9.29% | +23.57% | +23.15% | -1.23% | +0.26% |
| 256 fresh | T / J | -10.88% | +11.24% | +35.52% | +35.41% | +53.49% | +10.12% |

The table counts the two 64-outstanding workloads separately from the two wider workloads. A three-way win requires strictly better throughput, mean and P99 together. Stretch requires at most half the mean and no worse P99. The individual A and C variants ran only at 64 outstanding. [Acceptance](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

| Limit | Variant / control | Higher rate | Lower mean | Lower P99 | Lower P99.9 | Three-way | Stretch |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B / J | 1/4 | 1/4 | 1/4 | 1/4 | 1/4 | 0/4 |
| 64 | A / B | 3/4 | 3/4 | 3/4 | 2/4 | 3/4 | 0/4 |
| 64 | A / J | 1/4 | 1/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 64 | C / B | 3/4 | 3/4 | 3/4 | 3/4 | 3/4 | 2/4 |
| 64 | C / J | 3/4 | 3/4 | 1/4 | 1/4 | 1/4 | 0/4 |
| 64 | W / B | 2/4 | 2/4 | 2/4 | 2/4 | 1/4 | 0/4 |
| 64 | W / J | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 64 | T / B | 3/4 | 3/4 | 2/4 | 2/4 | 2/4 | 1/4 |
| 64 | T / J | 1/4 | 1/4 | 1/4 | 1/4 | 1/4 | 1/4 |
| 128 + 256 | B / J | 1/4 | 1/4 | 1/4 | 1/4 | 0/4 | 0/4 |
| 128 + 256 | W / B | 2/4 | 2/4 | 3/4 | 3/4 | 1/4 | 0/4 |
| 128 + 256 | W / J | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 128 + 256 | T / B | 2/4 | 2/4 | 2/4 | 2/4 | 2/4 | 0/4 |
| 128 + 256 | T / J | 1/4 | 1/4 | 1/4 | 1/4 | 1/4 | 0/4 |

**Host and variability.** Operator observations immediately before measurement at 00:44 Singapore time on December 15 showed 31%, 54% and 53% CPU idle over three two-second samples, about 11,053 MB of swap in use and a one-minute load near 16. One-minute load reached roughly 74 near the end of the 256-outstanding trial. Those observations do not align to individual requests. With preload, T moved from 422 to 1,301 writes/s while J moved from 1,126 to 423. With this order and shared host, the observed gaps cannot be assigned entirely to switch changes or to a particular GC pause.

### Settings and targets

The additions default off. A can reuse a complete in-memory hit for a committed range. C reuses an encoding only for equal bodies within one send turn. IDs and replies stay independent. W raises the head-success budget from two to four on completion of a paired append without waiting or bypassing control work.

B enables the prior eleven experimental settings on this binary, including the V2 journal. Default V1 was not measured. Each experimental property uses the `-Dhyperraft.experimental.` prefix and the value `true`. J uses none of these settings.

| ID | Enabled options |
|---|---:|
| B | `journalV2` · `orderedWrites` · `writePipeline` · `adaptiveAck` · `efficientDispatch` · `followerCoalescing` · `batchPolicy` · `multiReserve` · `commitSharing` · `replicaIdle` · `applyWakeup` |
| A | B + `applyBatchRead` |
| C | B + `peerFanout` |
| W | B + `pairedAcks` |
| T | B + `applyBatchRead` · `peerFanout` · `pairedAcks` |

All variants use the same build and a 256-write admission bound. Above 128 in flight, the driver polls again before a refill that could exceed 256 pending writes. Both engines use that rule. The study cannot isolate the effect of this shared change. Each case verifies JVM arguments, storage mode and all 14 HyperRaft switches where applicable. At 64 in flight the order is B → J → A → C → W → T and the reverse. Wider runs use B → J → W → T and the reverse.

A remains within the committed prefix and falls back to individual reads on a miss. C keeps independent peer requests. W can save a dispatch turn only if a paired append completes with eligible replies at the head. Single-option comparisons measure the whole path relative to B. They do not measure exclusive operation costs.

One local publication can include two logical batches, up to 64 entries and 96 KiB. A Group retains one writer. Every HyperRaft arm requires local durability, effective quorum and business application before success.

Each logical batch and RPC remains capped at 32 entries and 48 KiB. Configured extra waiting to fill a batch is zero. Waiting for an in-flight acknowledgement and storage queueing can still occur.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

These proposed targets compare T with J on the same workload. They seek 50% more throughput, 25% lower P99 and no higher CPU per write. They are directional targets only.

| Workload | Metric | Target change | T vs J | Pooled hit | Rounds at target |
|---|---:|---:|---:|---:|---:|
| 64 fresh | Throughput | ≥+50% | -29.66% | No | 0/2 |
| 64 fresh | P99 | ≤-25% | +58.94% | No | 0/2 |
| 64 fresh | CPU/write | ≤+0% | +61.29% | No | 0/2 |
| 64 preloaded | Throughput | ≥+50% | +3.65% | No | 1/2 |
| 64 preloaded | P99 | ≤-25% | +16.45% | No | 1/2 |
| 64 preloaded | CPU/write | ≤+0% | +66.69% | No | 1/2 |
| 128 fresh | Throughput | ≥+50% | -17.61% | No | 0/2 |
| 128 fresh | P99 | ≤-25% | +67.46% | No | 0/2 |
| 128 fresh | CPU/write | ≤+0% | +126.55% | No | 0/2 |
| 256 fresh | Throughput | ≥+50% | -10.88% | No | 0/2 |
| 256 fresh | P99 | ≤-25% | +35.52% | No | 0/2 |
| 256 fresh | CPU/write | ≤+0% | +53.49% | No | 0/2 |

## Diagnostics at all twelve positions

Only the independent 64-outstanding probes are compared here. Every diagram uses the same J sample. Values are means in milliseconds.

![B / J](write-before.en.svg)

[B / J · Mermaid](write-before.en.mmd)

![A / J](write-apply.en.svg)

[A / J · Mermaid](write-apply.en.mmd)

![C / J](write-cpu.en.svg)

[C / J · Mermaid](write-cpu.en.mmd)

![W / J](write-pipeline.en.svg)

[W / J · Mermaid](write-pipeline.en.mmd)

![T / J](write-after.en.svg)

[T / J · Mermaid](write-after.en.mmd)

| Position | B mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 24.433 / 108.722 | 1.821 / 4.967 | +22.611 (+1241.47%) | +103.755 (+2088.69%) |
| [2 · Admission to Apply](#p2) | 127.018 / 167.960 | 174.058 / 206.979 | -47.040 (-27.03%) | -39.020 (-18.85%) |
| [3 · Computation](#p3) | 0.131 / 0.513 | 0.062 / 0.250 | +0.069 (+112.43%) | +0.263 (+105.24%) |
| [4 · Install state](#p4) | 0.155 / 0.418 | 0.054 / 0.181 | +0.101 (+186.23%) | +0.237 (+131.20%) |
| [5 · Result observed](#p5) | 0.672 / 5.086 | 0.095 / 0.386 | +0.577 (+604.95%) | +4.701 (+1218.45%) |
| [6 · Before log I/O](#p6) | 26.963 / 45.136 | 50.180 / 106.162 | -23.216 (-46.27%) | -61.026 (-57.48%) |
| [7 · Leader log sync](#p7) | 35.320 / 69.521 | 92.967 / 110.008 | -57.647 (-62.01%) | -40.487 (-36.80%) |
| [8 · First send to first ACK](#p8) | 54.888 / 91.837 | 152.302 / 189.435 | -97.414 (-63.96%) | -97.598 (-51.52%) |
| [9 · Admission to handoff](#p9) | 82.313 / 94.566 | 169.512 / 206.379 | -87.200 (-51.44%) | -111.813 (-54.18%) |
| [10 · Handoff to commit I/O](#p10) | 0.115 / 0.283 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 34.919 / 69.251 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 44.705 / 88.290 | 4.545 / 11.693 | +40.160 (+883.57%) | +76.597 (+655.05%) |

| Position | A mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 47.912 / 175.741 | 1.821 / 4.967 | +46.091 (+2530.61%) | +170.774 (+3437.85%) |
| [2 · Admission to Apply](#p2) | 216.220 / 257.989 | 174.058 / 206.979 | +42.163 (+24.22%) | +51.010 (+24.64%) |
| [3 · Computation](#p3) | 0.068 / 0.337 | 0.062 / 0.250 | +0.007 (+11.21%) | +0.087 (+34.66%) |
| [4 · Install state](#p4) | 0.054 / 0.168 | 0.054 / 0.181 | -0.000 (-0.58%) | -0.013 (-7.38%) |
| [5 · Result observed](#p5) | 0.528 / 1.599 | 0.095 / 0.386 | +0.432 (+453.69%) | +1.213 (+314.44%) |
| [6 · Before log I/O](#p6) | 51.267 / 88.429 | 50.180 / 106.162 | +1.087 (+2.17%) | -17.734 (-16.70%) |
| [7 · Leader log sync](#p7) | 67.632 / 95.901 | 92.967 / 110.008 | -25.335 (-27.25%) | -14.107 (-12.82%) |
| [8 · First send to first ACK](#p8) | 79.807 / 107.604 | 152.302 / 189.435 | -72.495 (-47.60%) | -81.831 (-43.20%) |
| [9 · Admission to handoff](#p9) | 127.346 / 156.339 | 169.512 / 206.379 | -42.167 (-24.88%) | -50.040 (-24.25%) |
| [10 · Handoff to commit I/O](#p10) | 0.570 / 2.199 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 81.848 / 106.693 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 88.875 / 117.927 | 4.545 / 11.693 | +84.330 (+1855.36%) | +106.234 (+908.50%) |

| Position | C mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 70.889 / 187.015 | 1.821 / 4.967 | +69.068 (+3792.17%) | +182.048 (+3664.81%) |
| [2 · Admission to Apply](#p2) | 205.763 / 254.799 | 174.058 / 206.979 | +31.706 (+18.22%) | +47.819 (+23.10%) |
| [3 · Computation](#p3) | 0.064 / 0.273 | 0.062 / 0.250 | +0.002 (+3.95%) | +0.023 (+9.36%) |
| [4 · Install state](#p4) | 0.064 / 0.429 | 0.054 / 0.181 | +0.010 (+17.71%) | +0.248 (+137.22%) |
| [5 · Result observed](#p5) | 0.398 / 0.971 | 0.095 / 0.386 | +0.303 (+317.35%) | +0.586 (+151.81%) |
| [6 · Before log I/O](#p6) | 49.961 / 72.359 | 50.180 / 106.162 | -0.219 (-0.44%) | -33.803 (-31.84%) |
| [7 · Leader log sync](#p7) | 81.365 / 93.364 | 92.967 / 110.008 | -11.602 (-12.48%) | -16.644 (-15.13%) |
| [8 · First send to first ACK](#p8) | 83.302 / 90.952 | 152.302 / 189.435 | -69.000 (-45.30%) | -98.483 (-51.99%) |
| [9 · Admission to handoff](#p9) | 134.116 / 163.563 | 169.512 / 206.379 | -35.396 (-20.88%) | -42.816 (-20.75%) |
| [10 · Handoff to commit I/O](#p10) | 0.228 / 0.335 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 64.433 / 72.849 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 71.647 / 91.236 | 4.545 / 11.693 | +67.102 (+1476.32%) | +79.543 (+680.24%) |

| Position | W mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 50.436 / 120.946 | 1.821 / 4.967 | +48.614 (+2669.17%) | +115.978 (+2334.76%) |
| [2 · Admission to Apply](#p2) | 158.959 / 216.902 | 174.058 / 206.979 | -15.099 (-8.67%) | +9.922 (+4.79%) |
| [3 · Computation](#p3) | 0.070 / 0.257 | 0.062 / 0.250 | +0.009 (+14.42%) | +0.007 (+2.78%) |
| [4 · Install state](#p4) | 0.065 / 0.309 | 0.054 / 0.181 | +0.011 (+20.84%) | +0.128 (+70.68%) |
| [5 · Result observed](#p5) | 0.437 / 1.559 | 0.095 / 0.386 | +0.342 (+358.48%) | +1.173 (+304.07%) |
| [6 · Before log I/O](#p6) | 16.153 / 57.024 | 50.180 / 106.162 | -34.026 (-67.81%) | -49.138 (-46.29%) |
| [7 · Leader log sync](#p7) | 59.819 / 87.239 | 92.967 / 110.008 | -33.148 (-35.66%) | -22.769 (-20.70%) |
| [8 · First send to first ACK](#p8) | 62.152 / 91.154 | 152.302 / 189.435 | -90.150 (-59.19%) | -98.281 (-51.88%) |
| [9 · Admission to handoff](#p9) | 81.407 / 113.680 | 169.512 / 206.379 | -88.105 (-51.98%) | -92.699 (-44.92%) |
| [10 · Handoff to commit I/O](#p10) | 0.053 / 0.156 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 72.026 / 90.262 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 77.551 / 103.222 | 4.545 / 11.693 | +73.006 (+1606.23%) | +91.528 (+782.74%) |

| Position | T mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 71.317 / 221.565 | 1.821 / 4.967 | +69.496 (+3815.67%) | +216.597 (+4360.32%) |
| [2 · Admission to Apply](#p2) | 201.810 / 264.177 | 174.058 / 206.979 | +27.752 (+15.94%) | +57.198 (+27.63%) |
| [3 · Computation](#p3) | 0.043 / 0.307 | 0.062 / 0.250 | -0.018 (-29.72%) | +0.057 (+22.68%) |
| [4 · Install state](#p4) | 0.047 / 0.218 | 0.054 / 0.181 | -0.007 (-12.57%) | +0.037 (+20.23%) |
| [5 · Result observed](#p5) | 0.285 / 0.739 | 0.095 / 0.386 | +0.190 (+199.11%) | +0.353 (+91.43%) |
| [6 · Before log I/O](#p6) | 49.520 / 105.911 | 50.180 / 106.162 | -0.660 (-1.31%) | -0.251 (-0.24%) |
| [7 · Leader log sync](#p7) | 73.764 / 94.664 | 92.967 / 110.008 | -19.204 (-20.66%) | -15.344 (-13.95%) |
| [8 · First send to first ACK](#p8) | 69.182 / 114.277 | 152.302 / 189.435 | -83.120 (-54.58%) | -75.158 (-39.67%) |
| [9 · Admission to handoff](#p9) | 127.358 / 199.977 | 169.512 / 206.379 | -42.154 (-24.87%) | -6.402 (-3.10%) |
| [10 · Handoff to commit I/O](#p10) | 0.054 / 0.120 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 70.741 / 91.579 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 74.452 / 96.866 | 4.545 / 11.693 | +69.907 (+1538.04%) | +85.173 (+728.39%) |

#### Did the two waits get shorter?

Each cell reports **mean / P99 in ms**. We join application events by request ID and storage events by log index. The analysis subtracts timestamps for each request before sorting. Issue to start of log I/O matches [1](#p1) + [6](#p6) per request. Durable commit to business computation matches [12](#p12) − [10](#p10) − [11](#p11) per request. J has no corresponding standalone durable-commit marker.

| Interval | B | A | C | W | T | J |
|---|---:|---:|---:|---:|---:|---:|
| Issue → start of log I/O | 51.396 / 131.994 | 99.179 / 264.170 | 120.850 / 259.374 | 66.589 / 122.835 | 120.837 / 222.360 | 52.001 / 106.417 |
| Included · reservation → submission | 26.434 / 44.826 | 50.958 / 88.164 | 49.678 / 72.036 | 15.785 / 56.812 | 49.280 / 105.690 | N/A |
| Included · submission → I/O | 0.529 / 1.075 | 0.309 / 0.515 | 0.283 / 0.323 | 0.369 / 0.998 | 0.240 / 0.415 | N/A |
| Durable commit → computation | 9.671 / 24.919 | 6.456 / 11.511 | 6.985 / 20.063 | 5.472 / 16.428 | 3.657 / 9.193 | N/A |
| Included · durability → notification | 0.690 / 1.297 | 0.604 / 1.181 | 0.343 / 0.628 | 0.529 / 0.738 | 0.268 / 0.447 | N/A |
| Included · notification → computation | 8.981 / 24.596 | 5.852 / 11.145 | 6.642 / 19.775 | 4.943 / 15.803 | 3.389 / 8.827 | N/A |
| Issue → computation | 151.450 / 213.797 | 264.132 / 367.875 | 276.652 / 417.377 | 209.394 / 306.423 | 273.127 / 372.436 | 175.879 / 207.234 |

Issue to I/O includes queueing and preparation. J marks entry into local log storage. H marks append entry on the storage worker. Both precede device sync. H records COMMITTED immediately before requesting Apply. The remaining interval includes earlier commands in the same batch, log reads and state-machine entry. Wakeup time alone is unknown. A running worker can see new durable progress before the notification marker. Intervals with incomplete or reversed markers are UNKNOWN.

In the independent probe, T shortened mean durable-commit-to-computation time by 6.014 ms versus B. Meanwhile, issue to log I/O rose from 51.396 to 120.837 ms and issue to computation rose from 151.450 to 273.127 ms. The local improvement did not offset earlier queueing or replication changes. C also began business work later in its probe despite higher throughput in its separate uninstrumented cases. Do not transfer probe deltas to the timing rounds.

#### Waiting within committed ranges and read paths

Each request maps to the first durable commit covering its index. Time to the first computation, earlier computation through installation, and intervening installation-to-next-computation gaps partition that request’s wait exactly. The first wait is weighted by the number of requests covered. Gaps include probes, decoding, scheduling and reads. They do not measure removable work. Each column shows mean / P99 in ms independently. Percentiles cannot be added.

| Limit | ID | Writes / advances | Durable to first | Earlier business | Earlier gaps | Durable to own | Individual gap |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | 128 / 5 | 1.999 / 4.723 | 2.747 / 18.396 | 4.926 / 14.189 | 9.671 / 24.919 | 0.401 / 0.801 |
| 64 | A | 128 / 5 | 2.154 / 3.555 | 1.869 / 4.571 | 2.433 / 6.094 | 6.456 / 11.511 | 0.162 / 0.504 |
| 64 | C | 128 / 5 | 1.116 / 1.581 | 2.032 / 6.949 | 3.837 / 12.185 | 6.985 / 20.063 | 0.248 / 0.631 |
| 64 | W | 128 / 6 | 1.049 / 1.366 | 1.669 / 5.720 | 2.753 / 9.605 | 5.472 / 16.428 | 0.234 / 0.553 |
| 64 | T | 128 / 6 | 0.852 / 1.317 | 1.289 / 3.884 | 1.516 / 4.421 | 3.657 / 9.193 | 0.121 / 0.390 |
| 128 | B | 512 / 17 | 3.760 / 27.069 | 4.010 / 12.547 | 8.231 / 37.968 | 16.001 / 73.134 | 0.429 / 3.281 |
| 128 | W | 512 / 17 | 4.124 / 52.962 | 2.198 / 8.062 | 5.448 / 16.056 | 11.770 / 68.792 | 0.476 / 1.284 |
| 128 | T | 512 / 15 | 0.920 / 2.897 | 1.899 / 8.379 | 2.698 / 16.008 | 5.518 / 25.187 | 0.137 / 0.941 |
| 256 | B | 512 / 15 | 0.895 / 1.670 | 3.437 / 20.666 | 5.773 / 29.109 | 10.105 / 41.694 | 0.245 / 0.884 |
| 256 | W | 512 / 16 | 3.952 / 36.038 | 4.389 / 18.870 | 10.387 / 50.474 | 18.728 / 83.920 | 0.569 / 5.559 |
| 256 | T | 512 / 14 | 1.155 / 2.166 | 2.215 / 6.904 | 3.415 / 12.861 | 6.785 / 21.932 | 0.160 / 0.530 |

| Limit | ID | Evidence | Range attempts | Fallbacks | No fallback | Single reads | Writes without a single read | Total read ms | Mean read in earlier gaps ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | OBSERVED | 0 | 0 | 0 | 128 | 0 | 1.038 | 0.098 |
| 64 | A | OBSERVED | 5 | 0 | 5 | 0 | 128 | 1.246 | 0.000 |
| 64 | C | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.815 | 0.097 |
| 64 | W | OBSERVED | 0 | 0 | 0 | 128 | 0 | 1.000 | 0.094 |
| 64 | T | OBSERVED | 6 | 0 | 6 | 0 | 128 | 0.146 | 0.000 |
| 128 | B | OBSERVED | 0 | 0 | 0 | 512 | 0 | 5.055 | 0.203 |
| 128 | W | OBSERVED | 0 | 0 | 0 | 512 | 0 | 5.185 | 0.145 |
| 128 | T | OBSERVED | 17 | 0 | 17 | 0 | 512 | 1.104 | 0.004 |
| 256 | B | OBSERVED | 0 | 0 | 0 | 512 | 0 | 4.292 | 0.184 |
| 256 | W | OBSERVED | 0 | 0 | 0 | 512 | 0 | 6.169 | 0.221 |
| 256 | T | OBSERVED | 16 | 0 | 16 | 1 | 511 | 0.962 | 0.006 |

We identify the Leader State thread from computation events and align earlier reads by index. APPLY_BATCH_READ marks a range attempt. A subsequent APPLY_READ at the same index denotes fallback. A missing single-read marker does not establish a disk hit rate. Total read time sums Leader spans. The rightmost column averages per-request cumulative intersections with earlier gaps, nested in the preceding table. Each range is bounded by 32 entries, remaining budget and the committed prefix. Range reads can reduce the number of probe events themselves. Use probe-free cases to assess net benefit.

At 64 outstanding, B recorded 128 single reads while A made five range attempts without single-read fallback. Recorded read spans totaled 1.038 ms for B and 1.246 ms for A. Fewer lookups did not shorten this recorded total. The mean cumulative gap fell from 4.926 to 2.433 ms and mean durable commit to computation from 9.671 to 6.456 ms. Only 0.098 ms of B’s cumulative gap overlapped recorded read spans. Work around the read, scheduling and probe emission remain inside the gaps. Direct read savings cannot explain the full difference. T also shortened this wait at 128 and 256 outstanding, yet its probe-free P99 exceeded B by 14.91% and 23.57%, respectively.

The [offline verifier](evidence/check-intervals.py.txt) reconstructs these waits and read markers from archived events by log index and request ID.

#### Replication and local log overlap

The next table uses per-request means in milliseconds. The two markers are local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| B | 9.579 | 31.333 | 5.646 | 1.893 | 0.050 |
| A | 36.119 | 51.028 | 18.016 | 1.578 | 0.037 |
| C | 59.627 | 63.484 | 18.520 | 0.858 | 0.037 |
| W | 43.775 | 59.429 | 2.765 | 2.765 | 0.102 |
| T | 60.699 | 66.429 | 8.439 | 1.325 | 0.048 |
| J | N/A | 89.485 | 0.140 | 0.140 | N/A |

| ID | Admission to first send | First send to ACK | Log and replication overlap |
|---|---:|---:|---:|
| B | 21.779 | 54.888 | 31.333 |
| A | 29.523 | 79.807 | 51.028 |
| C | 32.294 | 83.302 | 63.484 |
| W | 16.490 | 62.152 | 59.429 |
| T | 49.737 | 69.182 | 66.429 |
| J | 17.071 | 152.302 | 89.485 |

### Independent diagnostics at 128 and 256 outstanding

Each wider probe uses 512 fresh writes. Only B, W and T have batch, replication and waiting markers here. J has timing evidence above but no wide probes, so wide stage gaps versus J are N/A for all twelve positions. No preloaded probes ran.

| 128 fresh | B mean / P99 | W mean / P99 | T mean / P99 | J gaps |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 36.139 / 141.008 | 25.146 / 104.108 | 26.770 / 138.571 | N/A |
| [2 · Admission to Apply](#p2) | 279.629 / 524.981 | 270.616 / 350.014 | 248.979 / 439.363 | N/A |
| [3 · Computation](#p3) | 0.109 / 0.629 | 0.071 / 0.235 | 0.054 / 0.505 | N/A |
| [4 · Install state](#p4) | 0.077 / 0.284 | 0.062 / 0.217 | 0.048 / 0.501 | N/A |
| [5 · Result observed](#p5) | 15.550 / 83.012 | 1.742 / 10.873 | 0.748 / 3.340 | N/A |
| [6 · Before log I/O](#p6) | 36.679 / 86.119 | 44.542 / 81.231 | 47.524 / 93.338 | N/A |
| [7 · Leader log sync](#p7) | 66.495 / 107.497 | 63.540 / 90.561 | 61.304 / 100.766 | N/A |
| [8 · First send to first ACK](#p8) | 97.777 / 200.579 | 123.758 / 201.202 | 82.871 / 130.091 | N/A |
| [9 · Admission to handoff](#p9) | 199.816 / 452.814 | 191.187 / 264.636 | 183.353 / 343.724 | N/A |
| [10 · Handoff to commit I/O](#p10) | 0.628 / 4.575 | 0.057 / 0.162 | 0.061 / 0.218 | N/A |
| [11 · Commit durability](#p11) | 63.184 / 112.623 | 67.602 / 90.346 | 60.048 / 100.436 | N/A |
| [12 · Handoff to Apply](#p12) | 79.813 / 158.056 | 79.428 / 119.847 | 65.626 / 115.281 | N/A |

| 256 fresh | B mean / P99 | W mean / P99 | T mean / P99 | J gaps |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 63.367 / 220.413 | 68.715 / 184.038 | 85.301 / 229.192 | N/A |
| [2 · Admission to Apply](#p2) | 467.990 / 629.390 | 479.708 / 685.098 | 436.697 / 662.261 | N/A |
| [3 · Computation](#p3) | 0.095 / 0.304 | 0.122 / 0.792 | 0.058 / 0.217 | N/A |
| [4 · Install state](#p4) | 0.050 / 0.172 | 0.109 / 0.795 | 0.044 / 0.164 | N/A |
| [5 · Result observed](#p5) | 0.618 / 3.049 | 1.271 / 7.467 | 7.369 / 53.427 | N/A |
| [6 · Before log I/O](#p6) | 72.725 / 133.004 | 49.231 / 159.295 | 46.732 / 110.568 | N/A |
| [7 · Leader log sync](#p7) | 82.345 / 129.459 | 60.628 / 165.759 | 67.959 / 117.613 | N/A |
| [8 · First send to first ACK](#p8) | 124.693 / 182.346 | 131.314 / 247.875 | 132.262 / 259.020 | N/A |
| [9 · Admission to handoff](#p9) | 379.121 / 547.195 | 388.505 / 598.231 | 335.952 / 561.636 | N/A |
| [10 · Handoff to commit I/O](#p10) | 0.078 / 0.210 | 0.352 / 3.417 | 0.091 / 0.251 | N/A |
| [11 · Commit durability](#p11) | 78.685 / 107.119 | 72.124 / 165.383 | 93.869 / 151.000 | N/A |
| [12 · Handoff to Apply](#p12) | 88.868 / 148.871 | 91.203 / 249.364 | 100.746 / 164.688 | N/A |

| Limit | ID | Issue to I/O | Durable to business | Issue to business | Mean overlap | Both to handoff |
|---|---:|---:|---:|---:|---:|---:|
| 128 | B | 72.818 / 210.146 | 16.001 / 73.134 | 315.768 / 531.673 | 36.307 | 33.988 |
| 128 | W | 69.688 / 109.346 | 11.770 / 68.792 | 295.761 / 385.180 | 59.374 | 18.597 |
| 128 | T | 74.294 / 167.074 | 5.518 / 25.187 | 275.750 / 457.767 | 45.890 | 37.131 |
| 256 | B | 136.092 / 327.291 | 10.105 / 41.694 | 531.357 / 687.621 | 12.492 | 36.469 |
| 256 | W | 117.946 / 206.092 | 18.728 / 83.920 | 548.423 / 754.430 | 6.935 | 43.013 |
| 256 | T | 132.032 / 230.151 | 6.785 / 21.932 | 521.998 / 739.293 | 4.868 | 53.218 |

### Paired batches, commit and replication windows

| Limit | ID | Logical batches | Peak reserved | Pairs during older append | Pairs during older commit | Early sends | Shared / standalone / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | 5 | 1 | 0 | 0 | 1 | 3 / 2 / 0 |
| 64 | A | 5 | 1 | 0 | 0 | 1 | 3 / 2 / 0 |
| 64 | C | 5 | 1 | 0 | 0 | 1 | 2 / 3 / 0 |
| 64 | W | 6 | 1 | 0 | 0 | 0 | 5 / 1 / 0 |
| 64 | T | 6 | 1 | 0 | 0 | 0 | 4 / 2 / 0 |
| 128 | B | 19 | 2 | 2 | 0 | 0 | 12 / 5 / 0 |
| 128 | W | 17 | 2 | 1 | 0 | 0 | 14 / 3 / 0 |
| 128 | T | 17 | 2 | 2 | 0 | 0 | 10 / 5 / 0 |
| 256 | B | 17 | 2 | 6 | 0 | 0 | 9 / 6 / 0 |
| 256 | W | 17 | 2 | 6 | 0 | 0 | 9 / 7 / 0 |
| 256 | T | 17 | 2 | 5 | 0 | 0 | 9 / 5 / 0 |

Peak reservations include adjacent batches ready for one storage submission. The stricter pair counts require a second reservation before submission of its contiguous predecessor, during an older append from I/O start to durability or an older standalone commit from handoff to durability. An early send precedes storage submission for its own batch. A shared commit can carry only an older, locally durable prefix with quorum.

| Limit | ID | Leader | Data forces | Paired forces | Max entries/force | Coverage | Sent / tracked | Max entries / bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | node-2 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | A | node-1 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | C | node-3 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | W | node-2 | 6 | 0 | 32 | COMPLETE | 12 / 12 | 32 / 928 | Yes |
| 64 | T | node-2 | 6 | 0 | 32 | COMPLETE | 12 / 12 | 32 / 928 | Yes |
| 128 | B | node-1 | 14 | 5 | 64 | COMPLETE | 38 / 38 | 32 / 928 | Yes |
| 128 | W | node-1 | 15 | 2 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 128 | T | node-2 | 12 | 5 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 256 | B | node-2 | 11 | 6 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 256 | W | node-1 | 11 | 6 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 256 | T | node-1 | 11 | 6 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

B, A, C, W and T all allow two reservations. A paired force covers two logical batches. It does not prove that the dispatcher consumed a third or fourth reply slot or isolate the benefit of deeper lookahead. Matching send ranges cannot prove encoder reuse. Switches, opportunities and measurement are distinct.

No 64-outstanding probe identified a paired force. B and C each sent ten data requests from the Leader. The number of avoided encodes is unknown. At 128 outstanding, B, W and T recorded 2, 1 and 2 pairs of reservations during prior append I/O and 5, 2 and 5 paired forces. At 256 they recorded 6, 6 and 5 such pairs and all three used paired writes in 6 of 11 data forces. The wider workloads exercised pairing. The number of extra replies processed by W remains UNKNOWN. W led B on all three metrics in only one of four wider pairs, which does not establish a benefit from the higher budget.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

S1 through S5 link to the pinned JRaft source review. That review predates the current HyperRaft [leader scheduling](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java), [commit path](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) and [state worker](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java). Each step ends with mean and P99 changes for each addition against B in this study’s independent diagnostic cases. Positive changes indicate longer intervals.

<a id="p1"></a>

**1 · Admission**  H waits for a contiguous index reservation and binding. J marks log-manager entry before index assignment and can accept work while earlier I/O is pending if capacity remains. H must preserve prefix, control priority and credit limits. Isolate reservation depth and require a shorter issue-to-I/O interval with safe failure cleanup. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

Mean / P99  A/B +96.10% / +61.64% · C/B +190.14% / +72.01% · W/B +106.43% / +11.24% · T/B +191.89% / +103.79%

<a id="p2"></a>

**2 · Admission to Apply**  Computation needs local durability, a voting majority and the state worker. Admission and handoff markers differ across engines. Compare this interval with issue through computation start and require ordered execution only after commitment. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  A/B +70.23% / +53.60% · C/B +62.00% / +51.70% · W/B +25.15% / +29.14% · T/B +58.88% / +57.29%

<a id="p3"></a>

**3 · Computation**  Both execute the same transfer logic. Computation was unchanged and the cause of variation is unknown. Vary temporary allocations alone and check computation P99 and exact receipts. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  A/B -47.65% / -34.39% · C/B -51.07% / -46.72% · W/B -46.14% / -49.92% · T/B -66.92% / -40.23%

<a id="p4"></a>

**4 · Install state**  Both install immutable state with receipts and an outbox. Empty-history probes cannot reveal the cost of large histories. Preserve atomic visibility and vary the history layout alone, then test installation and replay after the same preload. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  A/B -65.27% / -59.94% · C/B -58.88% / +2.61% · W/B -57.78% / -26.18% · T/B -69.45% / -48.00%

<a id="p5"></a>

**5 · Result observed**  H polls commit, Apply and receipts. J completes from a state-machine callback. Both need driver observation. At the same success boundary, test bounded notification alone for lower CPU and delivery tails while checking missed signals and stop. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

Mean / P99  A/B -21.46% / -68.57% · C/B -40.80% / -80.90% · W/B -34.96% / -69.35% · T/B -57.57% / -85.48%

<a id="p6"></a>

**6 · Before log I/O**  H waits from reservation until a storage worker starts. The prior operation can still own the log. J can combine several tasks on the disk consumer. Compare reservation to submission with submission to I/O and prioritize the longer interval while preserving one writer and backpressure. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  A/B +90.13% / +95.92% · C/B +85.29% / +60.31% · W/B -40.09% / +26.34% · T/B +83.66% / +134.65%

<a id="p7"></a>

**7 · Leader log sync**  H V2 writes publication bounds and records together. Two logical batches may share one force. J uses synchronous RocksDB batches. The same request cap allows different physical batch sizes. Check force counts, elapsed times, range coverage and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  A/B +91.48% / +37.95% · C/B +130.37% / +34.30% · W/B +69.36% / +25.49% · T/B +108.84% / +36.17%

<a id="p8"></a>

**8 · First send to first ACK**  The first reply includes transport, Follower queues, persistence and reply dispatch. H uses Aeron and J uses Bolt. C may reuse encoding only within a turn for equal replication content across peers. Compare send counts and allocations, then count actual encodes separately while preserving separate request IDs and ACKs. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  A/B +45.40% / +17.17% · C/B +51.77% / -0.96% · W/B +13.24% / -0.74% · T/B +26.04% / +24.44%

<a id="p9"></a>

**9 · Admission to handoff**  H bounds commit by term, quorum and local durability. J advances through BallotBox. W expands the same-term success budget after a paired write without waiting for replies. Require paired writes, actual additional eligible replies and a shorter handoff interval without bypassing earlier control work. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  A/B +54.71% / +65.32% · C/B +62.93% / +72.96% · W/B -1.10% / +20.21% · T/B +54.72% / +111.47%

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone H commits need a storage task. Shared commits reuse an active task. J lacks an equivalent standalone task. Hold the sharing fraction fixed when comparing worker queues, group fairness and drain on close. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  A/B +397.67% / +677.82% · C/B +99.07% / +18.51% · W/B -53.61% / -44.87% · T/B -52.90% / -57.62%

<a id="p11"></a>

**11 · Commit durability**  H persists committed progress before business execution. Sharing can avoid a separate force while still incurring the shared write. J has no independent commit-index force per normal advance, though it persists logs and term data. Isolate commit sharing and check standalone forces, computation start and replay bounds. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  A/B +134.39% / +54.07% · C/B +84.52% / +5.20% · W/B +106.27% / +30.34% · T/B +102.58% / +32.24%

<a id="p12"></a>

**12 · Handoff to Apply**  H executes in order on a State worker following commit persistence. J can coalesce commits in FSMCaller. A reads committed entries from a bounded cache range and falls back to single reads on a miss. Compare first waits, intervening gaps and probe-free P99 while preserving the failure index and shutdown boundary. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  A/B +98.80% / +33.57% · C/B +60.27% / +3.34% · W/B +73.47% / +16.91% · T/B +66.54% / +9.71%

## Trial ledger and acceptance

### 64 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 323.017 | 190.967 | 305.007 | 305.032 | 5.493 | 20429.555 | 64 | 1024 |
| 02-jraft | 1 | J | 582.784 | 106.514 | 148.502 | 154.042 | 2.295 | 16359.008 | 64 | 1024 |
| 03-apply | 1 | A | 356.551 | 175.655 | 297.139 | 297.473 | 4.689 | 20242.375 | 64 | 1024 |
| 04-cpu | 1 | C | 710.001 | 88.273 | 255.587 | 255.850 | 3.008 | 17653.336 | 64 | 1024 |
| 05-pipeline | 1 | W | 366.678 | 169.996 | 312.231 | 312.498 | 5.122 | 20037.023 | 64 | 1024 |
| 06-after | 1 | T | 428.582 | 145.226 | 303.928 | 303.963 | 4.136 | 19348.578 | 64 | 1024 |
| 07-after | 2 | T | 280.263 | 221.107 | 350.229 | 350.366 | 4.720 | 21707.539 | 64 | 1024 |
| 08-pipeline | 2 | W | 336.814 | 178.006 | 274.104 | 274.374 | 4.114 | 20656.281 | 64 | 1024 |
| 09-cpu | 2 | C | 547.509 | 115.975 | 255.800 | 275.325 | 3.158 | 18609.984 | 64 | 1024 |
| 10-apply | 2 | A | 435.992 | 142.098 | 257.612 | 292.202 | 4.030 | 19726.852 | 64 | 1024 |
| 11-jraft | 2 | J | 410.666 | 152.110 | 228.872 | 228.977 | 3.196 | 16807.586 | 64 | 1024 |
| 12-before | 2 | B | 395.692 | 157.333 | 276.385 | 276.520 | 3.589 | 20097.922 | 64 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | -44.57% | +79.29% | +105.39% | +98.02% |
| 1 | A / B | +10.38% | -8.02% | -2.58% | -2.48% |
| 1 | A / J | -38.82% | +64.91% | +100.09% | +93.11% |
| 1 | C / B | +119.80% | -53.78% | -16.20% | -16.12% |
| 1 | C / J | +21.83% | -17.13% | +72.11% | +66.09% |
| 1 | W / B | +13.52% | -10.98% | +2.37% | +2.45% |
| 1 | W / J | -37.08% | +59.60% | +110.25% | +102.87% |
| 1 | T / B | +32.68% | -23.95% | -0.35% | -0.35% |
| 1 | T / J | -26.46% | +36.34% | +104.66% | +97.33% |
| 2 | T / B | -29.17% | +40.54% | +26.72% | +26.71% |
| 2 | T / J | -31.75% | +45.36% | +53.02% | +53.01% |
| 2 | W / B | -14.88% | +13.14% | -0.83% | -0.78% |
| 2 | W / J | -17.98% | +17.02% | +19.76% | +19.83% |
| 2 | C / B | +38.37% | -26.29% | -7.45% | -0.43% |
| 2 | C / J | +33.32% | -23.76% | +11.77% | +20.24% |
| 2 | A / B | +10.18% | -9.68% | -6.79% | +5.67% |
| 2 | A / J | +6.17% | -6.58% | +12.56% | +27.61% |
| 2 | B / J | -3.65% | +3.43% | +20.76% | +20.76% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 36 / 45.616 | 9 / 50.849 | 0 / N/A |
| 03-apply | node-1 | 37 / 42.734 | 4 / 24.730 | 0 / N/A |
| 04-cpu | node-3 | 35 / 18.283 | 4 / 18.071 | 0 / N/A |
| 05-pipeline | node-2 | 35 / 41.753 | 7 / 36.640 | 0 / N/A |
| 06-after | node-3 | 36 / 29.596 | 7 / 42.621 | 0 / N/A |
| 07-after | node-1 | 37 / 65.233 | 5 / 42.768 | 0 / N/A |
| 08-pipeline | node-1 | 34 / 45.505 | 10 / 33.809 | 0 / N/A |
| 09-cpu | node-1 | 36 / 28.734 | 4 / 34.058 | 0 / N/A |
| 10-apply | node-2 | 35 / 34.362 | 4 / 33.326 | 0 / N/A |
| 12-before | node-3 | 38 / 39.013 | 4 / 28.500 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 14.213 | 0.091 | 74 / 42.225 | 13 / 43.972 | 0 / N/A |
| A | 12.092 | 0.099 | 72 / 38.664 | 8 / 29.028 | 0 / N/A |
| C | 5.462 | 0.147 | 71 / 23.582 | 8 / 26.064 | 0 / N/A |
| W | 8.319 | 0.062 | 69 / 43.602 | 17 / 34.975 | 0 / N/A |
| T | 16.097 | 0.064 | 73 / 47.659 | 12 / 42.683 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 36 / 1 / 0 | node-2 · 36 / 9 / 0 | node-3 · 36 / 2 / 0 |
| 03-apply | node-1 · 37 / 4 / 0 | node-2 · 37 / 5 / 0 | node-3 · 37 / 4 / 0 |
| 04-cpu | node-1 · 35 / 4 / 0 | node-2 · 35 / 3 / 0 | node-3 · 35 / 4 / 0 |
| 05-pipeline | node-1 · 35 / 4 / 0 | node-2 · 35 / 7 / 0 | node-3 · 35 / 3 / 0 |
| 06-after | node-1 · 36 / 1 / 0 | node-2 · 36 / 1 / 0 | node-3 · 36 / 7 / 0 |
| 07-after | node-1 · 37 / 5 / 0 | node-2 · 37 / 0 / 0 | node-3 · 37 / 2 / 0 |
| 08-pipeline | node-1 · 34 / 10 / 0 | node-2 · 34 / 2 / 0 | node-3 · 34 / 2 / 0 |
| 09-cpu | node-1 · 36 / 4 / 0 | node-2 · 36 / 1 / 0 | node-3 · 36 / 1 / 0 |
| 10-apply | node-1 · 35 / 1 / 0 | node-2 · 35 / 4 / 0 | node-3 · 35 / 4 / 0 |
| 12-before | node-1 · 39 / 1 / 0 | node-2 · 39 / 0 / 0 | node-3 · 38 / 4 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 10/10 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**Fresh accounts.** Against B, C delivered 73.82% higher throughput, 10.75% lower P99, 32.11% lower CPU per write and 10.52% less allocation per write. C’s P99 exceeded J in both rounds. Against B, W lost 1.28% throughput and raised P99 by 3.62%. T lost 4.72% throughput and raised P99 by 16.34%.

A led B on all three metrics in both individual rounds but its pooled P99 was 3.66% higher. Using B’s exact pooled P99 (about 286.527 ms), 20 and 0 B requests exceeded that threshold by round, versus 49 and 7 for A. More A requests clustered above the threshold despite lower round P99s. The pooled P99 is the 21st slowest of 2,048 requests. It cannot be recovered by averaging the two P99s.

### 64 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 365.655 | 172.229 | 238.000 | 238.007 | 2.187 | 18999.250 | 64 | 5120 |
| 02-jraft | 1 | J | 1125.963 | 55.960 | 101.138 | 101.342 | 0.743 | 14977.508 | 64 | 5120 |
| 03-apply | 1 | A | 455.670 | 138.650 | 236.801 | 236.807 | 2.821 | 17775.930 | 64 | 5120 |
| 04-cpu | 1 | C | 749.064 | 83.797 | 121.789 | 121.799 | 2.352 | 16751.914 | 64 | 5120 |
| 05-pipeline | 1 | W | 504.593 | 124.224 | 233.304 | 233.309 | 2.367 | 17817.039 | 64 | 5120 |
| 06-after | 1 | T | 422.462 | 149.069 | 241.036 | 241.103 | 2.111 | 18604.984 | 64 | 5120 |
| 07-after | 2 | T | 1300.846 | 48.439 | 70.463 | 70.476 | 0.979 | 15988.586 | 64 | 5120 |
| 08-pipeline | 2 | W | 319.266 | 198.418 | 528.725 | 528.851 | 1.940 | 19802.766 | 64 | 5120 |
| 09-cpu | 2 | C | 432.513 | 144.343 | 201.946 | 201.962 | 1.655 | 18410.430 | 64 | 5120 |
| 10-apply | 2 | A | 325.024 | 193.494 | 303.216 | 307.731 | 2.830 | 19979.094 | 64 | 5120 |
| 11-jraft | 2 | J | 423.342 | 150.212 | 207.119 | 207.174 | 1.111 | 15985.531 | 64 | 5120 |
| 12-before | 2 | B | 534.091 | 117.093 | 168.797 | 168.804 | 1.790 | 17890.570 | 64 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | -67.53% | +207.77% | +135.32% | +134.85% |
| 1 | A / B | +24.62% | -19.50% | -0.50% | -0.50% |
| 1 | A / J | -59.53% | +147.77% | +134.14% | +133.67% |
| 1 | C / B | +104.86% | -51.35% | -48.83% | -48.83% |
| 1 | C / J | -33.47% | +49.75% | +20.42% | +20.19% |
| 1 | W / B | +38.00% | -27.87% | -1.97% | -1.97% |
| 1 | W / J | -55.19% | +121.99% | +130.68% | +130.22% |
| 1 | T / B | +15.54% | -13.45% | +1.28% | +1.30% |
| 1 | T / J | -62.48% | +166.39% | +138.32% | +137.91% |
| 2 | T / B | +143.56% | -58.63% | -58.26% | -58.25% |
| 2 | T / J | +207.28% | -67.75% | -65.98% | -65.98% |
| 2 | W / B | -40.22% | +69.45% | +213.23% | +213.29% |
| 2 | W / J | -24.58% | +32.09% | +155.28% | +155.27% |
| 2 | C / B | -19.02% | +23.27% | +19.64% | +19.64% |
| 2 | C / J | +2.17% | -3.91% | -2.50% | -2.52% |
| 2 | A / B | -39.14% | +65.25% | +79.63% | +82.30% |
| 2 | A / J | -23.22% | +28.81% | +46.40% | +48.54% |
| 2 | B / J | +26.16% | -22.05% | -18.50% | -18.52% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 32 / 52.383 | 6 / 57.952 | 0 / N/A |
| 03-apply | node-3 | 33 / 32.870 | 5 / 35.043 | 0 / N/A |
| 04-cpu | node-1 | 33 / 19.505 | 5 / 17.323 | 0 / N/A |
| 05-pipeline | node-2 | 33 / 29.801 | 4 / 28.997 | 0 / N/A |
| 06-after | node-2 | 31 / 40.400 | 7 / 46.985 | 0 / N/A |
| 07-after | node-2 | 31 / 12.523 | 9 / 14.771 | 0 / N/A |
| 08-pipeline | node-1 | 33 / 51.844 | 7 / 60.388 | 0 / N/A |
| 09-cpu | node-1 | 31 / 41.716 | 9 / 34.874 | 0 / N/A |
| 10-apply | node-2 | 35 / 52.530 | 8 / 46.235 | 0 / N/A |
| 12-before | node-2 | 31 / 32.110 | 6 / 27.314 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 0.271 | 0.055 | 63 / 42.408 | 12 / 42.633 | 0 / N/A |
| A | 7.403 | 0.062 | 68 / 42.989 | 13 / 41.930 | 0 / N/A |
| C | 0.763 | 0.139 | 64 / 30.264 | 14 / 28.605 | 0 / N/A |
| W | 4.456 | 0.247 | 66 / 40.822 | 11 / 48.973 | 0 / N/A |
| T | 0.244 | 0.036 | 62 / 26.462 | 16 / 28.864 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 32 / 6 / 0 | node-2 · 32 / 1 / 0 | node-3 · 32 / 1 / 0 |
| 03-apply | node-1 · 33 / 1 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 5 / 0 |
| 04-cpu | node-1 · 33 / 5 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| 05-pipeline | node-1 · 33 / 2 / 0 | node-2 · 33 / 4 / 0 | node-3 · 33 / 2 / 0 |
| 06-after | node-1 · 32 / 1 / 0 | node-2 · 31 / 7 / 0 | node-3 · 32 / 2 / 0 |
| 07-after | node-1 · 31 / 0 / 0 | node-2 · 31 / 9 / 0 | node-3 · 32 / 1 / 0 |
| 08-pipeline | node-1 · 33 / 7 / 0 | node-2 · 33 / 4 / 0 | node-3 · 33 / 5 / 0 |
| 09-cpu | node-1 · 31 / 9 / 0 | node-2 · 32 / 0 / 0 | node-3 · 32 / 0 / 0 |
| 10-apply | node-1 · 35 / 1 / 0 | node-2 · 35 / 8 / 0 | node-3 · 35 / 2 / 0 |
| 12-before | node-1 · 31 / 0 / 0 | node-2 · 31 / 6 / 0 | node-3 · 31 / 1 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 10/10 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**Preloaded.** C improved throughput by 26.32% and reduced P99 by 15.15% against B. Allocation per write fell 4.68% while CPU per write rose 0.76%. A lost 12.60% throughput and raised P99 by 27.42%. W reached 528.725 ms P99 in round two, with pooled P99 122.16% above B. T exceeded J by 3.65% in pooled throughput at 16.45% higher P99 and 66.69% more CPU per write. No preloaded stage probes localize that tail.

### 128 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 636.967 | 192.367 | 352.074 | 352.135 | 3.874 | 18226.727 | 128 | 1024 |
| 02-jraft | 1 | J | 519.826 | 230.686 | 300.091 | 300.129 | 2.022 | 16341.164 | 128 | 1024 |
| 03-pipeline | 1 | W | 431.962 | 277.790 | 340.833 | 340.858 | 4.048 | 18808.539 | 128 | 1024 |
| 04-after | 1 | T | 373.194 | 329.755 | 502.529 | 502.613 | 5.831 | 19216.688 | 128 | 1024 |
| 05-after | 2 | T | 525.942 | 230.108 | 385.275 | 385.289 | 4.777 | 18341.516 | 128 | 1024 |
| 06-pipeline | 2 | W | 424.317 | 288.975 | 374.596 | 374.658 | 4.736 | 18763.625 | 128 | 1024 |
| 07-jraft | 2 | J | 540.333 | 227.942 | 282.378 | 282.997 | 2.660 | 16146.359 | 128 | 1024 |
| 08-before | 2 | B | 440.954 | 279.399 | 437.496 | 437.507 | 4.858 | 18038.664 | 128 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | +22.53% | -16.61% | +17.32% | +17.33% |
| 1 | W / B | -32.18% | +44.41% | -3.19% | -3.20% |
| 1 | W / J | -16.90% | +20.42% | +13.58% | +13.57% |
| 1 | T / B | -41.41% | +71.42% | +42.73% | +42.73% |
| 1 | T / J | -28.21% | +42.95% | +67.46% | +67.47% |
| 2 | T / B | +19.27% | -17.64% | -11.94% | -11.94% |
| 2 | T / J | -2.66% | +0.95% | +36.44% | +36.15% |
| 2 | W / B | -3.77% | +3.43% | -14.38% | -14.37% |
| 2 | W / J | -21.47% | +26.78% | +32.66% | +32.39% |
| 2 | B / J | -18.39% | +22.57% | +54.93% | +54.60% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 32 / 32.309 | 3 / 25.326 | 0 / N/A |
| 03-pipeline | node-2 | 30 / 44.796 | 5 / 40.202 | 0 / N/A |
| 04-after | node-2 | 34 / 50.941 | 3 / 36.535 | 0 / N/A |
| 05-after | node-3 | 32 / 41.183 | 2 / 28.866 | 0 / N/A |
| 06-pipeline | node-3 | 30 / 48.077 | 4 / 31.440 | 0 / N/A |
| 08-before | node-1 | 27 / 40.983 | 5 / 34.578 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 10.680 | 0.301 | 59 / 36.278 | 8 / 31.109 | 0 / N/A |
| W | 7.623 | 0.139 | 60 / 46.436 | 9 / 36.308 | 0 / N/A |
| T | 14.314 | 0.236 | 66 / 46.210 | 5 / 33.467 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 33 / 0 / 0 | node-2 · 32 / 3 / 0 | node-3 · 32 / 1 / 0 |
| 03-pipeline | node-1 · 34 / 0 / 0 | node-2 · 30 / 5 / 0 | node-3 · 32 / 1 / 0 |
| 04-after | node-1 · 35 / 0 / 0 | node-2 · 34 / 3 / 0 | node-3 · 35 / 1 / 0 |
| 05-after | node-1 · 33 / 0 / 0 | node-2 · 33 / 1 / 0 | node-3 · 32 / 2 / 0 |
| 06-pipeline | node-1 · 32 / 1 / 0 | node-2 · 33 / 1 / 0 | node-3 · 30 / 4 / 0 |
| 08-before | node-1 · 27 / 5 / 0 | node-2 · 33 / 0 / 0 | node-3 · 30 / 2 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**128 outstanding.** Against B, W cut P99 by 14.36% but lost 17.85% throughput. T lost 16.22% throughput and raised P99 by 14.91%. B, W and T all had lower pooled throughput and higher P99 than J. The driver reached 128 in flight. A throughput benefit from processing more replies remains unestablished.

### 256 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 451.591 | 497.549 | 625.163 | 625.274 | 6.169 | 17940.312 | 256 | 1024 |
| 02-jraft | 1 | J | 483.172 | 481.805 | 632.310 | 632.725 | 3.643 | 16763.188 | 256 | 1024 |
| 03-pipeline | 1 | W | 481.811 | 490.501 | 844.496 | 844.578 | 6.392 | 17779.961 | 256 | 1024 |
| 04-after | 1 | T | 352.336 | 655.841 | 856.729 | 856.738 | 6.405 | 18830.633 | 256 | 1024 |
| 05-after | 2 | T | 776.097 | 292.323 | 411.961 | 412.000 | 4.384 | 17006.656 | 256 | 1024 |
| 06-pipeline | 2 | W | 589.471 | 396.862 | 675.614 | 676.420 | 5.860 | 17285.953 | 256 | 1024 |
| 07-jraft | 2 | J | 621.792 | 370.559 | 490.577 | 490.743 | 3.387 | 15779.773 | 256 | 1024 |
| 08-before | 2 | B | 413.309 | 547.717 | 693.561 | 695.659 | 4.755 | 17802.492 | 256 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | -6.54% | +3.27% | -1.13% | -1.18% |
| 1 | W / B | +6.69% | -1.42% | +35.08% | +35.07% |
| 1 | W / J | -0.28% | +1.80% | +33.56% | +33.48% |
| 1 | T / B | -21.98% | +31.81% | +37.04% | +37.02% |
| 1 | T / J | -27.08% | +36.12% | +35.49% | +35.40% |
| 2 | T / B | +87.78% | -46.63% | -40.60% | -40.78% |
| 2 | T / J | +24.82% | -21.11% | -16.03% | -16.05% |
| 2 | W / B | +42.62% | -27.54% | -2.59% | -2.77% |
| 2 | W / J | -5.20% | +7.10% | +37.72% | +37.84% |
| 2 | B / J | -33.53% | +47.81% | +41.38% | +41.76% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 25 / 53.845 | 6 / 52.442 | 0 / N/A |
| 03-pipeline | node-1 | 28 / 45.662 | 5 / 23.180 | 0 / N/A |
| 04-after | node-3 | 28 / 60.998 | 6 / 67.668 | 0 / N/A |
| 05-after | node-1 | 28 / 25.851 | 6 / 23.457 | 0 / N/A |
| 06-pipeline | node-1 | 25 / 40.944 | 7 / 33.200 | 0 / N/A |
| 08-before | node-1 | 22 / 54.006 | 9 / 60.226 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 49.559 | 0.806 | 47 / 53.920 | 15 / 57.113 | 0 / N/A |
| W | 25.166 | 0.297 | 53 / 43.436 | 12 / 29.025 | 0 / N/A |
| T | 21.062 | 0.428 | 56 / 43.425 | 12 / 45.562 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 25 / 6 / 0 | node-2 · 32 / 0 / 0 | node-3 · 28 / 1 / 0 |
| 03-pipeline | node-1 · 28 / 5 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| 04-after | node-1 · 33 / 0 / 0 | node-2 · 32 / 0 / 0 | node-3 · 28 / 6 / 0 |
| 05-after | node-1 · 28 / 6 / 0 | node-2 · 32 / 1 / 0 | node-3 · 32 / 1 / 0 |
| 06-pipeline | node-1 · 25 / 7 / 0 | node-2 · 30 / 1 / 0 | node-3 · 33 / 0 / 0 |
| 08-before | node-1 · 22 / 9 / 0 | node-2 · 29 / 1 / 0 | node-3 · 32 / 1 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 6/6 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

**256 outstanding.** Relative to B, W gained 22.85% in throughput and raised P99 by 21.79%. T gained 12.29% in throughput and raised P99 by 23.57%. W reached 530.231 writes/s against J at 543.787 with P99 at 844.343 versus 632.173 ms. T moved from 352 to 776 writes/s, reversing its relative position across rounds. All three HyperRaft probes observed paired forces. Batch size alone cannot explain the difference.

**Decision**  C warrants priority in follow-up work. A reduced single reads but regressed with preload. W exchanged throughput and tail performance in opposite directions at 128 and 256 outstanding. T used more CPU per write and had higher P99 than J in every pooled workload. Keep the three switches independent and off by default, retaining B as a control.

Repeat B, C and J on an isolated host first. Preserve bytes, durability and receipt boundaries while recording actual encode counts, allocations and CPU. If encoding falls without lower allocation or CPU per write, the hypothesis that encoding dominates remains unsupported. Separately isolate A’s cache reads, probe cost and cold fallback with identical failure positions. W needs direct counts of eligible replies and useful extra processing plus control latency and multi-group fairness checks. Those tests are **NOT RUN**.

Checkpoint tails, high group-count memory cost, device power loss and true cross-host networking remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-13-write-lookahead/final-report.en.md)

**64 fresh · PASS**　2026-12-15T00:44:40+08:00 · 422.52 s · `e94a1e095a96`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 12,288 writes plus 768 separate diagnostic traces.

**64 preloaded · PASS**　2026-12-15T00:51:50+08:00 · 368.30 s · `e94a1e095a96`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

Passing timed cases covered 12,288 writes plus 0 separate diagnostic traces.

**128 fresh · PASS**　2026-12-15T00:58:08+08:00 · 237.11 s · `e94a1e095a96`

[run.json](evidence/wide128/run.json) · [raw.zip](evidence/wide128/raw.zip) · [summary.json](evidence/wide128/summary.json) · [files.json](evidence/wide128/files.json) · [runner.py.txt](evidence/wide128/runner.py.txt) · [source-changes.zip](evidence/wide128/source-changes.zip)

Passing timed cases covered 8,192 writes plus 1,536 separate diagnostic traces.

**256 fresh · PASS**　2026-12-15T01:02:29+08:00 · 294.52 s · `e94a1e095a96`

[run.json](evidence/wide256/run.json) · [raw.zip](evidence/wide256/raw.zip) · [summary.json](evidence/wide256/summary.json) · [files.json](evidence/wide256/files.json) · [runner.py.txt](evidence/wide256/runner.py.txt) · [source-changes.zip](evidence/wide256/source-changes.zip)

Passing timed cases covered 8,192 writes plus 1,536 separate diagnostic traces.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication, Apply reads and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Each of four source archives reconstructed 800 measured input files. Validation checked 26 SHA-256 entries, CRCs on eight ZIPs, 40,960 timed writes and 3,840 separate traces, both reports, diagram values and shell syntax. Ten SVGs were rendered offline in Chromium and visually inspected. None of 650 text boxes overlapped or exceeded the canvas. Mermaid values were checked without a separate Mermaid render. The code analysis of JRaft 1.4.1 uses the prior pinned review.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-15-write-ablation/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/check-intervals.py.txt"
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6 --history 0 --inflight 64
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6 --history 4096 --inflight 64 --against "$OUT/empty"
python3 -B "$E/wide128/runner.py.txt" "$LIB" "$OUT/wide128" --built-from e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6 --history 0 --inflight 128 --against "$OUT/empty"
python3 -B "$E/wide256/runner.py.txt" "$LIB" "$OUT/wide256" --built-from e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6 --history 0 --inflight 256 --against "$OUT/empty"
```
