# Publication verification

This folder retains the isolated first-round progress correction, its failed
pre-measurement attempt, successful Actions evidence and independent checks.
A passing build and a performance acceptance decision are separate results.

## Source and execution

- Before runtime: `def7971754b065af7724c43d8d5b6aa6120ac85b`.
- Logical production correction: `9259590bd818c899b218687e4e76368071274e44`.
- Complete observer-qualified candidate: `72a08eb08432acd0b8e33b1ecb585f8a9c32be08`.
- Actual common source: `6739eb622fac7f9d0dcf5053389494b4eb43dacb`; only the dispatch
  pin differs from the complete candidate. Production sources match the correction.
- [Run 43551596129](https://github.com/smartscity/HyperRaft/actions/runs/43551596129),
  attempt 1, SUCCESS: 27 steady cases and 12 cold requests, no timed retry.
- Full clean build: 18m22s. Archived XML: 913 records, 908 passed, five skipped,
  zero failures/errors. Integration 203, Runtime 235, normal-stage six and
  single-write seven passed. Python 274 and catalogue 153 (131 active, 22
  architecture) passed with zero missing/misclassified gates.
- `actions-43551596129/verification.json` binds the exact XML counts, mapped
  methods, raw hashes, source objects and API stage durations. Passing tests
  does not prove every Raft failure schedule or production capacity.

## Preserved earlier evidence

`regression-before/` retains the exact real-entry seam and unchanged accounting:
11 cases with exactly two expected failures. `regression-after/` records 61
passing related cases. `local-gates/` records 451 targeted local executions,
including 203 integration tests, without failures/errors/skips. These local
counts are separate from the final remote clean build.

`failed-43547256270/` retains the first common source `267d7f3` and its full log:
Java clean build and catalogue passed, but startup qualification failed before
any timing. The old failure archive did not emit; that run's raw JFR is unavailable.
No measured result is invented for that failure. Corrected observation records
all ClassLoad events, actual settings and process identity in fresh native JVMs;
its local tests and raw-fixture qualifications are retained in the startup files.
Class loading evidence does not prove all initialization or causally explain GC.

`gate-archive-qualification/` proves the explicit NOT_RUN failure transport using
an old real JFR and synthetic identity, not recovered data from the failed run.
The default/legacy measured path still requires complete population manifests.

## Complete raw evidence and independent checks

The full successful job log is 174,172,523 bytes, SHA-256
`ad42b4d242fa6bb01ffef6024c3ae14f5eb65392b01895c8698271e426b3883f`.
One repeatedly stalled 8-MiB range was recovered as eight identity-checked
1-MiB subranges. The range receipt, rescue receipt and complete archive digest
are retained; no measured case was retried.

The MEASURED archive restored 432 files / 1,397,721,855 bytes with matching hashes.
`regenerated-analysis.json` proves that all five regenerated primary analysis
files match the remote originals byte-for-byte. The frozen independent readers
then passed:

- `independent-check.json`: 131,868 checks; request closure, pooled E2E,
  twelve positions, resources and acceptance; zero failures.
- `independent-cold-source-check.json`: 1,620 checks; complete manifests,
  source/binary/run binding, all twelve cold requests and the six diagnostic
  parent timelines/startup coverage; zero failures. Atomic children and exclusive
  causal attribution are outside this independent auditor's scope.

`checker-qualification.json` and `startup-checker-qualification.json` are historical
negative/synthetic qualifications, not substitute evidence for the actual run.
`gc-evidence-inventory.json` separately checks three actual first-rotation diagnostic
recordings. Their whole-recording GC inventory includes post-driver verification;
per-request/tail GC overlap remains UNKNOWN without a bounded clock calibration.
It must not be used to explain agent-free P99.

A complete recoverable log copy remains outside temporary storage, under the
ignored local directory `benchmark-results/owner-turn-progress-43551596129/`.
Its path/digest is bound in `actions-43551596129/local-archive.json`. For example,
from the repository root, restore to a new, absent output directory:

```sh
python3 -B scripts/benchmark/evidence_log_archive.py restore \
  --log benchmark-results/owner-turn-progress-43551596129/job-ranged.log \
  --output /tmp/owner-turn-progress-restored-new
```

## Performance and publication boundary

Both pooled before/after workloads have lower Mean and P99 in this run. Default
Mean still regresses in one rotation, and history P99 regresses in one rotation.
The 2x JRaft target remains NOT_MET in both workloads; the correction is not a
claim that the architecture is now faster than JRaft or has achieved zero GC.
Earlier admission is nearly exactly offset by longer accepted-to-first-send
waiting in the diagnostic cohort. All twelve positions and children remain in
the bilingual reports, with overlapping intervals and UNKNOWN/N/A kept explicit.

The deterministic `add-measured-review.py` adapter runs after the primary report
generator. It adds the current-run interpretation and two same-scale continuous
Mean diagrams, without changing any input data JSON. Its input/output hashes,
derived interval/CPU formulas and no-percentile-addition boundary are retained
in `measured-review.json`. Reproduce the additive publication step with:

```sh
python3 -B docs/benchmark/analysis/2026-11-14-owner-turn-progress/publication/add-measured-review.py \
  --report docs/benchmark/analysis/2026-11-14-owner-turn-progress --apply
```

Final bilingual figure rendering and visual review: PASS, eight of eight figures.
`rendered/render-results.json` retains browser/XML/text-bound/source-hash checks;
`rendered/visual-review.json` records actual inspection of all eight PNGs.
The independent display checks cover 106 values/nodes, 83 local links and all
twelve numbered sections in each language. `rendered/export-manifest.json` binds
the final SVG/PNG exports. No top-level report input changed during rendering.
`systemic-review-figures/` separately contains two rendered, inspected, untimed
source diagrams. Later prose-only additions do not change their source diagrams.
No timing is invented for source arrows. Old reports remain unchanged.
