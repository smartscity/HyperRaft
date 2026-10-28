# Performance regression policy

Current before/after performance: **NOT_RUN**. No measured speedup or regression
is claimed for these report/validation changes; Raft production code is unchanged.

Retain the original immutable baseline and compare only the same environment,
load, semantic boundary and measurement version. Current report policy also
checks append batch entries, intentional batch wait and physical observation.
It also checks `diagnosticRecording`. The 1011.993 TPS uninstrumented Intel hosted
sample and 590.026 TPS instrumented AMD hosted diagnostic are NOT_COMPARABLE;
their difference is not a measured regression or a measurement of profiler cost.
Missing historical settings fail comparison/continuation closed. Source drift
invalidates persisted receipts while preserving raw files and checksums.

The existing report computes per-metric median/min/max. Candidate advisory
thresholds: P99 +15%, TPS -10%, allocation +20%, CPU +15%. They are diagnostic
warnings, not automatic release vetoes or confidence tests. Retain variation and
failure counts. A faster successful P99 with more errors is not an improvement.
An improvement at one inflight must disclose regressions at other load points.

Use existing `benchmark.py merge --baseline ... --baseline-commit FULL_SHA`
and `benchmark.py history --inputs ... --output ...`; source identity, equal
configuration and dedicated metadata remain required. Hosted Quick may yield
only a smoke hint. CI_VERIFIED never implies BENCHMARK_VERIFIED or
BASELINE_ESTABLISHED.
