# Autonomous storage versus BASE, WIDE and JRaft

- [中文逐步骤报告](final-report.zh-CN.md) / [English step-by-step report](final-report.en.md)
- [中文核心位置图](overview.zh-CN.svg) / [English core-position chart](overview.en.svg)
- [Statistics](review-data.json), [source comparison](source-comparison.md),
  [verification](verification.json), [complete evidence index](../../evidence/2026-11-07-autonomous-storage/README.md)
- [Preserved previous report](../2026-11-07-pipelined-admission/final-report.en.md)

The architecture change is implemented and correctness gates pass. The 72-case
comparison completed, but stable performance adoption is NOT_MET. Do not infer
an E2E win from the lower position-6 mean or from successful CI.

The final source differs from the measured report generator only in offline
analysis/presentation: actual JRaft batch counts, bounded queue occupancy,
admission/commit partitions and readable bilingual explanations. Measured
production Java/build inputs and raw request boundaries match. All 17 original
CI report artifacts were separately reconstructed without those enrichments.
