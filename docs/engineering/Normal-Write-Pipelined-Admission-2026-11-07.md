# Bounded pipelined admission

Status: IMPLEMENTED; local and hosted correctness PASS; hosted Benchmark COMPLETE;
performance adoption NOT_MET. Retain on the experiment branch; do not merge on
these results.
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

Limitation identified before timing: the protocol owner still collects each storage completion
and submits the next batch. The bounded pending queue can move waiting from
position 1 into positions 6/9. At that checkpoint, throughput and E2E gains were
UNKNOWN. The completed experiment below resolves the performance decision.

## Completed hosted comparison and adoption decision

[Actions 42360281938](https://github.com/smartscity/HyperRaft/actions/runs/42360281938),
attempt 1, measured `fad99611473869d1bd4553b708557a6200e5fc07` against pinned
pre-change Runtime `52858aa3f4d273ba2a4166479af01d8fcbb02f6d` and JRaft 1.4.1.
The Runtime implementation is commit `81214ab`; subsequent report-only analysis
does not change the measured production code. No timed retry was performed.

Hosted clean build PASS in 17m29s: 773 standard tests, six native probes, zero
failures/errors; four standard-task opt-in skips are covered by the native task.
Integration 198, Runtime 157; ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 PASS,
MISSING_TEST=0. All three baseline/candidate/JRaft compatibility fixtures correlate
128/128 requests. Hosted Python suite: 91 PASS; final offline report suite: 93 PASS.

All 54 measurement samples completed and passed independent raw validation:
184,320 successful requests, zero driver drops. Three rounds cover windows 1/2,
empty and preloaded history, probe-free completion and separate diagnostic runs.
Entry/message/window/sync settings are aligned; JRaft's actual disk-consumer
batching and force counts are not assumed identical. This is a shared-JVM,
GitHub-hosted comparison, not dedicated multi-machine capacity or an SLA.

The default-window probe-free mean regresses 24.123 to 25.162 ms (+4.31%) with
empty history and 16.326 to 18.463 ms (+13.09%) with preloaded history. JRaft means
are 14.549 and 7.871 ms respectively. Empty-history P99 improves, but history P99
regresses 27.365 to 34.452 ms. Performance adoption is **NOT_MET**.

The diagnostic position-1 mean improves 15.052 to 6.678 ms, but position 9 grows
35.093 to 47.166 ms. Same-request 1+9 increases 50.145 to 53.844 ms. Existing
event correlation splits position 6: reservation-to-submission grows 1.415 to
9.680 ms while submission-to-I/O changes 1.024 to 0.978 ms. Most additional
waiting precedes storage submission; it is not evidence of a slower shared
storage executor. Neither subspan isolates pure queue time.

For 6,144 diagnostic entries, durable append batches increase 339 to 415
(+22.42%), and entries per batch fall 18.12 to 14.80. These are actual append
batches, not fsync counts. Source confirms that already-reserved work is flushed
before fresh ingress is processed. Coalescing only combines that reserved set.
Ingress availability at each flush was not independently recorded, so this order
cannot exclusively explain the regression. Later-of-local-durability/first-ACK
to commit dispatch also grows 4.989 to 5.921 ms; pure wakeup cost remains unisolated.

Next proposed experiment, NOT RUN: correlate available ingress, pending entries
and actual append batches at dispatch, then isolate bounded top-up before storage
submission. Preserve control fairness, count/byte limits and failure ownership.
Only after that evaluate autonomous ordered disk consumption on shared workers;
the present candidate retains owner-driven completion and one actual storage
operation. Do not blindly enlarge queues or remove busy checks. Timed low-load
and cross-Group fairness comparisons remain NOT RUN; existing correctness gates
do not substitute for them.

Reports and evidence:
[Chinese](../benchmark/analysis/2026-11-07-pipelined-admission/final-report.zh-CN.md),
[English](../benchmark/analysis/2026-11-07-pipelined-admission/final-report.en.md),
[verification and reproduction](../benchmark/evidence/2026-11-07-pipelined-admission/README.md).
Old reports are preserved and hash-checked. No merge, tag, release or deployment.
