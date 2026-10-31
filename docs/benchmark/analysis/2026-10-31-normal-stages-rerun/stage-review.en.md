# Ordinary writes: stage-by-stage assessment and improvements

This review covers all 12 measured positions: strengths, weaknesses, evidence, improvements and validation. The earlier contention appendix explains only part of the path; this review covers the complete flow.

Whole request: HyperRaft 115.705 / 100.792 / 347.334 ms; JRaft 70.676 / 61.321 / 382.872 ms (mean / P50 / P99). Higher mean and median but lower P99 is not an across-the-board win for either engine.

Evidence: Actions 41167409525, source d301fd7. These are hosted diagnostic observations, not a formal capacity baseline. Changes below are proposals, not implemented or newly benchmarked.

[Original English report](report.en.md) · [Contention and timeline evidence](attribution.en.md)

## Reading the table

- Triples are mean / P50 / P99 in milliseconds; lower is better. Differences below measurement noise do not establish implementation superiority.
- Positions 1–5 partition the main path; positions 6–12 overlap. Position 2 = 9 + 12; positions 10/11 are nested within 12. Only matched request intervals or their means add; never sum all rows or percentiles.
- P1 means first design/validation priority, P2 means secondary or coupled work, and P3 means preserve or tune later. These labels do not predict speedups.

![Paired stage durations](stage-comparison.en.svg)

## Assessment of all 12 positions

| Position | HyperRaft | JRaft | Observed assessment |
|---|---|---|---|
| 1. Submission / admission queue | 3.171 / 1.164 / 46.468 | 0.399 / 0.082 / 3.995 | Worse: higher mean, P50 and P99 |
| 2. Accepted to business Apply | 111.471 / 97.353 / 337.169 | 68.980 / 59.766 / 381.906 | Mixed: worse mean/P50, better P99 |
| 3. Business computation | 0.013 / 0.004 / 0.220 | 0.012 / 0.002 / 0.035 | Very small absolute cost; worse HyperRaft tail |
| 4. Immutable state installation | 0.640 / 0.370 / 3.132 | 0.845 / 0.420 / 3.898 | Better observed values; implementation superiority unproven |
| 5. Applied result to observed completion | 0.410 / 0.170 / 2.752 | 0.439 / 0.141 / 3.388 | Mixed: slightly better mean/P99, slightly worse P50 |
| 6. Storage setup / queue | 0.225 / 0.080 / 2.203 | 15.619 / 0.190 / 277.663 | Better: lower mean, P50 and P99 |
| 7. Leader synchronous log persistence | 2.610 / 1.446 / 20.805 | 2.580 / 0.581 / 47.023 | Mixed: similar mean, worse P50, better P99 |
| 8. First send to first successful ACK | 10.640 / 8.053 / 74.862 | 18.783 / 2.599 / 278.166 | Mixed: better mean/P99, worse P50 |
| 9. Accepted to commit dispatch | 31.783 / 22.665 / 130.583 | 20.481 / 2.867 / 368.664 | Mixed: worse mean/P50, better P99 |
| 10. Commit storage queue | 0.229 / 0.069 / 1.891 | N/A | Not directly comparable; small HyperRaft cost |
| 11. Commit metadata persistence | 1.942 / 1.115 / 24.338 | N/A | Distinct direct cost and tail; no equivalent JRaft value |
| 12. Commit dispatch to business Apply | 79.688 / 69.512 / 283.789 | 48.499 / 45.139 / 116.069 | Worse in mean/P50/P99; first improvement target |

## 1. Submission / admission queue

**Assessment：Worse: higher mean, P50 and P99**

HyperRaft **3.171 / 1.164 / 46.468** · JRaft **0.399 / 0.082 / 3.995** ms

**Strengths and weaknesses**：Needs improvement, but the measurement does not implicate Disruptor itself. The interval includes submission encoding, admission, owner scheduling and batching. Endpoints are index reservation versus LogManager entry, not identical internal methods.

**Improvement**：Separate encoding, enqueue, owner dequeue and index reservation. Inspect admission delays while storage is busy. Evaluate fewer redundant wakeups and less critical-section work, retaining bounded admission and backpressure; do not just enlarge queues.

**Acceptance**：Reduce mean and P99 at equal input and concurrency without shrinking storage batches or worsening rejection rate and CPU use.

**Priority**：P2

## 2. Accepted to business Apply

**Assessment：Mixed: worse mean/P50, better P99**

HyperRaft **111.471 / 97.353 / 337.169** · JRaft **68.980 / 59.766 / 381.906** ms

**Strengths and weaknesses**：This is the parent of positions 9 and 12, not another independent stage. Its mean exceeds JRaft by 42.491 ms. Lower P99 does not offset slower typical requests or establish the cause of the end-to-end tail difference.

**Improvement**：Improve pre-send waiting in position 9 and the Apply path in position 12. Retain this interval as an aggregate acceptance metric, not a separate optimization with double-counted benefits.

