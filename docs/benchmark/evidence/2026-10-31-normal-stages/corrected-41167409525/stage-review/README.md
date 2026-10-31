# Stage-by-stage review evidence

This offline review complements the original report and the narrower attribution
appendix. It evaluates all 12 positions individually, including mean, median,
tail, measurement boundaries, candidate improvements and acceptance criteria.

- `assessments.json`: bilingual editorial assessments, proposals and criteria.
- `batch-observations.json`: actual Leader append batch sizes from retained traces.
- `batches.py`: deterministic trace reader; checks unique, complete log coverage.
- `validation.json`: all stage values match the original summary; bilingual number
  parity, 12-position coverage, links and original-report preservation passed.

From repository root, using the previously extracted and validated raw artifact:

```sh
python3 docs/benchmark/evidence/2026-10-31-normal-stages/corrected-41167409525/stage-review/batches.py \
  /tmp/hyperraft-corrected-41167409525/raw/normal-stages /tmp/batch-observations.json
```

Batch size is observed, not the configured limit. Native batch policies differ;
the counts are not proof of an equivalent-policy throughput advantage. Per-batch
mean entries weights batches, unlike request-weighted method latency in the report.

No production code, measurement schema or original benchmark data changed. No
new timed run, Java build or runtime tests were executed. Recommendations remain
unimplemented; their effect needs future controlled validation. Architecture and
pattern review: offline analysis only, with existing runtime ownership unchanged.
