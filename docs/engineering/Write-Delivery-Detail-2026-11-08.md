# Write receipt detail and startup initialization

Status: implementation and hosted correctness PASS; 36 timed cases COMPLETE; corrected artifact-only qualification PASS. Historical progress below retains the status at each checkpoint.

The user requests exact code/measurement boundaries for old 1.1.1, deeper 5.5/5.6
attribution, startup-owned first-use initialization, unchanged commit/Apply/failure
semantics, and an Actions H/J comparison with immutable historical reports.

## Ownership and design

PendingWrites continues to own bounded credits, deadline removal and terminal
retirement. WriteReceipt owns request identity, local result closure and delivery.
PendingApplyResults owns Runtime reservations; WriteApplication owns local result
types. ClientObservation owns metric computation. WriteCompletionTracker owns its
existing outcome classification and result dispatch. No owner gains mutable state,
protocol branches, pools, wire types or persistent formats.

| Problem | Pattern | Decision |
|---|---|---|
| Read-only operation timing | Existing observation port / Interceptor | Reuse opt-in DiagnosticSpan and benchmark-only Byte Buddy advice; retain original arguments and outcomes. |
| Result signaling and dispatch | Existing Observer / bounded mailbox | Preserve; never run client callbacks on State. |
| First-use type setup | Existing construction/assembly lifecycle | Runtime prepares its result types, Server prepares its classification, Observability binds its decrement operator. No business warmup. |
| Additional strategy/state/factory | Not adopted | No new policy, state machine or construction graph; avoid abstractions solely for timers. |

The diagnostic revision brackets reservation and each retirement operation without
changing ordering. Advice also observes existing reservation, closure, metric and
callback methods. The startup revision moves only named type initialization and
pure classification to construction. Credit reservation, log binding, durable
append, quorum commit, applied-index publication, deadline and original-term
decisions remain exactly where they are.

## Timing contract

Old 1.1.1 was a size-ranked method-self bucket, not an atomic operation or stable
semantic step ID. It is PendingWrites.admit time clipped to region 1.1 after
subtracting observed same-thread children. Uninstrumented factory calls remain
inside it. It cannot include later regions, although its full method invocation
can continue past that clipped region. New reports expose absolute request-relative
start/end segments and source snippets. Operation partitions, method-self partitions
and inclusive complete calls are separate alternative views, never added together.
Each partition must close exactly; asynchronous overlapping branches are explicit.
JVM events remain overlays; wall minus CPU is UNKNOWN until further evidence.

## Validation and experiment

Run targeted result/failure/term/timeout/shutdown and native fixtures locally, then
a fresh full hosted clean build and all existing gates. Preserve all prior tests.
Use three pinned revisions: P old notification, D detail-only, S startup changes.
Each runs H/J, probe-free/diagnostic, three independent cold first writes: 36 cases,
600-second timed budget, no automatic retry, no mixed-run samples. Windows and
batches remain aligned, default startup, no optional preload, no business warmup.
Require complete 1–12 traces, exact focused segment closure, original result and
replica correctness, clean source/binary identity, and named S initialization
before readiness. Compare S/D with identical diagnostic coverage; P/D changes
observer coverage and is not an exact observer-cost subtraction.

Full report and architecture/pattern review remain pending actual evidence.

Diagnostic-only revision review: no new protocol fields, lifecycle branches,
queues or executors; existing observation ports preserve call order and failures.
Local Java 21 incremental validation passed 248 tests (168 Runtime, 7 Server,
28 Observability, 38 typed-write integration, 7 native single-write fixtures),
zero failures/errors/skips. Python reducer suite: 138 passed. Native H/J fixtures
and both focused HyperRaft partitions passed, including exact closure and parent
reducer agreement. Full clean build, gate matrix and timed comparison remain
NOT RUN for this revision until the hosted experiment.

Native trace review caught an observer-coverage defect before remote timing:
Byte Buddy's default method exclusion skipped synthetic callback bodies. The
finite named class plan now explicitly permits selected lambda bodies while
retaining AgentBuilder's bootstrap/type exclusions. Validation requires the
original receipt, tracker, adapter and driver callback bodies in 5.6; observing
only their outer method is insufficient. See Byte Buddy's documented default:
https://github.com/raphw/byte-buddy/blob/master/byte-buddy-dep/src/main/java/net/bytebuddy/ByteBuddy.java

