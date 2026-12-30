# Aeron receive continuity and follower persistence

## End-to-end results and critical positions

**Keep the existing compact configuration and roll back receive bursts.** Ready pairs with compact encoding led JRaft in all three full runs, 9,163 vs 8,758 TPS (+4.62%). It led in only one second window and trailed by 2.14% across second windows. Timed trials are paused. No long-run advantage, strict durability parity or 50% gain is established.

This public report replays the original measurements with identifying data removed. The retained sources match local evidence revision `e3fb01a9`. No new timing or production release.

Measured 2026-12-30 on isolated base `1339f25afcbebc0baee029570871d68655c9f4fe`. Coordinated writes with two slots and readyPairs form the reference. Compact adds compactRun. Receive burst adds the measured patch and mediaBurst. These switches have the prefix hyperraft.experimental and default off. The patch reuses the existing negotiated codec and changes no wire format. Release is not authorized.

One host and three voter JVMs. Each arm scored 49,152 of 196,608 transactions. Receive burst beat JRaft in 2/3 full runs and 0/3 second windows. Internal probes ran separately for 98,304 transactions.

TPS uses total requests over total elapsed time. Latency in ms covers issue to callback. Receipts are verified separately. Percentiles use pooled nearest ranks. CPU is µs/tx across three JVMs. Deltas subtract the named control from the receive burst.

| Engine | TPS | Mean | P50 | P95 | P99 | P99.9 | CPU |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 8821.143 | 21.340 | 20.296 | 33.128 | 41.229 | 48.493 | 183.919 |
| Compact | 9162.588 | 20.510 | 19.252 | 31.772 | 42.086 | 53.094 | 177.612 |
| Receive burst | 9070.111 | 20.772 | 19.339 | 34.551 | 41.507 | 54.357 | 184.937 |
| JRaft | 8758.379 | 21.320 | 18.550 | 37.841 | 52.522 | 70.461 | 182.088 |
| Δ Ready pairs | +248.969 (+2.82%) | -0.568 (-2.66%) | -0.957 (-4.71%) | +1.423 (+4.30%) | +0.278 (+0.68%) | +5.865 (+12.09%) | +1.017 (+0.55%) |
| Δ Compact | -92.477 (-1.01%) | +0.263 (+1.28%) | +0.087 (+0.45%) | +2.779 (+8.75%) | -0.578 (-1.37%) | +1.264 (+2.38%) | +7.324 (+4.12%) |
| Δ JRaft | +311.733 (+3.56%) | -0.547 (-2.57%) | +0.789 (+4.26%) | -3.291 (-8.70%) | -11.014 (-20.97%) | -16.104 (-22.85%) | +2.848 (+1.56%) |

### Retained configuration vs JRaft

![Full runs and windows](retained.en.svg)

Cells show percent changes for compact relative to the matching JRaft block. Totals use the full sample. The full advantage narrowed over the three blocks and came mainly from the first window. Second-window CPU was 142.42 vs 126.55 µs/tx, with 57.80 vs 37.69 µs/tx on exchange and dispatch threads. Different responsibilities prevent treating this difference as recoverable time.

| Block | Full TPS | First TPS | Second TPS | CPU | Mean | P50 | P95 | P99 | P99.9 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | +9.90% | +14.75% | +3.32% | -3.95% | -8.22% | -2.93% | -18.65% | -14.62% | -10.40% |
| 2 | +2.77% | +9.67% | -5.95% | -1.02% | -2.22% | +4.19% | -10.29% | -20.97% | -33.31% |
| 3 | +1.16% | +4.91% | -3.59% | -2.35% | -0.59% | +8.28% | -16.01% | -21.87% | -8.34% |
| Pooled | +4.62% | +9.84% | -2.14% | -2.46% | -3.80% | +3.79% | -16.04% | -19.87% | -24.65% |

Compared with JRaft, compact saved 12.11 µs of elapsed time per request in the first window and spent 2.04 µs more in the second. Only two windows were measured. Three full wins meet the pause criterion for this short comparison. They cannot establish a sustained lead. A follow-up on sustained throughput should join idle turns, productive traffic and protocol handoffs to the qualifying ACK of each batch to locate the 2.04 µs. Keep standalone commit fallback and complete catch-up.

[Retained configuration](evidence/retained.json) lists the experimental flags and per-block calculations. Later figures show the rejected receive trial.

### Separate receive patch diagnostics

Separate diagnostic mean / P99 / P99.9 in ms with receive burst mean deltas against ready pairs. Matched JRaft internal timings and differences are UNKNOWN. Missing operations use N/A.

| Position | Ready pairs | Receive burst | Δ | JRaft |
|---|---:|---:|---:|---:|
| 1 Admission | 0.002 / 0.011 / 0.269 | 0.003 / 0.010 / 0.332 | +0.000 (+13.19%) | UNKNOWN |
| 1 Queue | 4.000 / 16.869 / 27.730 | 4.288 / 22.607 / 36.903 | +0.288 (+7.19%) | UNKNOWN |
| 2 Admission to Apply | 30.057 / 69.094 / 92.958 | 22.338 / 54.702 / 62.424 | -7.719 (-25.68%) | UNKNOWN |
| 3–4 Compute and install | 0.014 / 0.183 / 0.741 | 0.013 / 0.140 / 0.943 | -0.001 (-6.58%) | UNKNOWN |
| 5 Delivery | 0.354 / 2.136 / 7.065 | 0.349 / 2.104 / 7.248 | -0.004 (-1.19%) | UNKNOWN |
| 6 Writer queue | 0.210 / 1.654 / 2.807 | 0.266 / 1.625 / 11.528 | +0.056 (+26.47%) | UNKNOWN |
| 7 Data sync | 2.687 / 6.209 / 8.961 | 2.833 / 7.351 / 10.866 | +0.145 (+5.40%) | UNKNOWN |
| 8 Offer to effective ACK | 5.746 / 13.414 / 31.299 | 6.399 / 17.545 / 35.015 | +0.653 (+11.37%) | UNKNOWN |
| 9 Admission to quorum | 25.575 / 65.107 / 87.350 | 17.335 / 49.529 / 54.597 | -8.240 (-32.22%) | UNKNOWN |
| 10 Commit wait | 1.190 / 5.264 / 10.857 | 1.412 / 5.990 / 12.776 | +0.222 (+18.66%) | N/A |
| 11 Commit sync | 2.422 / 4.907 / 7.191 | 2.590 / 5.825 / 10.866 | +0.167 (+6.91%) | N/A |
| 12 Quorum to Apply | 4.483 / 11.804 / 13.935 | 5.003 / 13.147 / 19.010 | +0.520 (+11.61%) | UNKNOWN |

