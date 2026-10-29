# HyperRaft optimization review — 2026-10-27

## Current reconciliation — 2026-10-29

The historical increment below is retained with its own source/evidence boundary.
Later source `0a2d232` passed 665 remote Java tests including 186 integration,
131/131 ACTIVE and 22/22 ARCHITECTURE gates. Its authorized diagnostic run
40511174314 finished in 3m 3s and correlated 11,812/11,812 successes. Local-durable
to quorum/Dispatcher processing accounts for 47.62% of traced mean latency;
the slowest 83.692 ms traced request waits 75.631 ms in this interval, overlapping
roughly 68 ms persistence calls. This is measured bottleneck evidence, not proof
of the historical 849 ms cause or performance improvement.

The follow-up added opt-in Observer/Decorator spans, bounded Benchmark recording,
offline serial/parallel accounting, 10/100-Group scheduling/storage isolation and
group-scoped fault recovery tests. A narrow Control observation adapter handles
typed competing read-only quorum probes within the existing precondition budget.
Protocol ordering, durable success, owned resource limits and mutation retry rules
remain intact. Exact code and failure history are in
[diagnostic implementation](Benchmark-Diagnostics-Isolation-2026-10-27.md).

On 2026-10-28 the user confirmed no dedicated environment is ready and prioritized
code/correctness work. [Control timeout evidence](Control-Timeout-Evidence-2026-10-28.md)
adds bounded test-only parent/child thread capture and fixed real TLS rejection
repetitions. A genuine pre-deadline HTTP stall was captured with idle application
workers. The HTTP adapter now consumes bounded bodies before final responses
and closes oversized exchanges without a second discard allowance; existing
status/auth/JSON limits and Raft semantics remain unchanged. Raw-socket ordering
regression fails with the old behavior and passes with the correction.
Latest local verification: 128 Control tests plus four real integration
invocations, zero failures/errors/skips. Current-source remote verification is
recorded in the acceptance document; earlier intermittent Rebalance recovery and
TIMEOUT_NOW assertions remain explicitly unexplained where original evidence is
insufficient. Existing CI now always retains Maven and Gradle reports. A separate remote
failure confirmed that Rebalance future completion preceded terminal-status
publication. The existing operation owner now serializes terminal transitions
and publishes status before notifying callbacks outside its lock; four deterministic
regressions fail with the old ordering and pass with the correction. This does
not explain the distinct recovery/TIMEOUT_NOW failures without their evidence.
Adjacent callback resubmission now reclaims completed admissions without releasing
a cancelled running worker or a replacement operation. Another actual CI failure
proved a Leadership view could mix an old UNRESOLVED intent with new ALLOWED
admission; a controlled schedule reproduces it and the ledger now returns a
coherent immutable pair under its existing publication lock. No Raft election,
persistent format, public wire field or send budget was changed.
No performance optimization or additional timed workload was run in this continuation.

Final corrected source `8a5fce18fa4650b2dd6581680ae2b09e0360ddf9` now passes
Quick (692 Java / 198 integration / 153 gates) and all four Build/publication jobs
(656 tests each), zero failures/errors/skips. See the actual source/merge hashes,
per-job hardware, timestamps, artifacts and failed history in
[Actions acceptance](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md). These are
correctness results; no performance claim is transferred to this source.

The [2026-10-29 code continuation](Benchmark-Multi-Group-Adapter-2026-10-29.md)
adds a bounded 500-Group case ceiling and native Multi-Group JRaft adapter.
Fixed-operation targeted checks passed for 3/5-node native TCP, per-Group
persistence/rejoin and 500-Group shared Apply fairness. Source `b1c5600` passed the full local build and remote Quick 40884577431
with 701 tests / 198 integration / all 153 gates; Build 40884577598 passed
all four jobs with 656 tests each. Raw artifacts and per-runner logs are retained.
Prior counts above belong to `8a5fce1`; no new timed Benchmark was executed.

