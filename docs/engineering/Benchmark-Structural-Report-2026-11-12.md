# Five-stage report and optional cold observer contract

Status: COMPLETE; final publication has 182 report/reducer Python tests PASS
(measured Actions snapshot: 181). Phase-3/4/5 optional cold observers pass native
qualification. Actions 43258599799 completes 63 sustained and 12 cold cases;
full-archive replay, arithmetic and eight localized diagrams PASS. Actual gains
and regressions are in the [Chinese](../benchmark/analysis/2026-11-12-five-stages/README.zh-CN.md)
and [English](../benchmark/analysis/2026-11-12-five-stages/README.en.md) reports.

This implements the existing [Performance Report Contract](Performance-Report-Contract.md)
for the [five-stage plan](Write-Pipeline-Five-Stages-2026-11-12.md). Historical
report scripts and published artifacts remain unchanged.

## Ownership and design

`normal_structural_review.py` owns only offline report assembly, pooled scalar
statistics and bilingual explanations. Existing reducers own the diagnostic
contracts: stage boundaries, admission schema, commit windows and ACK identity.
The report reuses those reducers and validates raw per-request coverage before
pooling. Pure presentation helpers are reused from the old report without calling
its report builder or reusing its historical run-status narrative.

`AtomicWriteStageAgent` remains an opt-in observer on cold diagnostic runs. New
Runtime owners are optional matching targets: their absence in a pinned older
runtime is valid. The global required-method list is unchanged. A current-runtime
native test requires a selected new method only when its owning class exists.
No queue, executor, production API, wire format or persistence format is added.
This observer adds no changes to existing AccountStage/WriteStage markers. The
separate production S3 correction to COMMIT_IO_BEGIN is disclosed below.

The existing Adapter/Observer and pure report functions remain sufficient. A new
runtime hierarchy, shared mutable registry or retained per-request observer state
would add no useful responsibility. Raw event filtering retains scalar evidence
only, and per-trial request IDs are qualified before cross-trial pooling.

## Report data contract

- Require exactly seven variants × three workloads × three repetitions = 63
  steady cases, plus 12 independently qualified cold samples.
- Require all six complete HyperRaft source checkpoints. The seven variants are
  baseline, S1, S2, S3, S4, final and JRaft, using a common current harness.
- Agent-free results pool 3 × 4096 request latencies per variant/workload. TPS is
  total requests divided by summed elapsed time. P99/P99.9 are recalculated from
  raw values, never averaged across trials.
- Process CPU and heap allocation sum counter deltas before division by request
  count. Missing/unavailable counters remain UNKNOWN. JVM heap allocation does
  not include retained direct buffers, native memory or mmap; zero collections
  do not establish zero allocation or a zero-GC implementation.
- Diagnostic results pool 3 × 2048 raw requests per variant. All 12 parent
  positions remain, with JRaft 10/11 explicitly N/A. Agent observations cannot
  replace agent-free E2E or identify an exclusive resource cause by themselves.
- Admission schema 2 is required for every compared HyperRaft checkpoint.
  Corrected and legacy spans are both retained; observer boundary lag is a
  non-additive alternative view, not removable production latency.
- Position-12 children use the shared schema-2 observation contract below and
  close exactly per request. The legacy clipped view is retained as an alternative,
  not an additional duration. Positions 9A/B/C and first-ACK coverage come from
  qualified path reducers. Unknown retry-attempt identity remains UNKNOWN.
- Real Leader DURABLE batches cover each diagnostic index exactly once. Their
  count and mean size are reported separately and are not called fsync counts.
- Per-stage direction counts and raw repetition deltas retain the three JVM
  runs. Requests sharing batches/threads are not independent experiment runs,
  and no statistical significance is inferred.
- Sequential deltas quantify adding a stage to the preceding checkpoint. They
  are not independent component ablations; interactions and alternate orders
  remain UNKNOWN. S3's effective cap changes from possible 1+4 batches to four
  total; a mixed inbox drain conservatively consumes an append opportunity.
- S3 moves COMMIT_IO_BEGIN from after typed-command term/localLast validation to
  execute entry. This moves work from position 10 into 11; S2 introduced the
  worker validation that the opaque baseline lacked. Report individual 10/11
  differences with this caveat and recompute 10+11 from each request before
  pooling, preserving dispatch-to-durability closure. Never sum their P99s.
