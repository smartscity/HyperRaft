# Continuous writes on HyperRaft main and JRaft

## Overview

**Throughput trails by 23.82%. The sustained 50% lead is unmet.** Three processes on one host, one account group, 64 closed-loop requests. Each engine completed 172,032 scored requests. JRaft led in throughput in every round. HyperRaft had a lower pooled late P99.9 while trailing in P99 and throughput.

Measured and reported on 2026-12-27. Measurement HEAD was `0585535` plus the executable sources in the commit containing this report. The [manifest](evidence/manifest.json) binds the source, tests and CLI patch. Only reports and offline analysis followed packaging. Both engines used the archived seven-window driver. Deployment and default settings are unmeasured.

| Scope | Engine | TPS | Mean | P50 | P95 | P99 | P99.9 | CPU µs | Followers µs | B/op | GC ms | ≥100 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| All | HyperRaft | 4758.34 | 13.325 | 11.218 | 24.603 | 35.842 | 64.234 | 387.4 | 209.0 | 16223 | 1030 | 0 |
| All | JRaft | 6245.78 | 9.788 | 8.555 | 18.027 | 29.365 | 56.334 | 311.7 | 154.2 | 15606 | 1057 | 0 |
| 1–2 | HyperRaft | 3196.33 | 19.826 | 18.631 | 30.558 | 45.331 | 74.689 | 626.0 | 375.0 | 17166 | 506 | 0 |
| 1–2 | JRaft | 4678.07 | 12.958 | 11.281 | 25.252 | 36.388 | 54.273 | 427.2 | 221.8 | 16236 | 498 | 0 |
| 5–7 | HyperRaft | 6673.40 | 9.510 | 8.662 | 15.095 | 26.986 | 39.041 | 232.3 | 115.0 | 15748 | 245 | 0 |
| 5–7 | JRaft | 7524.07 | 8.228 | 7.675 | 12.252 | 19.394 | 57.684 | 247.7 | 108.9 | 15096 | 441 | 0 |

Latency is in milliseconds. Process CPU includes both followers. CPU and allocation are per request. GC is summed across JVMs. The last column counts requests. Early and late windows are subsets. Whole-run differences versus JRaft are −1,487.43 TPS, +3.537 ms mean (36.13%), +6.477 ms P99 (22.06%) and +7.900 ms P99.9 (14.02%).

### Resource positions and dependencies

These figures come from a separate diagnostic run. Triples are mean / P99 / P99.9 in ms. Asterisks indicate storage operations. Other rows sample requests. JRaft has no matching stage markers in this run. Every absolute and relative stage gap is N/A.

| Step | Diagnostic boundary | HyperRaft | JRaft mechanism, timing N/A |
| --- | --- | --- | --- |
| 1 | Issue to inbox | 0.001 / 0.009 / 0.038 | Apply queue |
| 2, 9 | Inbox to local write submission | 3.415 / 15.536 / 27.492 | Logical index and disk queue |
| 6* | Data writer queue | 0.117 / 1.144 / 3.827 | Disk consumer |
| 7* | Local log force | 2.535 / 5.405 / 9.707 | Synchronous RocksDB write |
| 8, 9 | Local force end to quorum | 3.012 / 14.867 / 28.367 | Remote durability overlaps local write |
| 9 | Inbox to quorum | 9.381 / 27.509 / 63.399 | BallotBox quorum |
| 10* | Standalone commit queue | 0.182 / 1.489 / 1.678 | No equivalent |
| 11* | Standalone commit force | 2.278 / 4.477 / 9.470 | No equivalent |
| 10–12 | Quorum to commit force end | 2.871 / 6.382 / 29.972 | In-memory advancement |
| 12, 3, 4 | Commit force end to applied stamp | 0.645 / 4.225 / 10.269 | Ordered FSM callback |
| 3, 4 | Exclusive business CPU and install | N/A | Shared account model |
| 5 | Applied stamp to terminal | 0.169 / 1.388 / 4.218 | Callback and driver observation |

One request follows **1 → 9 → 12 → 3 → 4 → 5**. Position 2 covers 9 and 12. Steps 6–8 nest in 9 and 10–11 in 12. Inbox admission precedes reservation and the applied stamp follows business start. Never add overlapping spans or percentiles.

![HyperRaft](write-pipeline.en.svg)

[Mermaid](write-pipeline.en.mmd) · [JRaft 1.4.1](../2026-11-07-current-overview/source-comparison.md) · [CW01–CW08](../../../engineering/Continuous-Write-Pipeline.md)

## Timing and controls

