# HyperRaft optimization review — 2026-10-27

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
