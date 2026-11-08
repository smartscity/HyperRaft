# Normal-write leaf diagnostics with stable positions 1–12

User requests smaller measured substeps below the existing twelve positions and
resource icons to guide optimization. Continue the isolated first-business-write
contract; preserve older reports and compare native JRaft 1.4.1. Production
behavior, recovery, ownership and public APIs remain unchanged.

## Ownership and pattern review

| Object | Responsibility / lifecycle | Pattern decision |
|---|---|---|
| AtomicWriteStageAgent | Install a finite allowlist of method interceptors only in the opt-in benchmark JVM | Reuse Interceptor/Observer; immutable instrumentation plan, no runtime domain fields |
| AtomicWriteProbe | Per-invocation scalar wall/CPU record; JFR owns bounded retention | Value per invocation; no request retention, ThreadLocal queue, executor or protocol decisions |
| BenchmarkRecording | Enable/export atomic and JVM class/monitor events within existing recording bounds | Existing lifecycle/adapter; initialization outside measured request |
| Offline leaf reducer | Correlate request/owner/thread boundaries and partition measured intervals by deepest observed method | Finite interval tree; inclusive parents must not be added to children |
| Report renderer | Keep 1–12 stable, add 1.1 etc and deeper leaves, icons plus textual legends | Presentation only; resource involvement is distinct from exclusive cause |

State/Strategy/Builder/Command additions are unnecessary: no new protocol state,
alternate production algorithm, queued work type or object assembly is introduced.
New metrics state is not added to Runtime/Server/Core. Owning designs remain
Runtime/Replica and Replication/Leader; existing freeze guarantees remain intact.

## Measurement and acceptance

- Atomic means the smallest independently measured operation/method here, not CPU
  instructions. Residual uninstrumented time remains explicitly UNKNOWN. Method
  self wall time includes uninstrumented callees/JVM/instrumentation and is not
  automatically pure CPU. Thread CPU is reported separately for complete calls.
- Prioritize admission post-extraction/reservation, pre-storage-enqueue work,
  business calculation/install/result encoding, full synchronous storage calls,
  preparation/publication and commit/Apply handoffs in both engines.
- Record JFR ClassLoad and monitor/park events as overlapping evidence, never as
  extra additive time or a claim that all wall-minus-CPU is GC/preemption.
- Keep the prior first-write case: fresh JVM/fleet/files, empty business history,
  three stable converged replicas for 500 ms, exactly one successful business
  request per sample. Post-result verification stays outside measured latency.
- One bounded Actions matrix: 3 trials × H/J × probe-free/atomic diagnostic =
  12 measured business requests, alternating engine order, 600-second matrix and
  90-second child bounds. Expected 2–5 minutes timing, 45-minute workflow bound.
  No automatic retry or pooling with old traces. Fixed trial 1 illustrates flows;
  every trial remains visible; no P99/capacity claim.
- Native single-write fixtures verify required leaf probes, no failed probes and
  business correctness; deterministic probe/reducer tests cover disabled/failed
  calls, nesting, interval gaps and cross-thread ambiguity. Inherit unchanged
  production correctness from verified 42446672268, execute fresh benchmark gates.
- Chinese/English overview, all twelve parents, ranked expensive substeps,
  inclusive/self wall and complete-call CPU, original method/source references,
  JVM overlap evidence, resource icons, uncertainty and falsifiable next actions.
  Render/export/inspect diagrams, verify exact interval sums and preserve old files.

## Local implementation review

- Production source and root Gradle inputs remain identical to c3dd7f1; only the
  opt-in benchmark observer, exporter, reducers, tests and reporting contract change.
- Export Java thread IDs: different JRaft replicas reuse thread names. A name-only
  tree failed the native fixture and was corrected before the timed run.
- No polling-loop take probe: empty queue polling would generate noise rather
  than identify request work. Existing bounded handoff markers remain authoritative.
- Java 21 native tests: 5 cases passed, zero failure/error/skip; distribution built.
  Python: 130 tests passed. Both real-engine fixture reducers close every parent
  and reject invalid/failed/crossed intervals. These are validation fixtures,
  not performance results. Timed Actions evidence is recorded with the report.
- Architecture and pattern review: observer state stays in the benchmark, offline
  trees own nesting, and no production state, thread, API or durability changes
  were introduced. New Strategy/State abstractions are not warranted.