**Acceptance**：Check 9 + 12 = 2 per request and compare parent/end-to-end mean/P50/P99; percentiles do not add.

**Priority**：Rollup

## 3. Business computation

**Assessment：Very small absolute cost; worse HyperRaft tail**

HyperRaft **0.013 / 0.004 / 0.220** · JRaft **0.012 / 0.002 / 0.035** ms

**Strengths and weaknesses**：The mean differs by about 0.001 ms, too little to explain the current overall gap. P99 of 0.220 versus 0.035 ms still merits explanation. Both engines execute the same account calculation code; these are elapsed durations, not evidence of different algorithms.

**Improvement**：Preserve normal-write semantics and inspect allocations and stalls within computation, separating CPU execution from pauses. Evaluate precomputation separately for heavier real business logic; changing modes is not a like-for-like normal-write optimization.

**Acceptance**：Compare allocation, CPU time and tails at equal state/input; accept microsecond-level gains only beyond measurement noise.

**Priority**：P3

## 4. Immutable state installation

**Assessment：Better observed values; implementation superiority unproven**

HyperRaft **0.640 / 0.370 / 3.132** · JRaft **0.845 / 0.420 / 3.898** ms

**Strengths and weaknesses**：Mean, P50 and P99 are lower. Both use the same immutable installation logic; JRaft completes more requests and copies larger receipts/outbox histories in equal time. State sizes are not matched.

**Improvement**：First compare at matched history sizes. Evaluate structural sharing or incremental versions to avoid copying full histories, preserving immutable snapshots, idempotency receipts and outbox semantics rather than dropping history.

**Acceptance**：Measure installation cost versus history length, allocation and replica agreement rather than only equal-duration means.

**Priority**：P3

## 5. Applied result to observed completion

**Assessment：Mixed: slightly better mean/P99, slightly worse P50**

HyperRaft **0.410 / 0.170 / 2.752** · JRaft **0.439 / 0.141 / 3.388** ms

**Strengths and weaknesses**：The mean advantage is only 0.029 ms. HyperRaft polls commit/Apply progress and receipts, while JRaft uses native completion results; the common driver also polls. This is not client-network return time.

**Improvement**：Evaluate completing Futures from Apply completion and observing completions in batches to reduce repeated state queries. Success must still follow committed Leader Apply, never merely append completion. Use the same observation method for both engines.

**Acceptance**：Record native completion and driver observation separately to verify delivery improvement without changing success semantics.

**Priority**：P3

## 6. Storage setup / queue

**Assessment：Better: lower mean, P50 and P99**

HyperRaft **0.225 / 0.080 / 2.203** · JRaft **15.619 / 0.190 / 277.663** ms

**Strengths and weaknesses**：This is a clear observed HyperRaft advantage, limited to setup/queueing before the synchronous storage call. Combining positions 1 + 6 gives 3.396 versus 16.018 ms, still lower for HyperRaft, so the entire difference is not just shifted admission waiting. It does not establish faster overall storage.

**Improvement**：Preserve HyperRaft bounded storage scheduling; do not add threads blindly to reduce 0.225 ms. For JRaft, separate LogManager preparation, batching and storage-worker queueing and compare actual batch sizes. Shorter queues can reduce batching efficiency.

**Acceptance**：Evaluate with positions 1 and 7, effective batch size and force counts; reject improvements that only move waiting to adjacent intervals.

**Priority**：P3

## 7. Leader synchronous log persistence

**Assessment：Mixed: similar mean, worse P50, better P99**

HyperRaft **2.610 / 1.446 / 20.805** · JRaft **2.580 / 0.581 / 47.023** ms

**Strengths and weaknesses**：Mean is only 0.030 ms higher, insufficient to call HyperRaft persistence substantially faster or slower. The interval includes locks and software, not just device latency. Both engines have median Leader storage batch size 1; mean entries per batch are approximately 1.958 and 2.518.

**Improvement**：Evaluate more effective batches, channel reuse, fewer redundant metadata publications and reduced read interference from I/O under the monitor. Bound entries, bytes and wait time; avoid unbounded batching that improves throughput but harms admission P99. Native batch limits differ and must be controlled.

**Acceptance**：Compare entries per batch, force operations per completed request, lock waiting, admission P99 and total latency while retaining durability.

**Priority**：P2, coupled with 11/12

## 8. First send to first successful ACK

**Assessment：Mixed: better mean/P99, worse P50**

HyperRaft **10.640 / 8.053 / 74.862** · JRaft **18.783 / 2.599 / 278.166** ms

**Strengths and weaknesses**：The observed ACK interval has a lighter P99 but slower median; it is not an across-the-board network win. It includes follower storage and callback scheduling and excludes pre-send waiting inside position 9.

**Improvement**：Retain safe overlap between local persistence and replication. Separate send queueing, follower durability and ACK dispatch. Assess pre-send waiting too before changing peer pipelining, follower batching or scheduling; a network-stack replacement has no established benefit.

