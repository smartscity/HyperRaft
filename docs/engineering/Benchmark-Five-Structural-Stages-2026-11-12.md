# Five structural checkpoints: execution and evidence contract

Status: COMPLETE. Local and Actions clean gates PASS; all 75 timed cases completed
without retry. Full-archive independent qualification and bilingual publication PASS.
Measured execution: [43258599799](https://github.com/smartscity/HyperRaft/actions/runs/43258599799).
Reports: [Chinese](../benchmark/analysis/2026-11-12-five-stages/README.zh-CN.md),
[English](../benchmark/analysis/2026-11-12-five-stages/README.en.md).

The user authorized the [five ordered changes](Write-Pipeline-Five-Stages-2026-11-12.md),
correctness validation and GitHub Actions comparison. The new workflow and request
are separate from historical dispatch files; old reports are preserved. No merge,
tag, release or deployment is included.

## Matrix and comparable source

[`benchmark-write-structural-stages.yml`](../../.github/workflows/benchmark-write-structural-stages.yml)
executes a fresh full clean build, normal/cold native probe fixtures and compatibility
fixtures before any timed case. Six complete runtime distributions are compared:
baseline, S1, S2, S3, S4 and final S5. JRaft uses the final distribution. All seven
variants load the **same final benchmark JAR**, with exact external dependency
digests checked across distributions. The request pins all six production SHAs.
Changes after S5 may affect only documentation, benchmark observers/scripts and
workflow; any production or build/dependency drift fails qualification.

The steady matrix contains 63 cases: seven variants, three workloads and three
repetitions. Each variant occupies three distinct positions with the same mean
order position, using permutations `0123456`, `4630512`, `5261340`. This reduces
linear order bias; it is not full counterbalancing. Adjacent versions measure
cumulative increments, not isolated component ablations.

The common harness retains the plan's W1, 32-entry, 49,152-byte limits and real
Apply result. Fixed work contains 4096 operations after 512 warmup; history adds
4096 prior operations. Diagnostic work contains 2048 operations after 512 warmup.
The final H/J cold matrix contains 12 fresh JVM first writes: two engines, two
probe profiles and three repetitions. It does not compare all intermediate cold
versions and cannot establish a cold P99 or TPS.

The explicit timed budget is 3600 seconds steady plus 600 seconds cold. Child
failure or timeout stops the population; no automatic timing retry occurs.
Correctness and compilation have separate bounded workflow steps. Hosted same-JVM
three-replica results are not distributed capacity or production SLA evidence.

## Fail-closed evidence

`normal_structural_stages.py` owns the experiment matrix and qualification glue.
Existing runners own process execution; existing reducers own request semantics.
No production ownership or API is changed by the runner.

Before producing a qualified summary, validation checks source cleanliness,
pinned runtimes, common harness and external binaries, immutable raw manifest,
native JRaft effective settings, all 63 terminal cases, all 6144 correlated
diagnostic requests per variant, send/ACK paths and complete partitions.
An unknown retransmission attempt remains UNKNOWN, never a dropped slow request.

A successful process receipt alone cannot start the cold matrix. A qualification
stamp is written only after the complete steady reduction passes; it binds the
raw manifest digest and the expected matrix. Cold execution and offline cold
validation require that stamp and matching final source, binaries and workflow
identity. Report generation cannot substitute for this qualification.

The independent report writer follows
[the report/observer contract](Benchmark-Structural-Report-2026-11-12.md).
It preserves all 1–12 parents, alternative observer views, actual source links,
per-repetition direction and process-wide CPU/heap allocation scope. Actual
Mermaid rendering, local-link checks and byte-identical offline regeneration
remain final publication gates.

## Reproduction

Use the workflow's exact commands for compilation and checkpoint preparation.
The request is `docs/benchmark/dispatch/2026-11-12-five-stages.json`.
After downloading the complete artifact, independent offline qualification is:

```sh
python3 -B scripts/benchmark/normal_structural_stages.py validate --output "$artifact/measurement" --report "$artifact/analysis"
python3 -B scripts/benchmark/normal_structural_stages.py validate-cold --output "$artifact/cold" --report "$artifact/analysis"
python3 -B scripts/benchmark/normal_structural_review.py --measurement "$artifact/measurement" --cold-summary "$artifact/analysis/single-summary.json" --output "$report"
```

Set `artifact` and `report` to local paths. These commands replay archived evidence;
they do not run a new timed benchmark. Use the request and scripts from the
measured harness commit. Retain failed attempts and distinguish workflow status,
correctness, qualified measurement and report publication explicitly.

Architecture/pattern review: PASS; composition reuses existing process runners
and pure reducers. Qualification state is immutable evidence, not runtime protocol
state. No new executor, server API, persistent format or transport format exists.

Local final clean evidence: [gate.json](../benchmark/evidence/2026-11-12-five-stages/full-clean/gate.json),
889 test records, zero failures/errors, 202 passing integration tests. Five
diagnostics-disabled default-task records are skipped; corresponding dedicated
normal/cold tasks execute. ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 PASS,
MISSING_TEST 0. All 934 Java/build inputs match across the 28m56s invocation.
The Python suite passes 181 tests. These local checks are correctness prerequisites,
not timed performance evidence; Actions repeats the clean gate on its own source.

## Final execution evidence

Actions repeated the clean build successfully in 17m13s: 889 test records,
202 integration tests, zero failures/errors, five default diagnostic-profile skips
covered by dedicated tasks, ACTIVE 131/131 and ARCHITECTURE 22/22. The 63-case
measurement receipt records 1120.481 seconds; the 12 cold cases record 159.778
seconds, both within their respective budgets. Workflow/reduction time is separate.
Complete raw ZIP digest and all event/manifest identities were verified locally.
Original and corrected-base reports each regenerate 20 files byte-identically;
all 13 numerical JSON sidecars are unchanged by publication corrections.

Publication changes clarify late durability-marker containment, JRaft's position-12
boundary, S4's encoding movement across SENT and the actual observation windows.
They add one regression test (182 Python tests PASS), evidence-specific prose and
eight localized diagrams. No Java, build, runtime or benchmark workload changed.
The [publication record](../benchmark/analysis/2026-11-12-five-stages/publication/README.md)
contains raw retrieval, arithmetic checks, rendering and reproduction details.
