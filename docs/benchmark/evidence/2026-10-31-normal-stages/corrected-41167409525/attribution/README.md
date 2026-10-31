# Offline attribution evidence

This directory adds interpretation of retained Actions run 41167409525. It does
not change the original archives, measurements, summary or bilingual reports.
No new timed Benchmark or production implementation change was performed.

- `analysis.json`: per-case and request-weighted pooled interval results.
- `analyze.py`: offline reducer and deterministic integral/coverage assertions.
- `jraft-getEntry.javap.txt`: pinned binary evidence for the memory-first read path.

Extract `../raw.zip` outside the repository, then run the existing fail-closed
report validator before attribution. From the repository root:

```sh
python3 scripts/benchmark/normal_stages.py report --output /tmp/extracted/normal-stages
python3 docs/benchmark/evidence/2026-10-31-normal-stages/corrected-41167409525/attribution/analyze.py \
  /tmp/extracted/normal-stages /tmp/attribution.json
```

The reducer uses existing node identities, log-index bindings and monotonic
timestamps in each JVM. It intersects each request's commit-dispatch-to-business
window with disjoint Leader APPLY_READ and APPLY_EXECUTE spans. The execute
overlap includes earlier entries and the current entry's wrapper before business
computation. Business overlap uses only COMPUTE-to-INSTALL-end intervals.
No wall-clock-to-monotonic conversion or cross-host clock assumption is used.

Assertions check complete request identities, monotonic log bindings, disjoint
owner intervals, nonnegative uncovered durations, exact original Apply means and
pooled additive partitions. Deterministic examples cover clipping, gaps, empty
input and overlap rejection. JRaft has no corresponding DiagnosticSpan probe:
those values remain null, not zero. Both engines have account business probes.

Monitor totals are a separate view: JFR JavaMonitorEnter events at least 1 ms,
on the Leader state thread, with FileLogStorage.entry at the top of the stack.
The totals are recording-wide thread durations, not per-request attribution.
The script does not map individual monitor events to holding write operations.
GC totals are also recording-wide, not an additive per-request component.

JRaft's local inspected binary SHA-256 matches `../binary-sha256.txt`:
`bb263a996f3ab831859c579242b6b19eb978d78aaa6d9093e094896e0af26d1b`.
Disassembly confirms `getEntryFromMemory` before the fallback `LogStorage.getEntry`.
Cache hit rate and cache-specific speedup are NOT_MEASURED.

Architecture review: the new reducer owns only offline interval data. Existing
trace/statistics and runtime owners are unchanged; no new protocol abstraction,
executor, API, persistent format, durability or success contract is introduced.
Pattern review: a local interval-integral value object fits the computation;
State/Strategy/Factory are unnecessary for this bounded analysis. Java build and
runtime tests are NOT_RUN. Validation is offline arithmetic, trace coverage,
source/binary correspondence, bilingual number parity and document links.
