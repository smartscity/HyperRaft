# Autonomous storage evidence

The implementation separates protocol admission from autonomous ordered storage
consumption, preserving protocol-owned receipts and durable commit/Apply rules.
The prior report remains in `../2026-11-07-pipelined-admission`.

Local and hosted clean builds and all applicable gates: PASS. Hosted comparison:
COMPLETE; stable performance adoption: NOT_MET. Timing was NOT RUN at the initial
implementation commit; the completed evidence below supersedes that status.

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

## Completed remote evidence

- [Run 42376878427](https://github.com/smartscity/HyperRaft/actions/runs/42376878427),
  attempt 1 SUCCESS, measured source `0f960e471bb3db60445af70c0f5672224a79c46d`.
- [Receipt](remote/receipt.json), [summary](remote/summary.json),
  [control sources](remote/control-sources.json), [raw manifest](remote/manifest.json).
- [Hosted gates](remote/gate-results.md), [JUnit counts](remote/test-counts.json),
  [run metadata](remote/run.json), [job steps](remote/jobs.json).
- [Original report reconstruction](remote/ci-report-reconstruction.json): 17/17
  files byte-identical using the measured report source and CI source context.
- [Final verification](remote/verification.json) records independent raw reduction,
  source correspondence, numerical checks, bilingual rendering and preserved reports.

All 72 samples / 245,760 measured requests passed; no failed child or automatic
timed retry. Complete artifact `13577436002` is 60,680,592 bytes and expires
2027-02-05T13:25:13Z. SHA-256:
`016fb69716b5af9486f264cdc4fdf9f4a579903aa520a5afb0e6911556de5596`.
The downloaded full archive is `/tmp/hyperraft-autonomous-42376878427.zip`; raw
measurements, compatibility traces and test XML remain in that archive and the
Actions artifact. Repository evidence retains their hashes and summaries.

Final localized reports: [中文](../../analysis/2026-11-07-autonomous-storage/final-report.zh-CN.md)
/ [English](../../analysis/2026-11-07-autonomous-storage/final-report.en.md).
The final report adds analysis of existing events; it does not represent another
timed run or a production-code change after measurement.
