# Phases D/E: storage and admission review, no additional runtime change

**Retain the cache baseline. Do not add a storage-format, channel-lifetime or
busy-spin optimization without evidence of an end-to-end benefit.** These phases
end in an explicit no-change decision, not a performance PASS for unrun changes.
The scheduling trial was rejected separately in [Phase C](phase-c-scheduler.en.md).
Batching applicability and equal-arrival behavior proceed to the fixed-work matrix.

Evidence below uses the cache BASELINE of Actions 41183719936, on its EPYC 7763
runner. [Storage audit](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/storage-windows.json)
and [complete comparison](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/comparison.json)
are reconstructed from complete raw traces. Earlier EPYC 9V45 values are not
mixed into these numbers.

## D: commit publication and WAL

| Observation | Measured value | What it supports |
|---|---:|---|
| Completed requests / Leader append batches | 31,664 / 13,633 | 2.323 entries per append, not the configured ceiling of 32 |
| Leader commit operations | 2,863 | About 11.06 completed requests per commit operation; existing coalescing is real |
| Append operation wall / contained force / residual | 2.594 / 1.841 / 0.752 ms | Force is substantial; residual is not exclusively open/close |
| Commit operation wall / contained force / residual | 2.012 / 1.409 / 0.602 ms | Not the same statistic as request-weighted stage 11 |
| Force calls per append / commit | DATA + METADATA + DIRECTORY / METADATA + DIRECTORY | Actual publication sequence, not an estimate from request counts |
| Stage 10 / 11 request means | 0.286 / 2.162 ms | Overlap stage 12; do not add again to E2E |

`LeaderReplicationFlow.advanceCommit` already selects the highest committable
current-term index. `FileLogStorage.commit` does nothing for an unchanged index.
Additional fixed waiting could combine more updates but postpones Apply and client
completion. The rejected trial increased commit frequency while increasing append
batch size; its total Leader forces per request actually decreased. A single
counter does not determine the performance outcome.

The recovery contract in [segmented-log format](../../../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)
uses durable metadata as the accepted-log and committed-prefix boundary. Append
forces segment bytes before publishing lastIndex. Commit publishes commitIndex.
`AtomicStorageFile.replace` forces a temporary file, atomically replaces its name,
and forces the directory; volatile publication follows successful persistence.
Recovery trims bytes beyond published lastIndex and replays the durable committed
prefix. Truncation/snapshot cleanup obeys the same logical-boundary-first rule.
Failed mutations poison the live owner. The cache is never recovery authority.

| Candidate | Decision and reason | Evidence required before reconsideration |
|---|---|---|
| Delete commit persistence or directory force | REJECTED in this task: changes the current recovery/publication contract | Explicit failure-state model, migration and compatibility review, then crash/recovery validation |
| Persistent WAL channel | NOT IMPLEMENTED: LogStorage has no close contract; idle Groups retain no descriptors | Exclusive open/close measurements plus bounded ownership for rotation, truncation, snapshots, Group removal, poisoning and restart |
| Read-lock removal | REJECTED: misses may race file deletion/identity replacement | Stable segment lifetime and identity proof; retain safe cold fallback |
| Committed cache hits bypass unrelated mutation lock | RETAIN Phase B | Already supported by blocked-force/fault fixtures and repeated E2E comparison |
| Additional fixed batch sleep | REJECTED | No evidence that extra waiting improves ordinary-write latency |
| Existing batch ceiling 1 versus 32 | TEST IN PHASE F | Equal work/history/inflight/payload; actual batches and force counts; preserve zero wait |

A long-lived channel is more than replacing one FileChannel.open call. It creates
a lifetime across operations that the synchronous port currently does not own.
No new resource-owner abstraction is warranted by an unseparated sub-millisecond
residual. This is an evidence-based scope decision, not proof channel reuse can
never help. Weaker durability modes remain NOT_RUN, not fabricated symmetric cells.

## E: admission and shared scheduling

Admission mean 3.511 ms intersects APPEND slots for 2.117 ms, COMMIT for 0.962 ms,
READ for 0.096 ms and time outside storage slots for 0.337 ms. These partition the
request wait window by active slot category; they are not exclusive disk, encode,
CPU or scheduler service times. Post-I/O owner-return overlap is nested, not extra.

`ReplicaInbox` owns bounded request/byte credits and synchronizes producer/drain/
shutdown. Its handoff includes protocol handler work, and peer/append turns already
alternate. `ReplicaStorage` submits blocking I/O to shared workers; the protocol
owner does not execute force. `ReplicaDispatcher` shares one lane per Server and
parks 200 microseconds only after a no-progress pass. `StateStripe` parks 1 ms only
on an empty mailbox. `CommittedApply` already coalesces one queued/executing task
per Group. There is no evidence of one Apply task allocation per log entry.

The Phase C scheduling trial proved catch-up can get an earlier opportunity, but
admission rose to 5.077 ms and E2E outcomes were inconsistent. Restoring its order
is the decision; a new wakeup/worker change is not justified by those results.
Spinning may compete with three embedded replicas and Apply on two hosted vCPUs.
No per-Group worker, larger queue, weakened credit bound or earlier success is added.

Encode, validation, offer, owner wakeup and reservation do not each have an
exclusive independently measured time. Mark them NOT_MEASURED; do not assign the
entire 3.511 ms to each one. Phase F records fixed arrivals, all driver drops,
pending high-water, CPU/allocation/GC and multiple shared Groups. OS lifetime
context switches remain distinct from measured-window process counters.

## Verification and disposition

No D/E production code change is accepted. Production main sources after the
Phase C rollback match retained 5e10100; fresh Runtime 132 tests pass. Prior full
retained-runtime regression and trial regression are separately identified in the
[rollback evidence](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/rollback-check.json).
The storage suite covers forced process death at publication boundaries, partial
writes/failed forces, poisoned-cache reads, reopen, truncation/snapshot identities
and eviction fallback. This is tested fault evidence, not proof for every device's
power-loss behavior. No new benchmark is claimed for an unimplemented candidate.
