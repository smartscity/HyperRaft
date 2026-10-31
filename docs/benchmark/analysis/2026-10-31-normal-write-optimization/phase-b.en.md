# Phase B: measured cache outcome and twelve-position review

**Retain the bounded cache for subsequent phases.** Correctness and the repeated
same-runner comparison passed; general acceptance across workloads remains Phase F.
The candidate is still slower end-to-end than JRaft.

[Complete measurements](phase-b-data.en.md) · [Chinese engineering review](phase-b.zh-CN.md) ·
[Raw evidence and reproduction](../../evidence/2026-10-31-normal-write-optimization/phase-b-41176102542/README.md).

Actions 41176102542 compared original d301fd7, candidate 5e10100 and JRaft, all
using the same candidate harness. Three B/C/J/J/C/B rounds ran on one 2-vCPU
EPYC 9V45 host, Java 21, ext4, three replicas in one JVM, 64 inflight and native
durability. Each sample used a separate 5s warmup fleet and a fresh 10s measured
fleet. Different hardware makes numeric gains against Phase A or the original
historical report NOT_COMPARABLE.

Mean fell from **70.974 to 64.160 ms (9.60%)**; pooled P99 fell from **146.181 to
126.715 ms (13.32%)**. JRaft measured 50.863 ms mean and 122.317 ms P99.
All six candidate means (59.460–67.664 ms) were below all six original means
(68.078–75.223 ms), with candidate/original CV 4.49%/4.54%. Per-sample P99 values
overlap; improvement is not universal. Mean sample TPS rose 896.400 -> 982.650
(JRaft 1,244.706). In a fixed-inflight closed loop, throughput and latency changes
are related, not independent proof of an equal-arrival-rate benefit.

![Twelve positions](phase-b-stages.en.svg)

![Measured mean waterfall](phase-b-waterfall.en.svg)

The waterfall decomposes **one cache experiment** using disjoint positions
1, 9, 12, 3, 4, 5. It does not claim six independently tested optimizations.

| Position | What improved or regressed | Mechanism and next validation |
|---|---|---|
| 1 Admission | Mean +0.803 ms; P99 7.460 -> 31.488 ms | Includes encode, offer, owner residence and acceptance. Measure storage-busy/owner intervals at equal arrival rate; do not blame one park or start spinning. |
| 2 Accepted to Apply | 68.820 -> 60.845 ms; still above JRaft 49.349 | Stage 12 saves 12.469 ms while stage 9 adds 4.494 ms. This parent interval is not network service time. |
| 3 Business compute | Mean 0.007 -> 0.011 ms; P99 also worse | Same business algorithm, small absolute mean. Fixed-history validation is required before interpreting small differences. |
| 4 State installation | Mean 0.416 -> 0.770 ms; JRaft 0.739 | Immutable receipts/outbox copying grows with history. More completed work changes state size; preserve receipts and control request count/history. |
| 5 Completion observation | About 0.310 ms, effectively unchanged | HyperRaft polls the receipt; JRaft completes via native FSM closure. This adapter difference is not a consensus advantage. |
| 6 Storage queue | 0.158 -> 0.133 ms | Small observed reduction, not an independently proven gain. Associate it with real queue depth/residence. |
| 7 Leader persistence | 1.560 -> 1.914 ms, worse; JRaft 0.586 | Force/publication ordering is unchanged. Measure batches, force count, write/force and rotation before channel-lifecycle changes. |
| 8 Send to ACK | 7.456 -> 8.883 ms; P99 22.360 -> 40.191 | Includes follower persistence and owner ACK consumption, not pure wire RTT. Phase C must preserve this tail constraint. |
| 9 Accepted to commit dispatch | 24.728 -> 29.222 ms; JRaft 2.788 | Largest remaining relative gap. Pre-send mean grows 17.258 -> 20.320 ms; dispatch after local durability plus ACK is only 0.020 ms. Split actual gates before changing peer windows. |
| 10 Commit queue | 0.185 -> 0.150 ms | Nested inside stage 12; JRaft N/A is not zero. Do not add fixed waits to chase this small value. |
| 11 Commit persistence | 1.382 -> 1.464 ms; no improvement | Benefit comes from decoupling committed reads from its long monitor, not removing durable metadata. Keep recovery/force boundaries. |
| 12 Commit dispatch to Apply | 44.092 -> 31.623 ms; P99 107.041 -> 95.516 | Read overlap falls 23.404 -> 0.067 ms. Execution overlap rises 17.967 -> 27.687 ms. Residual waiting mostly covers prior serial business work. |

The storage-local `RecentLogEntries` owns at most 256 immutable entry references
and 1MiB payload per replica, with FIFO eviction and explicit invalidation.
Only retained committed entries can use the short-memory-lock path after stable
metadata identity/health checks. Misses and metadata changes retain synchronized
storage fallback. Append, commit, snapshot, truncation, poisoning and recovery
retain their durability and success semantics. No new threads, API, wire or disk
format were introduced. Structural JVM overhead is bounded by entry count but is
additional to the payload budget.

Leader Apply segment reads fell from 54,990 / 54,990 logical reads to 0 / 60,285.
Cold/hit/eviction fixtures validate this inferred 100% hit rate for this scenario.
It is not a universal cache-hit claim. Single-read wall mean fell 0.571731 ->
0.002152 ms; >=1ms FileLogStorage monitor wait totals fell 19,892.004 -> 18.012 ms.
Candidate cache-monitor events still total 17.419 ms. Unobserved sub-threshold
waits are not zero; segment-call bytes are not physical device IOPS.

Existing Apply task coalescing remains: 1,021 original tasks and 1,241 candidate
tasks. No batch-prefetch change was added without evidence in this all-hit case.
Candidate stage 12 covers 0.067 ms read, 27.687 ms execution and 3.869 ms uncovered
intervals. Prior business work (27.352 ms) is a subset of execution. These are
wall-window intersections, not a mutually exclusive CPU/off-CPU profile.

All 190 requests above 500 ms (123 original, 67 candidate) occur within the last
64 requests of their sample; JRaft has none. This is a location correlation, not
a proven end-of-run cause. All remain in the primary quantiles. Original sample
1-6 includes a 669.970 ms Leader storage-monitor wait; candidate sample 2-5 still
has a 250.312 ms metadata-force span and a 228.143 ms data-force span. Its slowest
request spends 884.173 ms in stage 9. The cache removes one amplification path,
not the need to persist and replicate. P99.9 remains 848.138 ms versus JRaft
151.670 ms. Maximum GC pauses differ, but GC totals alone do not identify the
cause of 800–900 ms tails. Device service and host scheduling remain unseparated.

The clean candidate build passed: 723 standard tests, zero failures, two opt-in
skips, plus three explicitly executed diagnostic tests; 198 integration, 132
runtime and 59 storage tests passed. All 153 gates passed, MISSING_TEST 0.
Remote pre-timing fixtures passed 2 baseline + 3 candidate tests and 59 candidate
storage tests. The offline Python suite passed 64 tests. Complete ZIP hashes,
raw manifests, traces and provenance were independently revalidated locally.

The retained decision is supported by bounded ownership, deterministic blocked
force/fault tests, full regression, actual retrieval/monitor reduction and three
rounds of mean improvement. Admission/ACK regressions remain acceptance concerns.
C–F must still test fixed arrivals, equal histories, payload/working-set pressure,
cold caches and multiple Groups before claiming durable general improvement.
