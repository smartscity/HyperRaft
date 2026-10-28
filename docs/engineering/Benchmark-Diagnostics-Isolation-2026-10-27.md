# Bounded diagnostic and Multi-Group acceptance

Status: IMPLEMENTED / LOCAL_VERIFIED / CI_VERIFIED / BENCHMARK_VERIFIED (one
hosted diagnostic). BASELINE_ESTABLISHED=false; dedicated measurements NOT_RUN.
Final verified source: `0a2d232eda648287c1bfe500ba232209844aae32`.
The follow-up authorizes stage collection, Multi-Group
isolation/fault tests, a test-branch update and one additional diagnostic run
within ten minutes. No merge/release or long benchmark is included.

## Object ownership and architecture review before implementation

2026-10-28 offline reporting extension: the existing analyzer owns three
same-request completion distributions, from CLIENT_EXECUTE start to the Leader's
COMMIT_DURABLE observation, APPLY_EXECUTE end and CLIENT_EXECUTE end. Preserve
nanosecond durations per correlated request and use the existing nearest-rank
statistics. These are observed server milestones, not client-visible commit
acknowledgements or intended-send/open-loop latency. COMMITTED is a later
Dispatcher callback and must not stand in for durable commit. Keep missing-event
coverage explicit and allow that callback to occur after apply/client completion.
No recorder/runtime change or new measurement is needed. The existing reporting
function owns this derivation; another lifecycle, strategy or worker is unnecessary.
Verify milestone selection, distinct boundaries, incomplete coverage, rendering
and replay of the retained raw artifact before publication.

- Reuse `WriteTimeline` for batch/index phase markers. Runtime owners emit facts;
  their protocol state, ordering and completion rules remain unchanged.
- A diagnostic JFR span owns its start/end/thread-CPU measurements only while an
  observed operation executes. No event queue, worker, payload capture or metrics
  labels are added. JFR recording storage is bounded and opt-in.
- A benchmark-only client adapter scopes one asynchronous attempt. A thread-local
  binding exists only around the synchronous submit call and is removed in a
  finally block; Aeron binds the existing RPC ID. Completion emits the retained
  attempt span. No direct Client/Storage dependency on Observability is added.
- Server adapts the existing `LogIoObserver` port to per-node/group force events.
  State records read-back and apply spans. Trace request IDs/log indices are
  diagnostic correlation fields, never Prometheus dimensions or protocol state.
- Benchmark recording owns start/stop/dump/export, outside the measured workload
  when possible; the existing Reporter/Execution owns output artifacts. Recording
  starts after warmup and closes on success or failure. Raw JFR survives analysis
  failures; missing coverage is invalid/unknown rather than zero.
- Tests use existing State/Storage owners and real cluster fault fixtures. Blocking
  callbacks are released by the test, never interrupted as an isolation policy.

| Problem | Pattern | Decision |
|---|---|---|
| Physical I/O and apply observation | Observer / Decorator | Reuse owned port and Server adapters; preserve exceptions |
| Optional measured spans | Null Object / scoped value | Disabled scope avoids recording; no subsystem state machine |
| Recording and artifacts | Lifecycle owner / Adapter | Benchmark-only owner; no recording worker per Group |
| Fault and isolation coverage | Existing fixture / controlled schedule | Latches, bounded batches and group-scoped network rules |
| Scheduling policy redesign | Strategy | Not introduced without a demonstrated defect and compatible fix |

## Acceptance

1. Verify request-ID to log-index correlation, stage ordering, missing-event
   rejection, failure retention and no semantic/payload change.
2. Test hot/cold progress, blocked same/different stripe behavior, delayed/failed
   storage under shared workers, and group-scoped partition/conflict/recovery
   while unrelated Group writes continue. Preserve durable/ordered apply evidence.
3. Run affected Java/Python checks, complete CI gates, then one real Quick on
   the verified commit: 3 nodes, 1 Group, 32B, 4 submitters, inflight 8,
   10s warmup + 20s measurement. Existing measure/report job bounds: 8+2 min.
4. Retain JFR, raw spans, histograms, environment, logs, hashes, missing coverage,
   slow-request critical path and rendered diagram. Instrumented hosted results
   are diagnostic evidence, not a formal baseline or proof of speedup.
5. If the old 849 ms outlier does not recur, report NOT_REPRODUCED; do not append
   another run. Fixed-hardware matrix, JRaft ABBA, multi-machine and long soak
   remain separately listed dedicated-runner work.

## Implemented boundaries and review

- `DiagnosticSpan` owns scalar wall/CPU timestamps; `ClientAttemptTrace` scopes
  the existing RPC identity with a finally-restored thread-local and closes before
  the observed future completes. No command bytes are changed.
