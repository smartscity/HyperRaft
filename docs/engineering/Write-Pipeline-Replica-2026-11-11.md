# Replica write pipeline revision

> Follow-up: validation and Actions Benchmark are now authorized. See
> [current validation evidence](Write-Pipeline-Validation-2026-11-11.md).
> The source-only status below records the preceding implementation checkpoint.

Status: IMPLEMENTATION_WRITTEN / NOT_VERIFIED; every build, test, static check and Benchmark is NOT RUN by
the user's explicit instruction. This document is a design record, not evidence.

## Owners and invariants

- `AcceptedLeaderLog` owns a bounded, immutable, term-scoped accepted prefix.
  It retains existing entry references within AppendSettings credits; only the
  protocol owner reads or changes it. It supplies replication, never election,
  recovery, durable lastIndex, commit eligibility or successful Apply.
- `PendingDurableAcknowledgements` owns the highest validated remote prefix per
  effective peer. RPC identity, term, sent-through bounds and conflict handling
  remain in LeaderReplicationSession. A remote ACK frees its send window; only
  its locally durable prefix can enter consensus match progress.
- `LeaderProgressBatch` owns per-owner-turn deferred commit/send requests.
  Callbacks retain their original per-request terminal ownership. A bounded turn
  combines repeated global progress work without running protocol code on I/O.
- `OrderedStorageQueue` owns a short owner submission scope. Adjacent append
  submissions from one turn become visible before an idle consumer is scheduled.
  Existing consumers remain autonomous, exclusive work starts immediately, and
  failure/stop drains or rejects every accepted command. There is no sleep,
  extra thread, unbounded queue or runtime performance switch.
- ReplicaAgent orchestration consumes bounded ready completions, then bounded
  eligible head ACKs, then bounded append batches. It never skips a higher-term,
  conflict, membership or transfer event. Count and elapsed-time budgets preserve
  other Groups' opportunities. Commit commands remain FIFO and singly pending.

Accepted entries retire only on owner collection of durable append completions.
Term loss and stop discard the accepted view. Existing exclusive barriers prevent
snapshot/truncation from crossing outstanding commands. Immutable in-flight RPCs
retain their own bounded entry references after accepted-view retirement.

Successful writes still require local durable log, a legal current-term quorum,
durable commit progress and business Apply. The separate storage revision may
change internal persistence representation, but none of these requirements move.

## Pattern decisions

Use cohesive domain collections for accepted logs and remote claims, immutable
Command/value handoffs, the existing single-owner State lifecycle, and a scoped
batch for deferred progression. Reuse shared managed executors and facade/observer
boundaries. No Strategy family, generic coordinator or per-Group worker is needed.

## Required future validation (NOT RUN)

Hold local I/O while several batches replicate; ACK and send further batches
without early commit/Apply. Cover partial/out-of-order/duplicate ACKs, conflicts,
old terms, snapshot fallback, accepted count/byte bounds and credit retirement.
Hold the owner while storage consumes; test batch completion failure, rejected
deferred scheduling, stop and exceptions inside owner scopes, and multi-Group
fairness. Existing correctness gates and paired performance acceptance remain
mandatory before any verified/adopted performance claim.

## Written changes and validation boundary

The implementation adds accepted-prefix storage, cumulative remote claims, bounded
owner collection, deferred commit/send intentions, and owner-scoped idle-consumer
scheduling. Completion/ACK batches flush eligible commit before append refill.
Per-turn limits are 32 completions, 32 eligible head ACKs, four append batches and
250 microseconds of cooperative loop time; each category can attempt one item.
These constants are unvalidated design choices, not measured optimal values.

Source tests were added for undurable-prefix transmission, retained count/byte
limits, epoch loss, partial local promotion, remote cursor continuity, conflicts,
owner submission scope, deferred executor rejection, exclusive scheduling and
progress cancellation. The earlier assertion that a remote ACK must block further
sending until local durability was changed; its no-early-commit assertion remains.
No test, build, lint, static gate, diff check, Benchmark or Actions run was executed.
No commit was created. Historical passing evidence does not qualify these edits.

Remaining risks include batching/fairness tradeoffs, control-message latency under
load, unexecuted failure and recovery integration, and startup/steady-state costs
of the accepted-entry collection. No speedup or JRaft advantage is claimed.

## Diagnostic source compatibility (NOT VERIFIED)

No historical report or raw result was rewritten. The twelve parent markers keep
request, reservation, actual I/O, sent/ACK, durable commit and Apply meanings.
Storage receipt collection advice selects `complete(boolean)` when present and
otherwise the historical zero-argument method. It never counts `completeBatch`
as one receipt or instruments both wrappers as two receipts.

The finite atomic plan now includes accepted-prefix capture/retirement, owner
substeps, storage submission scopes, cumulative remote claims and progress flush.
Send diagnostics distinguish `H_ACCEPTED_MEMORY` / `REPLICATION_ACCEPTED_MEMORY`
from durable cache lookup. A deferred remote claim is no longer reported as a
blocked send window for the cumulative-claim source shape; its independent remote
index is retained as a scalar. Preparation reports the actual bounded send cursor
and the offered index range, and only says a newly admitted batch was offered if
that range covers it. No protocol method is invoked to reconstruct these facts.

The send-path reducer recognizes the new accepted-memory preparation span; parent
boundaries and nonadditive nesting are unchanged. Native fixtures, transformed
method matching, exporter coverage, failure events, prefix/receipt correlation and
historical-control compatibility have NOT RUN. No existing passing native fixture
or report is reused as qualification for this new probe plan. Complete native and
reducer qualification is required before any future measured report is accepted.
