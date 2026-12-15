# Ordered write pipeline · First trial · 2026-12-13

## Results at a glance

**Do not adopt the first variant. Both rounds missed JRaft parity and had higher mean latency than the control.** The candidate completed 123.4 writes/s versus JRaft’s 396.7. Its mean was 3.20× JRaft’s, its P99 3.16×. Against the same-run control, pooled throughput changed by -18.08%, mean by +20.86% and P99 by -0.32%.

[中文](final-report.zh-CN.md) · [Design and acceptance](../../../engineering/Ordered-Write-Pipeline-2026-12-13.md) · [Raw rows](evidence/raw.zip) · [Manifest](evidence/run.json) · [Statistics](evidence/summary.json) · [Validation](evidence/validation.json)

Measured 2026-12-13 and reported 2026-12-13 in Singapore. HEAD was `fd9fd88` at measurement and `fd9fd88` at report time. The measurement checkout had uncommitted changes. SHA-256 prefix `49798a9c36` identifies the candidate’s production, build and harness inputs, verified at first archival. Subsequent edits lie outside this measurement. Baseline `fd9fd88` has unchanged runtime sources from `bbf1c5b`. Its runtime JARs were hash-verified. All JVMs shared the candidate harness checkout. Environment Git IDs identify that checkout. The manifest identifies loaded binaries.

Three replicas in one JVM, one group, empty history and 64 in flight. Each fresh JVM warmed up 512 transfers in a separate cluster, then issued 1,024 closed-loop 29-byte transfers in a fresh cluster. Shared immutable history, one log entry per write and at most 32 entries per append. Timing covers embedded issue through observation after commit and leader Apply. Remote client RPC was excluded. Stage probes were off and driver counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 150.604 | 418.153 | 400.965 | 633.738 | 742.536 | 936.224 | 7.264 |
| Candidate `src 49798a9c36` | 123.374 | 505.390 | 487.775 | 619.586 | 740.183 | 740.594 | 9.984 |
| JRaft 1.4.1 | 396.726 | 158.000 | 152.833 | 218.798 | 234.354 | 234.554 | 2.311 |

Each variant uses 2,048 raw completion-minus-issue values for the mean and nearest-rank quantiles. Throughput divides successes by the sum of timed durations. P99.9 is just the third slowest observation. With opt-in `EFFECTIVE_V1`, source and settings allow two data RPCs per peer in both engines. Actual occupancy is unknown. HyperRaft configures 2 with Aeron UDP, forced segments and durable metadata. JRaft configures 1 with Bolt TCP, synchronous RocksDB and `syncMeta` enabled. Both require majority durability and successful leader Apply.

### Twelve positions in separate diagnostic runs

Separate runs enabled stage probes for 128 candidate and 128 JRaft requests. Of **5 candidate reservations**, 3 occurred during an earlier standalone commit and 3 first sent during that interval. Commit advances included 0 shared metadata publications with a later append, 5 standalone operations and 0 unclassified. These observations identify mechanisms. They cannot apportion the timing-run gap or predict savings.

