# COMMIT_ONLY follow-up evidence

Local clean build PASS, 31m23s: 763 standard JUnit tests, zero failures/errors,
four skips; 198 integration tests included. Six separate native probes and 87
Python analysis tests pass. All 153 gates pass; both engines correlate 128/128
requests. The storage notification test verifies a parked owner wakes and still
owns the continuation.

- [Test counts](local/counts.json)
- [Gate results](local/gate-results.md)
- [Preserved old report hashes](local/preserved-report-sha256.json)
- [Build log](local/commit-wakeup-full.log.gz)
- [Analysis tests](local/commit-wakeup-python.log.gz)

Thread snapshots in local/ are correctness diagnostics, not timed evidence.
A report-format smoke used explicitly renamed old fixtures only and is not a new
performance result. No old report was overwritten.

Hosted Benchmark NOT_RUN pending the bounded 63-case request. No merge, release
or deployment is included.

Run 42038325457 was cancelled in correctness before timing. A deterministic new
regression reproduces local receipts left pending when the earlier commit check
encounters rejected I/O submission. See rejection-regression-before.xml. The
implementation now rejects all those receipts before failing the owner. The full
local build above predates this correction; final remote full verification remains
required, so it must not be used as final corrected-source acceptance.

Corrected Runtime suite: 148 tests PASS, zero failures/errors/skips, 2m09s.
Final corrected-source full build and Benchmark remain pending remote validation.
