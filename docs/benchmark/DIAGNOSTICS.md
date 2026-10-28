# Bounded request diagnostics

Use the existing **Benchmark quick** dispatch with `run_benchmark=true` and
`diagnostics=true`. PRs run correctness checks only. Quick uses 10 seconds warmup,
20 seconds measured time, 3 replicas in one JVM, one Group, 32 B, four submitters
and eight inflight requests. The measured and report jobs retain their 8 + 2
minute bounds. It is one diagnostic sample, not a capacity or release baseline.

Recording is opt-in through `-Dhyperraft.diagnostics=true`; optional observation
snapshots use `-Dbenchmark.observe=true`. The installed existing harness also
accepts these through `JAVA_OPTS`; no Python orchestrator is required to drive it:

```sh
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:installDist
JAVA_OPTS='-Dhyperraft.diagnostics=true -Dbenchmark.observe=true' \
  hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark quick
```

These commands describe a future authorized invocation, not an additional run
performed by this task. For existing evidence, analysis is offline and does not
start a workload:

```sh
python3 -B scripts/benchmark/diagnostics.py --inputs benchmark-results
```

The raw artifact retains `*.jfr`, `*.jfr.jsonl`, `*.jfr.metadata.json`, histograms,
workload/environment data, JAR/source hashes and process logs. Analysis emits
`diagnostic-analysis.json`, `diagnostic-analysis.md` and `diagnostic-path.svg`.
The report artifact includes the derived analysis and measured path. Raw upload
uses `if: always()` even if correlation fails. Runner termination can still prevent
upload; the raw JFR is dumped before export and also uses JFR dump-on-exit.

## Interpretation

- Correlation uses the real RPC request ID, Leader node/Group/log index, batch
  ranges, commit indices and State worker thread identity. It changes no payload.
- Client timing starts just inside the public execution adapter and ends before
  the benchmark completion callback; its elapsed time differs slightly from the
  original outer benchmark timer. Both values remain in their original artifacts.
- Serial rows only sum for the same request. Stage P99 values cannot be added to
  reconstruct end-to-end P99. Leader/Follower append and force operations overlap.
- State polls the durable commit index independently of the Dispatcher completion
  callback. The serial path uses Commit worker start to State read start; full
  Commit I/O and completion dispatch intervals are separate measured branches.
  No negative duration is clamped or missing interval estimated.
- `completionBoundaries` independently summarizes CLIENT_EXECUTE start to
  COMMIT_DURABLE, Leader APPLY_EXECUTE end and CLIENT_EXECUTE end, with mean and
  nearest-rank P50/P95/P99/P99.9/max. Only fully correlated requests contribute;
  zero available samples are UNKNOWN. COMMIT_DURABLE observes log.commit return,
  not the later Dispatcher COMMITTED callback or a client acknowledgement.
  These overlapping elapsed durations must not be added together and do not
  include intended-send waiting. [Retained offline reanalysis](analysis/2026-10-28-completion-boundaries/README.md)
  keeps the original raw archive and its source identity unchanged.
- Apply read includes monitor wait and file read. Append/commit spans include
  lock acquisition and durable file work. Physical `force` durations come from the
  existing Storage observer; CPU is UNKNOWN for these externally measured spans.
  Force start is reconstructed at the observer callback from its measured duration;
  callback delay limits exact placement. This is call wall time including possible
  scheduling delay, not exclusive physical-device service time.
- JFR JVM events use wall-clock timestamps calibrated to the same-JVM monotonic
  markers. Their overlap is supporting evidence, not proof of causality. Raw JFR
  retains stacks. The original 849.582162 ms event had no request trace and cannot
  be retrospectively assigned exact stage durations.
- Missing, duplicate or reordered required markers make analysis INCOMPLETE.
  The 256 MiB rolling recording and two-million-row export bounds do not imply
  coverage: successful-request accounting must independently match.
- Recording starts after the existing warmup. Instrumentation adds work, and its
  enabled code paths may still compile during measurement. No overhead correction
  or improvement claim is applied. `diagnosticRecording` participates in comparison
  compatibility, keeping instrumented and ordinary runs distinguishable.
- The retained 64-request Java test fixture is marked
  `FIXED_OPERATION_CORRECTNESS`. Its complete correlation proves the collector
  works; it is not `BENCHMARK_VERIFIED` or a timed baseline.

The recorder disables JFR's blanket environment-variable, system-property and
process-command inventories. The explicit benchmark environment report supplies
the required hardware/JDK/workload fields instead.

The generic report's legacy `storageForceLatency` / `queueWait` aggregate fields
remain UNKNOWN: the harness does not populate those fields. With diagnostics on,
the separate `diagnostic-analysis.json` and raw JFR contain actual per-stage,
per-node force and queue measurements. Do not erase or rewrite the original
artifact to make those distinct reporting schemas appear interchangeable.