![Ordered path per request](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · H denotes the candidate and J denotes JRaft. Values are milliseconds. Gaps are H minus J, relative to J.

| Position | H mean | J mean | Mean gap | H P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 244.276 | 3.386 | +240.890 (+7114.46%) | 446.949 | 7.262 | +439.687 (+6054.93%) |
| [2 · Admission to Apply](#p2) | 270.132 | 112.993 | +157.139 (+139.07%) | 311.649 | 147.417 | +164.233 (+111.41%) |
| [3 · Business computation](#p3) | 0.032 | 0.089 | -0.057 (-64.44%) | 0.461 | 0.440 | +0.021 (+4.82%) |
| [4 · State installation](#p4) | 0.055 | 0.100 | -0.045 (-44.76%) | 1.154 | 0.528 | +0.626 (+118.56%) |
| [5 · Result observation](#p5) | 2.025 | 0.117 | +1.908 (+1630.57%) | 6.633 | 0.336 | +6.297 (+1876.06%) |
| [6 · Before log I/O](#p6) | 56.666 | 18.436 | +38.230 (+207.37%) | 93.039 | 49.251 | +43.788 (+88.91%) |
| [7 · Leader log persistence](#p7) | 148.744 | 52.766 | +95.978 (+181.90%) | 208.342 | 75.189 | +133.153 (+177.09%) |
| [8 · First send to first ACK](#p8) | 163.260 | 89.779 | +73.481 (+81.85%) | 176.376 | 108.897 | +67.479 (+61.97%) |
| [9 · Admission to commit handoff](#p9) | 210.642 | 106.772 | +103.870 (+97.28%) | 244.769 | 146.484 | +98.286 (+67.10%) |
| [10 · Handoff to commit I/O](#p10) | 0.184 | N/A | N/A | 0.439 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 55.467 | N/A | N/A | 92.941 | N/A | N/A |
| [12 · Handoff to Apply](#p12) | 59.490 | 6.221 | +53.269 (+856.27%) | 95.498 | 19.641 | +75.857 (+386.21%) |

Checked per request **1 → 9 → 12 → 3 → 4 → 5**, with 2 = 9 + 12. Step 9 includes 6, 7 and 8. Step 12 includes 10 and 11. Steps 7 and 8 overlapped by 102.642 ms (H) and 46.444 ms (J) on average. A shared publication can overlap different batches. Intersection calculations count each nanosecond once using interval unions. Never add percentiles or overlapping spans. Exclusive disk, network and CPU costs are unknown. N/A indicates no separate equivalent marker.

### Waiting before commit handoff

The first successful acknowledgement (ACK) preceded commit handoff by 46.562 ms on H versus 0.364 ms on J. On H, from the later of local log durability and first ACK to handoff, 0.000 of 0.505 ms overlapped other storage work. Those markers alone do not establish term, membership or quorum eligibility. Means are request-weighted. Rows below use the last index of each reserved batch.

| Last index | ACK to handoff ms | After both ms | Overlapping ms | Publication → later index |
|---|---:|---:|---:|---:|
| 4 | 37.015 | 0.438 | 0.000 | Standalone |
| 36 | 57.266 | 0.391 | 0.000 | Standalone |
| 68 | 57.482 | 0.516 | 0.000 | Standalone |
| 100 | 67.927 | 0.970 | 0.000 | Standalone |
| 129 | 0.112 | 0.112 | 0.000 | Standalone |

The dispatcher submits a standalone commit to a storage worker. For shared publication, the worker samples an already quorum-qualified older prefix after forcing the next batch’s data. This sample marks handoff. We count a shared publication only when handoff, commit I/O start and durable markers occur on the same thread entirely within a later append’s I/O interval. Step 10 then has no worker handoff queue. Publication cannot commit that later batch itself.

## Mechanisms, limits and tests by position

The corresponding rows above give means, P99s and gaps. Cases 03 and 04 use controls 01 and 06 respectively. Cases 07 and 08 supply the traces. Reservation, replication and storage changes were tested together. Individual contributions remain unknown. Isolated follow-ups below are **NOT RUN**.

<a id="p1"></a>

**1 · Admission**  H measures through index reservation. It may stage one successor while committing the durable tail. Admission overlapped storage by 240.045 ms on average. J marks log-manager entry and can accept while capacity remains. These boundaries only partly match. Toggle staging alone with bounded capacity and contiguous indices. Require both the per-request wait through step 6 and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

**2 · Admission to Apply**  Business work waits for committed progress. Different handoff markers may move delay between steps 9 and 12. Compare the whole interval per request without applying early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

**3 · Business computation**  Both use the same transfer calculation. The gap is unexplained. If allocation tracing implicates temporary objects, reduce allocations and compare computation P99 with identical results and deterministic replay. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p4"></a>

**4 · State installation**  State publication stays ordered. Empty history cannot explain growth cost. Compare installation P99 and allocation with preloaded histories while preserving immutable prior snapshots. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p5"></a>

**5 · Result observation**  H polls for commit, Apply and receipt identity. J completes via a state-machine callback. Internal cost of this adapter difference is unknown. Test bounded notifications against polling and verify CPU, latency, receipt identity and single completion. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

**6 · Before log I/O**  H measures reservation to log I/O start, potentially including a prior commit. First send preceded storage submission for 3 batches. J can coalesce work at its disk consumer. Measure both sides of storage submission separately under one writer to check for shifted admission cost. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

**7 · Leader log persistence**  H forces segmented records and publishes metadata. J synchronously writes RocksDB. Counts and boundaries are observable, exclusive disk time unknown. Hold batches and replication fixed, toggle shared publication and check forces, latency and crash recovery. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

**8 · First send to first ACK**  First send to first ACK includes follower persistence. J lacks the same follower breakdown, so exclusive network time is unknown. Fix transport and window, vary follower batching and require better steps 8 and 9 with durable ACKs. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

**9 · Admission to commit handoff**  First send followed admission by 0.821 ms on H and 16.629 ms on J. H marks handoff at dispatcher submission or worker sampling of an older prefix. J advances through quorum ballots. Isolate shared publication, preserve current-term and quorum checks, and reject shifts of delay into step 12. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

**10 · Handoff to commit I/O**  Standalone commits wait for a worker. Shared commits stay on the current thread. J has no equivalent standalone task. Compare queue P99 for standalone commits only, checking fairness, ordering and shutdown under multi-group load. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

**11 · Commit metadata persistence**  H persists committed progress before Apply. J lacks an equivalent per-advance commit-index write and still persists its logs. Limit sharing to eligible older prefixes and check power-loss recovery, metadata writes and step 12. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

**12 · Handoff to Apply**  H executes on a state worker after publication. J can coalesce commit notifications. Exclusive scheduling cost is unknown. Hold durability fixed and compare wakeups for less publish-to-execution wait with complete ordered execution. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Trials and decision

| Case | Version | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| 01-before | Control `fd9fd88` | 161.926 | 390.712 | 633.747 | 633.944 |
| 02-jraft | JRaft 1.4.1 | 427.976 | 147.182 | 205.649 | 205.682 |
| 03-after | Candidate `src 49798a9c36` | 115.077 | 540.438 | 721.252 | 721.668 |
| 04-after | Candidate `src 49798a9c36` | 132.960 | 470.343 | 740.195 | 740.594 |
| 05-jraft | JRaft 1.4.1 | 369.729 | 168.819 | 234.484 | 234.580 |
| 06-before | Control `fd9fd88` | 140.762 | 445.594 | 934.246 | 936.230 |

| Candidate / control | Throughput | Mean | P99 | P99.9 |
|---|---:|---:|---:|---:|
| 03 / 01 | -28.93% | +38.32% | +13.81% | +13.84% |
| 03 / 02 | -73.11% | +267.19% | +250.72% | +250.87% |
| 04 / 06 | -5.54% | +5.55% | -20.77% | -20.90% |
| 04 / 05 | -64.04% | +178.61% | +215.67% | +215.71% |

Round two reversed the order. The candidate reduced mean without a worse P99 in 0/2 rounds against the control. Against JRaft it met mean and P99 parity in 0/2 rounds, and half mean with no worse P99 in 0/2. The [full target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance) requires all scheduled pairs in both history settings. This is a directional check. Formal acceptance is **NOT RUN**.

| Version | Append queue ms | Worker queue ms | Data forces | Metadata forces | Directory forces |
|---|---:|---:|---:|---:|---:|
| Control `fd9fd88` | 102.276 | 0.092 | 207 | 282 | 281 |
| Candidate `src 49798a9c36` | 156.728 | 0.120 | 198 | 265 | 264 |

Queue means and force counts use timing-run counter deltas across three replicas. Total queue time is divided by the respective request or task count. Native JRaft metrics were off. Force totals include followers and cannot determine latency per operation. A shared publication may save a sync while earlier index reservation extends step 6. The overall result matters.

**Decision**  Reject this combination for adoption. Throughput fell and mean latency rose in both rounds. P99 moved in opposite directions. The separate trace showed early sends and no shared publication. Handoff after both markers was short, yet admission and pre-I/O waits were long. Without a control trace in this round we cannot attribute the regression to a single change. Next check leader sync counts and duration per sync while monitoring tails.

### Preliminary single runs

These development snapshots each ran 1,024 writes in the same empty-history scenario without a paired control or stage probes. Each ID links to its own evidence. Screening runs stay outside the tables above and cannot establish gains. Use each manifest and its JAR hashes to identify the distinct snapshot.

| ID | Source hash | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|
| [E1](evidence/explore-01.zip) | 90bd209a26 | 167.961 | 366.031 | 416.637 | 560.314 |

## Evidence and verification

Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz · 12 CPU · 16 GiB · Mac OS X 26.5.1 · apfs · JDK 21.0.12.1 · 1 GiB heap · 182.72 s wall time including startup, warmup and diagnostics

CPU and disk were shared. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution. H caps appends at 49,152 bytes with 98,304 in flight. J checks a 49,152-byte threshold before the next entry, separate from the snapshot copying limit. Default window, full 18-case comparison, multi-host runs and soak tests are **NOT RUN**.

Rechecked 6,144 timed successes, zero driver drops, 256 diagnostic traces, replica agreement, acknowledged history, calculation placement and effective settings. The archive retains raw timing data plus account, write and peer replication events. Metadata describes the full export. The repository reducer can replay the archived events.

The [18 archived Java files](evidence/trial-sources.zip) contain the differences from `fd9fd88`. Set `RESTORED_TRIAL` to an independent copy of that baseline and extract the archive there, preserving relative paths. Use the measured checkout’s CRLF line endings for `gradlew.bat` when reproducing the fingerprint. The measured trial can differ from the current source. Keep `EVIDENCE` pointed at the absolute path to this evidence directory when running the restored trial.

[JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [Historical trials](../2026-11-07-current-overview/final-report.en.md)

[Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS). Run the first block offline from the repository root. For a new timing run set `BASE_LIB` to the verified original runtime library directory and `CANDIDATE_LIB` to the candidate `installDist` library directory. Use JDK 21 and check the candidate fingerprint against the manifest before timing.

```sh
EVIDENCE="$PWD/docs/benchmark/analysis/2026-12-13-ordered-write-trial/evidence"
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
cd "$RESTORED_TRIAL" || exit 1
python3 -B "$EVIDENCE/runner.py.txt" --fingerprint
```

```sh
RUN_ROOT="$(mktemp -d /tmp/hyperraft-pipeline.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$BASE_LIB" "$CANDIDATE_LIB" "$RUN_ROOT/out" \
  --built-from 49798a9c360782dd8fb78b288e234e7cb6821699e1a395af7a15636d0220256d
```

Preloaded history was not tested in this comparison.