- Stage-5 fused APPEND/COMMIT may overlap parent positions 7 and 11. These remain
  true command-execution/durability observations; do not fabricate shortened
  boundaries or add them as a total disk duration. The commit target still refers
  to a previously durable prefix, distinct from a following fused append.
- Cold method self excludes observed children but still includes unobserved
  calls, observer cost and pauses. It is not CPU-instruction atomic time. Three
  first-write repetitions have no reported P99 or TPS.
- Every cold child row names its interval endpoints and resource scope, alongside
  actual request-relative begin/end and full observed method names. First-ACK
  persistence children 8.3.1–8.3.4 retain their existing data/metadata/directory/
  other split; incomplete full-cohort identity produces UNKNOWN, not a known-
  subset estimate presented as the whole population.
- Report folders carry their referenced JSON inputs, SHA-256 inventory and
  `evidence.md`. Every local Markdown link is checked after both languages are
  emitted. Mermaid sources are linked immediately; SVG exports are linked only
  after a real browser render has serialized and validated the actual SVG DOM.

## Commit/Apply observation schema 2

`normal_commit_observation.py` owns this observation interpretation, shared by
steady, cold and atomic reducers. No production ordering changes for diagnostic
convenience. Commit metadata can already expose a forced maximum when a previous
receipt wakes State. Therefore Apply may start before this index's owner callback;
the post-publication durability marker itself may also be late.

The five original clocks are preserved: dispatch, execution entry, durability
marker, owner callback and Apply entry. Callback-minus-Apply and marker-minus-Apply
retain their signs. Schema 2 distinguishes three actual orders:

1. Callback before Apply: the existing four child intervals are unchanged.
2. Durability marker ≤ Apply < callback: the pre-Apply callback portion is zero;
   the final child runs from the durability marker to Apply. The late callback
   is a separate observation, not time the request was waiting for its callback.
3. Apply before the durability marker: the execution-entry-to-Apply interval is
   explicitly an execution/publication observation window. The actual force and
   publication point is UNKNOWN. No marker is moved and no negative duration is
   silently clipped into a claimed service interval.

Parent 12 remains dispatch-to-Apply and closes per request. Full parents 10 and
11 remain unchanged, even if part of 11's observed marker interval lies after
Apply. Atomic region 12.2 replaces full 11.1 only in the parent-12 partition for
the third order; the output lists the exact `atomicParent12Regions` and retains
full 11.1 independently. Old interval-intersection distributions remain available
for historical consumers. None of these observed partitions proves an exclusive
causal contribution.

Five event-counterexample unit tests cover these orders, invalid execution order,
raw clock preservation, signed offsets and pooled counts. Production behavior is
also independently exercised by the real forced-storage/State test
`CommitPublicationTest.realApplyCanObserveCombinedMaximumBeforeTheLastOwnerCallback`
in the stage-5 gate: State reaches the combined maximum after the first callback
and before the later callback. A passing unit event example is not substituted
for that native evidence.

## Evidence and qualification

The initial Python suite passed 172 tests at the report checkpoint, including eight report
tests covering raw percentile pooling, unavailable counters, complete matrix,
exact old/new admission partitions, per-request 10+11 closure, batch
identity/coverage, mixed three-trial direction counts and bilingual output.
The rendering fixture is synthetic and is never a measured report. Its resource
SVGs parse as XML; final real Mermaid/browser rendering remains part of report
publication.

Actual native exported 128-request fixtures from the already qualified probe
gate also pass the new child reducer: HyperRaft corrected admission, commit
partitions and six real durable batches; JRaft retains structural N/A children.
These are fixed-operation correctness fixtures, not timed performance evidence.

Optional phase-3 cold targets are `ReplicaTurnBudget` work-opportunity methods
and `ReplicaReadySignal` owner binding/signalling/cleanup. Phase-4 targets include
legacy `PeerProtocolCodec.encode` and `AeronPeerTransport` methods alongside new
`Encoding.writeTo`, `AeronPeerOutbound`, `AeronFrameSender` and `DirectFramePool`
methods. Both old/current paths are instrumented when present; missing old/new
methods do not imply zero cost. Phase-5 optional targets are the typed
`StorageWrite$CommitBatch.execute`, `StorageWrite$AppendCommit.execute` and
`FileLogStorage.replaceSuffix`. Combined native qualification is recorded below.

