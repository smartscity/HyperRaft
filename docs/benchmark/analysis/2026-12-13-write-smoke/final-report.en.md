# Normal account writes · December 13, 2026

## Results and timing overview

**Repaired HyperRaft still missed parity.** With three replicas on one host, one group, empty history and 64 outstanding transfers, it completed 141 writes/s versus JRaft’s 425. Mean latency was **2.99×** JRaft’s, P99 **3.57×**. Both rounds missed the [first target](../../../engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance). Retain the correctness repairs. A performance gain remains unproven.

[中文](final-report.zh-CN.md) · [Repairs and regression checks](../../../engineering/Write-Path-Correctness-2026-12-13.md) · [Raw samples](evidence/raw.zip) · [Statistics](evidence/summary.json)

Measured and reported on December 13 in Singapore. HEAD at measurement and report preparation was `bbf1c5b`. The control loaded runtime libraries from `52858aa`. All variants used the repaired driver, account implementation and matching external dependencies. Only documentation and historical artifacts were dirty. Production, build and harness sources matched the measurement inputs. Timing runs cover embedded issue through observation of a committed, applied result, excluding remote client RPC. Stage probes were off and resource counters on.

| Variant | Writes/s | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Process CPU ms/write |
|---|---:|---:|---:|---:|---:|---:|---:|
| Before `52858aa` | 152.919 | 408.121 | 388.322 | 626.540 | 794.372 | 815.407 | 9.042 |
| After `bbf1c5b` | 140.806 | 439.599 | 416.742 | 708.322 | 801.672 | 802.287 | 13.282 |
| JRaft 1.4.1 | 425.420 | 147.243 | 150.433 | 192.267 | 224.471 | 224.723 | 2.626 |

Against the control, throughput fell **7.92%**, mean rose **7.71%**, P99 rose **0.92%** and P99.9 fell **1.61%**. Throughput was **66.90%** below JRaft. With 2,048 requests per variant, P99.9 is the third slowest observation. It cannot establish a tail improvement. Mean fell slightly in the first round and rose materially in the second. Neither isolated switches nor pre-repair stage traces were collected, so attribution to a particular repair is unknown.

All variants used 29-byte transfers, shared immutable history, one transfer per log entry and a 32-entry append limit. With opt-in `EFFECTIVE_V1`, source-derived limits allow two outstanding data RPCs per peer. HyperRaft configures 2 and JRaft 1. Actual occupancy is unknown. HyperRaft uses Aeron UDP and forced segmented logs. JRaft uses Bolt TCP and synchronous RocksDB. Both require majority durability and successful leader Apply.

### Where requests waited

**Investigate commit dispatch while leader storage is busy first.** In a separate 128-request trace, the first successful acknowledgement (ACK) preceded dispatch by 107.813 ms on average. Other batches’ storage operations overlapped 107.312 ms of that interval. JRaft’s corresponding interval was 0.121 ms. This interval is already within step 9. One trace per engine cannot apportion the timing-run difference or predict savings.

![Sequential path for each normal write](write-path.en.svg)

[Mermaid source](write-path.en.mmd) · Both diagnostic samples contain 128 writes. Times are milliseconds. Gaps are repaired HyperRaft minus JRaft, relative to JRaft.