Request order is 1 → 9 → 12 → 3 → 4 → 5. Position 2 spans 9 and 12. Positions 6–8 nest in 9, and 10–11 in 12. Only the joint span of 3 and 4 was observed. Position 6 counts tasks. Position 8 counts matched batch ends including network, follower persistence and scheduling. Overlaps and percentiles cannot be added.

![Replication pipeline scores](pipeline.en.svg)

[Mermaid](pipeline.en.mmd) · [JSON](evidence/results.json)

## Interleaved scores on the same host

The measured build uses the base and patch above. Both engines share the verified external driver. Of 60 application and dependency JARs per HyperRaft distribution, only the Aeron transport has changed members. Deployed binaries were not inspected. A bare default run was not scored.

The installed three-voter service handles the account driver through a local leader call. All cells use the same 16 external measurement classes. The two-slot limit is source-derived from native settings of 2 for HyperRaft and 1 for JRaft. Per-call occupancy is unknown. External client traffic is outside scope.

One Linux host, private loopback, one group and three separate JVMs. Logical CPUs 0 and 2, 3 GiB total limit, idle I/O priority, JDK 21.0.13.1 with C1, 384 MiB per process. Leader-local account driver, 29 B payload, closed loop at 192, 512 warm-up, two consecutive windows of 8,192. Batch ceiling 32 with two data slots. Each start required two host CPU, I/O pressure, load and free-space checks. Three physical hosts, soak, open loop and low concurrency NOT RUN.

| Engine | TPS | Mean | P50 | P95 | P99 | P99.9 | CPU |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 · Ready pairs | 8912.400 | 21.116 | 20.237 | 32.593 | 42.422 | 53.107 | 180.054 |
| 1 · Compact | 9151.891 | 20.564 | 19.353 | 32.983 | 43.867 | 53.104 | 178.223 |
| 1 · Receive burst | 9214.538 | 20.376 | 18.966 | 34.455 | 37.329 | 54.358 | 182.495 |
| 1 · JRaft | 8327.552 | 22.406 | 19.937 | 40.543 | 51.376 | 59.266 | 185.547 |
| 2 · Receive burst | 8794.789 | 21.465 | 20.075 | 35.621 | 43.932 | 55.233 | 189.819 |
| 2 · JRaft | 8874.906 | 21.034 | 18.209 | 36.590 | 53.929 | 70.782 | 178.833 |
| 2 · Compact | 9120.856 | 20.567 | 18.971 | 32.826 | 42.622 | 47.203 | 177.002 |
| 2 · Ready pairs | 8894.789 | 21.153 | 19.999 | 33.543 | 39.631 | 46.259 | 187.378 |
| 3 · JRaft | 9110.074 | 20.519 | 17.945 | 36.605 | 49.575 | 61.342 | 181.885 |
| 3 · Ready pairs | 8660.754 | 21.751 | 20.510 | 33.313 | 39.556 | 44.582 | 184.326 |
| 3 · Receive burst | 9214.141 | 20.477 | 19.222 | 32.758 | 38.853 | 51.219 | 182.495 |
| 3 · Compact | 9215.524 | 20.399 | 19.431 | 30.745 | 38.735 | 56.223 | 177.612 |

Each window pools all three blocks. The second window omits first-window costs. Host pressure is the range of initial PSI some avg10 values. Shared-host interference remains possible.

| Engine | First TPS | Second TPS | Leader CPU | Follower CPU ×2 | Allocated B/tx | Kernel writes B/tx | CPU PSI % | I/O PSI % |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 8109.7 | 9669.4 | 89.11 | 94.81 | 15837.61 | 1168.5 | 1.20–1.50 | 0.06–0.51 |
| Compact | 8122.4 | 10508.2 | 86.47 | 91.15 | 15318.31 | 1066.7 | 1.19–1.41 | 0.44–0.60 |
| Receive burst | 8159.7 | 10209.2 | 88.30 | 96.64 | 16123.46 | 1140.0 | 1.25–1.39 | 0.47–0.54 |
| JRaft | 7394.8 | 10738.5 | 88.30 | 93.79 | 16401.05 | 542.9 | 0.71–1.30 | 0.27–0.54 |

The next table describes the two logical CPUs during each cell. Host busy time comes from kernel counters. Process share divides three processes’ CPU by twice the driver interval. Process sampling includes slightly wider bounds. Subtraction would misstate unrelated work. No slow block was discarded.

| Block and treatment | Host busy % | I/O wait % | Steal % | Voter CPU % |
|---|---:|---:|---:|---:|
| 1 · Ready pairs | 80.75 | 7.75 | 0.00 | 80.24 |
| 1 · Compact | 84.89 | 7.42 | 0.00 | 81.55 |
| 1 · Receive burst | 84.55 | 7.59 | 0.00 | 84.08 |
| 1 · JRaft | 86.10 | 6.45 | 0.00 | 77.26 |
| 2 · Receive burst | 83.68 | 7.37 | 0.00 | 83.47 |
| 2 · JRaft | 85.83 | 6.42 | 0.00 | 79.36 |
| 2 · Compact | 81.84 | 7.32 | 0.00 | 80.72 |
| 2 · Ready pairs | 84.45 | 6.97 | 0.00 | 83.33 |
| 3 · JRaft | 83.11 | 7.77 | 0.00 | 82.85 |
| 3 · Ready pairs | 87.44 | 6.03 | 0.00 | 79.82 |
| 3 · Receive burst | 84.82 | 7.32 | 0.00 | 84.08 |
| 3 · Compact | 83.98 | 7.18 | 0.00 | 81.84 |

CPU is µs/tx. Allocation uses JVM thread accounting. Kernel writes use process write_bytes. Physical bytes are unknown. Roles follow thread names, which can mix driver, codec and scheduling work. They cannot isolate codec costs.

| Role | Main | Exchange | Writer | State | Other | Unassigned |
|---|---:|---:|---:|---:|---:|---:|
| Ready pairs · followers | 5.02 | 38.11 | 12.18 | 18.38 | 0.02 | 21.10 |
| Ready pairs · leader | 20.67 | 33.74 | 6.90 | 10.79 | 0.49 | 16.51 |
| Compact · followers | 5.20 | 36.88 | 11.87 | 17.69 | 0.02 | 19.49 |
| Compact · leader | 20.08 | 32.28 | 6.69 | 10.71 | 0.48 | 16.23 |
| Receive burst · followers | 5.17 | 38.37 | 12.64 | 19.30 | 0.02 | 21.14 |
| Receive burst · leader | 20.47 | 32.48 | 6.73 | 10.85 | 0.04 | 17.72 |
| JRaft · followers | 5.69 | 23.80 | 14.70 | 18.25 | 0.04 | 31.31 |
| JRaft · leader | 18.91 | 27.60 | 5.98 | 13.04 | 3.93 | 18.85 |

