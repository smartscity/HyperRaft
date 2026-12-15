# Ordered write pipeline · Account transfers vs JRaft · 2026-12-13

## Results at a glance

**Only the candidate before the opt-in gate was measured.** It did not show a consistent speedup. The new path stays off by default. The subsequent opt-in is `-Dhyperraft.experimental.orderedWrites=true`. These figures do not measure either path in the later gated build. Build and correctness checks do not establish performance.

**Both rounds missed JRaft parity.** In the two empty-history rounds the candidate completed 116.4 writes/s versus JRaft’s 419.9. Its mean was 3.52× JRaft’s, its P99 2.77×. Against the same-run control, pooled throughput changed by -17.46%, mean by +19.90% and P99 by -25.30%.

One separate round preloaded 4,096 transfers. Against its own control, throughput changed by +19.85%, mean by -17.87% and P99 by -42.82%. See the independent appendix below. Preloaded results stay outside all empty-history aggregates.

[中文](final-report.zh-CN.md) · [Design and acceptance](../../../engineering/Ordered-Write-Pipeline-2026-12-13.md) · [Raw rows](evidence/raw.zip) · [Manifest](evidence/run.json) · [Statistics](evidence/summary.json) · [Validation](evidence/validation.json)

Measured 2026-12-13 and reported 2026-12-13 in Singapore. HEAD was `fd9fd88` at measurement and `fd9fd88` at report time. The measurement checkout had uncommitted changes. SHA-256 prefix `84c980e0aa` identifies the candidate’s production, build and harness inputs, verified by reconstructing the inputs from the baseline and archived source. The subsequent gated runtime differs from that measurement. Baseline `fd9fd88` has unchanged runtime sources from `bbf1c5b`. Its runtime JARs were hash-verified. All JVMs shared the candidate harness checkout. Environment Git IDs identify that checkout. The manifest identifies loaded binaries.

The [first trial](../2026-12-13-ordered-write-trial/final-report.en.md) sent some requests early but lost throughput in both rounds. The [second trial](../2026-12-13-ordered-write-combined/final-report.en.md) allowed a queued successor to carry an eligible prior commit. Both P99s fell while data forces rose. The [third trial](../2026-12-13-ordered-write-full-only/final-report.en.md) restricted ordinary shared publication to full batches. Throughput and mean latency worsened in both rounds. We dropped the restriction. Each trial uses its own controls.

This candidate keeps the second trial’s sharing policy and the third trial’s receipt ordering fixes. When an older prefix reaches quorum during an ordinary append, the storage worker can sample it before metadata publication even if that append is partial. At append completion an already eligible tail can also be carried by a queued successor sealed by entry, byte or capacity limits. Neither path waits for new arrivals. The earlier receipt stays first on stale expected terms and synchronous storage rejection. These measurements cover all changes together.

Three replicas in one JVM, one group, empty history and 64 in flight. Each fresh JVM warmed up 512 transfers in a separate cluster, then issued 1,024 closed-loop 29-byte transfers in a fresh cluster. Shared immutable history, one log entry per write and at most 32 entries per append. Timing covers embedded issue through observation after commit and leader Apply. Remote client RPC was excluded. Stage probes were off and driver counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 141.049 | 443.740 | 392.706 | 764.650 | 993.099 | 993.357 | 8.580 |
| Candidate `src 84c980e0aa` | 116.424 | 532.034 | 543.195 | 697.555 | 741.865 | 747.890 | 8.088 |
| JRaft 1.4.1 | 419.947 | 150.969 | 150.088 | 218.289 | 268.182 | 268.953 | 2.123 |

Each variant uses 2,048 raw completion-minus-issue values for the mean and nearest-rank quantiles. Throughput divides successes by the sum of timed durations. P99.9 is just the third slowest observation. With opt-in `EFFECTIVE_V1`, source and settings allow two data RPCs per peer in both engines. Actual occupancy is unknown. HyperRaft configures 2 with Aeron UDP, forced segments and durable metadata. JRaft configures 1 with Bolt TCP, synchronous RocksDB and `syncMeta` enabled. Both require majority durability and successful leader Apply.

### Twelve positions in separate diagnostic runs

Separate runs enabled stage probes for 128 candidate and 128 JRaft requests. Of **5 candidate reservations**, 1 occurred during an earlier standalone commit and 1 first sent during that interval. Commit advances included 2 shared metadata publications with a later append, 3 standalone operations and 0 unclassified. These observations identify mechanisms. They cannot apportion the timing-run gap or predict savings.

