# COMMIT_ONLY follow-up: final evidence

[Actions 42042523520, attempt 2](https://github.com/smartscity/HyperRaft/actions/runs/42042523520)
completed successfully on source `7a8dd64bf4d99691ca7233a4434320172c76f513`.
Correctness, all 63 timed samples and report validation **PASS**. Broad window-1
performance acceptance **NOT_MET**; do not interpret successful execution as a
recommendation to replace COMMIT_ONLY or change the default window.

- [Chinese step-by-step report](../../analysis/2026-11-05-commit-wakeup/final-report.zh-CN.md)
- [English step-by-step report](../../analysis/2026-11-05-commit-wakeup/final-report.en.md)
- [Raw measurement summary](remote/summary.json), [receipt and exact commands](remote/receipt.json), [manifest](remote/manifest.json)
- [Actual append batches](remote/append-batch-summary.json), [test counts](remote/test-counts.json), [gate results](remote/gate-results.md)
- [Artifact metadata](remote/artifact-metadata.json), [Actions log](remote/actions-job.log.gz), [verification receipt](remote/verification.json)

## Final verification

- Java 21 remote clean build: **16m38s**, 764 standard JUnit tests, zero
  failures/errors, four skips; includes 198 integration and 148 Runtime tests.
  Six additional native probe tests pass. All 87 Python analysis tests and
  153 gates pass (131 ACTIVE_GATE, 22 ARCHITECTURE_GATE, MISSING_TEST=0).
- Four HyperRaft source controls/candidate and one aligned JRaft fixture each
  correlate 128 requests before timing. These fixtures are not a full test suite
  for every derived control. [Control source provenance](remote/control-sources.json).
- **63/63 samples**, 42 probe-free and 21 diagnostic, three balanced rounds;
  **215,040 measured requests**. Common non-Runtime JARs, sources, raw checksums,
  complete timelines, actual JRaft options and native-log interference gates pass.
- Artifact **13425469668**, `normal-write-commit-wakeup-2`, **50,998,387 bytes**.
  SHA-256 `9716d54fe1270518ffa367f290f14c97496cb2e6f030c677114f6d360cfdf218`
  matches GitHub. ZIP CRC and safe extraction paths pass. A reset during local
  transfer was recovered with byte ranges; the final assembled archive was
  validated as a whole. No measurement was repeated for this download.
- Local rendering revalidates the raw data; all **five generated files reproduce
  byte for byte**. [Generated hashes](remote/generated-report-sha256.json).
  The final edition adds attribution, a focused linear bar chart, per-position
  judgments, window-2 rows and clarified position-12 resource labels. These edits
  are separate from the retained original generated edition in the artifact.
- Both Mermaid diagrams and all four static SVG charts were rendered and
  visually checked. English artifacts contain no Han text. [Render receipt](remote/render-validation.json).
- All **13 previous report/diagram/data files remain hash-identical**.
  [Preservation hashes](local/preserved-report-sha256.json).

The gate report was generated before timing and correctly retains its historical
`Benchmark: NOT RUN; correctness prerequisite` marker. The final Benchmark
execution status is PASS as established by the receipt and validation above.
Tests are evidence for their covered assertions, not a proof of all protocol behavior.

## Reproduce the analysis without rerunning timing

Run from the repository using the retained source/scripts and an extracted artifact:

```sh
gh api repos/smartscity/HyperRaft/actions/artifacts/13425469668/zip > commit-wakeup.zip
shasum -a 256 commit-wakeup.zip
unzip commit-wakeup.zip -d commit-wakeup-raw
python3 -B scripts/benchmark/normal_commit_report.py \
  --input commit-wakeup-raw/measurement --output commit-wakeup-reproduced
```

The renderer validates the complete raw experiment before writing its five
original files. The final editorial analysis is also recorded in
`attribution-review.json` beside the bilingual reports. Exact JVM commands for
all cases are in `remote/receipt.json`; the configured factorial experiment is
`scripts/benchmark/normal_commit_wakeup.py`. This record does not authorize an
additional timed run.

Full raw data are also retained locally under the ignored directory
`benchmark-results/commit-wakeup-42042523520/raw/`; the ZIP is in its parent.
The Actions artifact expires on 2027-02-03 according to its metadata.

## Earlier checkpoints and interrupted prerequisites

The earlier local clean build took 31m23s: 763 standard tests (zero failures,
four skips), six native probes, 87 Python tests and all 153 gates passed.
[Local counts](local/counts.json), [local gates](local/gate-results.md),
[build log](local/commit-wakeup-full.log.gz), [analysis log](local/commit-wakeup-python.log.gz).
It predates the rejection-path correction and is **not** final corrected-source
acceptance. Local correctness thread snapshots are not timed evidence.

Run **42038325457** was cancelled during correctness before timing. A deterministic
fault test reproduced eight local append receipts left pending when the earlier
commit check encountered rejected I/O submission. The fix rejects the batch before
propagating the fatal owner failure. [Failing regression](local/rejection-regression-before.xml)
and [cancelled run](local/cancelled-prerequisite-run.json) are retained. The corrected
local Runtime suite passed all 148 tests; final full acceptance is the remote run.

Run **42042523520 attempt 1** passed 87 Python tests but failed downloading Gradle
with HTTP 500, before Java compilation or timing. The same source was manually
restarted as attempt 2. [Failure log](local/hosted-download-failure.log.gz) and
[attempt record](local/hosted-prerequisite-retry.json) preserve the reason. Only
attempt 2 performed the 63-case timed experiment; there was no automatic timed
retry or best-of result selection. No merge, tag, release or deployment occurred.
