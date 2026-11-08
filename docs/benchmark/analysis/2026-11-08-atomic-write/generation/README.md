# Reproduce the report

These scripts only analyze/render the immutable run 42459935949. They do not run
new measurements. Run from the repository root with Python 3:

```bash
python3 -B scripts/benchmark/normal_single_write.py validate \
  --output <extracted-artifact>/measurement --report <independent-summary-directory>
python3 -B docs/benchmark/analysis/2026-11-08-atomic-write/generation/details.py \
  <extracted-artifact>/measurement docs/benchmark/analysis/2026-11-08-atomic-write
python3 -B docs/benchmark/analysis/2026-11-08-atomic-write/generation/figures.py \
  docs/benchmark/analysis/2026-11-08-atomic-write
python3 -B docs/benchmark/analysis/2026-11-08-atomic-write/generation/report.py \
  docs/benchmark/analysis/2026-11-08-atomic-write
node docs/benchmark/analysis/2026-11-08-atomic-write/generation/render.cjs \
  docs/benchmark/analysis/2026-11-08-atomic-write <png-output-directory>
```

Compare the independent summary with the retained `single-summary.json` before
rendering. `figures.py` also creates every leaf chart/index through `leaves.py`.
`report.py` binds its explanatory prose to the verified run and must not be reused
by merely relabeling another measurement. `render.cjs` requires Mermaid,
Playwright/Chrome and Sharp. Set `REPORT_NODE_MODULES` to the installed package
directory and `REPORT_SHARP` if Sharp has a separate path. Verified Mermaid:
11.17.2. No dependency installation or browser download is implicit.

The complete call TSV retains all invocations, including nested calls and parallel
replicas. Never sum that table to obtain request latency. Each leaf chart projects
one parent interval onto the named thread; its exclusive method labels partition
wall-clock time, not necessarily exclusive critical-path responsibility. JVM
overlays are independently measured overlaps and must not be added to the bars.

## Direct Java entry point

For a new probe-free single case after building the distribution (Java 21), use
fresh output/data directories. Replace `HYPERRAFT` with `JRAFT` for the other engine.
This performs a new measurement; it is not necessary to reproduce the report.

```bash
"$JAVA_HOME/bin/java" -Xms1g -Xmx1g \
  --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED \
  --add-opens=java.base/sun.nio.ch=ALL-UNNAMED \
  -Dbenchmark.alignJraft=true -Dbenchmark.replication.requests=1 \
  -Dbenchmark.append.entries=32 -Dhyperraft.benchmark.accountHistory=SHARED \
  -cp 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib/*' \
  io.hyperraft.benchmark.NormalSingleWriteCase HYPERRAFT \
  ./first-write-output ./first-write-data
```
