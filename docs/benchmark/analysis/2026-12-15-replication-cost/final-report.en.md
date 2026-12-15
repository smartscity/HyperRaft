# Replication encoding, CPU and commit persistence costs · 2026-12-15

[中文](final-report.zh-CN.md) · [Encoding](../../../engineering/Replication-Encoding-2026-12-15.md) · [Polling](../../../engineering/Write-CPU-2026-12-15.md) · [Commit persistence](../../../engineering/Commit-Carry-2026-12-15.md)

## Results at a glance

**The three changes together did not establish a general lead over JRaft.** At 64 outstanding, throughput was 9.78% lower with fresh history and 0.51% higher with preload. P99 was 31.46% and 44.80% higher respectively. The strongest isolated result was the commit policy with 4,096 preloaded transfers. Throughput rose 35.41%, mean fell 26.34% and P99 fell 3.23% versus JRaft, while CPU per write remained 44.59% higher. With all three enabled, throughput at 128 and 256 outstanding trailed JRaft by 29.85% and 28.00%. Across all four workloads, the combination never led on throughput, mean and P99 together in any of eight rounds.

**B** applies the prior C settings to this build. **E** reduces temporary copies during encoding. **C** changes polling callbacks and queue implementation. **M** changes when an append carries earlier committed progress. Each changes one option relative to B. **T** enables all three. **J** is SOFA JRaft 1.4.1. Cases ran sequentially on one shared host, in reverse order on the second pass. Two rounds per workload cannot establish sustained superiority.

**Matched timing**  One Group, three replicas, one JVM. Each case warmed up 512 transfers on a separate cluster. A fresh measured cluster started empty or preloaded and verified 4,096 transfers. The closed-loop driver issued 1,024 transfers of 29 bytes and measured issue to a committed, applied and observed result, including drain. Resource counters were on and stage probes off. Neither side used a remote client.

**Coverage**  All 36,864 timed writes passed with zero driver drops. Each case checked commit advancement, full history, agreement and calculation placement. The 2,816 diagnostic writes are excluded from timing rankings. The full 18 cases, multi-host, sustained and remote writes remain **NOT RUN**.

**Excluded attempt**  A port was in use when the J warmup fleet started in the [first 128-outstanding attempt](evidence/failed-01/run.json). The whole attempt is excluded, including 1,024 completed B writes. The 128-outstanding results come only from the two rounds of the full rerun.

Measurement began 2026-12-15 in Singapore. Reported 2026-12-15. Measured HEAD `ff2bc947f`, report HEAD `ff2bc947f`. The measured checkout had uncommitted changes. Production, build and harness SHA-256 `2da8d605c62b00c409bab5598d942727a0741e2e79a8198c1c37ccf72142e7f3` matched the checkout at report time. Each JVM used the same JAR set. Manifests retain individual hashes, arguments and source changes.

| Limit and history | ID | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Mean in flight |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 fresh | B | 407.783 | 152.984 | 148.897 | 236.093 | 258.584 | 287.957 | 2.775 | 19545.801 | 62.384 |
| 64 fresh | E | 352.892 | 178.207 | 182.227 | 262.238 | 289.849 | 290.040 | 2.871 | 20163.898 | 62.888 |
| 64 fresh | C | 346.148 | 177.352 | 168.492 | 292.982 | 332.235 | 359.449 | 2.587 | 19834.000 | 61.390 |
| 64 fresh | M | 356.874 | 174.947 | 171.057 | 240.881 | 256.943 | 257.084 | 2.466 | 19883.574 | 62.434 |
| 64 fresh | T | 353.967 | 177.130 | 183.054 | 257.982 | 285.961 | 286.062 | 2.771 | 19640.695 | 62.698 |
| 64 fresh | J | 392.329 | 161.662 | 167.160 | 213.786 | 217.533 | 217.752 | 1.714 | 16993.520 | 63.425 |
| 64 preloaded | B | 524.163 | 118.036 | 113.274 | 165.409 | 217.164 | 217.170 | 1.191 | 17993.023 | 61.870 |
| 64 preloaded | E | 509.894 | 123.634 | 127.565 | 182.601 | 224.884 | 224.895 | 1.380 | 17756.129 | 63.040 |
| 64 preloaded | C | 525.638 | 116.342 | 113.950 | 154.453 | 192.989 | 237.405 | 1.057 | 17944.816 | 61.154 |
| 64 preloaded | M | 616.821 | 101.993 | 97.258 | 166.535 | 183.019 | 183.077 | 1.075 | 17531.188 | 62.911 |
| 64 preloaded | T | 457.846 | 136.403 | 128.729 | 216.360 | 273.871 | 274.088 | 1.255 | 18086.262 | 62.451 |
| 64 preloaded | J | 455.536 | 138.469 | 148.671 | 171.892 | 189.135 | 189.841 | 0.744 | 15597.828 | 63.078 |
| 128 fresh | B | 339.594 | 362.755 | 366.278 | 472.559 | 678.450 | 678.638 | 3.814 | 19783.879 | 123.190 |
| 128 fresh | T | 372.096 | 330.060 | 328.971 | 483.712 | 520.759 | 521.143 | 3.871 | 19404.484 | 122.814 |
| 128 fresh | J | 530.409 | 233.070 | 241.804 | 283.966 | 301.015 | 301.317 | 1.924 | 16186.551 | 123.622 |
| 256 fresh | B | 392.866 | 592.910 | 604.909 | 774.435 | 796.136 | 796.310 | 2.895 | 19023.008 | 232.934 |
| 256 fresh | T | 374.845 | 619.410 | 664.420 | 791.692 | 834.478 | 834.702 | 3.317 | 18579.449 | 232.183 |
| 256 fresh | J | 520.601 | 440.106 | 476.613 | 549.277 | 575.231 | 591.940 | 2.023 | 16413.191 | 229.120 |

Each workload pools two rounds separately. Throughput divides 2,048 by summed driver seconds. Nearest-rank P99.9 is the third slowest raw request. Mean in flight is the sum of request durations divided by total driver time. CPU time and allocation deltas include the driver, transport and all three replicas. They cannot isolate encoder cost.

### Resource positions in independent probes

At 64 outstanding, independent empty-history probes used 128 requests per measured variant. H denotes each HyperRaft variant, J denotes JRaft. Mean and P99 are in milliseconds. Gaps subtract J and use J as denominator. Each request follows **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Overlaps use interval unions. Never sum percentiles. J lacks equivalent separate markers for 10 and 11, shown as N/A.

