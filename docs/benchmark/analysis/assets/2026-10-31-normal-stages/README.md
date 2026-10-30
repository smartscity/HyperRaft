# Resource-oriented ordinary-write figure

`resource-flow.svg` is generated directly from the retained pooled distributions
for run 41092901383. Its red banner preserves the rejected-comparison status.
`resource-flow.png` is a visually checked rendering with square padding; the
original SVG retains its 1800 × 1900 view box.

From the repository root:

```sh
python3 scripts/benchmark/normal_stage_resources.py \
  --summary docs/benchmark/evidence/2026-10-31-normal-stages/remote/summary.json \
  --output docs/benchmark/analysis/assets/2026-10-31-normal-stages/resource-flow.svg \
  --rejected
```

Colors describe resource involvement, not exclusive resource service time.
The branch layout is schematic, and P99 labels are measured percentiles rather
than invented time-series spikes. Dashed purple rails indicate possible JVM/OS
influence across stages; per-request causal attribution remains unmeasured.
The numerical row chart and original Actions artifacts are preserved separately.

Validation: 50 offline report/policy tests PASS; SVG XML, workflow YAML, local
document links and whitespace PASS. The actual figure was rendered and visually
checked. This presentation update does not run a new timed benchmark or Java build.
