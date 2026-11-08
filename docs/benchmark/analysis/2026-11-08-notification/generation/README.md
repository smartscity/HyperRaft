# Reproduce this report

The artifact identity, size, digest, workflow status and verification counts are
recorded in [verification.md](../verification.md). Retain its original ZIP when
longer storage than GitHub's 90-day artifact retention is needed. The repository
keeps the reduced measurements and compact provenance; raw JFR and event files
remain in the artifact. Never combine incomplete runs or substitute samples.

From the repository root, with the artifact extracted in `/path/to/artifact`:

```bash
python3 -B scripts/benchmark/normal_notification.py validate --output /path/to/artifact/measurement --report /tmp/notification-validated
cmp /tmp/notification-validated/notification-summary.json /path/to/artifact/analysis/notification-summary.json
python3 -B docs/benchmark/analysis/2026-11-08-notification/generation/figures.py docs/benchmark/analysis/2026-11-08-notification
python3 -B docs/benchmark/analysis/2026-11-08-notification/generation/report.py docs/benchmark/analysis/2026-11-08-notification
python3 -B docs/benchmark/analysis/2026-11-08-notification/generation/findings.py docs/benchmark/analysis/2026-11-08-notification
```

The generators reuse the immutable atomic-report layouts through temporary
copies. Current notice methods, six delivery intervals and hidden JVM class
names receive explicit labels; the timeline includes late follower branches.
Historical files are never modified. Tables, overall revision bars and the
delivery Mermaid diagram use three-trial means. Resource timelines and detailed
leaf diagrams show trial 1, with their populations stated beside them.

`render.cjs` requires Node, Mermaid 11.17.2, Playwright/Chrome and Sharp installed
outside the repository. Set `REPORT_NODE_MODULES` and `REPORT_SHARP` to those
installations. Run once for each revision and for the report root:

```bash
node docs/benchmark/analysis/2026-11-08-notification/generation/render.cjs docs/benchmark/analysis/2026-11-08-notification/P-polling /tmp/notification-render-P
node docs/benchmark/analysis/2026-11-08-notification/generation/render.cjs docs/benchmark/analysis/2026-11-08-notification/N-notification /tmp/notification-render-N
node docs/benchmark/analysis/2026-11-08-notification/generation/render.cjs docs/benchmark/analysis/2026-11-08-notification /tmp/notification-render-root
```

Combine the three returned `render-results.json` objects into the report's array
of render receipts. There are 30 + 30 + 4 = 64 SVGs. Mermaid uses native SVG text,
not HTML labels. The renderer serializes the actual SVG DOM, rejects
`foreignObject` and checks direct-chart text bounds. Inspect the generated PNGs
as well; XML parsing alone does not establish visual readability.

```bash
python3 -B docs/benchmark/analysis/2026-11-08-notification/generation/verify.py docs/benchmark/analysis/2026-11-08-notification
```

The validator checks all 24 samples, complete child/self-time sums, both sets of
twelve positions, local links, English text, SVG portability and render receipts.
The prose distinguishes measured changes, source-confirmed dependencies and
UNKNOWN attribution. First-write samples do not establish sustained throughput,
P99, dedicated-machine capacity or a production RPC network latency claim.
