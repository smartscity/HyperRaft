# Corrected normal-write diagnostic: bilingual report

- [逐步骤优劣与改进评审（中文）](stage-review.zh-CN.md) · [Stage-by-stage assessment (English)](stage-review.en.md)
- [中文报告](report.zh-CN.md) · [English report](report.en.md)
- [中文归因附录](attribution.zh-CN.md) · [English attribution appendix](attribution.en.md)
- [中文资源流程图](resource-flow.zh-CN.png) · [English resource flow](resource-flow.en.png)
- [中文阶段对照图](stage-comparison.zh-CN.png) · [English stage comparison](stage-comparison.en.png)
- [Validation](../../evidence/2026-10-31-normal-stages/corrected-41167409525/validation.json)
- [Preserved rejected report](../2026-10-31-normal-stages.md)

Actions [41167409525](https://github.com/smartscity/HyperRaft/actions/runs/41167409525)
measured source `d301fd779fdf8e6f6a351de2ec889f8811866240` once, in H/J/J/H order.
The new report corrects recording interference; it does not claim an optimized
write algorithm. Original downloaded artifacts retain their GitHub SHA-256 digests.
The local offline recomputation exactly matches the Actions summary.

The bilingual publisher and translation catalog were added after measurement.
They change presentation only. Both languages share the same numerical summary,
SVG geometry and three-decimal values. Four final SVGs were rendered and visually
inspected. PNG previews use a temporary square SVG viewport to avoid Quick Look
cropping; authoritative SVG coordinates and source Markdown remain unchanged.

Reproduce from the repository root, selecting a new output directory:

```sh
python3 scripts/benchmark/normal_stage_bilingual.py \
  --summary docs/benchmark/evidence/2026-10-31-normal-stages/corrected-41167409525/summary.json \
  --output /tmp/new-normal-stage-report \
  --run-id 41167409525 \
  --evidence-link ../../evidence/2026-10-31-normal-stages/corrected-41167409525/validation.json \
  --old-report-link ../2026-10-31-normal-stages.md
```

The relative evidence links assume installation alongside these reports. Existing
output directories are rejected to prevent accidental replacement of history.
`formalComparison=NOT_COMPARABLE`; this is a two-core hosted, instrumented,
same-JVM diagnostic, not a dedicated-hardware capacity baseline.