| Scope | Engine | TPS | Mean | P50 | P95 | P99 | P99.9 | CPU µs | Followers µs | B/op | GC ms | ≥100 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | HyperRaft | 4872.45 | 13.010 | 10.723 | 24.660 | 36.838 | 68.142 | 368.7 | 202.8 | 16098 | 310 | 0 |
| 1 | JRaft | 6213.48 | 9.879 | 8.657 | 18.085 | 29.486 | 55.322 | 312.2 | 145.8 | 15601 | 437 | 0 |
| 2 | HyperRaft | 4589.22 | 13.825 | 12.348 | 24.296 | 36.512 | 70.869 | 412.2 | 222.0 | 16262 | 314 | 0 |
| 2 | JRaft | 6255.28 | 9.767 | 8.513 | 18.300 | 29.898 | 54.122 | 312.8 | 161.8 | 15574 | 361 | 0 |
| 3 | HyperRaft | 4823.13 | 13.141 | 10.833 | 25.169 | 34.600 | 61.508 | 381.2 | 202.3 | 16310 | 406 | 0 |
| 3 | JRaft | 6268.85 | 9.720 | 8.498 | 17.639 | 29.198 | 56.749 | 310.1 | 155.0 | 15644 | 259 | 0 |

Three independent JVMs shared two logical CPUs and a 3 GiB limit on the designated Linux host. Each used Java 21.0.13.1 and a 384 MiB heap. Log directories were separate. The driver ran on the leader over private loopback. Both sides used 29-byte transfers, 512 preload operations, then seven windows of 8,192 writes with drains and persistent JVMs and history. The append cap was 32, effective replication depth two and JRaft apply batch 32. Realized batch sizes and disk operations can differ.

HyperRaft enabled the nine options below. JRaft 1.4.1 used sync, syncMeta and pipeline. Both require a synchronously persisted majority, leader account execution and a successful receipt. HyperRaft additionally requires local durability and a forced commit index. JRaft can count two followers and advance committed state in memory. These are comparable success boundaries with different physical persistence work.

`journalV2` `orderedWrites` `writePipeline` `adaptiveAck` `efficientDispatch` `followerCoalescing` `batchPolicy` `pacedOffers` `applyWakeup`

Order rotated from parent → main → JRaft, to JRaft → parent → main, then main → JRaft → parent. Each cell started fresh processes. TPS divides total operations by summed driver seconds. Percentiles use nearest rank over pooled raw observations. Resource sampling also covers window barriers. Three separate diagnostic cells and the CLI smoke are excluded from scoring. External clients, open-loop arrival, three hosts, power loss and sustained capacity are NOT RUN.

### Regression check on the combined change

Against the parent with matching options, round throughput improved 15.55%, 6.58% and 11.86%. Pooled throughput rose 11.24% and mean, P99 and P99.9 fell 10.21%, 19.56% and 36.77%. Whole-round P99, P99.9 and CPU improved every time. CPU per request fell 6.29% overall and 5.34% on followers. Requests at or above 100 ms fell from 192 to zero. Allocation rose 0.98%. Late P95 and CPU rose 1.03% and 1.24%. Round two late P99.9 rose from 46.49 to 58.55 ms, with 59 requests at or above 50 ms in window five. Late P99.9 improved in the other two rounds and fell 14.23% pooled. Track the variance. GC counters cannot identify the cause. Retain the integrated change. Its components have no independent attribution.

## Between writes and capacity

On one leader clock, measure from the end of publication to submission of the next storage job. Split adjacent data writes only where a newly qualified prefix is carried and both the last admission and quorum are known. Match receipt IDs to indices and use completion rank at depth 64 to identify the credit needed for refill. Values below are microseconds amortized over all 57,344 diagnostic writes.

| Span | All | 1–2 | 5–7 |
| --- | --- | --- | --- |
| Driver | 205.92951 | 310.59079 | 141.53534 |
| Writer occupied | 114.95890 | 127.94843 | 104.90225 |
| All gaps | 90.78560 | 182.33072 | 36.55561 |
| Quorum outstanding only | 70.26906 | 138.57276 | 28.68227 |
| Both outstanding | 14.61100 | 33.69276 | 5.46468 |
| Supply outstanding only | 0.00000 | 0.00000 | 0.00000 |
| Dispatch after both | 0.87295 | 1.57337 | 0.49996 |
| Other gaps | 5.03258 | 8.49183 | 1.90869 |
| Window edges | 0.18501 | 0.31163 | 0.07749 |

Of 1,393 pairs, quorum came last or tied in 1,392. This may include remote force, response scheduling and local qualification. The supply wait decomposes separately into 11.09 µs through Apply, 2.85 through observation and 0.67 through refill. It mostly overlaps quorum wait. The gap cannot be assigned entirely to the client or interpreted as network RTT. The leader issued 1,791 data writes and 408 standalone commits. Their force demands averaged 79.17 and 16.21 µs per request.

