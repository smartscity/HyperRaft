# Reproduction

The report generators read `../delivery-summary.json`, independently reduced from
verified Actions evidence with `scripts/benchmark/normal_delivery_matrix.py validate`.
They never execute timed workloads or overwrite historical reports.

```sh
python3 -B scripts/benchmark/normal_delivery_matrix.py validate --output /path/to/measurement --report /tmp/reduced-delivery
cmp /tmp/reduced-delivery/delivery-summary.json docs/benchmark/analysis/2026-11-08-delivery-detail/delivery-summary.json
python3 -B docs/benchmark/analysis/2026-11-08-delivery-detail/generation/figures.py docs/benchmark/analysis/2026-11-08-delivery-detail
python3 -B docs/benchmark/analysis/2026-11-08-delivery-detail/generation/pauses.py docs/benchmark/analysis/2026-11-08-delivery-detail
python3 -B docs/benchmark/analysis/2026-11-08-delivery-detail/generation/detail.py docs/benchmark/analysis/2026-11-08-delivery-detail
python3 -B docs/benchmark/analysis/2026-11-08-delivery-detail/generation/findings.py docs/benchmark/analysis/2026-11-08-delivery-detail
python3 -B docs/benchmark/analysis/2026-11-08-delivery-detail/generation/report.py docs/benchmark/analysis/2026-11-08-delivery-detail
```

`figures.py` reuses the immutable atomic report layout through temporary copies,
adds current method labels and emits one P/D/S directory. Trial 1 is consistently
illustrated; stage tables and focused operation comparisons use all three trials.
Run the existing notification report's `generation/render.cjs` on each generated
directory and the root, with Mermaid 11.17.2, Playwright/Chrome and Sharp installed
outside the repository. It renders real SVG DOM, checks direct SVG text bounds,
and creates PNGs for visual inspection. Existing reports are read, never modified.

`focused-segments.tsv` contains raw integer request-relative nanoseconds, thread
identity, parent region and view. Method and operation views each close exactly;
they are alternative decompositions of the same time, not additional costs.
Complete calls and JVM overlays are explicitly inclusive/non-additive.

`render-all.py REPORT OUTPUT_PNG_DIR` invokes the renderer for all four directories;
set `REPORT_NODE`, `REPORT_NODE_MODULES` and `REPORT_SHARP` to the local dependencies.
`check.py REPORT` verifies containment arithmetic, local links and SVG XML; save
its JSON output as `report-checks.json`. `verification.py REPORT EVIDENCE_DIR`
rebuilds verification.md from pinned gate, artifact and render receipts. During
first generation create a placeholder verification.md before checking links,
then generate the actual record and rerun checks. Never publish the placeholder.

`pauses.py` reads global GC events independently of request thread IDs. Pause
intersections overlay, rather than alter, exclusive partitions. The exact raw
callback event is preserved in `callback-pause-evidence.json`; its JFR event
wrapper duration differs slightly from its instrumented start/end span. The
reported complete-call wall time uses the latter consistently.