### Per-block dispatch and driver costs

Matched thread CPU in µs/tx. Main includes the account driver. HyperRaft peer covers media, peer traffic and Aeron support threads. Its dispatch column follows the dispatcher. JRaft RPC includes Netty and RPC closure workers. Its dispatch column includes node, sender and replication threads. Exchange excludes main. Individual media invocations are not costed here.

| Block and engine | Main | Peer | RPC | Dispatch | Exchange | Mean refill µs |
|---|---:|---:|---:|---:|---:|---:|
| 1 · Ready pairs | 26.59 | 35.90 | 4.83 | 30.26 | 70.99 | 143.92 |
| 1 · Compact | 24.98 | 35.05 | 4.69 | 29.55 | 69.28 | 141.07 |
| 1 · Receive burst | 26.01 | 36.32 | 4.73 | 29.47 | 70.52 | 177.65 |
| 1 · JRaft | 25.27 | N/A | 25.62 | 27.13 | 52.75 | 447.76 |
| 2 · Receive burst | 25.97 | 36.91 | 4.78 | 29.90 | 71.59 | 158.06 |
| 2 · JRaft | 24.31 | N/A | 25.10 | 25.34 | 50.45 | 346.15 |
| 2 · Compact | 25.87 | 34.37 | 4.74 | 29.95 | 69.06 | 168.88 |
| 2 · Ready pairs | 25.73 | 37.37 | 4.67 | 30.62 | 72.65 | 175.87 |
| 3 · JRaft | 24.22 | N/A | 25.09 | 25.92 | 51.01 | 331.76 |
| 3 · Ready pairs | 24.75 | 37.11 | 4.80 | 30.02 | 71.93 | 198.32 |
| 3 · Receive burst | 24.95 | 36.89 | 4.51 | 29.03 | 70.43 | 166.08 |
| 3 · Compact | 24.99 | 35.36 | 4.58 | 29.21 | 69.15 | 153.23 |

### Block comparisons and sensitivity

Each row keeps whole matched blocks with equal request counts. Primary scoring includes every block. Two-block subsets show sensitivity only. CPU changes compare all three processes.

| Blocks | Ready pairs Δ% | Compact Δ% | JRaft Δ% |
|---|---:|---:|---:|
| 123 | +2.82 / +5.58 / +0.55 | -1.01 / -2.85 / +4.12 | +3.56 / -4.93 / +1.56 |
| 1 | +3.39 / +6.44 / +1.36 | +0.68 / -3.99 / +2.40 | +10.65 / -0.79 / -1.64 |
| 2 | -1.12 / -0.19 / +1.30 | -3.57 / -3.36 / +7.24 | -0.90 / -9.11 / +6.14 |
| 3 | +6.39 / +10.69 / -0.99 | -0.02 / -1.18 / +2.75 | +1.14 / -4.73 / +0.34 |
| 12 | +1.08 / +3.07 / +1.33 | -1.49 / -3.67 / +4.81 | +4.74 / -5.03 / +2.18 |
| 13 | +4.89 / +8.57 / +0.17 | +0.33 / -2.58 / +2.57 | +5.90 / -2.77 / -0.66 |
| 23 | +2.55 / +5.16 / +0.16 | -1.84 / -2.29 / +4.99 | +0.10 / -6.96 / +3.21 |

Each cell gives receive burst percentage changes in full TPS, second TPS and full CPU against the column heading.

### Warm-up, compilation and resource variation

| Current | Leader | Warm ms | TPS | CPU | Compiler | GC ms | Write B/tx | IO wait % | Busy % | Steal % |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 · Ready pairs | 2 | 222 | 8227.6 / 9721.6 | 207.5 / 152.6 | 53.7 / 25.5 | 41.0 / 20.0 | 1041.0 / 1052.0 | 5.7 / 10.3 | 85.2 / 75.2 | 0.0 / 0.0 |
| 1 · Compact | 1 | 230 | 7952.4 / 10777.6 | 216.1 / 140.4 | 55.5 / 22.3 | 42.0 / 10.0 | 1179.0 / 976.5 | 5.6 / 10.1 | 89.3 / 78.5 | 0.0 / 0.0 |
| 1 · Receive burst | 0 | 222 | 8304.9 / 10347.9 | 212.4 / 152.6 | 55.6 / 26.2 | 43.0 / 11.0 | 1137.5 / 1116.5 | 5.7 / 10.2 | 88.2 / 79.6 | 0.0 / 0.0 |
| 1 · JRaft | 2 | 439 | 6930.2 / 10430.8 | 241.7 / 129.4 | 89.1 / 21.5 | 58.0 / 6.0 | 526.5 / 547.0 | 3.3 / 11.4 | 93.5 / 74.7 | 0.0 / 0.0 |
| 2 · Receive burst | 2 | 195 | 7862.8 / 9977.4 | 220.9 / 158.7 | 55.4 / 27.9 | 55.0 / 34.0 | 1165.5 / 1139.0 | 5.9 / 9.4 | 86.4 / 80.0 | 0.0 / 0.0 |
| 2 · JRaft | 1 | 432 | 7448.4 / 10977.3 | 236.8 / 120.8 | 86.6 / 21.4 | 87.0 / 0.0 | 544.5 / 543.5 | 4.0 / 10.1 | 91.1 / 77.9 | 0.0 / 0.0 |
| 2 · Compact | 1 | 203 | 8168.7 / 10324.2 | 213.6 / 140.4 | 54.4 / 22.9 | 46.0 / 17.0 | 1025.5 / 954.5 | 5.2 / 10.1 | 87.7 / 74.1 | 0.0 / 0.0 |
| 2 · Ready pairs | 2 | 220 | 8012.0 / 9996.1 | 220.9 / 153.8 | 59.6 / 25.8 | 62.0 / 8.0 | 1232.5 / 1214.5 | 4.7 / 9.9 | 88.7 / 78.9 | 0.0 / 0.0 |
| 3 · JRaft | 0 | 454 | 7865.6 / 10822.3 | 234.4 / 129.4 | 83.8 / 20.7 | 74.0 / 22.0 | 554.5 / 541.5 | 3.7 / 13.5 | 91.2 / 71.8 | 0.0 / 0.0 |
| 3 · Ready pairs | 1 | 206 | 8092.4 / 9315.0 | 214.8 / 153.8 | 56.4 / 25.6 | 43.0 / 8.0 | 1253.5 / 1217.5 | 5.5 / 6.7 | 88.6 / 86.0 | 0.0 / 0.0 |
| 3 · Receive burst | 1 | 216 | 8328.6 / 10310.4 | 212.4 / 152.6 | 55.9 / 22.7 | 38.0 / 27.0 | 1161.5 / 1120.0 | 4.9 / 10.4 | 88.8 / 79.8 | 0.0 / 0.0 |
| 3 · Compact | 1 | 220 | 8252.2 / 10433.5 | 208.7 / 146.5 | 54.5 / 25.0 | 46.0 / 28.0 | 1157.5 / 1107.0 | 5.3 / 9.6 | 86.9 / 80.1 | 0.0 / 0.0 |

