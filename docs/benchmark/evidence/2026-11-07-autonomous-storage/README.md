# Autonomous storage evidence

The implementation separates protocol admission from autonomous ordered storage
consumption, preserving protocol-owned receipts and durable commit/Apply rules.
The prior report remains in `../2026-11-07-pipelined-admission`.

Local clean build and all applicable gates: PASS. Hosted timed Benchmark:
NOT RUN at implementation commit; dispatch and raw results are recorded separately.

- [Gate results](local/gate-results.md): 131 ACTIVE + 22 architecture PASS.
- [JUnit counts](local/counts.json): 779 standard tests, including 198 integration
  and 163 Runtime; zero failures/errors; four opt-in skips; six native probes PASS.
- [Skipped cases](local/skipped-tests.json) and [JUnit XML hashes](local/junit-source-sha256.json).
- [Production source hashes](local/production-source-sha256.json).
- [Preserved reports](local/preserved-report-sha256.json): 169 unchanged files.
- Compressed clean-build, 97-test Python and native fixture-analysis logs in `local/`.
- [Design, ownership and declared experiment](../../../engineering/Normal-Write-Autonomous-Storage-2026-11-07.md).

Local correctness and historical-data report-layout checks are not timed
performance acceptance. The hosted comparison must pass control compatibility,
complete all 72 samples and preserve every raw request before a performance
conclusion is accepted. No merge, tag, release or deployment is implied.
