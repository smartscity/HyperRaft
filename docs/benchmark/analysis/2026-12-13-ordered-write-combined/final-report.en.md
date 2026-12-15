# Ordered write pipeline · Second trial · 2026-12-13

## Results at a glance

**P99 improved against the control in both rounds, but throughput moved in opposite directions. Both rounds missed JRaft parity.** The candidate completed 148.6 writes/s versus JRaft’s 455.8. Its mean was 3.07× JRaft’s, its P99 3.16×. Against the same-run control, pooled throughput changed by -0.76%, mean by +0.75% and P99 by -23.93%.

[中文](final-report.zh-CN.md) · [Design and acceptance](../../../engineering/Ordered-Write-Pipeline-2026-12-13.md) · [Raw rows](evidence/raw.zip) · [Manifest](evidence/run.json) · [Statistics](evidence/summary.json) · [Validation](evidence/validation.json)

Measured 2026-12-13 and reported 2026-12-13 in Singapore. HEAD was `fd9fd88` at measurement and `fd9fd88` at report time. The measurement checkout had uncommitted changes. SHA-256 prefix `37bb36a38e` identifies the candidate’s production, build and harness inputs, verified at first archival. Subsequent edits lie outside this measurement. Baseline `fd9fd88` has unchanged runtime sources from `bbf1c5b`. Its runtime JARs were hash-verified. All JVMs shared the candidate harness checkout. Environment Git IDs identify that checkout. The manifest identifies loaded binaries.

The [first trial](../2026-12-13-ordered-write-trial/final-report.en.md) lost throughput and mean latency in both rounds against its own control. We rejected that configuration. At append completion the second candidate can combine an eligible older commit with a full successor already waiting. It does not wait to form a batch. Staging, publication, empty probes and deferred peer reads were tested together. Each trial keeps its own controls.

Three replicas in one JVM, one group, empty history and 64 in flight. Each fresh JVM warmed up 512 transfers in a separate cluster, then issued 1,024 closed-loop 29-byte transfers in a fresh cluster. Shared immutable history, one log entry per write and at most 32 entries per append. Timing covers embedded issue through observation after commit and leader Apply. Remote client RPC was excluded. Stage probes were off and driver counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 149.720 | 418.117 | 407.668 | 699.858 | 762.695 | 826.555 | 7.128 |
| Candidate `src 37bb36a38e` | 148.576 | 421.266 | 427.458 | 523.624 | 580.208 | 625.066 | 6.093 |
| JRaft 1.4.1 | 455.795 | 137.394 | 147.631 | 168.805 | 183.659 | 183.758 | 1.517 |

Each variant uses 2,048 raw completion-minus-issue values for the mean and nearest-rank quantiles. Throughput divides successes by the sum of timed durations. P99.9 is just the third slowest observation. With opt-in `EFFECTIVE_V1`, source and settings allow two data RPCs per peer in both engines. Actual occupancy is unknown. HyperRaft configures 2 with Aeron UDP, forced segments and durable metadata. JRaft configures 1 with Bolt TCP, synchronous RocksDB and `syncMeta` enabled. Both require majority durability and successful leader Apply.

### Twelve positions in separate diagnostic runs

Separate runs enabled stage probes for 128 candidate and 128 JRaft requests. Of **6 candidate reservations**, 0 occurred during an earlier standalone commit and 0 first sent during that interval. Commit advances included 5 shared metadata publications with a later append, 1 standalone operations and 0 unclassified. These observations identify mechanisms. They cannot apportion the timing-run gap or predict savings.