Each pair shows the first and second window. GC ms sums three JVMs and may overlap.

| Scored second window | TPS | Elapsed µs/tx | CPU | Exchange | State | Writer | Compiler | GC |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 9669.4 | 103.42 | 153.40 | 62.47 | 28.42 | 16.17 | 25.60 | 1.88 |
| Compact | 10508.2 | 95.16 | 142.42 | 57.80 | 26.61 | 14.81 | 23.41 | 2.30 |
| Receive burst | 10209.2 | 97.95 | 154.62 | 60.29 | 29.45 | 16.23 | 25.58 | 3.42 |
| JRaft | 10738.5 | 93.12 | 126.55 | 37.69 | 30.41 | 17.62 | 21.21 | 1.28 |

CPU columns use µs/tx for three processes. Compiler and GC come from matched VM threads and are already part of process CPU. Exchange workers have different responsibilities across engines.

## Aeron publication through follower durability

Public diagnostic endpoints record sends, driver reads, subscription fragments, assembled callbacks and inbox admission. Join by session, term, offset and end position, then by peer, request ID, Raft term and log tail. Elapsed times are local to one JVM. Kernel arrival time remains unknown. All scoring runs excluded these probes.

Diagnostics isolate compact encoding, receive continuation and paired admission. The last variant adds existing sendPair to compact encoding without the receive patch and is diagnostic only. Two pilot samples covering 32,768 requests emitted Java array identities and could not be joined. Pilot records remain private. Only export conversion changed for those missing traces. Neither pilot enters the diagnostic tables or scores.

| Probe | TPS | Mean ms | P99 | P99.9 | CPU | Paired sends | 1,703 B | 1,199 B | Other ranges | Unlinked |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 6195.8 | 30.43 | 69.2 | 93.9 | 239.26 | 0 | 853 | 0 | 131 | 0 |
| Compact | 6541.2 | 28.85 | 55.83 | 69.47 | 239.87 | 0 | 0 | 857 | 145 | 0 |
| Receive burst | 8318.7 | 22.7 | 54.97 | 62.84 | 197.14 | 0 | 0 | 805 | 125 | 0 |
| Paired offers | 7353.5 | 25.65 | 55.48 | 69.17 | 217.29 | 164 | 0 | 803 | 130 | 0 |

One sample per diagnostic arm includes tracing and allocation. Full frame counts use local counters over both windows. Other ranges and unresolved packet matches remain in counts. The following table selects consecutive RPCs where the prior prefix was confirmed at first dispatch and excludes pairings shifted to a different neighbor.

| Probe | Pairs | Offer | TX | RX | Fragment | Complete | Inbox | First to sync | 2nd TX span | RX span | Final to complete | Decode to inbox | Late RX |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs · Together | 75 | 14.5 | 28.2 | 78.5 | 79.8 | 78.0 | 62.7 | 424.5 | 11.4 | 18.3 | 2.0 | 14.5 | 0 |
| Ready pairs · Split | 34 | 170.6 | 207.0 | 617.7 | 618.3 | 618.0 | 826.8 | 341.1 | 15.9 | 32.8 | 3.6 | 44.1 | 24 |
| Compact · Together | 91 | 11.1 | 31.6 | 117.1 | 103.8 | 101.8 | 76.2 | 824.4 | 0.0 | 0.0 | 3.2 | 24.1 | 0 |
| Compact · Split | 18 | 14.6 | 80.9 | 343.9 | 478.9 | 478.7 | 368.4 | 571.1 | 0.0 | 0.0 | 3.6 | 31.4 | 7 |
| Receive burst · Together | 151 | 12.3 | 23.9 | 19.1 | 62.8 | 59.9 | 34.3 | 635.4 | 0.0 | 0.0 | 2.7 | 18.5 | 0 |
| Receive burst · Split | 42 | 4200.3 | 4199.8 | 4235.8 | 4213.3 | 4212.3 | 4205.9 | 586.2 | 0.0 | 0.0 | 5.1 | 40.5 | 25 |
| Paired offers · Together | 110 | 2.8 | 24.0 | 96.5 | 88.0 | 85.7 | 63.5 | 736.8 | 0.0 | 0.0 | 3.2 | 22.2 | 0 |
| Paired offers · Split | 30 | 4231.4 | 4231.3 | 2473.4 | 2811.0 | 2811.1 | 2810.4 | 698.5 | 0.0 | 0.0 | 5.9 | 47.0 | 19 |

The first six timing columns are within-stage median gaps in µs. First to sync starts at the first complete callback. Second-message fragment spans are zero with one fragment. Late RX means the second final fragment had not been read by the first force start. Timings do not subtract across JVMs and quantiles are not additive.

| Both offered | Pairs | Same turn | Read by first callback | Admitted before sync | One task | Admitted yet split | Associated first sync µs/tx |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 75 | 0 | 0 | 63 | 59 | 4 | 2.828 |
| Compact | 83 | 0 | 0 | 80 | 73 | 7 | 1.566 |
| Receive burst | 137 | 134 | 134 | 133 | 127 | 6 | 2.071 |
| Paired offers | 124 | 0 | 0 | 116 | 110 | 6 | 2.325 |

Here both offers succeeded before the first datagram send. Associated first sync sums first forces of split pairs over 16,384 requests. This quantifies affected work without predicting the net benefit of merging.

| Second admission on split | Before take | Before submit | Before worker | Before write | Before force | During force | After force |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 0 | 0 | 0 | 0 | 4 | 11 | 1 |
| Compact | 0 | 0 | 0 | 2 | 5 | 3 | 0 |
| Receive burst | 0 | 0 | 0 | 3 | 3 | 4 | 0 |
| Paired offers | 0 | 0 | 0 | 1 | 5 | 8 | 0 |

Bins are disjoint in first-message processing order. One nonblocking driver continuation is permitted after observed receive work, with controlled admission retries taking priority. Subscription processing follows the bounded driver turn. Separate credit, delivery and acknowledgement checks remain mandatory. There is no collection timeout.

