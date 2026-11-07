# Bounded pipelined admission

Status: IMPLEMENTED; local correctness and architecture review PASS; hosted Benchmark NOT RUN at this checkpoint.
Authorization: the user approved implementing separate accepted/durable progress
and a final comparison. Continue the established hosted Actions workflow scope:
test-branch push, correctness before timing, preserved bilingual reports.
No merge, tag, release or deployment.

## Objects and invariants

- AppendMailbox retains bounded Disruptor ingress and its count/byte/time batching.
- A new PendingLeaderAppends owns logical reserved indices, term, bounded pending
  entries and their failure receipts. It is exclusively driven by the Replica owner.
  At most two configured batches are reserved beyond the active storage batch.
- LeaderAppendFlow validates requests, reserves through that owner, and flushes
  contiguous pending entries through the existing durable append/replication path.
  A flush respects the existing maxEntries/maxBytes; small admission batches can
  be combined without exceeding those limits.
- ReplicaStorage still owns exactly one actual I/O operation. No new worker/pool.
  Logical reservation never changes durable lastIndex, voter eligibility or recovery.
- ReplicaAgent only orchestrates bounded append-only draining while an APPEND or
  COMMIT operation permits memory progress. Other operations remain full barriers.
  Queued peer/control traffic suppresses additional speculative admission, bounding
  the work ahead of control processing. Each pass admits at most one batch.
- Pending reservations are not replicated before their actual durable operation is
  submitted and the existing durable-prefix replication preconditions hold.
  This iteration does not move protocol callbacks onto an I/O worker.
- Every queued receipt fails on stop, storage failure, term/role invalidation, or
  conflicting durable-index advancement. A reserved index is not a success receipt.
  Never write an invalidated reservation after a role change.
- Public APIs, wire and persistent formats, durability and commit/Apply success
  conditions remain unchanged. New internal bounds are explicit and configuration-
  derived; this is not an unlimited disk queue.

## Architecture audit and pattern opportunities

Existing repository inventory and import scan performed before production edits;
these are structural checks, not full protocol proof. The scoped findings are:
P1/K: accepted-index lifetime needs one owner before overlapping admission.
P1/G: every invalidation/stop path must terminate queued receipts.
P2/A: avoid adding queue/counters to ReplicaAgent or ReplicaStorage.
No unrelated repository refactor is included.

| Problem | Pattern | Decision |
|---|---|---|
| Reserved indices and pending receipts | Cohesive domain collection / Value Object | PendingLeaderAppends owns bounds, term and order |
| Immutable batch and terminal result ownership | Command/value object | A selected batch carries entries and matching request receipts |
| Technology queue and workers | Existing Factory/Adapter | Reuse Disruptor mailbox and managed shared executors |
| Runtime protocol/lifecycle | Existing State/orchestration | Keep existing role state machine; no duplicate booleans |
| Completion notification | Existing Observer | Owner-only continuation preserved |
| Strategy / Abstract Factory / Builder | Rejected | No new runtime mode, construction family or public options |
| Chain / Facade / Composite / Template / Decorator | Reuse existing boundaries only | No new independent variation or cross-cutting protocol state |

No existing core class gains three related mutable fields. The pending-state owner
is a concrete need, not a generic queue wrapper. Storage remains the durable truth.

## Verification and performance acceptance

Deterministic tests: contiguous reservation during delayed append/commit; count/byte
bounds; coalescing; no early receipts; failure/stop; term/role change; conflicting
durable index; low-load immediate flush and cross-Group progress. Existing recovery,
membership, leadership transfer, native traces, full build and architecture gates
remain required. Native probe correlation must account for time moved from
admission to the later storage queue; never relabel it as saved total latency.

Hosted comparison: current 52858aa control, pipelined candidate and aligned JRaft,
windows 1/2, same harness/business input, empty/history workloads, three rounds.
Keep probe-free E2E/throughput separate from twelve-position diagnostics.
Validate low-load tails and cross-Group correctness separately. No automatic timed
retry. Report regressions, actual batch changes and UNKNOWN causal shares.
The one-operation storage completion handoff remains; do not claim a fully
autonomous disk consumer or predict throughput gains before measurements.


## Local verification and final architecture review

Java 21 offline clean build with Benchmark included, native normalStageTest and
installDist: PASS in 31 minutes, 100 tasks (91 executed, 9 up-to-date). Standard
JUnit: 773 tests, zero failures/errors, four existing opt-in skips; native probe
task: six tests, zero failures/errors/skips. Runtime: 157 tests; integration: 198.
All 131 ACTIVE_GATE and 22 ARCHITECTURE_GATE mappings pass, MISSING_TEST=0.
Python analysis suite: 91 tests PASS. Both engines correlate all 128 requests in
the fixed native fixtures; those are correctness checks, not timed comparisons.
Local evidence is retained in
[local gates](../benchmark/evidence/2026-11-07-pipelined-admission/local/gate-results.md).

The new deterministic scenarios cover two-batch admission while append I/O is
held, capacity-one ingress reuse while commit I/O is held, bounded count/bytes,
small-batch coalescing, contiguous actual durability, no early receipt, rejection
of the next storage submission, shutdown and late completion, queued higher-term
control traffic, and invalidated term/index reservations. Existing integration
and architecture gates cover recovery, membership, leadership and shared-runtime
behavior; these results do not constitute a universal protocol proof. Two local
thread snapshots diagnosed long-running correctness tests only; neither belongs
to timed Benchmark evidence.

Final ownership review: PendingLeaderAppends alone owns its queue, logical tail,
term and byte accounting. LeaderAppendFlow gains one cohesive collaborator;
ReplicaAgent only invokes bounded owner actions. Selected batches retain receipt
ownership through synchronous submission failures and asynchronous I/O failure.
Stop rejects queued reservations before abandoning active I/O callbacks. No new
thread, pool, public API, persistent/wire format, voter state or infrastructure
in Core is introduced. The existing shared-worker lifecycle, Disruptor factory,
command-like batch handoff and observer completion signal remain in use. No
additional Strategy or Builder hierarchy is warranted by one internal algorithm.

Current limitation: the protocol owner still collects each storage completion
and submits the next batch. The bounded pending queue can move waiting from
position 1 into positions 6/9. Throughput and E2E gains are UNKNOWN until the
same-run baseline/candidate/JRaft experiment completes. Actual batch counts,
position 1+9 and E2E/tails are required for the final decision.