| Original acceptance area | Actual coverage / status | Remaining work and type of dependency |
|---|---|---|
| P0 immutable formal baseline | Raw hosted snapshots, hashes and identities preserved; formal NOT_RUN | Fixed hardware and fuller effective environment metadata, multiple valid samples, explicit budget; not solved by a green CI |
| P0 stage attribution | Real 16-stage correlation and slow-request path VERIFIED for one hosted sample; offline inner-Client→durable-commit/apply/client-complete percentiles now emitted | Intended-send/commit-only acknowledgement latency is outside the trace boundary; precise host steal/device-only time is UNKNOWN |
| P0 Multi-Group correctness | Bounded 10/100/500-Group hot/cold, blocked stripe, shared slow/failing storage and group-scoped partition/heal/restart tests | Sustained per-Group latency/capacity distribution requires measurement; 500-Group end-to-end measurement is NOT_RUN |
| Snapshot versus other Group writes | Existing `SnapshotAcceptanceTest#threeGroupsCaptureWriteAndInstallIndependently` covers three Groups with capture, writes and actual snapshot install | This existing test was not reimplemented; adversarial simultaneous multi-Group leader-loss/recovery saturation is not established by it |
| Extreme fault combinations | Existing SnapshotFault, FaultRaft, ReadIndex and membership suites plus added group-scoped fault case are CI-tested | Full original combination matrix and arbitrary state-machine linearizability are not claimed proven; expand controlled schedules separately |
| Lifecycle/resources | Existing group/server shutdown and recovery tests plus bounded diagnostic-command cleanup | Long leak/FD/direct-memory growth acceptance remains NOT_RUN; test-only command cleanup is not a long soak |
| Component microbenchmarks | NOT_RUN; no comprehensive component JMH suite delivered in this increment | Additional benchmark cases and authorization; hardware alone does not provide missing cases |
| JRaft formal comparison | Pinned 3/5-node Multi-Group adapter; historical single-Group paired smoke | Distributed adapter equivalence NOT_IMPLEMENTED; formal ABBA/matched semantics and fixed-hardware execution NOT_RUN |
| Durable physical faults | Existing deterministic I/O/corruption/failure tests | Physical ENOSPC/partial-device/process-crash matrix on isolated hardware is NOT_RUN |
| P0-8 remote acceptance | Quick correctness, Build/publication checks and authorized timed Quick have actual evidence | Dedicated Nightly/Release NOT_RUN; 2026-10-29 corrected-source CI recorded separately in acceptance |
| P0 before/after optimization | NOT_RUN / NOT_COMPARABLE across the two different hosted environments | Formal original baseline first, then targeted change and matched A/B; no speculative Scheduler/WAL rewrite |

Dedicated environment is therefore **not the only remaining dependency**. Missing
adapter/case coverage and unexecuted fault schedules remain explicit code/validation
work; a runner cannot turn them into completed acceptance. The original three
large requests are PARTIALLY_VERIFIED overall, not finished. See the
[current results](../benchmark/RESULTS.md), [measured path](../benchmark/BOTTLENECKS.md)
and [Runner/budget requirements](../benchmark/DEDICATED-RUNNER-REMAINING.md).

## Historical first Quick increment

## Scope and evidence status

The second user brief makes baseline evidence P0 ahead of new performance code.
P0-8 requires a test branch, PR, real Actions correctness execution and authorized
Quick measurement. The current timed budget is ten minutes; formal multi-round,
dedicated and distributed experiments remain NOT_RUN. No merge/release is authorized.
Source candidates and their distinction are in [BASELINE](../benchmark/BASELINE.md).
Remote acceptance is owned by [GITHUB-ACTIONS-ACCEPTANCE](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md).

## Confirmed findings and treatment