| Probe | Extra calls | Work | Read data | Extra elapsed µs/tx | Single RPCs | Callback to worker µs | Issue to ACK µs |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 0 | 0 | 0 | 0.0 | 392 | 374.353 / 2717.926 / 4490.222 | 4778.635 / 8208.804 / 13179.639 |
| Compact | 0 | 0 | 0 | 0.0 | 370 | 325.366 / 2710.928 / 4023.581 | 4483.706 / 8189.377 / 11329.098 |
| Receive burst | 1187 | 272 | 267 | 1.038 | 197 | 634.973 / 3398.041 / 5063.428 | 5255.961 / 8701.481 / 12320.608 |
| Fault burst | 1251 | 182 | 179 | 0.657 | 278 | 500.124 / 2566.053 / 3254.118 | 4872.698 / 8162.791 / 10943.459 |
| Fault compact | 0 | 0 | 0 | 0.0 | 339 | 389.346 / 2931.554 / 4818.168 | 4589.647 / 8128.173 / 10573.695 |
| Paired offers | 0 | 0 | 0 | 0.0 | 292 | 423.454 / 2509.753 / 4099.172 | 4788.579 / 8422.313 / 12775.089 |

Extra calls use the span between local window samples. Reported work may be sending or maintenance. Data reads require actual receive callbacks within the second call. Single RPCs persisted alone with no later data RPC issued to that peer before effective ACK. Last columns show P50 / P95 / P99. The closed-loop workload does not establish single-client latency.

| Probe · W | Data RPCs | Double-data tasks | Follower completions | Fragments | Polls with ≥2 | Queued | Taken | Mean wait µs | Wait >1 ms | Refused | ABORT | TX B/tx | RX B/tx |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs · 1 | 488 | 28 | 467 | 1477 | 30 | 995 | 995 | 431.28 | 125 | 0 | 0 | 107.5 | 106.09 |
| Ready pairs · 2 | 374 | 80 | 298 | 1122 | 75 | 752 | 753 | 335.23 | 61 | 0 | 0 | 80.72 | 80.72 |
| Compact · 1 | 392 | 97 | 300 | 792 | 91 | 788 | 788 | 470.93 | 98 | 0 | 0 | 60.73 | 60.86 |
| Compact · 2 | 473 | 30 | 445 | 946 | 30 | 950 | 950 | 382.8 | 86 | 0 | 0 | 73.41 | 74.09 |
| Receive burst · 1 | 453 | 121 | 337 | 915 | 249 | 917 | 917 | 524.83 | 134 | 0 | 0 | 70.95 | 70.54 |
| Receive burst · 2 | 361 | 94 | 268 | 720 | 198 | 720 | 721 | 369.59 | 62 | 0 | 0 | 55.57 | 55.99 |
| Fault burst · 1 | 379 | 50 | 334 | 776 | 112 | 772 | 772 | 510.56 | 90 | 0 | 0 | 59.22 | 59.22 |
| Fault burst · 2 | 355 | 86 | 270 | 728 | 183 | 729 | 729 | 396.66 | 62 | 0 | 0 | 56.88 | 55.92 |
| Fault compact · 1 | 381 | 52 | 330 | 772 | 48 | 768 | 768 | 513.85 | 109 | 0 | 0 | 58.97 | 58.97 |
| Fault compact · 2 | 407 | 49 | 359 | 819 | 46 | 817 | 816 | 349.64 | 65 | 0 | 0 | 63.2 | 63.88 |
| Paired offers · 1 | 448 | 88 | 363 | 896 | 79 | 897 | 897 | 404.66 | 96 | 0 | 0 | 69.02 | 69.7 |
| Paired offers · 2 | 368 | 73 | 299 | 746 | 70 | 740 | 741 | 376.69 | 75 | 0 | 0 | 57.71 | 56.87 |

Follower counts follow each window’s local durable completions. A double-data task covers two RPCs. Work on a lagging peer can cross windows. Byte rates use 8,192 leader requests. Inbox queue time spans peer admission to protocol pickup. It excludes outbound and transport time.

| Probe · W | Idle busy | Dispatch pause | Media idle | Raft encode | Decode | ACK encode | Decode | Admission | Handoff | Storage run | Wire codec | Alloc B/tx | RX copy elapsed |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs · 1 | 8.768 | 8.100 | 16.524 | 1.274 | 1.366 | 0.248 | 0.212 | 3.234 | 3.441 | 14.299 | 2.930 | 600.624 | 0.397 |
| Ready pairs · 2 | 4.918 | 4.673 | 9.219 | 0.845 | 0.775 | 0.049 | 0.083 | 1.489 | 1.208 | 7.958 | 1.485 | 454.711 | 0.106 |
| Compact · 1 | 4.067 | 4.652 | 11.016 | 0.504 | 1.189 | 0.149 | 0.117 | 2.274 | 2.848 | 10.435 | 2.216 | 357.546 | 0.237 |
| Compact · 2 | 8.708 | 7.400 | 17.011 | 0.379 | 1.013 | 0.120 | 0.081 | 2.172 | 2.139 | 14.185 | 2.008 | 433.511 | 0.220 |
| Receive burst · 1 | 4.491 | 4.365 | 10.319 | 0.411 | 1.451 | 0.189 | 0.120 | 2.763 | 3.051 | 12.975 | 2.516 | 415.776 | 0.258 |
| Receive burst · 2 | 3.898 | 3.991 | 8.409 | 0.238 | 0.728 | 0.058 | 0.076 | 1.593 | 1.605 | 7.576 | 1.448 | 327.943 | 0.211 |
| Fault burst · 1 | 6.745 | 6.011 | 14.928 | 0.502 | 1.082 | 0.203 | 0.137 | 2.360 | 2.699 | 11.533 | 2.294 | 348.485 | 0.331 |
| Fault burst · 2 | 4.683 | 4.463 | 10.086 | 0.296 | 0.700 | 0.084 | 0.052 | 1.733 | 1.592 | 7.461 | 1.406 | 331.012 | 0.143 |
| Fault compact · 1 | 5.441 | 5.508 | 12.587 | 0.383 | 1.244 | 0.179 | 0.173 | 2.251 | 2.549 | 11.232 | 2.304 | 346.969 | 0.252 |
| Fault compact · 2 | 8.111 | 6.020 | 12.372 | 0.350 | 0.779 | 0.115 | 0.116 | 2.142 | 1.909 | 13.336 | 1.715 | 373.471 | 0.182 |
| Paired offers · 1 | 7.862 | 5.810 | 12.475 | 0.406 | 1.298 | 0.186 | 0.143 | 2.589 | 2.735 | 12.318 | 2.491 | 408.031 | 0.295 |
| Paired offers · 2 | 4.764 | 4.486 | 8.917 | 0.325 | 0.681 | 0.083 | 0.070 | 1.562 | 1.763 | 8.032 | 1.504 | 336.303 | 0.146 |

