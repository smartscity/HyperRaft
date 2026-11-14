# Publication verification

This folder preserves the first-round progress correction's source review,
regressions, complete local correctness evidence, independent auditors and
publication receipts. It does not turn a green build into a performance claim.

- Previous runtime: `def7971754b065af7724c43d8d5b6aa6120ac85b`.
- Production correction: `9259590bd818c899b218687e4e76368071274e44`.
- First requested common harness (timing NOT RUN): `267d7f37ecfcebc1eca98a08e316354a29fb74c0`.
- Failed pre-measurement run: [43547256270](https://github.com/smartscity/HyperRaft/actions/runs/43547256270).
- Matrix: 27 steady cases (three variants × three profiles × three rotations),
  plus 12 independent cold requests. No automatic timed retry.
- Target: at concurrency 64, probe-free H Mean <= J Mean / 2 and H P99 <= J P99,
  independently for default and retained-history workloads.

## Evidence already executed

`regression-before/` retains the exact test seam, unchanged accounting and clean
11-case fixture: precisely the two expected progress failures. `regression-after/`
records 61 passing related cases after the correction. `local-gates/` records the
final targeted incremental build: 451 executions, 203 integration tests, zero
failures/errors/skips. Native normal-stage and single-write probes passed.
This local build is not a fresh full clean build or a timed Benchmark.

`checker-qualification.json` is explicitly a negative historical-fixture test;
it rejects the wrong four-variant/source population. It is not a verification
receipt for the new measured run. `independent-check.py` independently recalculates
request closure, pooled E2E, twelve positions, resources and acceptance.
`independent-cold-source-check.py` checks source/binary/run binding, complete
manifests and the twelve cold requests, including six diagnostic JFR parent spans.
It does not prove every atomic leaf has an exclusive CPU/disk/GC cause.

`systemic-review-figures/` contains two actually rendered and inspected source
mechanism diagrams. They describe the previous measured production path; the
accounting fix preserves those ownership/durability conditions. The receipt binds
the diagrams to the reviewed document and identifies later prose-only additions.
No timing values are invented for source arrows.

## Remote measurement and final publication

Run 43547256270 passed its full Java clean build and 153 catalogue gates, but
failed strict startup observation before timing. Its original log is preserved
in `failed-43547256270/`; no measured population was produced. The observer and
failure-archive corrections passed 13 Java tests, 274 Python tests, the complete
native fixture chain and 96 independent raw fixture checks. These are correctness
results, not performance results. See the startup and archive qualification files.

IN PROGRESS. A new pinned common harness, remote prerequisite gates, complete
measurement, raw-log restoration,
primary-statistic regeneration, independent actual-run checks, six bilingual
report figures and final adoption judgment must be filled from completed evidence.
Do not interpret this preparation record as a measured result.
