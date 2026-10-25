# Optional baseline diagnostics

The supported user-run comparison is in
[WRITE-PATH-RUNBOOK.md](../../../hyperraft-benchmark/WRITE-PATH-RUNBOOK.md).
This directory contains isolated attribution tools developed against original
commit `b49ff261c2872b31a2fcc60cdb34f810a4c6676f`. They are not loaded by production
servers or by normal benchmark commands.

- `build_agent.py`: compile a bounded ByteBuddy 1.18.3 tracing agent with JDK 21.
  Pass `--jdk`, `--byte-buddy` (the jar) and `--output` (an isolated directory).
  Keep `agent.jar` and `trace-helper.jar` together, plus the referenced dependency.
- `run_matrix.py`: serial baseline/trace diagnostic cases. Pass `--binary`, `--jdk`,
  `--agent`, `--source-commit`, `--output` and `--suite baseline|trace`.
  The explicit commit identifies the supplied binary, not the current checkout.
  Keep its library hashes/build provenance alongside it. Existing outputs are
  rejected, failed cases remain on disk, and any process failure returns nonzero.
- `analyze_trace.py` reconstructs request-correlated spans; `collect_results.py`
  aggregates persisted invocations including invalid samples. Use `--help` for
  their input/output arguments. Trace instrumentation perturbs timing: retain
  matched uninstrumented controls and do not sum overlapping stage durations.
- `build_overlay.py` compiles only the asynchronous JRaft adapter against original
  binaries; its optional multi-Group harness creates separate native RPC services
  per Group, so that topology is not interchangeable with HyperRaft multi-Group.
- `build_factor_overlay.py` generates an isolated original-baseline worker-count
  or timeout variant. These are experimental attribution tools, not shipped runtime
  changes. Increasing a replication deadline is not the production ACK fix.
- `StorageProbe.java` is a bounded durable storage-only probe; `locks.jfc` is an
  optional JFR configuration. Neither is run by `build`.

Earlier v2 traces were captured before the user took over timed execution. The
latest v3 agent was compiled, but no final v3 timed trace, worker-count/timeout
factor measurement or final-code performance report was run at this handoff.
Method bindings are version-specific; missing coverage must not be interpreted as
zero latency. Native macOS force inspection is not machine power-loss evidence.
