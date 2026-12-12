# Ordered write pipeline · Third trial · 2026-12-13

## Results at a glance

**Reject the entry-limit requirement for shared publication on ordinary appends. Throughput was lower and mean latency higher in both rounds against the control.** The candidate completed 146.6 writes/s versus JRaft’s 448.4. Its mean was 3.07× JRaft’s, its P99 3.41×. Against the same-run control, pooled throughput changed by -7.58%, mean by +9.10% and P99 by -7.50%.

[中文](final-report.zh-CN.md) · [Design and acceptance](../../../engineering/Ordered-Write-Pipeline-2026-12-13.md) · [Raw rows](evidence/raw.zip) · [Manifest](evidence/run.json) · [Statistics](evidence/summary.json) · [Validation](evidence/validation.json)

Measured 2026-12-13 and reported 2026-12-13 in Singapore. HEAD was `fd9fd88` at measurement and `fd9fd88` at report time. The measurement checkout had uncommitted changes. SHA-256 prefix `96f47e61b7` identifies the candidate’s production, build and harness inputs, verified at first archival. Subsequent edits lie outside this measurement. Baseline `fd9fd88` has unchanged runtime sources from `bbf1c5b`. Its runtime JARs were hash-verified. All JVMs shared the candidate harness checkout. Environment Git IDs identify that checkout. The manifest identifies loaded binaries.

The [first trial](../2026-12-13-ordered-write-trial/final-report.en.md) lost throughput in both rounds against its control. The [second](../2026-12-13-ordered-write-combined/final-report.en.md) improved both P99s while increasing data forces. In the third variant an ordinary append can carry a prior commit only at the configured entry limit. At completion a qualified earlier prefix may also be carried by an already available successor sealed by entry, byte or queue capacity. Zero batch wait remains in effect. The predecessor receipt stays first on synchronous storage rejection or stale expected terms. Each trial uses its own controls. These results compare the changes together and cannot isolate a single benefit.

Three replicas in one JVM, one group, empty history and 64 in flight. Each fresh JVM warmed up 512 transfers in a separate cluster, then issued 1,024 closed-loop 29-byte transfers in a fresh cluster. Shared immutable history, one log entry per write and at most 32 entries per append. Timing covers embedded issue through observation after commit and leader Apply. Remote client RPC was excluded. Stage probes were off and driver counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 158.667 | 395.387 | 383.904 | 606.210 | 683.549 | 683.564 | 7.525 |
| Candidate `src 96f47e61b7` | 146.637 | 431.369 | 436.851 | 577.732 | 632.288 | 632.444 | 6.250 |
| JRaft 1.4.1 | 448.424 | 140.364 | 147.361 | 183.152 | 185.596 | 185.885 | 1.850 |

Each variant uses 2,048 raw completion-minus-issue values for the mean and nearest-rank quantiles. Throughput divides successes by the sum of timed durations. P99.9 is just the third slowest observation. With opt-in `EFFECTIVE_V1`, source and settings allow two data RPCs per peer in both engines. Actual occupancy is unknown. HyperRaft configures 2 with Aeron UDP, forced segments and durable metadata. JRaft configures 1 with Bolt TCP, synchronous RocksDB and `syncMeta` enabled. Both require majority durability and successful leader Apply.

### Twelve positions in separate diagnostic runs

Separate runs enabled stage probes for 128 candidate and 128 JRaft requests. Of **6 candidate reservations**, 0 occurred during an earlier standalone commit and 0 first sent during that interval. Commit advances included 2 shared metadata publications with a later append, 3 standalone operations and 0 unclassified. These observations identify mechanisms. They cannot apportion the timing-run gap or predict savings.

