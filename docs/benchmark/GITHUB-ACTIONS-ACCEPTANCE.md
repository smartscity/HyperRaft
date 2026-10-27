# GitHub Actions acceptance — 2026-10-27

Status before remote execution: **IMPLEMENTED; CI_VERIFIED = NOT_RUN;
BENCHMARK_VERIFIED = NOT_RUN; BASELINE_ESTABLISHED = NOT_RUN**.
This file will record actual run IDs, exact SHAs, dates, hardware, test totals,
measurement configuration, percentiles, artifacts and failures after execution.

| Workflow | Current run | Status |
|---|---|---|
| Benchmark quick / PR verify | pending test-branch push and PR | NOT_RUN |
| Build and publication checks | pending PR | NOT_RUN |
| Benchmark quick / authorized timed dispatch | pending | NOT_RUN |
| Benchmark nightly | dedicated environment not supplied | NOT_RUN |
| Benchmark release | dedicated environment not supplied | NOT_RUN |

Nightly/Release already require `BENCHMARK_LAB_ENABLED=true`, runner labels
`self-hosted, linux, x64, hyperraft-benchmark`, `BENCHMARK_HARDWARE_ID`,
`BENCHMARK_ENVIRONMENT_ID`, `BENCHMARK_STORAGE_ID` and `BENCHMARK_DATA_ROOT`.
Remote settings/runner availability are not yet verified. No queueing of long
lab runs is authorized. Baseline comparison additionally needs a pinned baseline
run/artifact attempt and full commit/tag. Their presence is not execution proof.

Quick keeps raw artifacts with `if: always()`, including failed attempts;
verification XML/gates and raw/report artifacts have 30/90-day retention.
Job timeout or runner loss can prevent even the final upload, so preservation
is verified from actual artifacts, never inferred solely from YAML.