| ID | Probe mean | Probe P99 | [1](#p1) Admit | [6](#p6) Before I/O | [8](#p8) Replicate | [7](#p7) Log | [9](#p9) Handoff | [10](#p10) Queue | [11](#p11) Commit I/O | [12](#p12) Apply | [3](#p3) Compute | [4](#p4) Install | [5](#p5) Observe |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| B | 144.223 | 188.866 | 34.777 | 33.262 | 37.502 | 31.155 | 70.953 | 0.070 | 35.593 | 38.287 | 0.027 | 0.022 | 0.157 |
| E | 217.641 | 311.727 | 45.658 | 48.745 | 67.233 | 60.402 | 110.752 | 0.058 | 58.430 | 61.021 | 0.023 | 0.022 | 0.165 |
| C | 167.877 | 195.429 | 46.870 | 9.659 | 45.341 | 43.685 | 55.907 | 0.025 | 62.014 | 64.882 | 0.032 | 0.025 | 0.159 |
| M | 173.560 | 246.052 | 32.652 | 29.617 | 51.532 | 50.132 | 86.340 | 0.053 | 51.868 | 54.375 | 0.022 | 0.020 | 0.152 |
| T | 245.551 | 303.891 | 68.099 | 19.508 | 73.142 | 75.105 | 97.481 | 0.022 | 77.517 | 79.784 | 0.025 | 0.022 | 0.141 |
| J | 159.507 | 197.589 | 1.135 | 30.509 | 126.702 | 61.388 | 155.911 | N/A | N/A | 2.353 | 0.037 | 0.029 | 0.042 |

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
| 64 fresh | B / J | +3.94% | -5.37% | +18.87% | +32.24% | +61.97% | +15.02% |
| 64 fresh | E / B | -13.46% | +16.49% | +12.09% | +0.72% | +3.44% | +3.16% |
| 64 fresh | E / J | -10.05% | +10.23% | +33.24% | +33.20% | +67.55% | +18.66% |
| 64 fresh | C / B | -15.11% | +15.93% | +28.48% | +24.83% | -6.77% | +1.47% |
| 64 fresh | C / J | -11.77% | +9.71% | +52.73% | +65.07% | +51.00% | +16.72% |
| 64 fresh | M / B | -12.48% | +14.36% | -0.63% | -10.72% | -11.16% | +1.73% |
| 64 fresh | M / J | -9.04% | +8.22% | +18.12% | +18.06% | +43.90% | +17.01% |
| 64 fresh | T / B | -13.20% | +15.78% | +10.59% | -0.66% | -0.18% | +0.49% |
| 64 fresh | T / J | -9.78% | +9.57% | +31.46% | +31.37% | +61.69% | +15.58% |
| 64 preloaded | B / J | +15.07% | -14.76% | +14.82% | +14.40% | +60.22% | +15.36% |
| 64 preloaded | E / B | -2.72% | +4.74% | +3.55% | +3.56% | +15.81% | -1.32% |
| 64 preloaded | E / J | +11.93% | -10.71% | +18.90% | +18.47% | +85.54% | +13.84% |
| 64 preloaded | C / B | +0.28% | -1.43% | -11.13% | +9.32% | -11.31% | -0.27% |
| 64 preloaded | C / J | +15.39% | -15.98% | +2.04% | +25.05% | +42.10% | +15.05% |
| 64 preloaded | M / B | +17.68% | -13.59% | -15.72% | -15.70% | -9.75% | -2.57% |
| 64 preloaded | M / J | +35.41% | -26.34% | -3.23% | -3.56% | +44.59% | +12.40% |
| 64 preloaded | T / B | -12.65% | +15.56% | +26.11% | +26.21% | +5.30% | +0.52% |
| 64 preloaded | T / J | +0.51% | -1.49% | +44.80% | +44.38% | +68.71% | +15.95% |
| 128 fresh | B / J | -35.98% | +55.64% | +125.39% | +125.22% | +98.20% | +22.22% |
| 128 fresh | T / B | +9.57% | -9.01% | -23.24% | -23.21% | +1.50% | -1.92% |
| 128 fresh | T / J | -29.85% | +41.61% | +73.00% | +72.96% | +101.17% | +19.88% |
| 256 fresh | B / J | -24.54% | +34.72% | +38.40% | +34.53% | +43.14% | +15.90% |
| 256 fresh | T / B | -4.59% | +4.47% | +4.82% | +4.82% | +14.57% | -2.33% |
| 256 fresh | T / J | -28.00% | +40.74% | +45.07% | +41.01% | +64.00% | +13.20% |

The table counts the two 64-outstanding workloads separately from the two wider workloads. A three-way win requires strictly better throughput, mean and P99 together. Stretch requires at most half the mean and no worse P99. The individual E, C and M variants ran only at 64 outstanding. [Acceptance](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance)

| Limit | Variant / control | Higher rate | Lower mean | Lower P99 | Lower P99.9 | Three-way | Stretch |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B / J | 3/4 | 3/4 | 1/4 | 1/4 | 1/4 | 0/4 |
| 64 | E / B | 1/4 | 1/4 | 0/4 | 1/4 | 0/4 | 0/4 |
| 64 | E / J | 2/4 | 2/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 64 | C / B | 1/4 | 1/4 | 2/4 | 1/4 | 1/4 | 0/4 |
| 64 | C / J | 2/4 | 2/4 | 1/4 | 1/4 | 1/4 | 0/4 |
| 64 | M / B | 2/4 | 2/4 | 3/4 | 3/4 | 1/4 | 0/4 |
| 64 | M / J | 2/4 | 2/4 | 2/4 | 2/4 | 2/4 | 0/4 |
| 64 | T / B | 1/4 | 1/4 | 2/4 | 2/4 | 1/4 | 0/4 |
| 64 | T / J | 1/4 | 1/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 128 + 256 | B / J | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |
| 128 + 256 | T / B | 3/4 | 3/4 | 2/4 | 2/4 | 2/4 | 0/4 |
| 128 + 256 | T / J | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 | 0/4 |

At 64 outstanding, M beat J on throughput, mean and P99 in both rounds only with preload. The P99 margin in round two was about 0.63 ms. T led on throughput and mean in the first preloaded round, trailed on both in the second, and lost on P99 in both. Similar pooled throughput can conceal a wide tail gap. T beat B on all three in three of eight rounds. T used more CPU per write and had a higher P99 than J in every round.

### Thread CPU and commit forces

The table reports CPU microseconds per successful transfer. Process figures use [process counters](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixResources.java). Other columns use [platform thread IDs and names](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixThreadCpu.java) sampled around the resource snapshots and include snapshot overhead. Missing groups, changed membership or unavailable counters yield UNKNOWN. The thread groups are partial and cannot be summed to reconcile process CPU.

driver is the main driver thread in the same JVM. node1 through node4 group workers of the same ordinal across the three HyperRaft nodes. state groups state workers. aeron matches names containing aeron. Names identify threads, leaving individual operations on them unmeasured. J has a different set of workers. Only driver has a direct counterpart.

| Workload | ID | Process | driver | node1 | node2 | node3 | node4 | state | aeron |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 fresh | B | 2775.447 | 395.211 | 229.615 | 253.287 | 78.484 | 92.621 | 77.124 | 183.203 |
| 64 fresh | E | 2870.998 | 426.749 | 248.847 | 301.222 | 87.391 | 95.550 | 83.636 | 190.703 |
| 64 fresh | C | 2587.424 | 436.132 | 252.628 | 276.863 | 86.847 | 87.819 | 79.975 | 188.024 |
| 64 fresh | M | 2465.681 | 432.313 | 251.642 | 274.822 | 87.057 | 88.067 | 81.063 | 182.213 |
| 64 fresh | T | 2770.527 | 440.783 | 253.960 | 265.798 | 85.057 | 88.482 | 81.295 | 189.354 |
| 64 fresh | J | 1713.524 | 399.911 | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| 64 preloaded | B | 1191.464 | 274.655 | 143.553 | 150.466 | 59.083 | 60.761 | 42.022 | 137.930 |
| 64 preloaded | E | 1379.794 | 288.306 | 148.967 | 166.856 | 62.327 | 61.653 | 42.585 | 142.814 |
| 64 preloaded | C | 1056.757 | 243.726 | 122.444 | 126.460 | 48.051 | 52.429 | 35.189 | 112.545 |
| 64 preloaded | M | 1075.243 | 235.995 | 125.398 | 135.396 | 52.408 | 59.532 | 37.725 | 121.679 |
| 64 preloaded | T | 1254.586 | 295.349 | 142.952 | 143.736 | 58.320 | 55.843 | 38.392 | 129.867 |
| 64 preloaded | J | 743.652 | 376.098 | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| 128 fresh | B | 3814.229 | 671.002 | 304.054 | 320.422 | 114.234 | 102.202 | 98.345 | 246.988 |
| 128 fresh | T | 3871.357 | 676.984 | 331.810 | 334.798 | 112.470 | 115.840 | 102.484 | 252.625 |
| 128 fresh | J | 1924.397 | 394.619 | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| 256 fresh | B | 2895.314 | 711.679 | 225.988 | 244.934 | 82.000 | 89.390 | 75.617 | 196.817 |
| 256 fresh | T | 3317.164 | 732.043 | 237.676 | 234.558 | 82.175 | 88.171 | 75.191 | 193.501 |
| 256 fresh | J | 2022.684 | 485.488 | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |

| Workload | ID | Leader data | Leader metadata | Both followers data | Both followers metadata |
|---|---:|---:|---:|---:|---:|
| 64 fresh | B | 71 / 2878.226 | 6 / 246.246 | 142 / 6373.835 | 6 / 171.914 |
| 64 fresh | E | 68 / 3293.013 | 16 / 653.928 | 136 / 6775.830 | 11 / 421.553 |
| 64 fresh | C | 68 / 3276.758 | 16 / 742.373 | 136 / 7073.815 | 5 / 283.809 |
| 64 fresh | M | 65 / 3203.976 | 18 / 849.759 | 130 / 6533.350 | 3 / 194.795 |
| 64 fresh | T | 70 / 3583.133 | 8 / 418.980 | 140 / 7759.617 | 1 / 88.340 |
| 64 preloaded | B | 66 / 2082.132 | 10 / 383.735 | 132 / 4927.628 | 2 / 57.420 |
| 64 preloaded | E | 62 / 2048.344 | 10 / 375.503 | 126 / 5011.795 | 10 / 364.322 |
| 64 preloaded | C | 66 / 1980.355 | 11 / 280.726 | 134 / 5024.056 | 4 / 91.361 |
| 64 preloaded | M | 63 / 1654.605 | 13 / 391.177 | 128 / 4060.825 | 6 / 156.508 |
| 64 preloaded | T | 66 / 2571.197 | 8 / 330.479 | 132 / 5566.017 | 9 / 421.669 |
| 128 fresh | B | 63 / 4216.063 | 7 / 381.518 | 129 / 8612.618 | 0 / 0.000 |
| 128 fresh | T | 69 / 3495.745 | 8 / 357.501 | 144 / 7776.115 | 2 / 72.485 |
| 256 fresh | B | 54 / 3281.594 | 14 / 680.411 | 128 / 7506.971 | 2 / 40.593 |
| 256 fresh | T | 52 / 3357.381 | 13 / 719.107 | 128 / 8131.748 | 0 / 0.000 |

Each cell shows count / cumulative milliseconds of force operations during the 2,048 timed writes across two rounds. Follower columns group both followers. V2 carries a shared commit in a data force. A standalone commit forces metadata. Node counter deltas can include background work. Time on different nodes can overlap and cannot reconstruct individual request latency. Equivalent J measurements are unavailable.

### Settings and targets

Experimental options default off. B already reuses encodings for identical replication bodies. E reads each remaining entry length directly and copies its payload into the final body. For 32 entries of 29 bytes, the source path avoids 64 temporary arrays and 1,856 bytes of copying per encoding. Compiler optimizations and batch shape can change measured allocations. Per-write savings cannot be inferred from this example.

The [fixed allocation check](../../evidence/2026-12-15-encoding/result.txt) encoded each shape 128 times per strategy and compared every result byte for byte. Per-body thread allocation fell from 4,880 to 1,808 bytes for 32 × 29 bytes (62.95%) and from 100,208 to 33,648 bytes for 32 × 1,024 bytes (66.42%). The [check](../../evidence/2026-12-15-encoding/EncodingAllocation.java) used the same encoder source in a separate build. Core and Runtime JAR hashes differ from the timed distribution. This untimed check excludes sending, decoding and persistence.

C binds five callbacks at replica assembly. Three non-append queues use the existing inbox monitor, preserving capacity, ordering and wakeups. An [earlier profile](../../evidence/2026-12-15-replica-cpu/README.md) sampled callback allocations on node2 threads over a JVM lifetime. This study measures CPU in that worker group. Exclusive callback CPU is unknown.

B enables twelve experimental settings, including the V2 journal. Range reads and the extended paired-reply budget are off throughout. Default V1 was not measured. Each experimental property uses the `-Dhyperraft.experimental.` prefix and the value `true`. J uses none of these settings.

| ID | Enabled options |
|---|---:|
| B | `journalV2` · `orderedWrites` · `writePipeline` · `adaptiveAck` · `efficientDispatch` · `followerCoalescing` · `batchPolicy` · `multiReserve` · `commitSharing` · `replicaIdle` · `applyWakeup` · `peerFanout` |
| E | B + `compactEncoding` |
| C | B + `leanPolling` |
| M | B + `commitCarry` |
| T | B + `compactEncoding` · `leanPolling` · `commitCarry` |

All variants use the same build and a 256-write admission bound. Above 128 in flight, the driver polls again before a refill that could exceed 256 pending writes. Both engines use that rule. The study cannot isolate the effect of this shared change. Each case verifies JVM arguments, storage mode and all 17 HyperRaft switches where applicable. At 64 in flight the order is B → J → E → C → M → T and the reverse. Wider runs use B → J → T and the reverse.

M applies only at an idle leader when a current-term quorum already covers the durable tail, an append is queued and no higher-priority work intervenes. It can handle one already queued valid reply for that same tail. This may let the next append carry earlier progress. It never waits for a new reply, adds a second vote or advances commit through the new batch.

A [controlled test](../../../engineering/Commit-Carry-2026-12-15.md#correctness-evidence) arranged two valid replies through index 33 and a queued successor. M replaced a data, metadata, data force sequence with two data forces. Both durable tails reached 34 and both commit boundaries remained at 33. Committing 34 required another quorum and a metadata force without a successor. Timed cases did not record this rule firing. An enabled flag or a shared commit cannot establish activation.

Single-option trials show whole-path performance relative to B. Scheduling, run-to-run variation and other components can influence these figures. The combined effect also depends on interactions between all three changes.

One local publication can include two logical batches, up to 64 entries and 96 KiB. A Group retains one writer. Every HyperRaft arm requires local durability, effective quorum and business application before success.

Each HyperRaft logical batch and RPC remains capped at 32 entries and 48 KiB. Configured extra waiting to fill a batch is zero. Waiting for an in-flight acknowledgement and storage queueing can still occur.

The optional `EFFECTIVE_V1` setting permits two data RPCs per peer by configuration and source. Occupancy is unknown. HyperRaft uses 2, Aeron UDP, a 49,152-byte append limit and a 98,304-byte in-flight budget. JRaft uses 1, Bolt TCP, synchronous RocksDB with `syncMeta` and checks a 49,152-byte threshold before adding the next entry.

These proposed targets compare T with J on the same workload. They seek 50% more throughput, 25% lower P99 and no higher CPU per write. They are directional targets only.

| Workload | Metric | Target change | T vs J | Pooled hit | Rounds at target |
|---|---:|---:|---:|---:|---:|
| 64 fresh | Throughput | ≥+50% | -9.78% | No | 0/2 |
| 64 fresh | P99 | ≤-25% | +31.46% | No | 0/2 |
| 64 fresh | CPU/write | ≤+0% | +61.69% | No | 0/2 |
| 64 preloaded | Throughput | ≥+50% | +0.51% | No | 0/2 |
| 64 preloaded | P99 | ≤-25% | +44.80% | No | 0/2 |
| 64 preloaded | CPU/write | ≤+0% | +68.71% | No | 0/2 |
| 128 fresh | Throughput | ≥+50% | -29.85% | No | 0/2 |
| 128 fresh | P99 | ≤-25% | +73.00% | No | 0/2 |
| 128 fresh | CPU/write | ≤+0% | +101.17% | No | 0/2 |
| 256 fresh | Throughput | ≥+50% | -28.00% | No | 0/2 |
| 256 fresh | P99 | ≤-25% | +45.07% | No | 0/2 |
| 256 fresh | CPU/write | ≤+0% | +64.00% | No | 0/2 |

## Diagnostics at all twelve positions

Only the independent 64-outstanding probes are compared here. Every diagram uses the same J sample. Values are means in milliseconds.

![B / J](write-before.en.svg)

[B / J · Mermaid](write-before.en.mmd)

![E / J](write-encoding.en.svg)

[E / J · Mermaid](write-encoding.en.mmd)

![C / J](write-cpu.en.svg)

[C / J · Mermaid](write-cpu.en.mmd)

![M / J](write-commit.en.svg)

[M / J · Mermaid](write-commit.en.mmd)

![T / J](write-after.en.svg)

[T / J · Mermaid](write-after.en.mmd)

| Position | B mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 34.777 / 82.731 | 1.135 / 2.791 | +33.642 (+2963.34%) | +79.941 (+2864.65%) |
| [2 · Admission to Apply](#p2) | 109.239 / 126.419 | 158.264 / 195.985 | -49.025 (-30.98%) | -69.565 (-35.50%) |
| [3 · Computation](#p3) | 0.027 / 0.139 | 0.037 / 0.190 | -0.010 (-26.46%) | -0.051 (-26.89%) |
| [4 · Install state](#p4) | 0.022 / 0.088 | 0.029 / 0.147 | -0.006 (-22.30%) | -0.059 (-40.16%) |
| [5 · Result observed](#p5) | 0.157 / 0.552 | 0.042 / 0.136 | +0.116 (+279.12%) | +0.417 (+307.19%) |
| [6 · Before log I/O](#p6) | 33.262 / 49.124 | 30.509 / 40.090 | +2.753 (+9.02%) | +9.034 (+22.53%) |
| [7 · Leader log sync](#p7) | 31.155 / 44.513 | 61.388 / 76.899 | -30.233 (-49.25%) | -32.386 (-42.12%) |
| [8 · First send to first ACK](#p8) | 37.502 / 48.272 | 126.702 / 152.950 | -89.201 (-70.40%) | -104.678 (-68.44%) |
| [9 · Admission to handoff](#p9) | 70.953 / 89.000 | 155.911 / 192.682 | -84.959 (-54.49%) | -103.682 (-53.81%) |
| [10 · Handoff to commit I/O](#p10) | 0.070 / 0.115 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 35.593 / 45.161 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 38.287 / 51.210 | 2.353 / 7.194 | +35.934 (+1527.26%) | +44.016 (+611.85%) |

| Position | E mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 45.658 / 136.379 | 1.135 / 2.791 | +44.522 (+3921.78%) | +133.589 (+4787.11%) |
| [2 · Admission to Apply](#p2) | 171.773 / 199.306 | 158.264 / 195.985 | +13.509 (+8.54%) | +3.321 (+1.69%) |
| [3 · Computation](#p3) | 0.023 / 0.112 | 0.037 / 0.190 | -0.014 (-38.66%) | -0.078 (-40.93%) |
| [4 · Install state](#p4) | 0.022 / 0.120 | 0.029 / 0.147 | -0.007 (-22.93%) | -0.027 (-18.49%) |
| [5 · Result observed](#p5) | 0.165 / 0.488 | 0.042 / 0.136 | +0.124 (+297.53%) | +0.353 (+260.00%) |
| [6 · Before log I/O](#p6) | 48.745 / 72.112 | 30.509 / 40.090 | +18.236 (+59.77%) | +32.022 (+79.87%) |
| [7 · Leader log sync](#p7) | 60.402 / 79.293 | 61.388 / 76.899 | -0.986 (-1.61%) | +2.394 (+3.11%) |
| [8 · First send to first ACK](#p8) | 67.233 / 86.072 | 126.702 / 152.950 | -59.470 (-46.94%) | -66.878 (-43.73%) |
| [9 · Admission to handoff](#p9) | 110.752 / 129.686 | 155.911 / 192.682 | -45.159 (-28.96%) | -62.996 (-32.69%) |
| [10 · Handoff to commit I/O](#p10) | 0.058 / 0.080 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 58.430 / 85.465 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 61.021 / 87.625 | 2.353 / 7.194 | +58.668 (+2493.49%) | +80.431 (+1118.05%) |

| Position | C mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 46.870 / 79.236 | 1.135 / 2.791 | +45.735 (+4028.61%) | +76.446 (+2739.40%) |
| [2 · Admission to Apply](#p2) | 120.789 / 148.241 | 158.264 / 195.985 | -37.475 (-23.68%) | -47.744 (-24.36%) |
| [3 · Computation](#p3) | 0.032 / 0.285 | 0.037 / 0.190 | -0.004 (-11.62%) | +0.095 (+49.75%) |
| [4 · Install state](#p4) | 0.025 / 0.140 | 0.029 / 0.147 | -0.003 (-12.08%) | -0.007 (-4.52%) |
| [5 · Result observed](#p5) | 0.159 / 0.492 | 0.042 / 0.136 | +0.117 (+282.51%) | +0.356 (+262.68%) |
| [6 · Before log I/O](#p6) | 9.659 / 36.675 | 30.509 / 40.090 | -20.850 (-68.34%) | -3.415 (-8.52%) |
| [7 · Leader log sync](#p7) | 43.685 / 72.485 | 61.388 / 76.899 | -17.703 (-28.84%) | -4.413 (-5.74%) |
| [8 · First send to first ACK](#p8) | 45.341 / 74.429 | 126.702 / 152.950 | -81.361 (-64.21%) | -78.521 (-51.34%) |
| [9 · Admission to handoff](#p9) | 55.907 / 74.999 | 155.911 / 192.682 | -100.004 (-64.14%) | -117.683 (-61.08%) |
| [10 · Handoff to commit I/O](#p10) | 0.025 / 0.072 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 62.014 / 72.411 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 64.882 / 76.931 | 2.353 / 7.194 | +62.530 (+2657.62%) | +69.737 (+969.40%) |

| Position | M mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 32.652 / 94.376 | 1.135 / 2.791 | +31.517 (+2776.15%) | +91.585 (+3281.92%) |
| [2 · Admission to Apply](#p2) | 140.715 / 180.783 | 158.264 / 195.985 | -17.549 (-11.09%) | -15.201 (-7.76%) |
| [3 · Computation](#p3) | 0.022 / 0.271 | 0.037 / 0.190 | -0.015 (-41.10%) | +0.081 (+42.62%) |
| [4 · Install state](#p4) | 0.020 / 0.237 | 0.029 / 0.147 | -0.009 (-29.56%) | +0.090 (+61.22%) |
| [5 · Result observed](#p5) | 0.152 / 0.325 | 0.042 / 0.136 | +0.110 (+264.95%) | +0.189 (+139.49%) |
| [6 · Before log I/O](#p6) | 29.617 / 51.973 | 30.509 / 40.090 | -0.892 (-2.92%) | +11.883 (+29.64%) |
| [7 · Leader log sync](#p7) | 50.132 / 69.989 | 61.388 / 76.899 | -11.256 (-18.34%) | -6.910 (-8.99%) |
| [8 · First send to first ACK](#p8) | 51.532 / 58.622 | 126.702 / 152.950 | -75.171 (-59.33%) | -94.328 (-61.67%) |
| [9 · Admission to handoff](#p9) | 86.340 / 105.059 | 155.911 / 192.682 | -69.571 (-44.62%) | -87.623 (-45.48%) |
| [10 · Handoff to commit I/O](#p10) | 0.053 / 0.124 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 51.868 / 69.899 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 54.375 / 75.725 | 2.353 / 7.194 | +52.022 (+2211.03%) | +68.531 (+952.62%) |

| Position | T mean / P99 | J mean / P99 | Mean gap ms (%) | P99 gap ms (%) |
|---|---:|---:|---:|---:|
| [1 · Admission](#p1) | 68.099 / 136.515 | 1.135 / 2.791 | +66.964 (+5898.56%) | +133.725 (+4791.98%) |
| [2 · Admission to Apply](#p2) | 177.265 / 210.084 | 158.264 / 195.985 | +19.001 (+12.01%) | +14.099 (+7.19%) |
| [3 · Computation](#p3) | 0.025 / 0.149 | 0.037 / 0.190 | -0.012 (-33.13%) | -0.042 (-21.91%) |
| [4 · Install state](#p4) | 0.022 / 0.132 | 0.029 / 0.147 | -0.007 (-24.21%) | -0.015 (-9.90%) |
| [5 · Result observed](#p5) | 0.141 / 0.332 | 0.042 / 0.136 | +0.099 (+238.51%) | +0.197 (+144.97%) |
| [6 · Before log I/O](#p6) | 19.508 / 74.677 | 30.509 / 40.090 | -11.001 (-36.06%) | +34.588 (+86.27%) |
| [7 · Leader log sync](#p7) | 75.105 / 90.082 | 61.388 / 76.899 | +13.717 (+22.34%) | +13.183 (+17.14%) |
| [8 · First send to first ACK](#p8) | 73.142 / 91.533 | 126.702 / 152.950 | -53.560 (-42.27%) | -61.417 (-40.15%) |
| [9 · Admission to handoff](#p9) | 97.481 / 134.127 | 155.911 / 192.682 | -58.430 (-37.48%) | -58.555 (-30.39%) |
| [10 · Handoff to commit I/O](#p10) | 0.022 / 0.089 | N/A | N/A | N/A |
| [11 · Commit durability](#p11) | 77.517 / 90.015 | N/A | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 79.784 / 93.989 | 2.353 / 7.194 | +77.431 (+3290.96%) | +86.795 (+1206.50%) |

#### Did the two waits get shorter?

Each cell reports **mean / P99 in ms**. We join application events by request ID and storage events by log index. The analysis subtracts timestamps for each request before sorting. Issue to start of log I/O matches [1](#p1) + [6](#p6) per request. Durable commit to business computation matches [12](#p12) − [10](#p10) − [11](#p11) per request. J has no corresponding standalone durable-commit marker.

| Interval | B | E | C | M | T | J |
|---|---:|---:|---:|---:|---:|---:|
| Issue → start of log I/O | 68.039 / 127.526 | 94.403 / 200.512 | 56.529 / 79.680 | 62.269 / 114.114 | 87.607 / 138.550 | 31.644 / 42.812 |
| Included · reservation → submission | 33.124 / 48.958 | 48.593 / 71.932 | 9.526 / 36.469 | 29.466 / 51.864 | 19.392 / 74.511 | N/A |
| Included · submission → I/O | 0.138 / 0.194 | 0.152 / 0.188 | 0.132 / 0.205 | 0.151 / 0.353 | 0.116 / 0.167 | N/A |
| Durable commit → computation | 2.624 / 5.934 | 2.533 / 5.973 | 2.843 / 7.278 | 2.454 / 5.814 | 2.245 / 6.570 | N/A |
| Included · durability → notification | 0.143 / 0.453 | 0.128 / 0.177 | 0.141 / 0.201 | 0.137 / 0.210 | 0.200 / 0.310 | N/A |
| Included · notification → computation | 2.481 / 5.761 | 2.405 / 5.887 | 2.701 / 7.077 | 2.317 / 5.693 | 2.044 / 6.305 | N/A |
| Issue → computation | 144.016 / 188.705 | 217.431 / 311.617 | 167.660 / 195.245 | 173.367 / 245.884 | 245.364 / 303.656 | 159.399 / 197.436 |

Issue to I/O includes queueing and preparation. J marks entry into local log storage. H marks append entry on the storage worker. Both precede device sync. H records COMMITTED immediately before requesting Apply. The remaining interval includes earlier commands in the same batch, log reads and state-machine entry. Wakeup time alone is unknown. A running worker can see new durable progress before the notification marker. Intervals with incomplete or reversed markers are UNKNOWN.

T cut the mean pre-I/O interval [6](#p6) from B’s 33.262 to 19.508 ms. Issue to I/O still rose from 68.039 to 87.607 ms because admission took longer. T waited 73.142 ms from first send to reply versus J’s 126.702 ms. Handoff to computation took 79.784 ms versus 2.353 ms. The handoff markers differ, so compare the full issue-to-computation interval as well. T recorded 245.364 ms against J’s 159.399 ms.

#### Waiting within committed ranges and read paths

Each request maps to the first durable commit covering its index. Time to the first computation, earlier computation through installation, and intervening installation-to-next-computation gaps partition that request’s wait exactly. The first wait is weighted by the number of requests covered. Gaps include probes, decoding, scheduling and reads. They do not measure removable work. Each column shows mean / P99 in ms independently. Percentiles cannot be added.

| Limit | ID | Writes / advances | Durable to first | Earlier business | Earlier gaps | Durable to own | Individual gap |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | 128 / 5 | 0.478 / 1.205 | 0.856 / 2.099 | 1.290 / 3.307 | 2.624 / 5.934 | 0.082 / 0.255 |
| 64 | E | 128 / 5 | 0.505 / 0.562 | 0.813 / 2.235 | 1.215 / 3.175 | 2.533 / 5.973 | 0.074 / 0.225 |
| 64 | C | 128 / 6 | 0.409 / 0.646 | 1.049 / 2.731 | 1.385 / 3.900 | 2.843 / 7.278 | 0.084 / 0.385 |
| 64 | M | 128 / 5 | 0.457 / 0.653 | 0.821 / 2.454 | 1.176 / 3.040 | 2.454 / 5.814 | 0.074 / 0.157 |
| 64 | T | 128 / 6 | 0.439 / 0.977 | 0.734 / 2.661 | 1.071 / 3.356 | 2.245 / 6.570 | 0.071 / 0.169 |
| 128 | B | 512 / 17 | 0.420 / 1.504 | 0.416 / 2.281 | 0.781 / 2.907 | 1.617 / 5.820 | 0.049 / 0.198 |
| 128 | T | 512 / 16 | 0.448 / 0.643 | 0.711 / 3.082 | 1.321 / 7.043 | 2.480 / 10.632 | 0.068 / 0.279 |
| 256 | B | 512 / 16 | 0.451 / 1.084 | 0.740 / 4.792 | 0.925 / 5.518 | 2.116 / 10.973 | 0.042 / 0.175 |
| 256 | T | 512 / 16 | 0.335 / 0.676 | 0.451 / 2.354 | 0.927 / 5.173 | 1.713 / 8.087 | 0.043 / 0.164 |

| Limit | ID | Evidence | Range attempts | Fallbacks | No fallback | Single reads | Writes without a single read | Total read ms | Mean read in earlier gaps ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.300 | 0.037 |
| 64 | E | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.361 | 0.043 |
| 64 | C | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.458 | 0.043 |
| 64 | M | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.299 | 0.032 |
| 64 | T | OBSERVED | 0 | 0 | 0 | 128 | 0 | 0.275 | 0.027 |
| 128 | B | OBSERVED | 0 | 0 | 0 | 512 | 0 | 0.953 | 0.026 |
| 128 | T | OBSERVED | 0 | 0 | 0 | 512 | 0 | 1.308 | 0.040 |
| 256 | B | OBSERVED | 0 | 0 | 0 | 512 | 0 | 0.786 | 0.032 |
| 256 | T | OBSERVED | 0 | 0 | 0 | 512 | 0 | 0.669 | 0.028 |

We identify the Leader State thread from computation events and match prior reads by index. Range reads are off. We expect one individual read marker per transfer. Counts cannot establish disk hit rates. Total read time sums leader spans. The rightmost column averages per-request cumulative intersections with earlier gaps, nested in the preceding table.

At 64 outstanding each H variant recorded 128 single reads. T averaged 2.245 ms from commit durability to computation. Of this interval 1.071 ms was spent in gaps between earlier commands, including 0.027 ms in observed reads. Most of the wait from handoff to computation came before commit durability in this probe.

The [offline verifier](evidence/check-intervals.py.txt) reconstructs these waits and read markers from archived events by log index and request ID. It also checks CPU, allocation and physical force counters in the timed groups.

#### Replication and local log overlap

The next table uses per-request means in milliseconds. The two markers are local durability and the first successful ACK. These markers alone cannot qualify a term or quorum. The last column intersects the interval after both markers until handoff with other storage operations.

| ID | Admission ∩ I/O | Log ∩ replica | ACK to handoff | Both to handoff | Other I/O overlap |
|---|---:|---:|---:|---:|---:|
| B | 20.878 | 20.484 | 10.928 | 0.390 | 0.008 |
| E | 41.312 | 49.992 | 10.594 | 0.315 | 0.008 |
| C | 40.893 | 43.568 | 0.790 | 0.790 | 0.023 |
| M | 22.831 | 32.823 | 17.965 | 0.770 | 0.022 |
| T | 64.847 | 71.225 | 4.711 | 0.950 | 0.023 |
| J | N/A | 49.263 | 0.087 | 0.087 | N/A |

| ID | Admission to first send | First send to ACK | Log and replication overlap |
|---|---:|---:|---:|
| B | 22.523 | 37.502 | 20.484 |
| E | 32.925 | 67.233 | 49.992 |
| C | 9.775 | 45.341 | 43.568 |
| M | 16.843 | 51.532 | 32.823 |
| T | 19.628 | 73.142 | 71.225 |
| J | 29.122 | 126.702 | 49.263 |

### Independent diagnostics at 128 and 256 outstanding

Each wider probe uses 512 fresh writes. Only B and T have batch, replication and waiting markers here. J has timing evidence above but no wide probes, so wide stage gaps versus J are N/A for all twelve positions. No preloaded probes ran.

| 128 fresh | B mean / P99 | T mean / P99 | J gaps |
|---|---:|---:|---:|
| [1 · Admission](#p1) | 26.744 / 174.652 | 26.530 / 122.477 | N/A |
| [2 · Admission to Apply](#p2) | 329.350 / 418.052 | 310.155 / 414.396 | N/A |
| [3 · Computation](#p3) | 0.013 / 0.096 | 0.021 / 0.140 | N/A |
| [4 · Install state](#p4) | 0.010 / 0.080 | 0.013 / 0.068 | N/A |
| [5 · Result observed](#p5) | 0.152 / 0.499 | 0.260 / 1.190 | N/A |
| [6 · Before log I/O](#p6) | 69.830 / 106.492 | 56.957 / 120.731 | N/A |
| [7 · Leader log sync](#p7) | 80.692 / 107.577 | 77.038 / 123.346 | N/A |
| [8 · First send to first ACK](#p8) | 113.336 / 162.383 | 114.990 / 176.790 | N/A |
| [9 · Admission to handoff](#p9) | 248.183 / 308.845 | 225.470 / 336.842 | N/A |
| [10 · Handoff to commit I/O](#p10) | 0.019 / 0.095 | 0.035 / 0.115 | N/A |
| [11 · Commit durability](#p11) | 79.530 / 107.501 | 82.170 / 123.251 | N/A |
| [12 · Handoff to Apply](#p12) | 81.167 / 109.207 | 84.685 / 126.387 | N/A |

| 256 fresh | B mean / P99 | T mean / P99 | J gaps |
|---|---:|---:|---:|
| [1 · Admission](#p1) | 78.386 / 236.521 | 67.213 / 208.252 | N/A |
| [2 · Admission to Apply](#p2) | 538.364 / 807.941 | 580.193 / 816.559 | N/A |
| [3 · Computation](#p3) | 0.014 / 0.124 | 0.010 / 0.071 | N/A |
| [4 · Install state](#p4) | 0.010 / 0.074 | 0.009 / 0.069 | N/A |
| [5 · Result observed](#p5) | 0.142 / 0.473 | 0.133 / 0.592 | N/A |
| [6 · Before log I/O](#p6) | 80.220 / 127.146 | 76.519 / 125.904 | N/A |
| [7 · Leader log sync](#p7) | 90.009 / 126.781 | 86.676 / 127.660 | N/A |
| [8 · First send to first ACK](#p8) | 148.678 / 234.342 | 157.871 / 224.163 | N/A |
| [9 · Admission to handoff](#p9) | 447.136 / 713.252 | 488.002 / 722.541 | N/A |
| [10 · Handoff to commit I/O](#p10) | 0.037 / 0.136 | 0.029 / 0.071 | N/A |
| [11 · Commit durability](#p11) | 89.076 / 126.686 | 90.449 / 130.093 | N/A |
| [12 · Handoff to Apply](#p12) | 91.228 / 129.278 | 92.191 / 131.222 | N/A |

| Limit | ID | Issue to I/O | Durable to business | Issue to business | Mean overlap | Both to handoff |
|---|---:|---:|---:|---:|---:|---:|
| 128 | B | 96.574 / 210.962 | 1.617 / 5.820 | 356.095 / 524.693 | 57.660 | 41.586 |
| 128 | T | 83.488 / 123.708 | 2.480 / 10.632 | 336.685 / 416.425 | 67.991 | 44.230 |
| 256 | B | 158.606 / 271.408 | 2.116 / 10.973 | 616.750 / 842.338 | 18.638 | 55.511 |
| 256 | T | 143.732 / 299.102 | 1.713 / 8.087 | 647.406 / 883.314 | 12.481 | 56.548 |

### Paired batches, commit and replication windows

| Limit | ID | Logical batches | Peak reserved | Pairs during older append | Pairs during older commit | Early sends | Shared / standalone / unknown |
|---|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | 5 | 1 | 0 | 0 | 1 | 2 / 3 / 0 |
| 64 | E | 5 | 1 | 0 | 0 | 1 | 2 / 3 / 0 |
| 64 | C | 6 | 1 | 0 | 0 | 0 | 5 / 1 / 0 |
| 64 | M | 5 | 1 | 0 | 0 | 1 | 3 / 2 / 0 |
| 64 | T | 6 | 1 | 0 | 0 | 0 | 5 / 1 / 0 |
| 128 | B | 17 | 2 | 1 | 0 | 0 | 14 / 3 / 0 |
| 128 | T | 17 | 2 | 2 | 0 | 0 | 12 / 4 / 0 |
| 256 | B | 17 | 2 | 6 | 0 | 0 | 10 / 6 / 0 |
| 256 | T | 17 | 2 | 5 | 0 | 0 | 10 / 6 / 0 |

Peak reservations include adjacent batches ready for one storage submission. The stricter pair counts require a second reservation before submission of its contiguous predecessor, during an older append from I/O start to durability or an older standalone commit from handoff to durability. An early send precedes storage submission for its own batch. A shared commit can carry only an older, locally durable prefix with quorum.

| Limit | ID | Leader | Data forces | Paired forces | Max entries/force | Coverage | Sent / tracked | Max entries / bytes | Same ranges |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 64 | B | node-3 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | E | node-2 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | C | node-2 | 6 | 0 | 32 | COMPLETE | 12 / 12 | 32 / 928 | Yes |
| 64 | M | node-1 | 5 | 0 | 32 | COMPLETE | 10 / 10 | 32 / 928 | Yes |
| 64 | T | node-3 | 6 | 0 | 32 | COMPLETE | 12 / 12 | 32 / 928 | Yes |
| 128 | B | node-2 | 16 | 1 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 128 | T | node-2 | 14 | 3 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 256 | B | node-2 | 11 | 6 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |
| 256 | T | node-2 | 12 | 5 | 64 | COMPLETE | 34 / 34 | 32 / 928 | Yes |

Counts include only data-bearing send and tracking events. SENT marks the send path and TRACK records the request window. Neither is a packet capture. Correlation matches each reserved range to one data force between I/O start and durability on the same worker. Each physical force counts once.

A commit nested within a later append on the same storage thread is marked shared. A separate handoff to a storage worker is marked standalone. Ambiguous cases remain unknown. Physical metadata force counters are checked in the timed cases separately. Matching send ranges cannot establish the number of actual encodes.

In the 64-outstanding probe M had one more shared commit and one fewer standalone commit than B. Across the 2,048 fresh timed writes, however, leader metadata forces increased from 6 in B to 18 in M. The 128-write probe cannot determine sharing frequency in the two timed rounds.

#### Which standalone commits had a possible successor?

The [offline check](check-carriers.py.txt) compares each standalone submission with the issue times of requests later bound to higher indices on the same JVM clock. Each row counts commit events from one separate diagnostic.

| Outstanding | ID | Shared with data | Standalone, later request already issued | Standalone, later request still in the future | Terminal standalone |
|---|---|---:|---:|---:|---:|
| 64 | B | 2 | 2 | 0 | 1 |
| 64 | M | 3 | 0 | 1 | 1 |
| 64 | T | 5 | 0 | 0 | 1 |
| 128 | B | 14 | 2 | 0 | 1 |
| 128 | T | 12 | 3 | 0 | 1 |
| 256 | B | 10 | 5 | 0 | 1 |
| 256 | T | 10 | 5 | 0 | 1 |

At 64 outstanding, M made two standalone commits. One was terminal. At the other, index 68, the first ACK preceded submission by 17.626 ms and local durability preceded it by 0.368 ms. The earliest later request began 1.209 ms after submission. No successor was available to carry this commit. Waiting for another request would delay a qualified prefix.

In wider windows, an issued request can still be ineligible. The traces cannot establish inbox arrival, batch eligibility or control barriers at the decision. A separate diagnostic should capture the trigger, eligible work and rejection reason there. These traces cannot count uses of the new policy in timed cases.

## Mechanisms and open tests

The tables above give matched times and gaps by step. Source confirms the dependencies below. Exclusive causes of cross-engine differences remain UNKNOWN. See the trial ledger for timed cases. Unlisted isolation tests are **NOT RUN**.

S1 through S5 link to the pinned JRaft source review. That review predates the current HyperRaft [leader scheduling](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java), [commit path](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) and [state worker](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java). Each step ends with mean and P99 changes for each addition against B in this study’s independent diagnostic cases. Positive changes indicate longer intervals.

<a id="p1"></a>

**1 · Admission**  H waits for a contiguous index reservation and binding. J marks log-manager entry before index assignment and can accept work while earlier I/O is pending if capacity remains. H must preserve prefix, control priority and credit limits. Isolate reservation depth and require a shorter issue-to-I/O interval with safe failure cleanup. T waited longer than J even after including work before I/O. The markers do not isolate credits, unfinished storage or scheduling. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

Mean / P99  E/B +31.29% / +64.85% · C/B +34.77% / -4.22% · M/B -6.11% / +14.07% · T/B +95.82% / +65.01%

<a id="p2"></a>

**2 · Admission to Apply**  Computation needs local durability, a voting majority and the state worker. Admission and handoff markers differ across engines. Compare this interval with issue through computation start and require ordered execution only after commitment. Starting at admission omits T’s longer initial wait. T also trailed from the common issue marker. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  E/B +57.24% / +57.65% · C/B +10.57% / +17.26% · M/B +28.81% / +43.00% · T/B +62.27% / +66.18%

<a id="p3"></a>

**3 · Computation**  Both execute the same transfer logic. Computation was unchanged and the cause of variation is unknown. Vary temporary allocations alone and check computation P99 and exact receipts. T had a lower mean here. The observed difference does not explain its slower end-to-end result. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  E/B -16.59% / -19.20% · C/B +20.17% / +104.84% · M/B -19.91% / +95.09% · T/B -9.08% / +6.81%

<a id="p4"></a>

**4 · Install state**  Both install immutable state with receipts and an outbox. Empty-history probes cannot reveal the cost of large histories. Preserve atomic visibility and vary the history layout alone, then test installation and replay after the same preload. T had a lower installation mean. Preloaded cases had no stage measurements to localize the gap. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  E/B -0.81% / +36.22% · C/B +13.16% / +59.55% · M/B -9.34% / +169.40% · T/B -2.46% / +50.57%

<a id="p5"></a>

**5 · Result observed**  H polls commit, Apply and receipts. J completes from a state-machine callback. Both need driver observation. At the same success boundary, test bounded notification alone for lower CPU and delivery tails while checking missed signals and stop. Mean observation took longer in T by less than 0.1 ms. Wall time does not identify polling CPU. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

Mean / P99  E/B +4.86% / -11.59% · C/B +0.89% / -10.93% · M/B -3.74% / -41.18% · T/B -10.71% / -39.84%

<a id="p6"></a>

**6 · Before log I/O**  H waits from reservation until a storage worker starts. The prior operation can still own the log. J can combine several tasks on the disk consumer. Compare reservation to submission with submission to I/O and prioritize the longer interval while preserving one writer and backpressure. This interval was shorter in T than in J. Most of it preceded submission, limiting the benefit of faster worker pickup alone. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  E/B +46.55% / +46.80% · C/B -70.96% / -25.34% · M/B -10.96% / +5.80% · T/B -41.35% / +52.02%

<a id="p7"></a>

**7 · Leader log sync**  H V2 writes publication bounds and records together. Two logical batches may share one force. J uses synchronous RocksDB batches. The same request cap allows different physical batch sizes. Check force counts, elapsed times, range coverage and crash recovery. T had a higher mean than J while B had a lower one. Variation within the same format precludes a storage-engine ranking. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

Mean / P99  E/B +93.87% / +78.14% · C/B +40.22% / +62.84% · M/B +60.91% / +57.23% · T/B +141.07% / +102.37%

<a id="p8"></a>

**8 · First send to first ACK**  Waiting for the first successful reply includes transport, follower queueing and persistence, and reply scheduling. H uses Aeron and J uses Bolt. E trims temporary payload copies. The send marker does not isolate encoding. Measure allocation and CPU per actual encode and recheck byte identity, retries and independent peer acknowledgements before attributing end-to-end cost. T took less time than J to receive a first successful reply and more than B. E alone was also slower than B. No exclusive encoding boundary was captured. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  E/B +79.28% / +78.31% · C/B +20.91% / +54.19% · M/B +37.41% / +21.44% · T/B +95.04% / +89.62%

<a id="p9"></a>

**9 · Admission to handoff**  H bounds commit by term, quorum and local durability. J advances through BallotBox. An early reply may still wait on leader storage. Assess scheduling changes from the later of local durability and first successful reply to handoff. Never use the first reply alone to qualify a commit. T reached handoff sooner after admission than J but still owed durable progress. Read this alongside step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

Mean / P99  E/B +56.09% / +45.72% · C/B -21.21% / -15.73% · M/B +21.69% / +18.04% · T/B +37.39% / +50.71%

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone H commits need a storage task. Shared commits reuse an active task. J lacks an equivalent standalone task. Hold the sharing fraction fixed when comparing worker queues, group fairness and drain on close. T averaged under 0.1 ms here. There is no separate J marker for a cross-engine gap. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  E/B -17.39% / -30.58% · C/B -63.68% / -37.37% · M/B -23.87% / +7.97% · T/B -68.14% / -22.55%

<a id="p11"></a>

**11 · Commit durability**  H persists committed progress before business execution. M tries to carry eligible prior progress in a later append, which must still become durable. J has no independent commit-index force per normal advance, though it persists logs and term data. Compare M with B on standalone forces, computation start and restart bounds. Check for waiting shifted ahead of handoff. The mean was higher in T than in B. Shared commits also wait for the data force. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  E/B +64.16% / +89.25% · C/B +74.23% / +60.34% · M/B +45.72% / +54.78% · T/B +117.79% / +99.32%

<a id="p12"></a>

**12 · Handoff to Apply**  H executes in order on a state worker after durable commit progress. J can coalesce commits in FSMCaller. Earlier commands also contribute to this wait. Vary wakeup timing and compare first waits, intervening gaps and probe-free P99, preserving order, failure index and drain on close. T trailed J from handoff to computation. T’s interval after durability was much shorter than this span, so the full wait cannot be attributed to state-worker scheduling. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

Mean / P99  E/B +59.38% / +71.11% · C/B +69.46% / +50.23% · M/B +42.02% / +47.87% · T/B +108.38% / +83.54%

## Trial ledger and acceptance

### 64 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 446.737 | 139.162 | 260.016 | 287.958 | 3.223 | 19360.297 | 64 | 1024 |
| 02-jraft | 1 | J | 395.627 | 160.400 | 217.565 | 217.986 | 1.833 | 16925.781 | 64 | 1024 |
| 03-encoding | 1 | E | 363.992 | 173.213 | 274.645 | 274.800 | 2.331 | 20362.984 | 64 | 1024 |
| 04-cpu | 1 | C | 354.064 | 176.065 | 359.351 | 359.451 | 2.785 | 19724.406 | 64 | 1024 |
| 05-commit | 1 | M | 364.259 | 173.834 | 245.661 | 245.784 | 2.602 | 19682.906 | 64 | 1024 |
| 06-after | 1 | T | 343.561 | 182.025 | 286.028 | 286.186 | 3.095 | 19954.492 | 64 | 1024 |
| 07-after | 2 | T | 365.023 | 172.234 | 245.881 | 276.904 | 2.446 | 19326.898 | 64 | 1024 |
| 08-commit | 2 | M | 349.782 | 176.060 | 257.058 | 257.184 | 2.329 | 20084.242 | 64 | 1024 |
| 09-cpu | 2 | C | 338.579 | 178.638 | 332.230 | 332.382 | 2.390 | 19943.594 | 64 | 1024 |
| 10-encoding | 2 | E | 342.449 | 183.201 | 289.920 | 290.040 | 3.411 | 19964.812 | 64 | 1024 |
| 11-jraft | 2 | J | 389.086 | 162.923 | 188.896 | 202.940 | 1.594 | 17061.258 | 64 | 1024 |
| 12-before | 2 | B | 375.077 | 166.805 | 258.581 | 258.729 | 2.328 | 19731.305 | 64 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | +12.92% | -13.24% | +19.51% | +32.10% |
| 1 | E / B | -18.52% | +24.47% | +5.63% | -4.57% |
| 1 | E / J | -8.00% | +7.99% | +26.24% | +26.06% |
| 1 | C / B | -20.74% | +26.52% | +38.20% | +24.83% |
| 1 | C / J | -10.51% | +9.77% | +65.17% | +64.90% |
| 1 | M / B | -18.46% | +24.91% | -5.52% | -14.65% |
| 1 | M / J | -7.93% | +8.38% | +12.91% | +12.75% |
| 1 | T / B | -23.10% | +30.80% | +10.00% | -0.62% |
| 1 | T / J | -13.16% | +13.48% | +31.47% | +31.29% |
| 2 | T / B | -2.68% | +3.26% | -4.91% | +7.02% |
| 2 | T / J | -6.18% | +5.72% | +30.17% | +36.45% |
| 2 | M / B | -6.74% | +5.55% | -0.59% | -0.60% |
| 2 | M / J | -10.10% | +8.06% | +36.08% | +26.73% |
| 2 | C / B | -9.73% | +7.09% | +28.48% | +28.47% |
| 2 | C / J | -12.98% | +9.65% | +75.88% | +63.78% |
| 2 | E / B | -8.70% | +9.83% | +12.12% | +12.10% |
| 2 | E / J | -11.99% | +12.45% | +53.48% | +42.92% |
| 2 | B / J | -3.60% | +2.38% | +36.89% | +27.49% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-2 | 37 / 31.839 | 1 / 18.663 | 0 / N/A |
| 03-encoding | node-2 | 35 / 46.508 | 8 / 35.361 | 0 / N/A |
| 04-cpu | node-1 | 34 / 47.723 | 6 / 48.554 | 0 / N/A |
| 05-commit | node-2 | 31 / 44.493 | 13 / 41.592 | 0 / N/A |
| 06-after | node-1 | 35 / 52.539 | 4 / 58.505 | 0 / N/A |
| 07-after | node-1 | 35 / 49.837 | 4 / 46.240 | 0 / N/A |
| 08-commit | node-1 | 34 / 53.668 | 5 / 61.812 | 0 / N/A |
| 09-cpu | node-1 | 34 / 48.652 | 10 / 45.105 | 0 / N/A |
| 10-encoding | node-1 | 33 / 50.462 | 8 / 46.380 | 0 / N/A |
| 12-before | node-1 | 34 / 50.005 | 5 / 45.517 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 11.072 | 0.040 | 71 / 40.538 | 6 / 41.041 | 0 / N/A |
| E | 7.522 | 0.094 | 68 / 48.427 | 16 / 40.871 | 0 / N/A |
| C | 8.282 | 0.046 | 68 / 48.188 | 16 / 46.398 | 0 / N/A |
| M | 2.708 | 0.087 | 65 / 49.292 | 18 / 47.209 | 0 / N/A |
| T | 7.879 | 0.041 | 70 / 51.188 | 8 / 52.372 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 37 / 2 / 0 | node-2 · 37 / 1 / 0 | node-3 · 37 / 4 / 0 |
| 03-encoding | node-1 · 35 / 4 / 0 | node-2 · 35 / 8 / 0 | node-3 · 35 / 5 / 0 |
| 04-cpu | node-1 · 34 / 6 / 0 | node-2 · 34 / 2 / 0 | node-3 · 34 / 0 / 0 |
| 05-commit | node-1 · 31 / 1 / 0 | node-2 · 31 / 13 / 0 | node-3 · 31 / 0 / 0 |
| 06-after | node-1 · 35 / 4 / 0 | node-2 · 35 / 0 / 0 | node-3 · 35 / 1 / 0 |
| 07-after | node-1 · 35 / 4 / 0 | node-2 · 35 / 0 / 0 | node-3 · 35 / 0 / 0 |
| 08-commit | node-1 · 34 / 5 / 0 | node-2 · 34 / 1 / 0 | node-3 · 34 / 1 / 0 |
| 09-cpu | node-1 · 34 / 10 / 0 | node-2 · 34 / 2 / 0 | node-3 · 34 / 1 / 0 |
| 10-encoding | node-1 · 33 / 8 / 0 | node-2 · 33 / 1 / 0 | node-3 · 33 / 1 / 0 |
| 12-before | node-1 · 34 / 5 / 0 | node-2 · 34 / 0 / 0 | node-3 · 34 / 0 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 10/10 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

Against B, E increased process allocation per write by 3.16% and lost 13.46% throughput. C reduced process CPU per write by 6.77% while node2 rose from 253.287 to 276.863 µs per write and P99 rose 28.48%. Leader metadata force time in M increased from about 246 to 850 ms in total and throughput fell 12.48%. T recorded 70 leader data forces against B’s 71, but mean force duration rose from about 40.54 to 51.19 ms. These observations lack request-aligned device evidence for exclusive attribution.

### 64 preloaded

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 454.008 | 134.704 | 217.168 | 217.171 | 1.213 | 18681.258 | 64 | 5120 |
| 02-jraft | 1 | J | 449.805 | 140.001 | 189.734 | 189.849 | 0.761 | 15711.211 | 64 | 5120 |
| 03-encoding | 1 | E | 468.575 | 134.688 | 224.890 | 224.896 | 1.310 | 18045.273 | 64 | 5120 |
| 04-cpu | 1 | C | 460.214 | 130.951 | 192.994 | 237.405 | 1.029 | 18303.430 | 64 | 5120 |
| 05-commit | 1 | M | 562.513 | 110.819 | 183.071 | 183.079 | 1.160 | 17850.500 | 64 | 5120 |
| 06-after | 1 | T | 489.711 | 128.347 | 216.360 | 216.547 | 1.066 | 17763.086 | 64 | 5120 |
| 07-after | 2 | T | 429.873 | 144.458 | 274.082 | 274.089 | 1.443 | 18409.438 | 64 | 5120 |
| 08-commit | 2 | M | 682.738 | 93.167 | 172.622 | 172.630 | 0.991 | 17211.875 | 64 | 5120 |
| 09-cpu | 2 | C | 612.746 | 101.734 | 149.617 | 149.838 | 1.084 | 17586.203 | 64 | 5120 |
| 10-encoding | 2 | E | 559.204 | 112.580 | 182.585 | 182.706 | 1.449 | 17466.984 | 64 | 5120 |
| 11-jraft | 2 | J | 461.415 | 136.937 | 173.255 | 173.382 | 0.726 | 15484.445 | 64 | 5120 |
| 12-before | 2 | B | 619.963 | 101.367 | 168.975 | 168.980 | 1.170 | 17304.789 | 64 | 5120 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | +0.93% | -3.78% | +14.46% | +14.39% |
| 1 | E / B | +3.21% | -0.01% | +3.56% | +3.56% |
| 1 | E / J | +4.17% | -3.79% | +18.53% | +18.46% |
| 1 | C / B | +1.37% | -2.79% | -11.13% | +9.32% |
| 1 | C / J | +2.31% | -6.46% | +1.72% | +25.05% |
| 1 | M / B | +23.90% | -17.73% | -15.70% | -15.70% |
| 1 | M / J | +25.06% | -20.84% | -3.51% | -3.57% |
| 1 | T / B | +7.86% | -4.72% | -0.37% | -0.29% |
| 1 | T / J | +8.87% | -8.32% | +14.03% | +14.06% |
| 2 | T / B | -30.66% | +42.51% | +62.20% | +62.20% |
| 2 | T / J | -6.84% | +5.49% | +58.20% | +58.08% |
| 2 | M / B | +10.13% | -8.09% | +2.16% | +2.16% |
| 2 | M / J | +47.97% | -31.96% | -0.37% | -0.43% |
| 2 | C / B | -1.16% | +0.36% | -11.46% | -11.33% |
| 2 | C / J | +32.80% | -25.71% | -13.64% | -13.58% |
| 2 | E / B | -9.80% | +11.06% | +8.05% | +8.12% |
| 2 | E / J | +21.19% | -17.79% | +5.39% | +5.38% |
| 2 | B / J | +34.36% | -25.98% | -2.47% | -2.54% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 33 / 37.623 | 6 / 42.713 | 0 / N/A |
| 03-encoding | node-1 | 31 / 39.069 | 5 / 45.347 | 0 / N/A |
| 04-cpu | node-1 | 33 / 37.172 | 5 / 29.962 | 0 / N/A |
| 05-commit | node-3 | 31 / 26.984 | 7 / 34.128 | 0 / N/A |
| 06-after | node-2 | 33 / 36.414 | 2 / 37.208 | 0 / N/A |
| 07-after | node-3 | 33 / 41.501 | 6 / 42.677 | 0 / N/A |
| 08-commit | node-1 | 32 / 25.565 | 6 / 25.380 | 0 / N/A |
| 09-cpu | node-2 | 33 / 22.839 | 6 / 21.819 | 0 / N/A |
| 10-encoding | node-2 | 31 / 27.007 | 5 / 29.754 | 0 / N/A |
| 12-before | node-2 | 33 / 25.472 | 4 / 31.864 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 3.237 | 0.034 | 66 / 31.547 | 10 / 38.373 | 0 / N/A |
| E | 0.279 | 0.028 | 62 / 33.038 | 10 / 37.550 | 0 / N/A |
| C | 3.002 | 0.021 | 66 / 30.005 | 11 / 25.521 | 0 / N/A |
| M | 1.390 | 0.026 | 63 / 26.264 | 13 / 30.091 | 0 / N/A |
| T | 4.474 | 0.022 | 66 / 38.958 | 8 / 41.310 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 33 / 6 / 0 | node-2 · 33 / 0 / 0 | node-3 · 33 / 1 / 0 |
| 03-encoding | node-1 · 31 / 5 / 0 | node-2 · 31 / 1 / 0 | node-3 · 31 / 1 / 0 |
| 04-cpu | node-1 · 33 / 5 / 0 | node-2 · 33 / 0 / 0 | node-3 · 33 / 0 / 0 |
| 05-commit | node-1 · 32 / 1 / 0 | node-2 · 32 / 3 / 0 | node-3 · 31 / 7 / 0 |
| 06-after | node-1 · 33 / 0 / 0 | node-2 · 33 / 2 / 0 | node-3 · 33 / 1 / 0 |
| 07-after | node-1 · 33 / 4 / 0 | node-2 · 33 / 4 / 0 | node-3 · 33 / 6 / 0 |
| 08-commit | node-1 · 32 / 6 / 0 | node-2 · 32 / 1 / 0 | node-3 · 32 / 1 / 0 |
| 09-cpu | node-1 · 34 / 1 / 0 | node-2 · 33 / 6 / 0 | node-3 · 34 / 3 / 0 |
| 10-encoding | node-1 · 32 / 4 / 0 | node-2 · 31 / 5 / 0 | node-3 · 32 / 4 / 0 |
| 12-before | node-1 · 33 / 0 / 0 | node-2 · 33 / 4 / 0 | node-3 · 33 / 1 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 10/10 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

E cut allocation by 1.32% relative to B while CPU rose 15.81%. C cut process CPU by 11.31% and node2 fell from 150.466 to 126.460 µs per write, yet P99.9 rose 9.32%. M gained 17.68% in throughput. Leader data forces fell from 66 to 63 and averaged about 26.26 ms against 31.55 ms. Metadata forces rose from 10 to 13, so fewer standalone forces cannot explain this gain. T recorded only 8 metadata forces but P99 rose 26.11%.

### 128 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 363.717 | 334.768 | 419.013 | 419.121 | 2.820 | 19672.586 | 128 | 1024 |
| 02-jraft | 1 | J | 526.520 | 234.448 | 283.223 | 283.328 | 1.777 | 16162.859 | 128 | 1024 |
| 03-after | 1 | T | 402.419 | 305.444 | 431.619 | 431.725 | 3.696 | 18951.281 | 128 | 1024 |
| 04-after | 2 | T | 346.023 | 354.676 | 520.938 | 521.145 | 4.047 | 19857.688 | 128 | 1024 |
| 05-jraft | 2 | J | 534.357 | 231.691 | 301.193 | 301.323 | 2.072 | 16210.242 | 128 | 1024 |
| 06-before | 2 | B | 318.472 | 390.743 | 678.576 | 678.643 | 4.809 | 19895.172 | 128 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | -30.92% | +42.79% | +47.94% | +47.93% |
| 1 | T / B | +10.64% | -8.76% | +3.01% | +3.01% |
| 1 | T / J | -23.57% | +30.28% | +52.40% | +52.38% |
| 2 | T / B | +8.65% | -9.23% | -23.23% | -23.21% |
| 2 | T / J | -35.25% | +53.08% | +72.96% | +72.95% |
| 2 | B / J | -40.40% | +68.65% | +125.30% | +125.22% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 32 / 63.626 | 2 / 57.954 | 0 / N/A |
| 03-after | node-2 | 31 / 51.769 | 3 / 49.622 | 0 / N/A |
| 04-after | node-2 | 38 / 49.760 | 5 / 41.727 | 0 / N/A |
| 06-before | node-1 | 31 / 70.324 | 5 / 53.122 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 9.420 | 0.098 | 63 / 66.922 | 7 / 54.503 | 0 / N/A |
| T | 17.253 | 0.072 | 69 / 50.663 | 8 / 44.688 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 32 / 2 / 0 | node-2 · 32 / 0 / 0 | node-3 · 32 / 0 / 0 |
| 03-after | node-1 · 33 / 0 / 0 | node-2 · 31 / 3 / 0 | node-3 · 33 / 1 / 0 |
| 04-after | node-1 · 40 / 0 / 0 | node-2 · 38 / 5 / 0 | node-3 · 38 / 1 / 0 |
| 06-before | node-1 · 31 / 5 / 0 | node-2 · 32 / 0 / 0 | node-3 · 33 / 0 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 4/4 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

T improved throughput and mean over B in both rounds. Pooled throughput rose 9.57% and P99 fell 23.24%, although first-round P99 rose from 419.01 to 431.62 ms. Across both rounds leader data forces increased from 63 to 69 while total force time fell from about 4,216 to 3,496 ms. T still trailed J by 29.85% in throughput and used 101.17% more CPU per transfer. No single-option tests at this width can attribute the change.

### 256 fresh

| Case | Round | ID | Writes/s | Mean ms | P99 ms | P99.9 ms | CPU ms/write | Allocated B/write | Peak in flight | Verified history |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 01-before | 1 | B | 415.212 | 566.959 | 795.318 | 795.347 | 2.909 | 18864.938 | 256 | 1024 |
| 02-jraft | 1 | J | 488.783 | 465.608 | 591.799 | 591.954 | 2.203 | 16566.070 | 256 | 1024 |
| 03-after | 1 | T | 361.916 | 639.003 | 834.487 | 834.809 | 3.459 | 18749.102 | 256 | 1024 |
| 04-after | 2 | T | 388.732 | 599.817 | 745.320 | 745.321 | 3.175 | 18409.797 | 256 | 1024 |
| 05-jraft | 2 | J | 556.849 | 414.605 | 535.034 | 535.074 | 1.843 | 16260.312 | 256 | 1024 |
| 06-before | 2 | B | 372.802 | 618.861 | 796.307 | 796.310 | 2.881 | 19181.078 | 256 | 1024 |

| Round | Variant / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|
| 1 | B / J | -15.05% | +21.77% | +34.39% | +34.36% |
| 1 | T / B | -12.84% | +12.71% | +4.92% | +4.96% |
| 1 | T / J | -25.96% | +37.24% | +41.01% | +41.03% |
| 2 | T / B | +4.27% | -3.08% | -6.40% | -6.40% |
| 2 | T / J | -30.19% | +44.67% | +39.30% | +39.29% |
| 2 | B / J | -33.05% | +49.27% | +48.83% | +48.82% |

| Case | Write leader | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 27 / 53.995 | 8 / 45.323 | 0 / N/A |
| 03-after | node-1 | 26 / 66.470 | 7 / 59.873 | 0 / N/A |
| 04-after | node-2 | 26 / 62.660 | 6 / 50.000 | 0 / N/A |
| 06-before | node-1 | 27 / 67.546 | 6 / 52.971 | 0 / N/A |

| ID | Append ms/request | Queue ms/task | Data | Standalone commit | Directory |
|---|---:|---:|---:|---:|---:|
| B | 33.947 | 0.058 | 54 / 60.770 | 14 / 48.601 | 0 / N/A |
| T | 33.039 | 0.052 | 52 / 64.565 | 13 / 55.316 | 0 / N/A |

| Case | Node 1 | Node 2 | Node 3 |
|---|---:|---:|---:|
| 01-before | node-1 · 27 / 8 / 0 | node-2 · 32 / 1 / 0 | node-3 · 33 / 1 / 0 |
| 03-after | node-1 · 26 / 7 / 0 | node-2 · 32 / 0 / 0 | node-3 · 33 / 0 / 0 |
| 04-after | node-1 · 31 / 0 / 0 | node-2 · 26 / 6 / 0 | node-3 · 32 / 0 / 0 |
| 06-before | node-1 · 27 / 6 / 0 | node-2 · 32 / 0 / 0 | node-3 · 31 / 0 / 0 |

Node columns give data, metadata and directory force deltas across the timed interval.

The unique node with 1,024 append observations identifies the write leader. Sampled roles before and after measurement agreed in 4/4 cases. JRaft lacks equivalent counters. Force cells report count / mean ms for data, standalone commits and directories. Zero counts have no mean. Queue means use weighted deltas across all nodes.

T lost to B on all three measures in round one and won all three in round two. Pooled throughput fell 4.59%. Allocation per write fell 2.33% while CPU increased 14.57%. In the independent probes T reached local I/O about 15 ms sooner on average, but computation started about 31 ms later. Both probes recorded 10 shared and 6 standalone commits. The longer wait cannot be attributed exclusively to replication or the device.

**Decision**  Keep all three options off by default. E has a measured local allocation benefit and lost throughput on both 64-outstanding workloads. C showed CPU savings with tail risk. M warrants a separate preloaded retest. Fewer forces have not been established as the reason for its gain.

**Next tests, NOT RUN.** In independent diagnostics record when M accepts a second reply, why it skips one, and the matching force. Check P99 from issue to computation. Count actual encodes and per-call thread allocation in E. Separate callback reuse from queue locking in C. Keep the default policy if whole-process CPU or tail latency regresses despite local gains.

Checkpoint tails, high group-count memory cost, device power loss and true cross-host networking remain unverified.

## Evidence and reproduction

[中文](final-report.zh-CN.md) · [Validation](evidence/validation.json) · [Checksums](evidence/SHA256SUMS) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/jraft-source-review.json) · [Prior independent report](../2026-12-15-write-ablation/final-report.en.md)

**failed-01 · FAILED**　2026-12-15T10:36:54+08:00 · 21.87 s · `2da8d605c62b`

[run.json](evidence/failed-01/run.json) · [raw.zip](evidence/failed-01/raw.zip) · [summary.json](evidence/failed-01/summary.json) · [files.json](evidence/failed-01/files.json) · [runner.py.txt](evidence/failed-01/runner.py.txt) · [source-changes.zip](evidence/failed-01/source-changes.zip)

Passing timed cases covered 1,024 writes plus 0 separate diagnostic traces.

In the initial 128-outstanding attempt, [02-jraft.log](evidence/failed-01/raw.zip) records `java.net.BindException: Address already in use`. The error reached [NormalMatrixCase](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java) at line 48 via `JraftMatrixFleet` while opening the warmup fleet. The process occupying the port is unknown. All records are retained and all timings discarded. The 256-outstanding case ran independently before 128 was restarted in full. The rerun manifest references this failure via `retryOf`.

| Case | Status | Failure or location |
|---|---:|---:|
| 01-before | PASS | — |
| 02-jraft | FAILED | java.lang.IllegalStateException: matrix JRaft startup failed |
| 03-after | NOT RUN | — |
| 04-after | NOT RUN | — |
| 05-jraft | NOT RUN | — |
| 06-before | NOT RUN | — |
| 07-diag-before | NOT RUN | — |
| 08-diag-after | NOT RUN | — |

**64 fresh · PASS**　2026-12-15T10:24:49+08:00 · 380.26 s · `2da8d605c62b`

[run.json](evidence/empty/run.json) · [raw.zip](evidence/empty/raw.zip) · [summary.json](evidence/empty/summary.json) · [files.json](evidence/empty/files.json) · [runner.py.txt](evidence/empty/runner.py.txt) · [source-changes.zip](evidence/empty/source-changes.zip)

Passing timed cases covered 12,288 writes plus 768 separate diagnostic traces.

**64 preloaded · PASS**　2026-12-15T10:31:13+08:00 · 328.40 s · `2da8d605c62b`

[run.json](evidence/history/run.json) · [raw.zip](evidence/history/raw.zip) · [summary.json](evidence/history/summary.json) · [files.json](evidence/history/files.json) · [runner.py.txt](evidence/history/runner.py.txt) · [source-changes.zip](evidence/history/source-changes.zip)

Passing timed cases covered 12,288 writes plus 0 separate diagnostic traces.

**128 fresh · PASS**　2026-12-15T10:41:05+08:00 · 163.50 s · `2da8d605c62b`

[run.json](evidence/wide128/run.json) · [raw.zip](evidence/wide128/raw.zip) · [summary.json](evidence/wide128/summary.json) · [files.json](evidence/wide128/files.json) · [runner.py.txt](evidence/wide128/runner.py.txt) · [source-changes.zip](evidence/wide128/source-changes.zip)

Passing timed cases covered 6,144 writes plus 1,024 separate diagnostic traces.

**256 fresh · PASS**　2026-12-15T10:37:35+08:00 · 199.51 s · `2da8d605c62b`

[run.json](evidence/wide256/run.json) · [raw.zip](evidence/wide256/raw.zip) · [summary.json](evidence/wide256/summary.json) · [files.json](evidence/wide256/files.json) · [runner.py.txt](evidence/wide256/runner.py.txt) · [source-changes.zip](evidence/wide256/source-changes.zip)

Passing timed cases covered 6,144 writes plus 1,024 separate diagnostic traces.

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap

Checked raw intentions, zero drops, commit deltas, full history, agreement, calculation placement and effective window. Recorrelated independent diagnostics from events. Archives retain matrix, account, environment, logs and relevant write, replication, Apply reads and force events with local home paths masked. Binary JFR and temporary databases are excluded. Preemption, GC, probe overhead and network costs are not individually attributed.

Validation checked 5 source archives, 32 SHA-256 entries and CRCs on 10 ZIPs. The main measured set covers 804 source and build inputs. Checks covered 36,864 timed writes and 2,816 separate traces, both reports, diagram values and shell syntax. Ten SVGs were rendered offline in Chromium and visually inspected. None of 650 text boxes overlapped or exceeded the canvas. Mermaid values were checked without a separate Mermaid render. The code analysis of JRaft 1.4.1 uses the prior pinned review.

The commands reproduce the included workloads only. They do not attempt to recreate the port collision. Each workload has a separate 600-second budget.

Restore a separate checkout of the measured HEAD. Extract the source changes with relative paths, apply listed deletions and keep CRLF endings for `gradlew.bat`. Build `installDist` with JDK 21, set `LIB` to its lib directory and verify JAR hashes. Use the following from the repository root.

```sh
E="$PWD/docs/benchmark/analysis/2026-12-15-replication-cost/evidence"
(cd "$E" && shasum -a 256 -c SHA256SUMS)
python3 -B "$E/check-intervals.py.txt"
python3 -B "$E/empty/runner.py.txt" --fingerprint
```

```sh
OUT="$(mktemp -d /tmp/hyperraft-compare.XXXXXXXX)"
python3 -B "$E/empty/runner.py.txt" "$LIB" "$OUT/empty" --built-from 2da8d605c62b00c409bab5598d942727a0741e2e79a8198c1c37ccf72142e7f3 --history 0 --inflight 64
python3 -B "$E/history/runner.py.txt" "$LIB" "$OUT/history" --built-from 2da8d605c62b00c409bab5598d942727a0741e2e79a8198c1c37ccf72142e7f3 --history 4096 --inflight 64 --against "$OUT/empty"
python3 -B "$E/wide256/runner.py.txt" "$LIB" "$OUT/wide256" --built-from 2da8d605c62b00c409bab5598d942727a0741e2e79a8198c1c37ccf72142e7f3 --history 0 --inflight 256 --against "$OUT/empty"
python3 -B "$E/wide128/runner.py.txt" "$LIB" "$OUT/wide128" --built-from 2da8d605c62b00c409bab5598d942727a0741e2e79a8198c1c37ccf72142e7f3 --history 0 --inflight 128 --against "$OUT/empty"
```