![Ordered path per request](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · H denotes the candidate and J denotes JRaft. Values are milliseconds. Gaps are H minus J, relative to J.

| Position | H mean | J mean | Mean gap | H P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 217.184 | 1.256 | +215.928 (+17186.50%) | 353.962 | 3.868 | +350.095 (+9052.20%) |
| [2 · Admission to Apply](#p2) | 357.539 | 112.578 | +244.961 (+217.59%) | 479.724 | 144.611 | +335.113 (+231.73%) |
| [3 · Business computation](#p3) | 0.026 | 0.061 | -0.035 (-57.42%) | 0.226 | 0.276 | -0.050 (-17.97%) |
| [4 · State installation](#p4) | 0.026 | 0.052 | -0.026 (-49.24%) | 0.206 | 0.189 | +0.018 (+9.31%) |
| [5 · Result observation](#p5) | 0.220 | 0.075 | +0.145 (+194.19%) | 0.600 | 0.182 | +0.418 (+229.13%) |
| [6 · Before log I/O](#p6) | 0.871 | 24.538 | -23.667 (-96.45%) | 1.090 | 35.340 | -34.250 (-96.92%) |
| [7 · Leader log persistence](#p7) | 186.583 | 39.306 | +147.277 (+374.69%) | 216.283 | 56.460 | +159.823 (+283.07%) |
| [8 · First send to first ACK](#p8) | 198.884 | 93.334 | +105.550 (+113.09%) | 237.125 | 115.288 | +121.837 (+105.68%) |
| [9 · Admission to commit handoff](#p9) | 295.152 | 108.756 | +186.397 (+171.39%) | 410.981 | 144.420 | +266.562 (+184.57%) |
| [10 · Handoff to commit I/O](#p10) | 0.166 | N/A | N/A | 0.216 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 56.710 | N/A | N/A | 117.061 | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 62.386 | 3.823 | +58.564 (+1532.06%) | 118.213 | 10.358 | +107.855 (+1041.26%) |

Checked per request **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 ends at H’s `COMMIT_SUBMITTED` or J’s `COMMIT_READY` and includes steps 6, 7 and 8. Step 12 includes 10 and 11. Steps 7 and 8 overlapped by 182.600 ms (H) and 35.921 ms (J) on average. A shared publication can overlap different batches. Intersection calculations count each nanosecond once using interval unions. Never add percentiles or overlapping spans. Exclusive disk, network and CPU costs are unknown. N/A indicates no separate equivalent marker.

### Waiting before commit handoff

The first successful acknowledgement (ACK) preceded commit handoff by 95.143 ms on H versus 0.094 ms on J. On H, from the later of local log durability and first ACK to handoff, 90.650 of 91.415 ms overlapped other storage work. Those markers alone do not establish term, membership or quorum eligibility. Means are request-weighted. Rows below use the last index of each reserved batch.

| Last index | ACK to handoff ms | After both ms | Overlapping ms | Publication → later index |
|---|---:|---:|---:|---:|
| 2 | 34.854 | 34.854 | 34.854 | Shared → 34 |
| 34 | 172.082 | 172.082 | 171.299 | Standalone |
| 65 | 16.179 | 0.783 | 0.000 | Standalone |
| 66 | 36.265 | 36.265 | 36.265 | Shared → 98 |
| 98 | 152.486 | 152.486 | 151.639 | Standalone |
| 129 | 39.339 | 39.339 | 38.646 | Standalone |

For a standalone commit the dispatcher records `COMMIT_SUBMITTED` on submission. For shared publication the storage worker records it after forcing the successor’s data and sampling the eligible older prefix, before writing the metadata. We count a shared publication only when handoff, commit I/O start and durable markers occur on the same thread entirely within a later append’s I/O interval. Step 10 then has no worker handoff queue. Publication cannot commit that later batch itself.

The trace reserved 1 / 32 / 31 / 1 / 32 / 31 writes in order. Of these, 2/6 batches reached the 32-entry cap. The separate timing rounds use write-leader data forces as supporting evidence of fragmentation. Counts cannot recover exact batch sizes.

[Marker order](evidence/write-observations.json) shows none of the 2 shared publications had both earlier local durability and first successful ACK before the successor reservation. This sample cannot establish activation of the pre-qualified branch. A later worker sample may lengthen step 9 even when a separate publication is saved.

## Mechanisms, limits and tests by position

The corresponding rows above give means, P99s and gaps. Cases 03 and 04 use controls 01 and 06 respectively. Cases 07 and 08 supply the traces. Reservation, replication and storage changes were tested together. Individual contributions remain unknown. Isolated follow-ups below are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H measures through index reservation. It may stage one successor while committing the durable tail. Admission overlapped storage by 208.246 ms on average. J marks log-manager entry and can accept while capacity remains. These boundaries only partly match. Toggle staging alone with bounded capacity and contiguous indices. Require both the per-request wait through step 6 and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

**2 · Admission to Apply**  Business work waits for committed progress. Different handoff markers may move delay between steps 9 and 12. Compare the whole interval per request without applying early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

**3 · Business computation**  Both use the same transfer calculation. The gap is unexplained. If allocation tracing implicates temporary objects, reduce allocations and compare computation P99 with identical results and deterministic replay. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p4"></a>

**4 · State installation**  State publication stays ordered. Empty history cannot explain growth cost. Compare installation P99 and allocation with preloaded histories while preserving immutable prior snapshots. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p5"></a>

**5 · Result observation**  H polls for commit, Apply and receipt identity. J completes via a state-machine callback. Internal cost of this adapter difference is unknown. Test bounded notifications against polling and verify CPU, latency, receipt identity and single completion. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

**6 · Before log I/O**  H measures reservation to log I/O start, potentially including a prior commit. First send preceded storage submission for 0 batches. J can coalesce work at its disk consumer. Measure both sides of storage submission separately under one writer to check for shifted admission cost. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

**7 · Leader log persistence**  H forces segmented records and publishes metadata. J synchronously writes RocksDB. Counts and boundaries are observable, exclusive disk time unknown. Hold batches and replication fixed, toggle shared publication and check forces, latency and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First send to first ACK includes follower persistence. J lacks the same follower breakdown, so exclusive network time is unknown. Fix transport and window, vary follower batching and require better steps 8 and 9 with durable ACKs. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to commit handoff**  First send followed admission by 1.125 ms on H and 15.327 ms on J. H marks handoff at dispatcher submission or worker sampling of an older prefix. J advances through quorum ballots. Isolate shared publication, preserve current-term and quorum checks, and reject shifts of delay into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for a worker. Shared commits stay on the current thread. J has no equivalent standalone task. Compare queue P99 for standalone commits only, checking fairness, ordering and shutdown under multi-group load. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit metadata persistence**  H persists committed progress before Apply. J lacks an equivalent per-advance commit-index write and still persists its logs. Limit sharing to eligible older prefixes and check power-loss recovery, metadata writes and step 12. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  H executes on a state worker after publication. J can coalesce commit notifications. Exclusive scheduling cost is unknown. Hold durability fixed and compare wakeups for less publish-to-execution wait with complete ordered execution. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trials and decision

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| 01-before | Control `fd9fd88` | 164.124 | 383.524 | 674.460 | 674.760 |
| 02-jraft | JRaft 1.4.1 | 463.379 | 135.866 | 185.090 | 185.162 |
| 03-after | Candidate `src 96f47e61b7` | 147.934 | 429.209 | 591.884 | 591.900 |
| 04-after | Candidate `src 96f47e61b7` | 145.362 | 433.528 | 632.438 | 632.444 |
| 05-jraft | JRaft 1.4.1 | 434.404 | 144.861 | 185.699 | 185.896 |
| 06-before | Control `fd9fd88` | 153.561 | 407.249 | 683.556 | 683.830 |

| Candidate / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|
| 03 / 01 | -9.86% | +11.91% | -12.24% | -12.28% |
| 03 / 02 | -68.07% | +215.91% | +219.78% | +219.67% |
| 04 / 06 | -5.34% | +6.45% | -7.48% | -7.51% |
| 04 / 05 | -66.54% | +199.27% | +240.57% | +240.21% |

Round two reversed the order. The candidate reduced mean without a worse P99 in 0/2 rounds against the control. Against JRaft it met mean and P99 parity in 0/2 rounds, and half mean with no worse P99 in 0/2. The [full target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) requires all scheduled pairs in both history settings. This is a directional check. Formal acceptance is **NOT RUN**.

| Version | Append queue ms | Worker queue ms | Data forces | Metadata forces | Directory forces |
|---|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 87.764 | 0.060 | 201 | 268 | 268 |
| Candidate `src 96f47e61b7` | 115.498 | 0.045 | 240 | 290 | 288 |

Queue means and force counts use timing-run counter deltas across three replicas. Total queue time is divided by the respective request or task count. Native JRaft metrics were off. Force totals include followers and cannot determine latency per operation. A shared publication may save a sync while earlier index reservation extends step 6. The overall result matters.

### Leader forces in timing runs

[Per-node counters](evidence/write-observations.json) identify the node with all 1,024 append observations as the write leader. Each cell gives count and mean milliseconds using count and duration deltas over the same interval. A force includes filesystem and scheduling waits. It does not isolate device time or individual write latency.

| Case | Leader | Log data | Metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 33 / 29.540 | 65 / 26.668 | 65 / 26.135 |
| 03-after | node-2 | 39 / 31.153 | 62 / 29.512 | 62 / 27.879 |
| 04-after | node-1 | 41 / 32.203 | 66 / 31.362 | 66 / 25.621 |
| 06-before | node-2 | 34 / 30.226 | 66 / 28.165 | 66 / 25.961 |

Pooling only the two empty-history write leaders, control to candidate force counts changed from 67 to 80 for data, 131 to 128 for metadata and 131 to 128 for directories. The first two trials stay separate.

**Decision**  Revert the ordinary append entry-count restriction and keep receipt ordering fixes. Throughput fell 9.86% and 5.34%, mean latency rose 11.91% and 6.45%. P99 improved by 12.24% and 7.48%, but write-leader data force counts still exceeded the corresponding controls. This combined trial cannot assign the throughput regression to one change.

## Evidence and verification

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap · 178.16 s wall time including startup, warmup and diagnostics

CPU and disk were shared. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution. H caps appends at 49,152 bytes with 98,304 in flight. J checks a 49,152-byte threshold before the next entry, separate from the snapshot copying limit. Default window, full 18-case comparison, multi-host runs and soak tests are **NOT RUN**.

Rechecked 6,144 timed successes, zero driver drops, 256 diagnostic traces, replica agreement, acknowledged history, calculation placement and effective settings. The archive retains raw timing data plus account, write and peer replication events. Metadata describes the full export. The repository reducer can replay the archived events.

The [19 archived Java files](evidence/trial-sources.zip) contain the differences from `fd9fd88`. Set `RESTORED_TRIAL` to an independent copy of that baseline. Extract the archive there, preserving relative paths, and build the candidate in this copy. Keep `EVIDENCE` pointed at the absolute path to this evidence directory.

[JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [Historical trials](../2026-11-07-current-overview/final-report.en.md)

[Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS). Run the first block offline from the repository root. For a new timing run set `BASE_LIB` to the verified original runtime library directory and `CANDIDATE_LIB` to the candidate `installDist` library directory. Use JDK 21, keep CRLF line endings for `gradlew.bat` and check the candidate fingerprint against the manifest before timing.

```sh
EVIDENCE="$PWD/docs/benchmark/analysis/2026-12-13-ordered-write-full-only/evidence"
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
cd "$RESTORED_TRIAL" || exit 1
python3 -B "$EVIDENCE/runner.py.txt" --fingerprint
```

```sh
RUN_ROOT="$(mktemp -d /tmp/hyperraft-pipeline.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$BASE_LIB" "$CANDIDATE_LIB" "$RUN_ROOT/out" \
  --built-from 96f47e61b7853ca406ec1fa46dad8200330433715affe11da43b7e97132a008a
```

Preloaded history was not tested in this comparison.
