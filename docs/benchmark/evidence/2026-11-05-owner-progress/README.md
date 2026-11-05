# Owner-progress validation evidence

The November 5 follow-up preserves the November 4 reports. Local clean build:
PASS, 30m34s, 762 standard JUnit tests / zero failures/errors / four skips,
including 198 integration and 146 Runtime tests. Six explicit native probes pass.
All 153 gates pass; Python analysis has 85 passing tests, gate generator six.

- [JUnit counts](local/counts.json)
- [Gate mappings](local/gate-results.md)
- [Complete admission fixture](local/admission-fixture.json)
- [Pinned source axes](local/source-axis-check.json)
- [Clean-build log](local/clean-build.log.gz)
- [Analysis-test log](local/python-tests.log.gz)

The admission fixture is correctness evidence, not a local performance result.
One thread snapshot in `local/correctness-progress-threads.txt.gz` diagnoses only
the long-running correctness suite. It is not included in hosted measurement.

## Hosted completion

[Actions run 41953438472](https://github.com/smartscity/HyperRaft/actions/runs/41953438472):
PASS, measured SHA `2f685ce4f9be82ec5aa80a54524c8143950a923f`.
Remote clean build: 17m04s, the same 762 standard JUnit / six separate probe tests,
zero failures/errors, four standard skips. All 153 gates and 85 analysis tests
pass. All seven runtime roots pass their 128-request common-harness fixtures.
The unmodified gate snapshot was captured before timing and says Benchmark
NOT RUN; final execution status comes from the completed receipt and job steps.

Benchmark execution: PASS, 90/90 cases, no automatic retry. The measured matrix
step took 24m54s including final reduction. Raw manifest, source/binary stability,
request coverage, accounting and interference validation pass again locally.
The 80,233,448-byte ZIP SHA-256 equals GitHub's digest:
`b0c862369ba1b00981a7d62d7b82b78d923657d896a8d22b3bd4aef773b64d2a`.

- [Original run state](remote/run.json), [job/step state](remote/jobs.json),
  [artifact metadata](remote/artifacts.json), [job log](remote/job.log.gz)
- [Execution receipt](remote/receipt.json), [raw manifest](remote/manifest.json),
  [source-control substitutions](remote/control-sources.json)
- [Remote gate report](remote/gate-results.md), [verification](remote/verification.json)
- [Preserved November 4 hashes](remote/preserved-report-sha256.json)
- [Final Chinese report](../../analysis/2026-11-05-owner-progress/final-report.zh-CN.md)
  and [English report](../../analysis/2026-11-05-owner-progress/final-report.en.md)

All five generated files reproduce byte-for-byte before adding editorial
interpretation, correcting side-by-side Mermaid layout and clarifying stage-12
resource labels. Original files and complete raw traces remain in the Actions
artifact and the ignored local directory
`benchmark-results/owner-progress-41953438472/raw/`. The hosted artifact retention
is 90 days; the local verified ZIP is retained. Final report hashes and rendering
versions are recorded in verification.json / render-validation.json.

Reproduce the original generated report using the measured commit's scripts:

```sh
python3 -B scripts/benchmark/normal_owner_progress.py validate --output benchmark-results/owner-progress-41953438472/raw/measurement
python3 -B scripts/benchmark/normal_owner_report.py --input benchmark-results/owner-progress-41953438472/raw/measurement --output /tmp/owner-progress-reproduced
```

Performance acceptance: NOT_MET for a universal combined-candidate improvement.
Empty-history probe-free latency regresses; history mean improves but P99.9
regresses. Stage 9 diagnostic mean improves, stage 1 does not. No formal capacity
claim, no automatic extra measurement, and no merge/tag/release/deployment.