**Acceptance**：Compare positions 8 and 9 including mean/P50/P99 and backpressure; assess network advantages separately on independent machines.

**Priority**：P2, diagnose first

## 9. Accepted to commit dispatch

**Assessment：Mixed: worse mean/P50, better P99**

HyperRaft **31.783 / 22.665 / 130.583** · JRaft **20.481 / 2.867 / 368.664** ms

**Strengths and weaknesses**：The lower mean in position 8 does not translate into an advantage here. Acceptance-to-first-send averages 21.122 versus 0.231 ms. HyperRaft dispatches commit only 0.021 ms after both local durability and a covering ACK are observed, prioritizing investigation of pre-send waiting.

**Improvement**：Record peer inflight occupancy, readyForAppend rejection reasons, cold-read queueing and owner scheduling. Then evaluate bounded pipelining or fewer redundant cold reads. Single-inflight and storage-busy constraints are candidates, not a quantified sole cause. Preserve term, ACK-range and durability gates.

**Acceptance**：Require lower acceptance-to-send and parent mean/P50 without worsening position-8 tails, retries or correctness.

**Priority**：P1

## 10. Commit storage queue

**Assessment：Not directly comparable; small HyperRaft cost**

HyperRaft **0.229 / 0.069 / 1.891** · JRaft **N/A** ms

**Strengths and weaknesses**：JRaft has no equivalent separate commit-index file publication step; N/A is not zero. HyperRaft mean 0.229 ms and P99 1.891 ms are not the largest direct costs.

**Improvement**：Keep commit work bounded; evaluate coalescing adjacent confirmed commit advances and reducing redundant wakeups. Do not remove the queue or bypass persistence simply because JRaft lacks this row. Evaluate with position 11.

**Acceptance**：Check commit progress, queue bounds, recovery and response ordering after coalescing; improvements must appear in position 12 and total latency.

**Priority**：P3

## 11. Commit metadata persistence

**Assessment：Distinct direct cost and tail; no equivalent JRaft value**

HyperRaft **1.942 / 1.115 / 24.338** · JRaft **N/A** ms

**Strengths and weaknesses**：Mean is 1.942 ms and P99 24.338 ms. Temporary-file force, atomic replacement and directory force belong to the current durability contract. Holding the read-required monitor can indirectly affect position 12; direct 1.942 ms alone is incomplete, but must not be double-counted.

**Improvement**：Evaluate coalesced consecutive commit-metadata publication, reuse of channel/publication operations and safe separation of persistence I/O from reads. Specify recovery-visible boundaries. Do not simply remove force or acknowledge early.

**Acceptance**：Reduce publication count, monitor hold time and position-12 waiting with recovery validation; review any format or contract change before implementation.

**Priority**：P2, coupled with 12

## 12. Commit dispatch to business Apply

**Assessment：Worse in mean/P50/P99; first improvement target**

HyperRaft **79.688 / 69.512 / 283.789** · JRaft **48.499 / 45.139 / 116.069** ms

**Strengths and weaknesses**：Its mean difference of 31.189 ms is the largest located contributor to the overall gap. The appendix confirms log-read monitor blocking, but this interval also includes earlier business work, scheduling, decoding and HyperRaft positions 10/11. It is not all scheduler delay or lock time.

**Improvement**：Prioritize bounded recent-log caching, batched reads of contiguous committed entries and channel reuse to reduce per-entry rereads and persistence-monitor contention. The log/storage owner must handle cache truncation, snapshots, eviction and shutdown; do not mutate another owner or just remove locks.

**Acceptance**：Measure read hit rate, monitor waiting and earlier business occupancy. Require improvements in this interval and total mean/P50/P99 while preserving Apply order, commit boundaries and recovery correctness.

**Priority**：P1

## Improvement order and evidence limits

Start with position 12, diagnose position 9, then adjust position 1. Assess positions 7/11 jointly with read contention and batching. Preserve position 6; avoid premature work in 3/4/5/10. Position 2 is an aggregate acceptance check, not another additive benefit.

Useful JRaft reference points are shorter admission/Apply waits and its memory-first read path. Preserve HyperRaft short storage queues and several lower P99 values. Lower ACK mean excludes pre-send waiting, and state-installation advantages are confounded by history size. Improve specific stages rather than ranking architecture names.

## Source and reproduction references

- [ApplyGroup](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) · [FileLogStorage](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [LogSegment](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java)
- [LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [LeaderReplicationSession](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java)
- [AccountStateMachine](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [HyperRaftAccountTarget](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftAccountTarget.java) · [AccountBenchmark](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/AccountBenchmark.java)
- [Summary](../../evidence/2026-10-31-normal-stages/corrected-41167409525/summary.json) · [Attribution](../../evidence/2026-10-31-normal-stages/corrected-41167409525/attribution/analysis.json) · [Batch observations](../../evidence/2026-10-31-normal-stages/corrected-41167409525/stage-review/batch-observations.json)
