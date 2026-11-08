# First business write / 只写一条

- [中文报告与全部图](final-report.zh-CN.md)
- [English report and figures](final-report.en.md)
- [十二项原始纳秒统计 / exact per-request data](single-summary.json)
- [存储交接、提交同步与线程 CPU / extra details](extra-details.json)
- [源码与计时边界 / source boundaries](source-comparison.md)
- [验证 / verification](verification.json)
- [完整与失败运行的证据 / both run receipts](../../evidence/2026-11-08-single-write/README.md)

Each measured sample starts a fresh JVM/three-replica fleet with empty business
history and issues exactly one request. Three independent trials per engine and
profile are retained; no percentile/capacity claim and no pooling with older runs.
The complete run is 42456870113; the failed initial qualification is 42456413770.
No production optimization was implemented for this experiment.

Figures include shared-scale resource bars, parallel storage timelines, and
side-by-side Mermaid source/rendered SVG for the main flow and positions 1/8/9/12.
Source `.mmd` files remain beside their exports. PNG previews were inspected;
[render results](render-results.json) record all 14 successful renders.

Report-generation scripts preserve the measured JSON unchanged. From repository root:

```sh
REPORT=docs/benchmark/analysis/2026-11-08-single-write
python3 -B scripts/benchmark/normal_single_write.py validate --output /tmp/extracted/measurement --report /tmp/single-analysis
python3 "$REPORT/generation/details.py" /tmp/extracted/measurement "$REPORT"
python3 "$REPORT/generation/figures.py" "$REPORT"
python3 "$REPORT/generation/detail-figures.py" "$REPORT"
python3 "$REPORT/generation/report.py" "$REPORT"
```

Mermaid rendering uses 11.17.2. The report text deliberately names its measured
run and trial-1 facts; it is not a generic template for silently relabeling future
measurements. New reports must re-evaluate causes and maintain the repository
Performance Report Contract.
