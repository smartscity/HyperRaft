# Default write scheduling · Account transfers vs JRaft · 2026-12-13

## Results at a glance

**Default write scheduling was measured.** None of the eight JVMs set `hyperraft.experimental.orderedWrites`. [Storage assembly](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) disables early reservation and shared publication by default. The independent replication window used the aligned configuration. This build with the experiment enabled is **NOT RUN**.

**Both rounds missed JRaft parity.** In the two empty-history rounds the candidate completed 167.9 writes/s versus JRaft’s 454.9. Its mean was 2.69× JRaft’s, its P99 3.33×. Against the same-run control, pooled throughput changed by -1.50%, mean by +2.15% and P99 by +2.39%.

[中文](final-report.zh-CN.md) · [Design and acceptance](../../../engineering/Ordered-Write-Pipeline-2026-12-13.md) · [Raw rows](evidence/raw.zip) · [Manifest](evidence/run.json) · [Statistics](evidence/summary.json) · [Validation](evidence/validation.json)

Measured 2026-12-13 and reported 2026-12-13 in Singapore. HEAD was `fd9fd88` at measurement and `fd9fd88` at report time. The measurement checkout had uncommitted changes. SHA-256 prefix `959d9201f6` identifies the candidate’s production, build and harness inputs, verified by reconstructing the inputs from the baseline and archived source. The production, build and harness inputs also matched the checkout at report time. Baseline `fd9fd88` has unchanged runtime sources from `bbf1c5b`. Its runtime JARs were hash-verified. All JVMs shared the candidate harness checkout. Environment Git IDs identify that checkout. The manifest identifies loaded binaries.

The [initial attempt](../2026-12-13-ordered-write-default-failed/appendix.en.md) failed history verification on case 3 and was excluded in full. The revised [verifier](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftMatrixFleet.java) compares all replicas against one immutable leader snapshot per pass and keeps the timeout and full history assertions. Across attempts only the common `hyperraft-benchmark` JAR hash changed in each classpath. This run restarted at case 1.

The [pre-gate candidate](../2026-12-13-ordered-write-pipeline/final-report.en.md) and its three predecessors used the earlier harness and remain separate. The experiment had no consistent empty-history gain. This run retained in-memory replication and same-term ACK handling with standalone commits. There was no paired flag-on run.

Three replicas in one JVM, one group, empty history and 64 in flight. Each fresh JVM warmed up 512 transfers in a separate cluster, then issued 1,024 closed-loop 29-byte transfers in a fresh cluster. Shared immutable history, one log entry per write and at most 32 entries per append. Timing covers embedded issue through observation after commit and leader Apply. Remote client RPC was excluded. Stage probes were off and driver counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 170.493 | 365.943 | 355.985 | 430.684 | 627.401 | 879.878 | 5.360 |
| Default scheduling `src 959d9201f6` | 167.944 | 373.810 | 375.926 | 463.893 | 642.378 | 691.566 | 4.716 |
| JRaft 1.4.1 | 454.851 | 138.992 | 148.667 | 170.073 | 192.724 | 192.973 | 1.582 |

Each variant uses 2,048 raw completion-minus-issue values for the mean and nearest-rank quantiles. Throughput divides successes by the sum of timed durations. P99.9 is just the third slowest observation. With opt-in `EFFECTIVE_V1`, source and settings allow two data RPCs per peer in both engines. Actual occupancy is unknown. HyperRaft configures 2 with Aeron UDP, forced segments and durable metadata. JRaft configures 1 with Bolt TCP, synchronous RocksDB and `syncMeta` enabled. Both require majority durability and successful leader Apply.

### Twelve positions in separate diagnostic runs

Separate runs enabled stage probes for 128 candidate and 128 JRaft requests. Of **5 candidate reservations**, 0 occurred during an earlier standalone commit and 0 first sent during that interval. Commit advances included 0 shared metadata publications with a later append, 4 standalone operations and 0 unclassified. These observations identify mechanisms. They cannot apportion the timing-run gap or predict savings.