![Ordered path per request](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · H denotes the candidate and J denotes JRaft. Values are milliseconds. Gaps are H minus J, relative to J.

| Position | H mean | J mean | Mean gap | H P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 198.689 | 1.725 | +196.964 (+11416.68%) | 332.332 | 4.399 | +327.933 (+7454.25%) |
| [2 · Admission to Apply](#p2) | 295.590 | 114.020 | +181.570 (+159.24%) | 346.705 | 131.123 | +215.582 (+164.41%) |
| [3 · Business computation](#p3) | 0.034 | 0.039 | -0.005 (-12.75%) | 0.204 | 0.139 | +0.065 (+46.61%) |
| [4 · State installation](#p4) | 0.027 | 0.032 | -0.005 (-15.79%) | 0.170 | 0.116 | +0.054 (+46.51%) |
| [5 · Result observation](#p5) | 0.215 | 0.049 | +0.166 (+339.56%) | 0.687 | 0.139 | +0.548 (+394.43%) |
| [6 · Before log I/O](#p6) | 1.291 | 21.235 | -19.944 (-93.92%) | 11.332 | 36.107 | -24.775 (-68.62%) |
| [7 · Leader log persistence](#p7) | 147.575 | 42.511 | +105.064 (+247.15%) | 207.917 | 57.096 | +150.822 (+264.15%) |
| [8 · First send to first ACK](#p8) | 149.248 | 82.323 | +66.925 (+81.30%) | 209.697 | 93.703 | +115.994 (+123.79%) |
| [9 · Admission to commit handoff](#p9) | 186.591 | 111.441 | +75.150 (+67.43%) | 246.866 | 130.306 | +116.560 (+89.45%) |
| [10 · Handoff to commit I/O](#p10) | 0.040 | N/A | N/A | 0.115 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 105.521 | N/A | N/A | 152.843 | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 108.999 | 2.579 | +106.420 (+4126.48%) | 158.571 | 7.110 | +151.461 (+2130.35%) |

Checked per request **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Steps 7 and 8 overlapped by 143.023 ms (H) and 29.969 ms (J) on average. A shared publication can overlap different batches. Intersection calculations count each nanosecond once using interval unions. Never add percentiles or overlapping spans. Exclusive disk, network and CPU costs are unknown. N/A indicates no separate equivalent marker.

### Waiting before commit handoff

The first successful acknowledgement (ACK) preceded commit handoff by 35.834 ms on H versus 0.094 ms on J. On H, from the later of local log durability and first ACK to handoff, 31.340 of 31.500 ms overlapped other storage work. Those markers alone do not establish term, membership or quorum eligibility. Means are request-weighted. Rows below use the last index of each reserved batch.

| Last index | ACK to handoff ms | After both ms | Overlapping ms | Publication → later index |
|---|---:|---:|---:|---:|
| 3 | 37.658 | 37.658 | 37.658 | Shared → 35 |
| 35 | 34.772 | 34.772 | 34.772 | Shared → 65 |
| 65 | 36.093 | 36.093 | 36.093 | Shared → 67 |
| 67 | 36.696 | 36.696 | 36.696 | Shared → 99 |
| 99 | 52.103 | 52.103 | 52.103 | Shared → 129 |
| 129 | 19.177 | 0.683 | 0.000 | Standalone |

The dispatcher submits a standalone commit to a storage worker. For shared publication, the worker samples an already quorum-qualified older prefix after forcing the next batch’s data. This sample marks handoff. We count a shared publication only when handoff, commit I/O start and durable markers occur on the same thread entirely within a later append’s I/O interval. Step 10 then has no worker handoff queue. Publication cannot commit that later batch itself.

[Marker order](evidence/write-observations.json) shows the first ACK for the earlier batch arrived after the next reservation in all five shared publications. The storage worker can accept an older prefix during the following append. This trace gives no evidence that the extra branch for a pre-qualified commit and a full successor ran. Step 9 ends at the worker sample, so it can lengthen even if a separate sync is saved.

## Mechanisms, limits and tests by position

The corresponding rows above give means, P99s and gaps. Cases 03 and 04 use controls 01 and 06 respectively. Cases 07 and 08 supply the traces. Reservation, replication and storage changes were tested together. Individual contributions remain unknown. Isolated follow-ups below are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H measures through index reservation. It may stage one successor while committing the durable tail. Admission overlapped storage by 188.641 ms on average. J marks log-manager entry and can accept while capacity remains. These boundaries only partly match. Toggle staging alone with bounded capacity and contiguous indices. Require both the per-request wait through step 6 and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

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

**9 · Admission to commit handoff**  First send followed admission by 1.509 ms on H and 29.024 ms on J. H marks handoff at dispatcher submission or worker sampling of an older prefix. J advances through quorum ballots. Isolate shared publication, preserve current-term and quorum checks, and reject shifts of delay into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for a worker. Shared commits stay on the current thread. J has no equivalent standalone task. Compare queue P99 for standalone commits only, checking fairness, ordering and shutdown under multi-group load. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit metadata persistence**  H persists committed progress before Apply. J lacks an equivalent per-advance commit-index write and still persists its logs. Limit sharing to eligible older prefixes and check power-loss recovery, metadata writes and step 12. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  H executes on a state worker after publication. J can coalesce commit notifications. Exclusive scheduling cost is unknown. Hold durability fixed and compare wakeups for less publish-to-execution wait with complete ordered execution. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trials and decision

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| 01-before | Control `fd9fd88` | 141.218 | 444.879 | 699.887 | 826.575 |
| 02-jraft | JRaft 1.4.1 | 456.059 | 136.962 | 183.705 | 183.823 |
| 03-after | Candidate `src 37bb36a38e` | 149.159 | 420.756 | 558.996 | 625.074 |
| 04-after | Candidate `src 37bb36a38e` | 147.997 | 421.777 | 580.211 | 580.353 |
| 05-jraft | JRaft 1.4.1 | 455.530 | 137.826 | 168.003 | 172.694 |
| 06-before | Control `fd9fd88` | 159.311 | 391.355 | 772.344 | 772.755 |

| Candidate / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|
| 03 / 01 | +5.62% | -5.42% | -20.13% | -24.38% |
| 03 / 02 | -67.29% | +207.21% | +204.29% | +240.04% |
| 04 / 06 | -7.10% | +7.77% | -24.88% | -24.90% |
| 04 / 05 | -67.51% | +206.02% | +245.36% | +236.06% |

Round two reversed the order. The candidate reduced mean without a worse P99 in 1/2 rounds against the control. Against JRaft it met mean and P99 parity in 0/2 rounds, and half mean with no worse P99 in 0/2. The [full target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) requires all scheduled pairs in both history settings. This is a directional check. Formal acceptance is **NOT RUN**.

| Version | Append queue ms | Worker queue ms | Data forces | Metadata forces | Directory forces |
|---|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 105.260 | 0.091 | 204 | 278 | 276 |
| Candidate `src 37bb36a38e` | 119.895 | 0.046 | 261 | 275 | 275 |

Queue means and force counts use timing-run counter deltas across three replicas. Total queue time is divided by the respective request or task count. Native JRaft metrics were off. Force totals include followers and cannot determine latency per operation. A shared publication may save a sync while earlier index reservation extends step 6. The overall result matters.

### Leader forces in timing runs

[Per-node counters](evidence/write-observations.json) identify the node with all 1,024 append observations as the write leader. Each cell gives count and mean milliseconds using count and duration deltas over the same interval. A force includes filesystem and scheduling waits. It does not isolate device time or individual write latency.

| Case | Leader | Log data | Metadata | Directory |
|---|---:|---:|---:|---:|
| 01-before | node-1 | 34 / 29.543 | 66 / 36.020 | 66 / 27.524 |
| 03-after | node-2 | 43 / 32.109 | 48 / 34.483 | 48 / 32.784 |
| 04-after | node-2 | 44 / 32.981 | 49 / 32.720 | 49 / 32.033 |
| 06-before | node-2 | 34 / 25.955 | 67 / 29.176 | 67 / 27.781 |

**Decision**  Retain shared publication for the next comparison. P99 fell 20.13% and 24.88% against the respective controls. Throughput changed by +5.62% and −7.10%. Across both timing rounds, write-leader metadata forces fell from 133 to 97 while log data forces rose from 68 to 87. The six separate diagnostic batches contained 2, 32, 30, 2, 32 and 30 writes. Test whether fewer small batches reduce both data forces and mean latency. Separate timing and diagnostic runs cannot establish causality.

## Evidence and verification

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap · 167.92 s wall time including startup, warmup and diagnostics

CPU and disk were shared. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution. H caps appends at 49,152 bytes with 98,304 in flight. J checks a 49,152-byte threshold before the next entry, separate from the snapshot copying limit. Default window, full 18-case comparison, multi-host runs and soak tests are **NOT RUN**.

Rechecked 6,144 timed successes, zero driver drops, 256 diagnostic traces, replica agreement, acknowledged history, calculation placement and effective settings. The archive retains raw timing data plus account, write and peer replication events. Metadata describes the full export. The repository reducer can replay the archived events.

The [19 archived Java files](evidence/trial-sources.zip) contain the differences from `fd9fd88`. Set `RESTORED_TRIAL` to an independent copy of that baseline. Extract the archive there, preserving relative paths, and build the candidate in this copy. Keep `EVIDENCE` pointed at the absolute path to this evidence directory.

[JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [Historical trials](../2026-11-07-current-overview/final-report.en.md)

[Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS). Run the first block offline from the repository root. For a new timing run set `BASE_LIB` to the verified original runtime library directory and `CANDIDATE_LIB` to the candidate `installDist` library directory. Use JDK 21, keep CRLF line endings for `gradlew.bat` and check the candidate fingerprint against the manifest before timing.

```sh
EVIDENCE="$PWD/docs/benchmark/analysis/2026-12-13-ordered-write-combined/evidence"
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
cd "$RESTORED_TRIAL" || exit 1
python3 -B "$EVIDENCE/runner.py.txt" --fingerprint
```

```sh
RUN_ROOT="$(mktemp -d /tmp/hyperraft-pipeline.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$BASE_LIB" "$CANDIDATE_LIB" "$RUN_ROOT/out" \
  --built-from 37bb36a38e0811d7bc5d3b6c20695367d90b04e3167288c51d94e5614ecc15cf
```

Preloaded history was not tested in this comparison.