| Position | H mean | J mean | Mean gap (relative) | H P99 | J P99 | P99 gap (relative) |
|---|---:|---:|---:|---:|---:|---:|
| [1 · Admission](#p1) | 82.969 | 1.863 | +81.105 (+4352.7%) | 152.045 | 4.458 | +147.587 (+3310.6%) |
| [2 · Admission to business Apply](#p2) | 340.917 | 106.087 | +234.830 (+221.4%) | 443.230 | 123.245 | +319.985 (+259.6%) |
| [3 · Business computation](#p3) | 0.046 | 0.070 | -0.024 (-34.7%) | 0.466 | 1.089 | -0.623 (-57.2%) |
| [4 · State installation](#p4) | 0.041 | 0.049 | -0.008 (-16.5%) | 0.293 | 0.143 | +0.150 (+104.9%) |
| [5 · Result observation](#p5) | 0.316 | 0.085 | +0.231 (+272.6%) | 1.376 | 0.285 | +1.091 (+383.3%) |
| [6 · Storage setup and queue](#p6) | 3.362 | 14.991 | -11.629 (-77.6%) | 11.333 | 20.355 | -9.022 (-44.3%) |
| [7 · Leader log persistence](#p7) | 156.869 | 38.051 | +118.818 (+312.3%) | 222.717 | 38.687 | +184.030 (+475.7%) |
| [8 · First send to first ACK](#p8) | 169.204 | 73.808 | +95.396 (+129.2%) | 243.939 | 77.311 | +166.628 (+215.5%) |
| [9 · Admission to commit dispatch](#p9) | 280.748 | 102.208 | +178.540 (+174.7%) | 376.399 | 115.339 | +261.060 (+226.3%) |
| [10 · Commit queue](#p10) | 0.143 | N/A | N/A | 0.193 | N/A | N/A |
| [11 · Commit metadata persistence](#p11) | 55.278 | N/A | N/A | 63.118 | N/A | N/A |
| [12 · Commit dispatch to business Apply](#p12) | 60.169 | 3.879 | +56.290 (+1451.0%) | 72.120 | 11.649 | +60.471 (+519.1%) |

Each request follows **1 → 9 → 12 → 3 → 4 → 5**. We checked 2 = 9 + 12 per request. Steps 6, 7 and 8 are nested in 9, steps 10 and 11 in 12. Steps 7 and 8 overlapped by 156.500 ms (H) and 20.416 ms (J) on average. Exclusive disk, network and CPU costs remain unknown. Never add overlapping spans or percentiles. N/A means there is no separate comparable marker.

### Four intervals before commit dispatch

| Last index | First ACK to dispatch ms | Concurrent leader operation | Overlap ms |
|---:|---:|---|---:|
| 33 | 127.805 | Append through 65 | 127.304 |
| 65 | 58.719 | Persist commit through 33 | 58.027 |
| 97 | 202.111 | Append through 129 | 201.791 |
| 129 | 42.618 | Persist commit through 97 | 42.125 |

When the first ACK for index 33 arrived, the leader had already persisted that batch and was appending through 65. When the next ACK arrived, it was persisting the commit through 33. The sequence repeated. Each of the four batches contained 32 writes sharing batch markers. We matched timestamps by log index and intersected ACK-to-dispatch intervals with other log or commit writes. Receipt of an ACK alone does not establish eligibility to commit.

## Evidence and tests for the twelve positions

Each row above gives the means, P99s and gaps for the corresponding position below. H denotes repaired HyperRaft, J denotes JRaft 1.4.1. The runs tested the repairs together. All proposed isolated tests are **NOT RUN**. The [source comparison](../2026-11-07-current-overview/source-comparison.md) explains dependencies. [Current traces](evidence/raw.zip) supply the timings.

<a id="p1"></a>

### 1. Admission

An ordinary H request waits for the replica to collect pending storage work before draining its inbox. J can accept more work while its log manager has capacity. Of H’s 82.969 ms, 76.189 ms overlapped leader storage. The dependency is confirmed, but H marks index reservation and J marks log-manager entry. Test bounded staging with term checks, index order and rejection intact. Require both admission and end-to-end P99 to fall. [S1](../2026-11-07-current-overview/source-comparison.md#s1-admission)

<a id="p2"></a>

### 2. Admission to business Apply

Business work waits for committed progress. H took longer in both 9 and 12. J advances its ballot on a quorum and signals the state machine. The split is verified. Exclusive scheduling costs are unknown. Test steps 9 and 12 separately and require improvement in this interval and overall mean without applying early. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p3"></a>

### 3. Business computation

The state machine computes the transfer using shared code. H was faster here for unknown reasons. Defer changes unless allocation traces implicate temporary objects. Compare fewer allocations against the current implementation and check computation tails, deterministic replay and every result field. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p4"></a>

### 4. State installation

Both engines then install immutable state. H had a slightly lower mean and higher P99. The short empty-history sample cannot explain growth costs. Compare allocations and installation P99 across empty and preloaded histories while preserving old snapshots. The history strategy was held fixed. [AccountModel](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountModel.java)

<a id="p5"></a>

### 5. Result observation

H polls for commit, Apply and a matching receipt. J completes via a state-machine callback and the driver still observes completion. This adapter difference is confirmed. Its cost is unknown. Test bounded completion notification against polling with receipt checks and single completion through timeouts and close. Compare P99 here and process CPU. Remote client callback isolation falls outside this test. [S5](../2026-11-07-current-overview/source-comparison.md#s5-result-observation)

<a id="p6"></a>

### 6. Storage setup and queue

Setup and queuing precede the leader write. J’s disk consumer can combine submissions. H had a shorter span and a later start marker. Exclusive queue costs are unknown. Separate setup from dequeue and test bounded coalescing at equal capacity. Require improvement in step 7 and total latency too. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p7"></a>

### 7. Leader log persistence

H writes segments and publishes durable metadata. J uses synchronous RocksDB batches. H still forces data after gathering records. Across replicas and rounds the data, metadata and directory force counts were 207, 278, 276 before and 210, 288, 287 after. J has no matching counters. Counts cannot determine elapsed time. Measure force time per batch and test bounded batching with crash recovery and agreement checks. [S2](../2026-11-07-current-overview/source-comparison.md#s2-storage)

<a id="p8"></a>

### 8. First send to first ACK

The first ACK also waits for follower persistence. All four first advances on H came from node-1. Its receive-to-ACK interval averaged 160.428 ms including 159.745 ms of log persistence. J lacks matching follower markers. A network attribution is unsupported. Fix transport and window, test follower batching and require durable ACKs plus shorter spans here and in step 9. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p9"></a>

### 9. Admission to commit dispatch

H can accept ACKs during persistence, but a busy storage slot blocks commit dispatch. J advances in-memory committed progress through quorum ballots. First send followed admission by 3.730 ms on H versus 28.279 ms on J. H sent earlier but waited longer after ACK. The four overlaps support this mechanism. Compare current scheduling with checking eligible commits first when storage becomes free. Preserve current-term, durable quorum and ordering rules. Reject a change that moves delay into admission or worsens overall P99. [S3](../2026-11-07-current-overview/source-comparison.md#s3-replication-and-dispatch)

<a id="p10"></a>

### 10. Commit queue

Only after dispatch does H wait for a storage worker, averaging 0.143 ms. J has no separate equivalent task. There is little support for adding workers. Test fair scheduling under bounded multi-group load. Check queue P99, per-group order and draining on shutdown. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p11"></a>

### 11. Commit metadata persistence

H persists committed progress before Apply. J has no independent per-advance commit-index marker here and still persists logs and other metadata. Evaluate coalescing already eligible monotonic prefixes. Require fewer forces and a lower step 12 with unchanged recovery, acknowledgement and replay. Changes to the persistence contract require prior review. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

<a id="p12"></a>

### 12. Commit dispatch to business Apply

Business execution waits for visible committed progress. H’s 60.169 ms already includes 55.278 ms in step 11. J’s state-machine worker coalesces notifications and executes in order. The remaining scheduling cost is unisolated. Keep durability fixed and compare wakeups after publication. Require lower publish-to-Apply wait with no missing or reordered work. [S4](../2026-11-07-current-overview/source-comparison.md#s4-commit-to-apply)

## Runs and decisions

The second round reversed the order. Each case started a new JVM, warmed up 512 writes in a separate cluster and timed 1,024 writes against a fresh cluster. Mean and percentiles are in milliseconds.

| Run | Variant | Writes/s | Mean | P99 | P99.9 |
|---|---|---:|---:|---:|---:|
| 01-before | Before `52858aa` | 155.620 | 404.261 | 648.020 | 709.862 |
| 02-jraft | JRaft 1.4.1 | 470.932 | 133.649 | 170.809 | 186.119 |
| 03-after | After `bbf1c5b` | 154.949 | 402.013 | 762.105 | 762.312 |
| 04-after | After `bbf1c5b` | 129.029 | 477.185 | 802.246 | 802.292 |
| 05-jraft | JRaft 1.4.1 | 387.929 | 160.837 | 224.520 | 224.772 |
| 06-before | Before `52858aa` | 150.311 | 411.981 | 815.334 | 815.408 |

- **03 vs 01 and 04 vs 06**. After repair, throughput fell 0.43% and 14.16%, mean changed by −0.56% and +15.83%, and P99 by +17.61% and −1.61%. All timed writes succeeded with zero driver drops. Mean append queue wait from counter deltas rose from 90.861 to 115.494 ms across both rounds. These counters have different boundaries from step 1. Fewer segment write calls did not establish an overall speedup.
- **03 vs 02 and 04 vs 05**. Repaired throughput trailed JRaft by 67.10% and 66.74%. Both rounds missed mean and P99 parity and the stretch target of half JRaft’s mean with no worse P99. JRaft itself moved from 471 to 388 writes/s. Host conditions may matter.
- **07 and 08**. All 128 requests per engine correlated with Java Flight Recorder and stage probes enabled. These traces support diagnosis only. Pre-repair diagnostics were absent. Test storage scheduling at step 9 first, then persistence in steps 8 and 11. Preserve synchronous durability and result boundaries. [Earlier experiments and decisions](../2026-11-07-current-overview/final-report.en.md) keep their original controls and remain outside these statistics.

## Verification and reproduction

Local wall time was 181.25 s including startup, warmup and diagnostics. Intel i7-9750H, 12 logical CPUs, 16 GiB RAM, macOS 26.5.1, APFS, JDK 21.0.12.1 and 1 GiB heap. Replicas shared one JVM, CPU and disk with the closed-loop driver. Driver observation was on for both. H exposed physical counters and J native metrics were off. CPU is the process delta divided by successful writes. Scheduling, preemption, garbage collection and probe overhead lack request-level attribution.

Aggregate throughput divides 2,048 by the sum of the two timed durations in seconds. Means and nearest-rank quantiles use raw completion minus issue times. H caps append bytes at 49,152 with 98,304 in flight. J checks its 49,152-byte threshold before adding the next entry and separately limits snapshot copying. Similar settings cannot guarantee equal batches or occupancy. Default window, preloaded history, the full 18-case plan, remote clients, distributed and soak tests are **NOT RUN**.

[Manifest and JAR hashes](evidence/run.json) · [Validation](evidence/validation.json) · [Statistics and overlaps](evidence/summary.json) · [Raw archive](evidence/raw.zip) · [Checksums](evidence/SHA256SUMS) · [Runner](evidence/runner.py.txt)

The archive includes environment records, raw requests, counters and stage data. Trace exports retain account, write and peer replication events only. Metadata describes the original export. All environment Git IDs refer to the common driver checkout. Use the manifest’s JAR hashes for runtime identity. Every case passed replica agreement, acknowledged history, calculation placement and configuration checks. Verify offline from the repository root.

```sh
EVIDENCE=docs/benchmark/analysis/2026-12-13-write-smoke/evidence
(cd "$EVIDENCE" && shasum -a 256 -c SHA256SUMS && unzip -tq raw.zip)
```

For a new run, execute the first command below in each revision with JDK 21. Set `OLD_LIB` and `NEW_LIB` to the absolute paths of their respective `hyperraft-benchmark/build/install/hyperraft-benchmark/lib` directories. Keep the absolute path to the archived `EVIDENCE` directory. Run the remaining commands from the root of the `bbf1c5b` checkout. The runner checks revision and dependencies and creates a fresh output directory.

```sh
./gradlew --no-daemon -PincludeBenchmark=true :hyperraft-benchmark:installDist
RUN_ROOT="$(mktemp -d /tmp/hyperraft-short.XXXXXXXX)"
python3 -B "$EVIDENCE/runner.py.txt" "$OLD_LIB" "$NEW_LIB" "$RUN_ROOT/out"
```

Relevant sources · [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [ReplicaStorage](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) · [JRaft 1.4.1](../2026-11-07-current-overview/jraft-source-review.json) · [normal_stage_analysis.py](../../../../scripts/benchmark/normal_stage_analysis.py) · [normal_matrix.py](../../../../scripts/benchmark/normal_matrix.py)