![Ordered path per request](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · H denotes the candidate and J denotes JRaft. Values are milliseconds. Gaps are H minus J, relative to J.

| Position | H mean | J mean | Mean gap | H P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 173.936 | 1.009 | +172.927 (+17138.90%) | 439.960 | 2.652 | +437.308 (+16492.64%) |
| [2 · Admission to Apply](#p2) | 272.529 | 104.329 | +168.200 (+161.22%) | 444.173 | 116.756 | +327.417 (+280.43%) |
| [3 · Business computation](#p3) | 0.016 | 0.028 | -0.012 (-42.86%) | 0.093 | 0.110 | -0.016 (-14.99%) |
| [4 · State installation](#p4) | 0.015 | 0.023 | -0.008 (-36.72%) | 0.104 | 0.059 | +0.045 (+76.09%) |
| [5 · Result observation](#p5) | 0.161 | 0.036 | +0.124 (+340.78%) | 0.485 | 0.139 | +0.346 (+249.88%) |
| [6 · Before log I/O](#p6) | 1.679 | 17.237 | -15.557 (-90.26%) | 8.330 | 20.293 | -11.963 (-58.95%) |
| [7 · Leader log persistence](#p7) | 145.016 | 37.684 | +107.333 (+284.83%) | 202.285 | 38.473 | +163.812 (+425.78%) |
| [8 · First send to first ACK](#p8) | 158.520 | 74.089 | +84.431 (+113.96%) | 190.747 | 76.832 | +113.915 (+148.26%) |
| [9 · Admission to commit handoff](#p9) | 215.334 | 102.592 | +112.741 (+109.89%) | 382.990 | 114.094 | +268.896 (+235.68%) |
| [10 · Handoff to commit I/O](#p10) | 0.115 | N/A | N/A | 0.181 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 54.105 | N/A | N/A | 75.205 | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 57.196 | 1.737 | +55.458 (+3192.68%) | 76.639 | 5.042 | +71.597 (+1419.98%) |

Checked per request **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 ends at H’s `COMMIT_SUBMITTED` or J’s `COMMIT_READY` and includes steps 6, 7 and 8. Step 12 includes 10 and 11. Steps 7 and 8 overlapped by 140.383 ms (H) and 21.693 ms (J) on average. Intersection calculations count each nanosecond once using interval unions. Never add percentiles or overlapping spans. Exclusive disk, network and CPU costs are unknown. N/A indicates no separate equivalent marker.

### Waiting before commit handoff

The first successful acknowledgement (ACK) preceded commit handoff by 54.932 ms on H versus 0.062 ms on J. On H, from the later of local log durability and first ACK to handoff, 50.231 of 50.501 ms overlapped other storage work. Those markers alone do not establish term, membership or quorum eligibility. Means are request-weighted. Rows below use the last index of each reserved batch.

| Last index | ACK to handoff ms | After both ms | Overlapping ms | Publication → later index |
|---|---:|---:|---:|---:|
| 21 | 183.563 | 183.563 | 183.259 | Standalone |
| 53 | 18.027 | 0.304 | 0.000 | Standalone |
| 65 | 131.716 | 131.716 | 131.277 | Standalone |
| 97 | 37.496 | 37.496 | 37.157 | Standalone |
| 129 | 0.085 | 0.085 | 0.000 | Standalone |

Here the dispatcher records `COMMIT_SUBMITTED` when it submits the standalone task. Step 10 ends when the worker begins I/O and step 11 ends at durability. In earlier shared commits the worker recorded this marker after forcing successor data and before writing metadata. That boundary differs across trials for steps 9 and 10.

The trace reserved 20 / 32 / 12 / 32 / 32 writes in order. Of these, 3/5 batches reached the 32-entry cap. The separate timing rounds use write-leader data forces as supporting evidence of fragmentation. Counts cannot recover exact batch sizes.

This trace captured no shared publication. The timing rounds lacked per-batch markers, so force counts cannot reveal exact branch hit counts.

## Mechanisms, limits and tests by position

The corresponding rows above give means, P99s and gaps. Cases 03 and 04 use controls 01 and 06 respectively. Cases 07 and 08 supply the traces. Individual changes were not toggled separately and their contributions remain unknown. Isolated follow-ups below are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H measures through index reservation. Default scheduling waits for the prior commit task to complete before reserving the next batch. Admission overlapped storage by 169.524 ms on average. J marks log-manager entry and can accept while capacity remains. These boundaries only partly match. Toggle staging alone with bounded capacity and contiguous indices. Require both the per-request wait through step 6 and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

**2 · Admission to Apply**  Business work waits for committed progress. Different handoff markers may move delay between steps 9 and 12. Compare the whole interval per request without applying early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

**3 · Business computation**  Both use the same transfer calculation. The gap is unexplained. If allocation tracing implicates temporary objects, reduce allocations and compare computation P99 with identical results and deterministic replay. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p4"></a>

**4 · State installation**  State publication stays ordered. Empty history cannot explain growth cost. Compare installation P99 and allocation with preloaded histories while preserving immutable prior snapshots. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p5"></a>

**5 · Result observation**  H polls for commit, Apply and receipt identity. J completes via a state-machine callback. Internal cost of this adapter difference is unknown. Test bounded notifications against polling and verify CPU, latency, receipt identity and single completion. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

**6 · Before log I/O**  H measures from reservation to the start of log I/O. First send preceded storage submission for 0 batches. J can coalesce work at its disk consumer. Measure both sides of storage submission separately under one writer to check for shifted admission cost. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

**7 · Leader log persistence**  H forces segmented records and publishes metadata. J synchronously writes RocksDB. Counts and boundaries are observable, exclusive disk time unknown. Hold batches and replication fixed, toggle shared publication and check forces, latency and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First send to first ACK includes follower persistence. J lacks the same follower breakdown, so exclusive network time is unknown. Fix transport and window, vary follower batching and require better steps 8 and 9 with durable ACKs. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to commit handoff**  First send followed admission by 1.882 ms on H and 28.442 ms on J. H marks handoff at dispatcher submission. J advances through quorum ballots. Isolate shared publication, preserve current-term and quorum checks, and reject shifts of delay into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for a worker. J has no equivalent standalone task. Compare queue P99 for standalone commits only, checking fairness, ordering and shutdown under multi-group load. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit metadata persistence**  H persists committed progress before Apply. J lacks an equivalent per-advance commit-index write and still persists its logs. Limit sharing to eligible older prefixes and check power-loss recovery, metadata writes and step 12. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  H executes on a state worker after publication. J can coalesce commit notifications. Exclusive scheduling cost is unknown. Hold durability fixed and compare wakeups for less publish-to-execution wait with complete ordered execution. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trials and decision

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| 01-before | Control `fd9fd88` | 170.654 | 364.998 | 430.687 | 695.424 |
| 02-jraft | JRaft 1.4.1 | 441.155 | 143.042 | 192.863 | 192.990 |
| 03-after | Default scheduling `src 959d9201f6` | 165.778 | 384.743 | 642.398 | 642.405 |
| 04-after | Default scheduling `src 959d9201f6` | 170.167 | 362.877 | 475.942 | 691.567 |
| 05-jraft | JRaft 1.4.1 | 469.425 | 134.942 | 184.011 | 184.112 |
| 06-before | Control `fd9fd88` | 170.334 | 366.888 | 879.872 | 879.879 |

| Candidate / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|
| 03 / 01 | -2.86% | +5.41% | +49.16% | -7.62% |
| 03 / 02 | -62.42% | +168.97% | +233.09% | +232.87% |
| 04 / 06 | -0.10% | -1.09% | -45.91% | -21.40% |
| 04 / 05 | -63.75% | +168.91% | +158.65% | +275.62% |

Round two reversed the order. The candidate reduced mean without a worse P99 in 1/2 rounds against the control. Against JRaft it met mean and P99 parity in 0/2 rounds, and half mean with no worse P99 in 0/2. The [full target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) requires all scheduled pairs in both history settings. This is a directional check. Formal acceptance is **NOT RUN**.

| Version | Append queue ms | Worker queue ms | Data forces | Metadata forces | Directory forces |
|---|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 81.954 | 0.043 | 201 | 270 | 269 |
| Default scheduling `src 959d9201f6` | 81.390 | 0.039 | 198 | 267 | 266 |

Queue means and force counts use timing-run counter deltas across three replicas. Total queue time is divided by the respective request or task count. Native JRaft metrics were off. Force totals include followers and cannot determine latency per operation.

### Leader forces in timing runs

[Per-node counters](evidence/write-observations.json) identify the node with all 1,024 append observations as the write leader. Each cell gives count and mean milliseconds using count and duration deltas over the same interval. A force includes filesystem and scheduling waits. It does not isolate device time or individual write latency.

| Case | Leader | Log data | Metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-3 | 33 / 26.960 | 66 / 30.478 | 66 / 25.198 |
| 03-after | node-3 | 33 / 26.342 | 65 / 25.955 | 65 / 25.976 |
| 04-after | node-1 | 33 / 26.440 | 65 / 27.749 | 65 / 25.321 |
| 06-before | node-2 | 34 / 27.736 | 67 / 26.576 | 67 / 25.528 |

Pooling only the two empty-history write leaders, control to candidate force counts changed from 67 to 66 for data, 133 to 130 for metadata and 133 to 130 for directories. Earlier trials stay separate.

**Decision**  Keep the experiment off. Throughput was slightly lower than the matched control in each round. Mean and P99 changed in opposite directions between rounds. P99.9 fell in both rounds but represents just the second slowest of 1,024 observations per round. These samples cannot establish a repeatable gain. Hold binaries, verifier and storage policy fixed in future paired tests. Isolate staging from shared publication, measure admission and pre-commit waits, and check crash recovery and receipt order.

## Evidence and verification

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap · 157.71 s wall time including startup, warmup and diagnostics

CPU and disk were shared. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution. H caps appends at 49,152 bytes with 98,304 in flight. J checks a 49,152-byte threshold before the next entry, separate from the snapshot copying limit. Default window, full 18-case comparison, multi-host runs and soak tests are **NOT RUN**.

Rechecked 6,144 timed successes, zero driver drops, 256 diagnostic traces, replica agreement, acknowledged history, calculation placement and effective settings. The archive retains raw timing data plus account, write and peer replication events. Metadata describes the full export. The repository reducer can replay the archived events.

The [candidate source](evidence/trial-sources.zip) contains the 21 Java files (including the two verifier files) changed from `fd9fd88`. Set `RESTORED_TRIAL` to a separate baseline copy and extract the archive there, preserving relative paths, before building the candidate. Keep the measured CRLF line endings in `gradlew.bat`. The baseline and archive reproduce the digest of all 778 inputs.

[JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [Historical trials](../2026-11-07-current-overview/final-report.en.md)

[Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS). Run the first block offline from the repository root. For a new timing run set `BASE_LIB` to the verified original runtime library directory and `CANDIDATE_LIB` to the candidate `installDist` library directory. Use JDK 21 and check the candidate fingerprint against the manifest before timing.

```sh
EVIDENCE="$PWD/docs/benchmark/analysis/2026-12-13-ordered-write-default/evidence"
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
cd "$RESTORED_TRIAL" || exit 1
python3 -B "$EVIDENCE/runner.py.txt" --fingerprint
```

```sh
RUN_ROOT="$(mktemp -d /tmp/hyperraft-pipeline.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$BASE_LIB" "$CANDIDATE_LIB" "$RUN_ROOT/out" \
  --built-from 959d9201f6c486833a6b000eac210321d9808bfda123a01cd14b93a3a3228721
```

Preloaded history was not tested in this comparison.