Units are µs/tx using sampled thread CPU with clock correction. Wire codec and allocation include probe costs. Receive copy is elapsed. Do not add nested calls.

### Did matching prefixes share a force?

| Both windows | All syncs | Tx/sync | Leader 64 | Mixed | Standalone | Leader sync µs/tx | Followers 64 | 32 | Short | Standalone | Follower sync µs/tx | File calls |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 1636 | 10.01 | 139 | 147 | 277 | 106.33 | 109 | 800 | 6 | 2 | 147.32 | 213 |
| Compact | 1595 | 10.27 | 145 | 165 | 262 | 100.25 | 127 | 762 | 11 | 2 | 143.63 | 300 |
| Receive burst | 1329 | 12.33 | 191 | 190 | 171 | 80.49 | 215 | 588 | 7 | 2 | 130.63 | 282 |
| Fault burst | 1517 | 10.8 | 148 | 188 | 208 | 92.95 | 140 | 738 | 9 | 2 | 133.48 | 376 |
| Fault compact | 1648 | 9.94 | 122 | 170 | 250 | 101.7 | 98 | 816 | 15 | 2 | 143.74 | 368 |
| Paired offers | 1490 | 11.0 | 166 | 175 | 226 | 90.75 | 159 | 697 | 10 | 2 | 137.11 | 277 |

All syncs include the two rotations per voter. Coverage divides 16,384 transfers by all syncs. Counts of 64, 32 and standalone commits use publication records. Summed follower sync time is occupancy on separate clocks.

| Leader 64 × peers | Same task | Shifted | Other range | Before pickup | Before force | During force | After force |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 78 | 14 | 131 | 0 | 6 | 30 | 19 |
| Compact | 92 | 5 | 145 | 0 | 9 | 21 | 18 |
| Receive burst | 155 | 17 | 125 | 0 | 9 | 29 | 47 |

Match each 64-entry leader publication to two 32-entry RPCs per follower. Check term, peer, sequence, tail and actual storage task. For separate tasks the final four columns compare second admission with first pickup and force on the same follower clock. Other ranges give no direct merge opportunity.

### Where consecutive RPCs split

| Sample | Outcome | Prior unconfirmed | Pairs | Exactly 32 behind | Dispatch gap | Offer gap | Receive gap | Inbox gap | Late receive | Late inbox |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | Together | No | 75 | 0 | 48.7 | 14.7 | 78.0 | 62.7 | 0 | 0 |
| Ready pairs | Together | Yes | 3 | 2 | 117.7 | 65.6 | 138.9 | 123.8 | 0 | 0 |
| Ready pairs | Split | No | 34 | 0 | 90.0 | 171.3 | 618.0 | 826.8 | 24 | 28 |
| Ready pairs | Split | Yes | 21 | 20 | 4445.3 | 4208.4 | 4467.8 | 4484.2 | 21 | 21 |
| Compact | Together | No | 91 | 0 | 48.0 | 10.7 | 101.8 | 76.2 | 0 | 0 |
| Compact | Together | Yes | 1 | 1 | 1223.7 | 735.2 | 213.4 | 187.7 | 0 | 0 |
| Compact | Split | No | 18 | 0 | 40.3 | 14.5 | 478.7 | 368.4 | 8 | 9 |
| Compact | Split | Yes | 30 | 25 | 3813.4 | 3456.6 | 3658.1 | 3557.1 | 30 | 30 |
| Receive burst | Together | No | 151 | 0 | 36.9 | 12.2 | 59.9 | 34.3 | 0 | 0 |
| Receive burst | Together | Yes | 4 | 3 | 1179.3 | 19.2 | 86.6 | 47.7 | 0 | 0 |
| Receive burst | Split | No | 42 | 0 | 4290.9 | 4200.5 | 4212.3 | 4205.9 | 32 | 33 |
| Receive burst | Split | Yes | 43 | 42 | 4700.2 | 4867.1 | 4760.0 | 4765.1 | 42 | 43 |

This view compares aligned versus split only. Shifted and unmatchable ranges are listed above. Prior unconfirmed means matchIndex trails the previous index at first dispatch. The four medians are within-stage, same-JVM gaps in µs. Receive uses the full-message copy callback after fragment assembly. Late means the second message reached that point after the first force started. Medians are not subtracted.

### Handoff in first and sustained windows

![Media and persistence](continuity.en.svg)

[Mermaid](continuity.en.mmd) · [JSON](evidence/panels.json)

| Probe · W | Leader 64 | Pairs | Same turn | Same task | TX gap | RX gap | Inbox gap |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs · 1 | 40 | 18 | 0 | 12 | 35.9 | 173.6 | 138.3 |
| Ready pairs · 2 | 99 | 57 | 0 | 47 | 22.1 | 80.9 | 62.7 |
| Compact · 1 | 99 | 58 | 0 | 53 | 30.3 | 117.7 | 79.1 |
| Compact · 2 | 46 | 25 | 0 | 20 | 22.9 | 119.3 | 71.0 |
| Receive burst · 1 | 85 | 62 | 60 | 56 | 26.7 | 28.4 | 39.0 |
| Receive burst · 2 | 106 | 75 | 74 | 71 | 22.2 | 10.4 | 31.2 |
| Paired offers · 1 | 70 | 49 | 0 | 44 | 30.2 | 122.5 | 77.0 |
| Paired offers · 2 | 96 | 75 | 0 | 66 | 21.7 | 88.4 | 59.0 |

Windows use the published tail index and match each peer separately. Last columns are median gaps in µs. Eligible pair counts differ, limiting causal attribution. Compact to receive burst co-persistence changed from 53/58 to 56/62 in first windows and 20/25 to 71/75 in second windows. More same-turn reads in the first window did not raise the share persisting together.

| Split group | Pairs | Dispatch gap µs | After first ACK | Deferred | File reads | Commit reply | Read and reply |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs · Prior pending | 21 | 4445.3 | 6 | 2 | 0 | 17 | 0 |
| Ready pairs · Both offered | 16 | 47.9 | 0 | 0 | 0 | 16 | 0 |
| Ready pairs · Other | 18 | 2269.5 | 2 | 4 | 0 | 18 | 0 |
| Compact · Prior pending | 30 | 3813.4 | 6 | 1 | 0 | 29 | 0 |
| Compact · Both offered | 10 | 37.7 | 0 | 0 | 0 | 10 | 0 |
| Compact · Other | 8 | 402.3 | 2 | 2 | 0 | 8 | 0 |
| Receive burst · Prior pending | 43 | 4700.2 | 14 | 15 | 19 | 19 | 0 |
| Receive burst · Both offered | 10 | 34.9 | 0 | 0 | 0 | 9 | 0 |
| Receive burst · Other | 32 | 8473.7 | 18 | 18 | 12 | 9 | 0 |
| Paired offers · Prior pending | 35 | 3775.4 | 5 | 5 | 0 | UNKNOWN | UNKNOWN |
| Paired offers · Both offered | 14 | 1.4 | 0 | 0 | 0 | UNKNOWN | UNKNOWN |
| Paired offers · Other | 16 | 7944.0 | 13 | 13 | 0 | UNKNOWN | UNKNOWN |