JFR does not reliably emit ClassLoad for hidden lambda implementation classes.
Startup qualification therefore requires the named result, enum classification,
ClientObservation and LongUnaryOperator type loads before ready, together with
source-confirmed static operator binding before ClientObservation construction.
It does not invent a missing hidden-class event or equate ClassLoad duration with
pure class initialization CPU cost.

Startup revision local acceptance: Java 21 targeted build passed all 248 tests,
including 38 typed-write integration cases. After fixing synthetic callback
coverage, all 7 native tests passed again. Focused native reductions confirm the
original callback bodies, exact parent closure and named startup types before
readiness. Python: 140 passed; workflow YAML and all four embedded Python programs
parse. Architecture/pattern review: no added mutable owner fields, protocol modes,
queues/pools, public API, persistence or wire change; existing bounded Observer
and observation ports retained. Full hosted gates and timings remain pending.

Hosted prerequisite 42497328987 failed one native window-4 history assertion:
806 registered, 800 passed, 1 failed, 5 conditional skips; no timed workload ran.
All original evidence is preserved under `docs/benchmark/evidence/2026-11-08-delivery-detail/failed-42497328987`.
The original message lacks the differing field, so that occurrence remains
exclusive-cause UNKNOWN. Inspection independently confirmed a moving-reference
race in HyperRaftMatrixFleet's post-work convergence check. A deterministic
interleaving rejects the original comparison; the fixed single immutable reference
passes all 18 NormalMatrixTest cases. JRaft already captures one reference.
History assertions remain unchanged; mismatch diagnostics now include actual
fields. This Benchmark-only correction does not change the normal single-write
timed path or any production completion semantics. Fresh full hosted gates remain
required; Python 140/140 passed again.

Linux fixture audit: the general JDK LongUnaryOperator type can already be loaded
before JFR recording starts, so requiring a new ClassLoad event rejects otherwise
valid startup evidence. The offline qualifier still requires all four owned types
before readiness and rejects any observed late owned/JDK load. The JDK event is
optional, never fabricated; static final operator binding remains source-confirmed
before ClientObservation construction. Regression checks cover absent owned types,
absent pre-recording JDK events and late/uncertain loads. Local Python: 142 passed.
This reducer-only refinement does not change any timed producer behavior or data.


## Final evidence and review — 2026-11-09

Measured source `951fedbf1fc44506e6f0c38d25b5045183e83ac4`, original Actions
42499864129: full clean build PASS, 807 registered / 802 passed / 5 conditional
native placeholders skipped / zero failures, including 202 integration tests.
ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 PASS; MISSING_TEST 0.
All 36 timed cases completed in 343.124 seconds. The original postprocessor
failed on its JDK event assumption; that run remains marked failure.

Artifact-only qualification 42502363093 PASS: 142 Python checks, 36 qualified
samples and 18 complete traces, zero new timed executions. The same original
artifact independently reduces byte-for-byte to the hosted corrected summary.
No production, build or timed producer inputs changed after the measured source.

Named result/notification types, status switch mapping and metric decrement
function are prepared by their existing startup owners. Commit, Apply, term,
deadline, failure and callback isolation behavior is unchanged. No new mutable
protocol state, queue/pool, API, persistence or wire format. Architecture and
Design Pattern Review PASS; existing Observer and observation-port patterns
remain appropriate. The history-verifier race fix is Benchmark-only and preserves
all history assertions; the original failed run's exclusive cause remains UNKNOWN.

The measurements do not establish universal improvement: H probe-free E2E mean
P/D/S is 26.957 / 30.002 / 26.093 ms, while J S is 12.710 ms. D-to-S result
reservation is 9.531 to 0.708 ms; inflight metric update is 1.123 to 0.054 ms;
delivery-task construction regresses from 0.297 to 0.541 ms. A 14.141 ms global GC
pause explains most of D trial 1's adapter-self spike, not pure Future work and
not a proven initialization saving. Remaining unobserved method internals,
GC trigger attribution and stable-tail/throughput effects remain unproven.

[Full bilingual report](../benchmark/analysis/2026-11-08-delivery-detail/README.en.md),
[verification](../benchmark/analysis/2026-11-08-delivery-detail/verification.md), and
[raw gate/artifact evidence](../benchmark/evidence/2026-11-08-delivery-detail/42499864129/README.md)
retain all 1–12 positions, child boundaries, inclusive/exclusive distinctions,
source excerpts, old reports and failed/ruled-out evidence.