In the matched parent diagnostic the gap was 103.29 µs, quorum-only wait 80.02 µs and standalone count 547. Quorum-only wait fell, while simultaneous wait rose from 13.61 to 14.61 µs and data force from 78.35 to 79.17 µs. Standalone commits remain available. The earlier seven-option diagnostic is for localization only and excluded from the effect estimate.

**Rebased on this JRaft measurement**, the target is 9,368.67 TPS, 96.89% above the current rate. Depth 64 implies about 6.83 ms average residence. Two logical CPUs allow at most 213.48 µs combined per request, requiring about a 45% reduction from 387.37 µs. Dividing 2,000,000 CPU microseconds per second by current cost suggests 5,163 TPS. The serial budget is 106.74 µs. The diagnostic writer alone occupies 114.96 µs. Eliminating all gaps would still be insufficient. Late target throughput is 11,286 TPS. Its 88.60 µs serial budget falls below even the 90.84 µs of late force demand. These are necessary conditions at fixed costs. CPU, storage and replication overlap.

## Twelve write positions

All rows inherit the overview boundaries and N/A rules. Parentheses identify work tried in this comparison. Only the combined effect above is supported. Other proposed checks are NOT RUN. The pinned JRaft source above identifies dependencies only.

| Step | Source | Dependency, limit and check |
| --- | --- | --- |
| 1 Admission | [ReplicaInbox](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java) | Dispatch follows admission. JRaft uses an apply consumer. (Full-batch wakeup.) Measure first service after the count or byte limit while retaining control priority. |
| 2 Queue to business | [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) | Business waits for an applicable prefix on both engines. (Concurrent reservation.) Business start has no separate stamp. Pair both starts by index to test queue reduction. |
| 3 Compute | [AccountComputation](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) | The same account logic depends on preceding balances. Computation is unchanged. Split thread CPU by account conflicts and verify exact result order. |
| 4 Install state | [ApplyGroup](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) | Both install state and receipts. The applied marker includes execution. Time installation separately and replay duplicates to exclude double debit. |
| 5 Observe receipt | [HyperRaftNormalLane](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java) | The leader checks commit, Apply and identity. The JRaft adapter uses a post-Apply callback. (Existing wakeup.) Match terminals to wakes. Require lower tails with no missed completions. |
| 6 Writer queue | [ReplicaStorage](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) | A shared worker accepts local writes. The JRaft disk consumer can batch again. (Shared publication.) Check queue delay and exclude group starvation. |
| 7 Log durability | [PublicationJournal](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/PublicationJournal.java) | Frame and descriptor are forced together. JRaft uses synchronous RocksDB. (Incremental rollover image.) Compare force and recovery at boundaries. Require a valid prefix after truncation. |
| 8 Replication | [LeaderReplicationSession](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java) | Followers acknowledge durable entries. Both can overlap local and remote work. (Media driver progress hint.) Count follower CPU, idle polls and retries per useful ACK. Reject stale replies. |
| 9 Quorum | [LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) | Current-term quorum also requires local durability here. JRaft counts ballots. (Preserved flight identity.) The residual 3.012 ms includes scheduling. Align receive, validation and promotion without early votes. |
| 10 Commit dispatch | [AppendCommitWindow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/AppendCommitWindow.java) | An eligible older prefix rides a data write or commits independently. JRaft lacks this queue. (Prepare during tail commit.) Count eligible carriers and check idle fallback latency. |
| 11 Durable commit | [PublicationJournal](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/PublicationJournal.java) | Force precedes publication. JRaft advances commit in memory. (Force retained.) Check entries per force and inject failure to preclude unforced publication. |
| 12 Apply handoff | [ApplyGroup](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) | A State stripe can see the durable prefix before notification. JRaft schedules FSM work. (Signal with polling fallback.) Capture first visibility and first execution and check shutdown races. |

## Evidence and next step

Match the first covering qualified prefix and forced ranges on one leader clock. The applied stamp follows the volatile store. It lagged observation 17 times. Step 5 includes 57,327 nonnegative samples. The credit split caps that marker at completion. Apply preceded the notification stamp 44 times, so commit force end is the outer boundary for step 12. All requests from commit force end to terminal averaged 0.814 ms with P99 of 4.946 ms.

Measure follower CPU per useful acknowledgement, entries per force and ready successors during force. Both CPU and serial writer demand must fall. Keep queues bounded, synchronous durability intact and success downstream of ordered Apply.

The same seven-window driver overlay ran over both installed packages. The single-window CLI was separately verified with `--check`. The first diagnostic exited before launch due to an unreadable script directory. Fixing scratch permissions allowed startup. See the engineering record for the build, 382 impacted tests and reuse boundaries.

[Raw samples and scripts](evidence/replay.zip) · [Rounds](evidence/combined.json) · [Diagnostics](evidence/spans.json) · [Validation](evidence/validation.log) · [Engineering record](../../../engineering/Continuous-Write-Pipeline.md)