![Ordered path per request](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · H denotes the candidate and J denotes JRaft. Values are milliseconds. Gaps are H minus J, relative to J.

| Position | H mean | J mean | Mean gap | H P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 164.241 | 1.316 | +162.924 (+12376.82%) | 324.548 | 3.244 | +321.304 (+9903.92%) |
| [2 · Admission to Apply](#p2) | 257.700 | 115.022 | +142.679 (+124.04%) | 382.567 | 145.152 | +237.414 (+163.56%) |
| [3 · Business computation](#p3) | 0.032 | 0.055 | -0.023 (-41.98%) | 0.188 | 0.220 | -0.032 (-14.46%) |
| [4 · State installation](#p4) | 0.033 | 0.041 | -0.008 (-18.98%) | 0.307 | 0.203 | +0.103 (+50.91%) |
| [5 · Result observation](#p5) | 0.263 | 0.061 | +0.202 (+330.76%) | 0.785 | 0.231 | +0.554 (+239.81%) |
| [6 · Before log I/O](#p6) | 28.643 | 24.853 | +3.790 (+15.25%) | 111.150 | 35.998 | +75.152 (+208.77%) |
| [7 · Leader log persistence](#p7) | 126.637 | 42.414 | +84.223 (+198.57%) | 172.468 | 57.353 | +115.115 (+200.71%) |
| [8 · First send to first ACK](#p8) | 131.197 | 92.411 | +38.786 (+41.97%) | 166.342 | 114.231 | +52.111 (+45.62%) |
| [9 · Admission to commit handoff](#p9) | 166.642 | 111.924 | +54.718 (+48.89%) | 265.040 | 145.008 | +120.032 (+82.78%) |
| [10 · Handoff to commit I/O](#p10) | 0.078 | N/A | N/A | 0.110 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 86.948 | N/A | N/A | 114.080 | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 91.058 | 3.098 | +87.960 (+2839.39%) | 125.236 | 7.549 | +117.687 (+1558.98%) |

Checked per request **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 ends at H’s `COMMIT_SUBMITTED` or J’s `COMMIT_READY` and includes steps 6, 7 and 8. Step 12 includes 10 and 11. Steps 7 and 8 overlapped by 98.654 ms (H) and 35.132 ms (J) on average. A shared publication can overlap different batches. Intersection calculations count each nanosecond once using interval unions. Never add percentiles or overlapping spans. Exclusive disk, network and CPU costs are unknown. N/A indicates no separate equivalent marker.

### Waiting before commit handoff

The first successful acknowledgement (ACK) preceded commit handoff by 34.239 ms on H versus 0.076 ms on J. On H, from the later of local log durability and first ACK to handoff, 5.706 of 6.474 ms overlapped other storage work. Those markers alone do not establish term, membership or quorum eligibility. Means are request-weighted. Rows below use the last index of each reserved batch.

| Last index | ACK to handoff ms | After both ms | Overlapping ms | Publication → later index |
|---|---:|---:|---:|---:|
| 4 | 55.954 | 39.100 | 35.505 | Shared → 36 |
| 36 | 17.896 | 0.648 | 0.000 | Standalone |
| 68 | 98.170 | 21.019 | 19.494 | Shared → 100 |
| 100 | 15.494 | 0.414 | 0.000 | Standalone |
| 129 | 0.164 | 0.164 | 0.000 | Standalone |

For a standalone commit the dispatcher records `COMMIT_SUBMITTED` on submission. For shared publication the storage worker records it after forcing the successor’s data and sampling the eligible older prefix, before writing the metadata. We count a shared publication only when handoff, commit I/O start and durable markers occur on the same thread entirely within a later append’s I/O interval. Step 10 then has no worker handoff queue. Publication cannot commit that later batch itself.

The trace reserved 3 / 32 / 32 / 32 / 29 writes in order. Of these, 3/5 batches reached the 32-entry cap. The separate timing rounds use write-leader data forces as supporting evidence of fragmentation. Counts cannot recover exact batch sizes.

In 2 of 2 shared publications, [marker order](evidence/write-observations.json) places both the earlier local durability and first successful ACK at or before the successor reservation. That order is compatible with eligibility at reservation but does not prove which branch ran. A later sampling point can lengthen step 9 even if it saves a separate publication.

## Mechanisms, limits and tests by position

The corresponding rows above give means, P99s and gaps. Cases 03 and 04 use controls 01 and 06 respectively. Cases 07 and 08 supply the traces. Reservation, replication and storage changes were tested together. Individual contributions remain unknown. Isolated follow-ups below are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H measures through index reservation. It may stage one successor while committing the durable tail. Admission overlapped storage by 157.687 ms on average. J marks log-manager entry and can accept while capacity remains. These boundaries only partly match. Toggle staging alone with bounded capacity and contiguous indices. Require both the per-request wait through step 6 and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

**2 · Admission to Apply**  Business work waits for committed progress. Different handoff markers may move delay between steps 9 and 12. Compare the whole interval per request without applying early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

**3 · Business computation**  Both use the same transfer calculation. The gap is unexplained. If allocation tracing implicates temporary objects, reduce allocations and compare computation P99 with identical results and deterministic replay. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p4"></a>

**4 · State installation**  State publication stays ordered. Empty history cannot explain growth cost. Compare installation P99 and allocation with preloaded histories while preserving immutable prior snapshots. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p5"></a>

**5 · Result observation**  H polls for commit, Apply and receipt identity. J completes via a state-machine callback. Internal cost of this adapter difference is unknown. Test bounded notifications against polling and verify CPU, latency, receipt identity and single completion. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

**6 · Before log I/O**  H measures reservation to log I/O start, potentially including a prior commit. First send preceded storage submission for 1 batches. J can coalesce work at its disk consumer. Measure both sides of storage submission separately under one writer to check for shifted admission cost. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

**7 · Leader log persistence**  H forces segmented records and publishes metadata. J synchronously writes RocksDB. Counts and boundaries are observable, exclusive disk time unknown. Hold batches and replication fixed, toggle shared publication and check forces, latency and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First send to first ACK includes follower persistence. J lacks the same follower breakdown, so exclusive network time is unknown. Fix transport and window, vary follower batching and require better steps 8 and 9 with durable ACKs. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to commit handoff**  First send followed admission by 1.206 ms on H and 19.437 ms on J. H marks handoff at dispatcher submission or worker sampling of an older prefix. J advances through quorum ballots. Isolate shared publication, preserve current-term and quorum checks, and reject shifts of delay into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for a worker. Shared commits stay on the current thread. J has no equivalent standalone task. Compare queue P99 for standalone commits only, checking fairness, ordering and shutdown under multi-group load. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit metadata persistence**  H persists committed progress before Apply. J lacks an equivalent per-advance commit-index write and still persists its logs. Limit sharing to eligible older prefixes and check power-loss recovery, metadata writes and step 12. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  H executes on a state worker after publication. J can coalesce commit notifications. Exclusive scheduling cost is unknown. Hold durability fixed and compare wakeups for less publish-to-execution wait with complete ordered execution. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trials and decision

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| 01-before | Control `fd9fd88` | 169.825 | 371.792 | 700.331 | 700.494 |
| 02-jraft | JRaft 1.4.1 | 446.339 | 141.816 | 218.297 | 218.742 |
| 03-after | Candidate `src 84c980e0aa` | 106.807 | 573.173 | 741.690 | 741.865 |
| 04-after | Candidate `src 84c980e0aa` | 127.943 | 490.895 | 747.555 | 747.893 |
| 05-jraft | JRaft 1.4.1 | 396.501 | 160.122 | 268.257 | 268.968 |
| 06-before | Control `fd9fd88` | 120.612 | 515.688 | 993.326 | 993.359 |

| Candidate / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|
| 03 / 01 | -37.11% | +54.16% | +5.91% | +5.91% |
| 03 / 02 | -76.07% | +304.17% | +239.76% | +239.15% |
| 04 / 06 | +6.08% | -4.81% | -24.74% | -24.71% |
| 04 / 05 | -67.73% | +206.58% | +178.67% | +178.06% |

Round two reversed the order. The candidate reduced mean without a worse P99 in 1/2 rounds against the control. Against JRaft it met mean and P99 parity in 0/2 rounds, and half mean with no worse P99 in 0/2. The [full target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) requires all scheduled pairs in both history settings. This is a directional check. Formal acceptance is **NOT RUN**.

| Version | Append queue ms | Worker queue ms | Data forces | Metadata forces | Directory forces |
|---|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 120.355 | 0.088 | 210 | 283 | 283 |
| Candidate `src 84c980e0aa` | 167.364 | 0.061 | 276 | 289 | 289 |

Queue means and force counts use timing-run counter deltas across three replicas. Total queue time is divided by the respective request or task count. Native JRaft metrics were off. Force totals include followers and cannot determine latency per operation. A shared publication may save a sync while earlier index reservation extends step 6. The overall result matters.

### Leader forces in timing runs

[Per-node counters](evidence/write-observations.json) identify the node with all 1,024 append observations as the write leader. Each cell gives count and mean milliseconds using count and duration deltas over the same interval. A force includes filesystem and scheduling waits. It does not isolate device time or individual write latency.

| Case | Leader | Log data | Metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 33 / 24.053 | 66 / 27.053 | 66 / 24.950 |
| 03-after | node-1 | 48 / 42.995 | 54 / 41.057 | 54 / 40.904 |
| 04-after | node-1 | 44 / 39.633 | 49 / 37.145 | 49 / 37.101 |
| 06-before | node-2 | 37 / 33.435 | 70 / 31.311 | 70 / 32.039 |
| H01-before | node-1 | 33 / 27.853 | 64 / 29.922 | 64 / 26.609 |
| H03-after | node-1 | 33 / 31.848 | 43 / 34.806 | 43 / 27.161 |

The H prefix identifies the separate preloaded round in the appendix.

Pooling only the two empty-history write leaders, control to candidate force counts changed from 70 to 92 for data, 136 to 103 for metadata and 136 to 103 for directories. The three previous trials stay separate.

**Decision**  Keep the existing scheduling policy as the default. Throughput and latency worsened in the first ordering and improved in the reverse ordering. In the preloaded round, both write leaders forced log data 33 times while metadata forces fell from 64 to 43. Results across history settings differ and do not establish a reliable gain. Test staging, publication sharing and empty probes separately against the control, monitoring throughput and tail latency together.

### Appendix · 4,096 preloaded transfers

[Plan and environment](evidence/history-run.json) · [Separate raw data](evidence/history-raw.zip) · [Verification and statistics](evidence/history-summary.json) · [Runner](evidence/history-runner.py.txt). Fixed order of control, JRaft and candidate, at most 150 seconds per case and 340 seconds overall. One round without stage probes, kept separate from the two rounds above.

Same sources, JARs, warmup, effective window and concurrency. Each measured cluster loaded and verified 4,096 transfers before timing a further 1,024, then verified the full 5,120-entry history. All 3,072 timed requests succeeded with zero driver drops. The round took 124.34 seconds overall.

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| H01-before | Control `fd9fd88` | 165.937 | 383.982 | 688.399 | 688.531 |
| H02-jraft | JRaft 1.4.1 | 459.766 | 136.526 | 185.977 | 186.007 |
| H03-after | Candidate `src 84c980e0aa` | 198.871 | 315.352 | 393.635 | 393.637 |

Against this round’s control, candidate throughput changed by +19.85%, mean by -17.87% and P99 by -42.82%. Mean was 2.31× JRaft’s and P99 2.12×. This missed both-metric parity for this round. One fixed-order round cannot establish repeatability.

## Evidence and verification

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap · 173.07 s wall time including startup, warmup and diagnostics

CPU and disk were shared. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution. H caps appends at 49,152 bytes with 98,304 in flight. J checks a 49,152-byte threshold before the next entry, separate from the snapshot copying limit. Default window, full 18-case comparison, multi-host runs and soak tests are **NOT RUN**.

Rechecked 6,144 timed successes, zero driver drops, 256 diagnostic traces, replica agreement, acknowledged history, calculation placement and effective settings. The archive retains raw timing data plus account, write and peer replication events. Metadata describes the full export. The repository reducer can replay the archived events.

The [candidate source](evidence/trial-sources.zip) contains the 19 production Java files changed from `fd9fd88`. Set `RESTORED_TRIAL` to a separate baseline copy and extract the archive there, preserving relative paths, before building the candidate. Keep the measured CRLF line endings in `gradlew.bat`. The baseline and archive reproduce the digest of all 778 inputs.

[JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [Historical trials](../2026-11-07-current-overview/final-report.en.md)

[Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS). Run the first block offline from the repository root. For a new timing run set `BASE_LIB` to the verified original runtime library directory and `CANDIDATE_LIB` to the candidate `installDist` library directory. Use JDK 21 and check the candidate fingerprint against the manifest before timing.

```sh
EVIDENCE="$PWD/docs/benchmark/analysis/2026-12-13-ordered-write-pipeline/evidence"
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
cd "$RESTORED_TRIAL" || exit 1
python3 -B "$EVIDENCE/runner.py.txt" --fingerprint
```

```sh
RUN_ROOT="$(mktemp -d /tmp/hyperraft-pipeline.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$BASE_LIB" "$CANDIDATE_LIB" "$RUN_ROOT/out" \
  --built-from 84c980e0aa3e71a25de09dfdac11159e0db65ab933c72b421b2e2336602bf113
```

To reproduce the appendix use the same command with `history-runner.py.txt` and a fresh output directory.