- `TracedLogIo` decorates the Storage port in Server. Runtime records batch
  append/commit milestones and State read spans. No new Client/Storage dependency,
  protocol state, thread, queue, persistent format or wire type was introduced.
- `BenchmarkRecording` owns a maximum 256 MiB JFR and a streaming two-million-row
  export. `stop()` with a destination persists the JFR; export failure retains
  it. Raw recording, CPU stacks, monitor/park/file events and pause events survive
  analysis failure. JFR's bounded rolling storage still requires coverage checks.
- `diagnostics.py` joins existing request IDs to Leader log indices, then to
  batch/commit/read/apply events. Missing/ambiguous/out-of-order paths are reported
  as INCOMPLETE. Physical force and follower overlap are separate distributions;
  only consecutive boundaries for the **same** request sum to its elapsed time.
- The Quick workflow reuses the existing jobs. Timed dispatch defaults its new
  `diagnostics` option on; normal CLI, Nightly and Release remain off unless
  explicitly configured. Quick enables optional observation snapshots alongside
  JFR. `diagnosticRecording` is part of environment compatibility: instrumented
  and uninstrumented runs are not silently compared as speedup evidence.
- Architecture review: protocol ownership, majority durability, apply-before-success,
  batch bounds and existing scheduling policy are preserved. State retains its
  stripe blocking boundary: a callback cannot be preempted safely. One blocked
  storage worker permits cold progress only while another shared worker remains.
- Design-pattern review: Observer/Decorator and scoped lifecycle ownership fit;
  no new scheduling Strategy, per-Group worker or payload-carried trace was added.

## Correctness verification progress

Targeted results: three new Runtime isolation tests PASS; four recording tests
PASS; all five FaultRaft acceptance tests PASS (one new combined scenario).
The strengthened 64-request / eight-inflight real Aeron fixture passes offline
correlation at 64/64 with no missing or ambiguous required events. It is a
fixed-operation correctness fixture, **not** a timed performance sample.
Python evidence/analysis suite: 29 tests PASS. Design documentation links: no errors.
Java 21 clean build passed in 30m 29s: 663 tests, including 186 integration,
zero failures/errors/skips. The final diagnostic-only rerun passed all four tests
in 1m 32s after strengthening the fixed-work fixture and disabling JFR environment
inventories. Production protocol code did not change after the clean build.
ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 passed; MISSING_TEST=0.
At this intermediate snapshot remote CI and the authorized timed diagnostic
were NOT_RUN. Final remote evidence appears below.

Two implementation-stage failures were fixed before the diagnostic: redundant
`dump()` after destination-backed JFR `stop()` tried to dump an already closed
recording; delayed fault messages could not use an already stopped original
Transport. The fault test now releases old-term traffic, verifies conflict repair,
then restarts and verifies durable replay. Neither failure was called PASS or
used as benchmark evidence.

[Dedicated Runner items](../benchmark/DEDICATED-RUNNER-REMAINING.md) remain separate.

## Remote findings and bounded follow-up

On source `c40abac`, remote Quick built and passed all Java tests but rejected
62/64 diagnostic correlation. Raw JFR shows State read began 2.079519 ms and
1.888970 ms before the Dispatcher COMMITTED markers. This is allowed: State
polls the durable commit index independently. The analyzer now measures Commit
worker start to State read as one serial interval and reports actual Commit I/O
and Dispatcher completion separately. It neither clamps negative durations nor
estimates missing events. The original artifact offline reanalysis is COMPLETE
64/64; a regression exercises completion even after the client response.

The same source passed Maven, Gradle and snapshot rehearsal; release rehearsal
failed one existing concurrent Rebalance execution assertion (HTTP 500). Its
original process exception was not retained, so root cause remains UNKNOWN.
The HTTP boundary now logs exception class and stack only (no message, request,
credential or body), and the process fixture retains bounded output in test
reports. Rehearsal copies only test XML/text before its disposable checkout is
removed, with always-upload. Admission, deadlines, retries and all assertions
remain unchanged. This is diagnostic evidence hardening, not a claimed fix for
the unconfirmed Rebalance failure. No new owner, protocol or lifecycle is added.

Follow-up local verification: Control 111 tests and two real process acceptance
tests PASS (Gradle 1m 6s); Python benchmark 30 and release policy 46 PASS.
Full prior c40abac remote Java correctness: 663 tests, zero failures/errors/skips.
The first workflow failure was the subsequent offline correlation gate, not Java.
See retained `initial-ci-failures.zip/json` and `followup-local.zip` in the
2026-10-27 diagnostic evidence directory. Timed measurement was still NOT_RUN
at that intermediate snapshot.