| Priority | Evidence/reproduction | Impact/root cause | Treatment and verification |
|---|---|---|---|
| P0 evidence | Baseline reporting returned ADVISORY_ONLY when only appendBatchEntries, appendBatchWaitNanos or physicalObservation differed | These environment values were emitted by Java but absent from compatibility keys; different settings could be merged/resumed/compared | Add all three to existing Policy; regression checks reject mismatches/missing old values, accept known zero/false |
| P0 evidence | Execution checked final source fingerprint only after writing COMPLETE receipts | A failing run could later be independently merged as successful evidence | Persist INVALID_SOURCE on all attempts when drift is detected before a case or at completion; preserve original raw files/hashes; standalone merge and resume regression |
| P0 provenance | Runtime Git metadata describes checkout, not installed classes | A stale local installDist could be mislabelled as current | Remote Quick freshly builds the exact checkout and archives installed JAR hashes/commit; general automatic build-time source binding remains NOT_VERIFIED |
| P1 reporting | Markdown exposed only P99/P99.9 in ms although raw data contained full percentiles | Human report omitted requested latency distribution | Render P50/P95/P99/P99.9 in µs without altering raw histogram |
| P1 budget | Existing Quick jobs allowed 20 + 10 minutes and reran full correctness on dispatch | Unbounded relative to this user's ten-minute request | Existing measure/report jobs bounded to 8 + 2 minutes, Runner step 5 minutes; PR verify independent |

Hosted Quick completed in 2m 22s: 1011.993 TPS, P99 13.173 ms, zero failed/backpressured/unknown writes. This is one short shared-VM result, not sustainable capacity.

No production bottleneck, protocol defect or performance improvement was proven
in this increment. Existing WriteExchange, commit search, storage publication,
StateStripe and RpcOutbound changes were inspected as prior work, not reimplemented.

## Objects, lifecycle and pattern review

Reuse the scheduler Pipeline and reporting Policy. Execution owns source-drift
invalidation and attempt lifecycle; reporting owns compatibility and presentation;
immutable suite JSON owns load inputs. Existing Adapter/Runner workload is reused.
No new module, protocol/persistent format, public API, core fields, Group threads,
raw domain collections or scheduler is introduced. State/Strategy class hierarchies
were rejected because these are straight evidence rules, not new runtime modes.
Raw evidence survives invalidation; no failure is converted to a success.

## Verification ledger

- Python scheduler/report tests: 25 PASS, including three new test methods and
  expanded compatibility/report assertions; these synthetic fixtures are not measurements.
- Minimal plan: 27 iterations, 4,050 timed seconds, 15,390 s timeout envelope;
  actual performance NOT_RUN because this exceeds the current budget.
- Local Java benchmark framework: 32 tests PASS, zero failures/errors/skips; all 32 Gradle tasks executed in 5m 23s with Java 21.0.12.1+1-LTS.
- Remote clean Gradle build PASS: 655 tests including 185 integration, zero failures/errors/skips; ACTIVE 131/131 and ARCHITECTURE 22/22 PASS, MISSING_TEST 0. Maven/rehearsal jobs also pass. Exact run/commit evidence is in Actions acceptance.
- Documentation links and diff whitespace checked; no broken links reported.
- Architecture/design-pattern review: scoped evidence-layer changes retain ownership;
  no correctness/durability semantics or assertion deadlines weakened.

## Remaining acceptance

This is a baseline-first increment, not completion of every phase in the original
optimization brief. Formal baseline, JRaft ABBA repetitions, critical-path/JFR
attribution, per-Group full latency/queue distributions, 500 Groups, independent
machine tests, expanded combined fault schedules and long lifecycle soak remain
NOT_RUN or NOT_IMPLEMENTED as detailed in the benchmark reports. The historical `concurrentClientsGetUniqueIndicesAndOrderedApply` test passed
three independent runs (2.851 / 2.253 / 2.827 seconds) with unchanged assertions
and deadlines. Per-run JFR, CPU load/thermal state and logs are archived. This
bounded sample did not reproduce the timeout; its root cause remains NOT_VERIFIED.
No 9/10 maturity score or production capacity claim is supported by this work.

## Final acceptance boundary

IMPLEMENTED, LOCAL_VERIFIED, CI_VERIFIED and BENCHMARK_VERIFIED (one authorized
Quick) are supported by current raw evidence. BASELINE_ESTABLISHED remains
NOT_RUN: the prepared minimum formal matrix exceeds the user's ten-minute
budget, and no dedicated runner is configured. No broad performance refactor
was attempted ahead of this baseline. Remaining original-phase work is retained
explicitly rather than represented by a maturity score.