Classify pending prefixes first, then whether both offers succeeded before the first send. Dispatch gap is a median. Read events must match the same peer and the second starting index between dispatches. A commit reply matches at least one RPC to the end of a durable commit advance. In the burst trace none of 31 file-read pairs directly supplied that endpoint. Shared contention and prefix coverage remain possible. Negotiation uses reserved ID zero, preserved in raw files and excluded from data RPC identity joins. Endpoint matching was not run for paired offers.

Of 1,187 continuations, 267 read data. Median single-task effective ACK was 4.48 ms with compact and 5.26 ms with receive burst. Different cohorts and lag limit attribution. Paired offers alone persisted 110 of 124 together, versus 127 of 137 with receive burst.

### ACKs arriving after the WAL sample

| Probe | Standalone | Prior also standalone | Late ACK | Of which paired | Median late µs | Associated sync µs/tx | Prior sync overlap ≥ gap |
|---|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 277 | 82 | 192 | 39 | 2291.1 | 26.73 | 8 |
| Compact | 262 | 86 | 174 | 27 | 2224.5 | 22.97 | 10 |
| Receive burst | 171 | 59 | 108 | 61 | 2320.9 | 14.67 | 9 |

| Reply stage | Ready pairs | Compact | Receive burst |
|---|---:|---:|---:|
| Leader outbound | 269.3 / 13 / 1.67 | 212.0 / 6 / 0.96 | 265.9 / 7 / 1.04 |
| Follower admission | 445.2 / 16 / 2.27 | 404.1 / 13 / 1.71 | 696.0 / 10 / 1.50 |
| Pickup and write | 516.9 / 21 / 2.85 | 524.9 / 9 / 1.35 | 666.6 / 13 / 2.06 |
| Required durable sync | 2811.8 / 114 / 15.90 | 2676.3 / 102 / 12.80 | 2705.9 / 59 / 8.01 |
| Completion through reply offer | 543.0 / 15 / 1.94 | 330.5 / 8 / 1.14 | 487.1 / 9 / 1.32 |
| Residual round trip | 856.6 / 26 / 3.40 | 636.6 / 18 / 2.29 | 945.6 / 20 / 2.87 |
| Leader reply handling | 340.0 / 8 / 1.02 | 300.0 / 8 / 1.08 | 496.4 / 11 / 1.79 |

Match effective ACKs by term, peer, sequence and prefix. Consider an ACK later than the end of the preceding data frame’s metadata sample with enough local durable prefix. Each cell shows mean µs, cases where that stage lasted at least the miss interval, and associated standalone sync µs/tx. Rows can cover the same force. Residual subtracts follower duration from leader round trip. This describes durations only. It does not simulate earlier offers or omitting a force.

## Commit, execution and replenishment

Disjoint elapsed intervals on the leader clock, in µs/tx. Data sync includes co-published commit metadata. Exposed quorum wait excludes time already assigned to waiting for requests. Other pre-submit work may include scheduling, preparation or pauses.

| Variant | Ingress | Quorum | Other | Queue | Prep | Write | Data sync | Commit only | Finish |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 6.810 | 19.416 | 12.519 | 8.997 | 2.691 | 4.439 | 68.699 | 37.629 | 0.200 |
| Compact | 4.908 | 18.209 | 11.309 | 9.493 | 2.864 | 5.685 | 64.890 | 35.356 | 0.163 |
| Receive burst | 2.200 | 12.165 | 10.198 | 8.104 | 2.502 | 4.402 | 56.977 | 23.509 | 0.153 |
| Fault burst | 4.965 | 16.149 | 10.664 | 8.003 | 2.341 | 5.456 | 64.927 | 28.020 | 0.130 |
| Fault compact | 6.557 | 16.129 | 12.787 | 7.723 | 2.930 | 4.868 | 67.865 | 33.836 | 0.203 |
| Paired offers | 3.819 | 12.767 | 11.839 | 8.118 | 3.394 | 5.126 | 61.252 | 29.493 | 0.182 |

| Engine | Receipt to reclaim µs | Reclaim to issue µs | Receipt to issue µs | Gaps over 10 ms |
|---|---:|---:|---:|---:|
| Ready pairs | 86.644 / 528.537 / 3581.855 | 86.058 / 778.652 / 3594.901 | 172.702 / 1024.407 / 7887.881 | 39 |
| Compact | 83.067 / 564.163 / 1866.372 | 71.327 / 894.119 / 2080.756 | 154.394 / 1146.224 / 2655.252 | 34 |
| Receive burst | 86.929 / 606.182 / 2105.930 | 80.333 / 1056.525 / 2532.448 | 167.262 / 1564.411 / 3448.712 | 38 |
| JRaft | 283.266 / 2254.674 / 4022.560 | 91.957 / 977.416 / 2211.356 | 375.222 / 2631.466 / 4081.683 | 41 |

These scored driver spans use mean / P99 / P99.9 over 48,000 matched replacements per variant. Per-request attribution to JVM scheduling, compilation or GC is UNKNOWN.

## Evidence and validation for twelve positions

| Step | Observed dependency, limits and falsification |
|---|---:|
| 1 | Replenishment needs a returned credit. Release order is observed. Separate admission from time in the mailbox. Queue work alone cannot fix a late final issue. |
| 2 | Execution requires quorum and an applicable prefix. Join 9 and 12 by index. Check overlap and retries when one improves but the total does not. |
| 3 | Account operations execute in log order. Computing and installing share one span. Profile decoding separately before trying predecode and preserve original duplicate results. |
| 4 | Results require installed state. Exclusive install time is UNKNOWN. Check state digests against recovery replay. Any discrepancy rules out parallel installation. |
| 5 | Observation and credit return follow installation. Reject notification changes that save no real standalone syncs. |
| 6 | Storage tasks wait after submission. Time each submission and start. Distinguish an idle writer from a busy predecessor. Keep blocking disk work outside protocol turns. |
| 7 | Data needs durable sync. Compare useful requests per sync, latency and rotation cost at matching operation counts. Kernel write accounting does not measure physical writes. |
| 8 | A follower persists before ACK. This trial checks packet continuity, fragment delivery and actual durable boundaries. Require improvements in ACK tails, exposed quorum wait and total CPU before adoption. |
| 9 | Both local durability and current-term quorum are necessary. Compare the later boundary. Late, duplicate and out-of-range responses must not extend the proven prefix. |
| 10 | A qualified commit can wait for storage. Verify both adjacent 32-entry batches at admission. Keep standalone sync when no carrier is available. |
| 11 | The record-bearing write must sync before durable commit advances. Compare net sync time and restarts on each side of the persistence boundary. |
| 12 | Quorum to Apply includes commit sync, first dispatch and batch position. Track queues, standalone commits and final receipts together. |