Second remote build (`40460035563`, source `fc2864f`) reproduced the HTTP 500
in Maven. Retained stack now identifies `GovernedRpcFailure` from
`ClientGovernedAdministration.call` during `RebalanceObserver.node` in the
concurrent precondition scans. Its exact remote status/reason was not logged.
Code inspection identifies a deterministic compatible failure path: a Leader's
single `TransferQuorumProbe` rejects a simultaneous read-only confirmation with
CONFLICT/OPERATION_CONFLICT; the observer previously propagated it as HTTP 500.

Narrow correction design: `RebalanceObserver`, which knows this request is only
`AdminGovernanceCommand.Observe`, translates exactly that typed contention into
EVIDENCE_UNAVAILABLE. The existing precondition scan's same 30-second/20-observation
budget may re-read; mutation RPCs, other conflict reasons, admission binding,
owner probe capacity and one-election limits remain unchanged. The Observer is
the semantic adapter; no new retry owner, collection, thread or broad abstraction
is appropriate. Tests must verify one read per node call, exact contention
translation and permanent rejection propagation, followed by unchanged real
concurrent-process acceptance and remote correctness. This fixes the demonstrated
code path; historical exact status remains unproven without its original field.

Quorum correction local verification: Control 113 tests (including two new
read-contention regressions) and two unchanged real process acceptance tests
PASS; Gradle 1m 19s, zero failures/errors/skips. Full remote gates were pending
at that intermediate snapshot.

## Final remote verification and architecture review

Source `0a2d232` passed real Quick PR verification
[40461393683](https://github.com/smartscity/HyperRaft/actions/runs/40461393683):
Java 21 clean Gradle build, **665 tests / 186 integration / 0 failures, errors or
skips**, ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, no missing/misclassified
tests. Real fixed-operation diagnostic fixture correlated 64/64. Maven, Gradle,
snapshot and release rehearsal all have successful executions in
[40461393788](https://github.com/smartscity/HyperRaft/actions/runs/40461393788).
Maven/snapshot/release each report 629 tests (Benchmark module excluded), zero
failures/errors/skips on their successful attempts.

Release attempt 1 had a different 35-second legacy-drain HTTP timeout before the
concurrent-execute scenario; attempt 2 reran only that failed job and passed on
the same source. The handler should immediately reject that request. Its original
timeout cause remains UNKNOWN and intermittency is not claimed fixed. The earlier
HTTP 500 path now has retained child stacks, narrow typed read-contention handling
and regressions; historical exact remote status was unavailable. Original failures
and cancelled workflow status are preserved in the acceptance ledger.

The one authorized additional timed run
[40511174314](https://github.com/smartscity/HyperRaft/actions/runs/40511174314)
finished successfully in **3m 3s total**, 10s warmup + 20s measurement. Raw JFR,
455,060 exported events, histograms, hardware/source fingerprints, report and
diagram were generated remotely, downloaded and hash-verified. Correlation is
COMPLETE for **11,812/11,812** successful requests with no truncation. Success
TPS 590.026; P50/P95/P99/P99.9 12.452/20.578/31.982/55.312 ms; exact outer
maximum 83.699315 ms. No additional timing was run. The historical 849 ms outlier
is NOT_REPRODUCED / NOT_ATTRIBUTABLE, not declared fixed.

Bounded Multi-Group tests verify 10/100-group hot/cold progress, same/different
State-stripe blocking, shared storage-worker slow/failure isolation, and one
Group's partition/old-term conflict/heal/restart while the other continues durable
writes. Same-stripe blocking remains an explicit boundary; spare shared workers
are necessary for storage progress. Injected I/O boundaries and fixture partitions
do not establish physical fault performance or production capacity isolation.

Final architecture review: no new protocol state, wire or persistence format,
public transport API, per-Group pool, unbounded queue or weakened success/durability
rule. Existing owners emit scalar diagnostics; Benchmark owns bounded recording
and offline correlation. The Observer/Decorator, scoped lifecycle and semantic
adapter patterns keep state with its owner. The read-contention correction uses
the existing precondition budget and never retries mutation RPCs. A new scheduling
Strategy or concurrency redesign was deliberately not introduced in this evidence
phase. Tests passing do not constitute a proof of Raft correctness.

See [complete remote acceptance and failed evidence](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md),
[measured bottleneck and path](../benchmark/BOTTLENECKS.md), and
[dedicated Runner requirements](../benchmark/DEDICATED-RUNNER-REMAINING.md).
Hosted instrumented results are NOT_COMPARABLE with the earlier different-CPU,
uninstrumented sample. Formal baseline, JRaft ABBA, multi-machine faults and soak
remain NOT_RUN. No merge, tag, release or deployment occurred.