Architecture/pattern review: diagnostic state remains outside production owners;
old-runtime absence is supported; no missing measurement is converted to zero;
report text distinguishes measured changes, source mechanisms and UNKNOWN causal
shares. Parent containers, overlapping resource positions and alternative child
views are never added together.

Phase-3 optional observer native evidence:
[cold-observers-phase3 gate](../benchmark/evidence/2026-11-12-five-stages/cold-observers-phase3/gate.json).
`singleWriteTest` passed 7 tests with no failures/errors/skips; `installDist` passed
in the same 1m44s invocation. The real cold records include present
`ReplicaTurnBudget.begin`, `appendOpportunity` and `ReplicaReadySignal.signal`.
The conditional requirement leaves absent old-runtime classes valid. Existing
parent/child markers are not changed by these observer additions; the legacy
required-method list remains unchanged.

Phase-4 optional observer native evidence:
[cold-observers-phase4 gate](../benchmark/evidence/2026-11-12-five-stages/cold-observers-phase4/gate.json).
The combined stage-4 gate passed 90 tests, including 6 normal-stage and 7
cold/atomic/readiness tests, and built `installDist`. New Encoding/FrameSender
method observations are required only when those classes exist. Offline replay
of the six actual exported normal/cold/preload fixtures passes all child and
atomic reducers; HyperRaft admission remains schema 2. This uses checkpoint
`5ac2497`, without new timed engine execution.

The later schema-2/report portability gate passed 181 Python tests, including
ten report tests and five commit-observation tests. This is offline qualification;
the final clean native fixture replay is recorded below, while complete historical
runtime/current-harness compatibility remains an Actions gate. Evidence snapshots retain their tested file
hashes rather than retroactively claiming earlier logs cover later edits.

Current offline schema-2/report evidence:
[schema2-final gate](../benchmark/evidence/2026-11-12-five-stages/report-tooling/schema2-final/gate.json).
The generator rejects a changed raw manifest with a stale successful summary,
duplicate cold trials and diagnostic/profile mismatches.


## Final combined native qualification

[Final native evidence](../benchmark/evidence/2026-11-12-five-stages/final-native-reducers/gate.json)
replays the full clean build's six fresh populations: H/J 128-request normal work,
H/J cold first writes and H/J preloaded first writes. All pass the revised child,
atomic and parent closure checks. The existing delivery/startup qualification also
passes for H and J. This is offline correctness validation, not a timed comparison.

The H normal population contains seven actual Apply-before-own-callback cases
among 128 requests. Both steady consumers produce the same schema-2 observation
summary; complete 10/11 service spans and parent 12 remain intact. Original event
hashes, clocks, signed offsets and losslessly compressed atomic trees are retained.
All 181-test Python source hashes remain unchanged. Historical runtime/common
harness compatibility and real Actions measurements remain separate gates.

## Final publication qualification

The preceding paragraph records the native-fixture checkpoint. Historical runtime
compatibility and real Actions measurements subsequently passed in run 43258599799.
All 13 numerical report sidecars remain unchanged after complete local JFR/cold
replay. Independent standard-library checks cover 172032 fixed-work requests and
43008 diagnostic requests, with 466 and 665 comparisons respectively.

Publication corrections preserve the original parent clocks while removing the
overbroad claim that full 11 is always inside 12. A late durable marker can extend
full 11 past Apply. The flow gives JRaft 12 a neutral dispatch-to-business-start
title, explains S4 encoding relative to SENT, and distinguishes native observation
from Java-agent probes. A new late-marker caption test brings the final suite to
182 passing tests. These changes modify no production or benchmark Java inputs.

The main report retains all twelve positions and child/cold views; dated editorial
notes identify the current gaps and the two source-confirmed result batch barriers
without inventing their unmeasured shares. A sequential Mean chart explains how
9 and 12 offset, separately from the non-additive resource chart. Eight diagrams
were rendered in Chrome, inspected as PNGs and bound to the final source hashes.
[Exact evidence](../benchmark/analysis/2026-11-12-five-stages/publication/qualification.json).
