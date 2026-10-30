# Retained stage experiment — comparison rejected

Run: [41092901383](https://github.com/smartscity/HyperRaft/actions/runs/41092901383).
Source: `ca19cd63c0e2c16910346c9262c17f23836c8ec1`.

The Actions jobs passed, and every successful request has complete stage events.
Post-download review found substantial JRaft signal-handler diagnostic output
during measurement. **The numbers are not accepted for a clean performance
comparison.** Use [the reviewed analysis](../../../analysis/2026-10-31-normal-stages.md)
and [validation.json](validation.json), not the original CI success label alone.

- `raw.zip`: exact Actions raw artifact; SHA-256
  `91ed2e5f3ab4751701bdf9eb069b51952ab89ff6395702378129ba1187e5704d`.
  Includes JFR, exported events, per-request timings, fixed-operation fixtures,
  native dumps, source cleanliness and binary/hardware evidence.
- `report-original.zip`: exact Actions report artifact; SHA-256
  `e2e132369365bc115ac231ed7be203012b6a2cf1d1808eff4508f5707ae41a79`.
- `report.md`, `summary.json`, `stage-comparison.svg`: unchanged extracted report;
  independently regenerated from raw events with the measured source's analyzer
  before tightening the interference guard. `COMPLETE` describes correlation.
- `stage-comparison-reviewed.svg` and `.png`: the same plotted values with a
  visible rejection notice. The unmarked PNG is only a rendering of the original.
- `recording-observations.json`: observed GC/signal-write counts; not causal
  latency attribution and not additive wall-clock time.
- `corrected-gate-rejection.json`: the corrected stage-only gate rejects all four
  original profile-based recordings. No original artifacts were rewritten.
- `actions.json`, `actions-logs.zip`, `receipt.json`, `manifest.json` and
  `preflight.json`: remote provenance and execution evidence.

In a checkout of the measured source, reproduce the original correlation without
running another benchmark:

```sh
python3 -m zipfile -e raw.zip /tmp/normal-stages-reproduction
python3 scripts/benchmark/normal_stages.py report \
  --output /tmp/normal-stages-reproduction/normal-stages
```

The corrected analyzer intentionally rejects these recordings. A replacement
timed matrix must use stage-only recording version 2 and pass the interference
checks before a new comparison is accepted.
