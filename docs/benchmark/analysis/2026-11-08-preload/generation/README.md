# Reproduce this immutable report

Download artifact 13612971683 from Actions run 42468333347 and verify its size
117760711 and SHA-256
`88cbc5d9aac398bb063082e6b13dba69c87e73a3007e1dfefb912a03e711f73d`.
The repository retains compact provenance; the artifact retains raw JFR/JSONL.
GitHub artifact retention is 90 days. The locally downloaded original ZIP is
`/tmp/hyperraft-preload-42468333347.zip`; keep a durable copy if longer retention
is needed. Do not combine it with the incomplete prior run.

From the repository root, with the extracted artifact in `/path/to/artifact`:

```bash
python3 -B scripts/benchmark/normal_preload.py validate --output /path/to/artifact/measurement --report /tmp/preload-validated
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/figures.py docs/benchmark/analysis/2026-11-08-preload
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/startup_evidence.py docs/benchmark/analysis/2026-11-08-preload /path/to/artifact/measurement
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/report.py docs/benchmark/analysis/2026-11-08-preload
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/findings.py docs/benchmark/analysis/2026-11-08-preload
```

Compare the locally reduced `preload-summary.json` with the hosted one before
publishing. The figures reuse immutable measured layouts in the preceding atomic
report through a temporary source copy; the only label adaptation preserves the
owning class name of hidden JVM lambda types instead of displaying an address.

`render.cjs` requires Node, Mermaid 11.17.2, Playwright/Chrome and Sharp installed
outside the repository. Set `REPORT_NODE_MODULES` and `REPORT_SHARP` to those
installations. Run it once each for `A-cold`, `S-default`, `B-preload` and the report
root, supplying a separate PNG output directory. Combine the four returned
`render-results.json` objects into the report's array of render receipts. There
are 30 + 30 + 30 + 4 = 94 SVGs. The renderer disables HTML labels, rejects
`foreignObject`, preserves text spacing and checks text bounds for native charts.

```bash
node docs/benchmark/analysis/2026-11-08-preload/generation/render.cjs docs/benchmark/analysis/2026-11-08-preload/B-preload /tmp/preload-render-B
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/verify.py docs/benchmark/analysis/2026-11-08-preload
```

The validation command checks all eighteen measured hierarchies, bilingual
twelve-position coverage, local links, English text, render receipts and startup
class-load placement. Inspect the resulting PNGs as well; parsing SVG alone did
not reveal the HTML-label loss caught during this delivery's visual review.