The pinned source and line references map positions 1, 6 and 7 to NodeImpl → LogManagerImpl → RocksDB WriteBatch and its stable callback. Replicator and BallotBox gather votes at 8 and 9. Positions 10 and 11 have no equivalent standalone commit record. At 2, 12, 3, 4 and 5 FSMCaller consumes the committed range and the account state machine returns a closure result after installation. Exclusive service costs and exact overlap are unknown.

JRaft 1.4.1 uses synchronous RocksDB, syncMeta, pipelining and an Apply ceiling of 32. BallotBox can advance a memory index on quorum. syncMeta covers term and vote. Equivalent local leader persistence and an additional durable commit record before each success remain unverified. Strict internal durability parity is BLOCKED. Neither durability policy was changed.

## Fault and recovery checks

One follower receives injected send failures at leader tail ranges [1025,1601) and [7777,8417). Original retry and catch-up logic handles each refusal. Both runs check full histories on all replicas. Fault probes are excluded from scoring.

| Fault probe | Refusals | File reads | Maximum deferred lag | Last dispatch after driver ms |
|---|---:|---:|---:|---:|
| Fault burst | 4 | 376 | 9572 | 765.118 |
| Fault compact | 4 | 368 | 8152 | 631.138 |

| Probe | Cutoff | After drive? | Actual | Dispatch ms | Durable ms | Data syncs | Entries/s |
|---|---:|---:|---:|---:|---:|---:|---:|
| Fault burst | 8192 | Yes | 8192 | 622.80 | 623.06 | 254 | 13148 |
| Fault burst | 4096 | Yes | 4096 | 301.63 | 301.79 | 127 | 13573 |
| Fault burst | 2048 | Yes | 2048 | 155.08 | 154.28 | 63 | 13274 |
| Fault compact | 8192 | No | 8178 | 647.12 | 646.13 | 255 | 12657 |
| Fault compact | 4096 | Yes | 4082 | 296.31 | 296.08 | 128 | 13787 |
| Fault compact | 2048 | Yes | 2034 | 153.04 | 153.03 | 64 | 13292 |

Recovery spans run from the first durable tail reaching the given cutoff to the last data batch. Boundary crossings affect actual counts. Dispatch and durability use separate local clocks. A single pair of fault runs cannot establish long-term fairness.

### Work remaining after receipts

| Probe | Driver ms | Between ms | Later sends | Start to later of last dispatch and finish ms | Late follower entries | Late publications | Late sync ms | Max drain ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Ready pairs | 2644.37 | 109.79 | 164 | 3171.67 | 5119 | 158 | 336.12 | 395.23 |
| Compact | 2504.73 | 79.36 | 166 | 3015.83 | 5067 | 157 | 334.15 | 389.63 |
| Receive burst | 1969.53 | 88.09 | 213 | 2638.51 | 6680 | 208 | 457.13 | 549.45 |
| Fault burst | 2304.5 | 66.34 | 296 | 3135.96 | 9408 | 289 | 607.76 | 748.54 |
| Fault compact | 2505.09 | 63.85 | 252 | 3200.07 | 7794 | 244 | 513.64 | 597.6 |
| Paired offers | 2228.04 | 69.01 | 213 | 2853.99 | 6765 | 211 | 439.25 | 539.05 |

Leader time on the left stops at dispatch or driver finish, before final peer verification. Each follower uses its own second-window sample end on the right. Later WAL completions include metadata-only commits. Process CPU covers the sampled windows, excluding final checks, shutdown and later recovery. Outstanding work can depress reported CPU. Post-window catch-up in the uninstrumented scores is UNKNOWN.

## Decision and verification

Both recovered after four refusals. Peak deferred lag rose from 8,152 to 9,572 entries. Post-window entries rose from 7,794 to 9,408 and last dispatch after driver finish from 631.14 to 765.12 ms. Measured from first window start through final dispatch, compact took 3,200.07 ms and receive burst 3,135.96 ms. This excludes the last peer confirmation.

Receive burst beat compact in one full block. It cost 1.01% full throughput, 2.85% second-window throughput and 4.12% more CPU. P99 fell by 1.37% while P99.9 rose by 2.38%. Three-voter syncs fell from 1,595 to 1,329 in separate diagnostics without a net gain under scoring. Median send-to-ACK rose from 4.48 to 5.26 ms for the single-message subset. These cohorts differ and cannot establish a fixed request penalty. Reversing the measured patch and rebuilding incrementally restored 55 byte-identical JARs and identical members in the other five.

Offline incremental installation and affected test compilation on macOS JDK 21.0.12.1. Transport and runtime 22, architecture 4, Linux history and failure 56, application 40. Total 122, including 94 integration, zero failed or skipped. Separately reused 72 storage checks by input fingerprints. Full clean build, full CI, full architecture gate and release NOT RUN.

The 122 checks above target the receive patch. After rollback, a separate Linux check used the 60 original compact JARs and the same 14 experimental switches. All 41 passed, none failed or skipped. Scope includes recovery, partitions, linearizable history, snapshots, durable votes, backpressure, Apply, account retries and idempotency. Individual fixtures can override settings. This does not establish compact frame use in every case. The names overlap the patch tests and are counted separately. See [test selections](evidence/tests.json).

The 64-request test gets peer ACKs for both batches before local WAL failure. Both fail with last index 65 and commit index 1. Success still needs local durability, valid current-term quorum, durable commit and ordered Apply. Scored and fault runs check all three histories of 16,896, end index 16,897 and clean exits. Finite tests cannot prove all interleavings.

## Public replay boundary

Run `python3 -B evidence/replay.py` here. Each line contains arm and block, window, elapsed time, three process CPU counters and 8,192 sorted latencies, all times in ns. c, f, n and j denote ready pairs, compact, rejected receive burst and JRaft. Replay covers the twelve scored runs, totals and windows, CPU, means and tails. Test names and diagnostic aggregates are records only. Host identifiers, account content, raw logs, probes and rejected patches remain private. This export cannot rerun the services or recheck individual receipts.

[Windows](evidence/windows.txt) · [Sources](evidence/source.sha256) · [Checks](evidence/checks.json) · [Tests](evidence/tests.json) · [SHA-256](evidence/manifest.json)
