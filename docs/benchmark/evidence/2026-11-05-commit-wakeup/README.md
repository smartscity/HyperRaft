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
