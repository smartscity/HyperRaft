# Owner-turn first-round progress correction

Status: IMPLEMENTED and VERIFIED. Corrected Actions run 43551596129 completed
all 39 measured cases, correctness/compatibility gates and raw evidence export.
Independent statistical/source audits PASS. Both pooled before/after E2E criteria
improved in this run; the 2x JRaft target remains NOT_MET.

The user authorizes fixing lost first-round progress, real Agent-entry tests,
an isolated Actions comparison against the immediately preceding implementation
and matched JRaft, and bilingual twelve-position/child reports. Acceptance remains
Mean <= matched JRaft / 2 and P99 <= matched JRaft at concurrency 64, separately
for default and retained-history workloads. Previous reports remain immutable.
No performance outcome is inferred from this design.

## Problem and ownership

The outer `ReplicaAgent.stepOwner` may collect ready storage receipts or admit a
normal batch before entering `progressWhileStoring`. Those actions consume round
zero's existing opportunities. The inner loop checks only newly observed work,
so it can decide the round was idle and exit even though the outer work should
justify attempting the next bounded round. Both entrances have the same progress
accounting defect; the fix must cover them together.

`ReplicaAgent` continues to own execution ordering and lifecycle orchestration.
`ReplicaTurnBudget` remains the sole owner of completion/ACK/append opportunities,
round count and deadline. `OrderedStorageQueue` retains FIFO commands, credits,
physical consumption and receipts; protocol owners retain term, commit and
replication eligibility. No state moves between these objects.

Carry outer progress into the inner loop's first round exactly once. A busy-entry
completion carries its actual completion result; the ordinary-drain entrance
carries its actual drain result. Subsequent rounds require actual new work. Do
not manufacture progress from a pending queue or blocked network window, reuse
spent reservations, or remove the no-work exit. Preserve four rounds, 32 completion
receipts, 32 eligible ACKs, four append opportunities and the existing 250-us
continuation deadline. Control/exclusive barriers and capacity checks still win.

| Problem | Pattern decision | Reason |
|---|---|---|
| Bounded-turn continuation | Reuse existing Policy Object (`ReplicaTurnBudget`) | Same quota/deadline invariant; no new policy family |
| First-round work already performed | One-use local progress in existing orchestration | No long-lived state, queue, lifecycle or protocol concept is introduced |
| Deterministic real-entry testing | Shared private turn execution with package-private explicit-origin entry | Exercise begin/finish/cancel and the real assembled collaborators without racing a 250-us wall clock |
| State / Strategy / new Factory | Not introduced | Roles, algorithms, assembly and resource ownership do not gain a new variation axis |

The normal synchronized `step()` retains its actual `System.nanoTime()` read
inside the original monitor. Both entries delegate to the same private execution
body. The explicit-origin overload is package-private, not runtime configuration;
it adds no clock supplier, mutable field, public API or extra production monitor.
Synthetic origins establish quota/exhaustion conditions in an already established
Leader fixture, not a measurement of real execution speed. A no-argument entry
test also retains ordinary delegation/liveness coverage.

## Correctness and implementation gates

First reproduce the accounting failure with the shared-entry seam but unchanged
accounting, then apply the fix. Drive the real assembler, Agent lifecycle, inbox,
durable election/log and transport interfaces; hold the storage executor to make
receipt readiness deterministic. Do not substitute two manual protocol admissions
for evidence that Agent scheduling admits the next batch.

Cover idle initial admission, busy initial consumption, outer ready receipts,
eligible ACK progression, empty ingress, deadline/round exhaustion, entry/byte
capacity, queued control/higher-term barriers, storage failure and stop. A remote
ACK must not certify local durability or premature commit/Apply. Existing Runtime,
integration and native-observer gates remain mandatory. Tests passing do not
prove every possible Raft failure schedule.

This change does not alter commit, Apply, term, persistent formats, wire types,
batch/window limits or success semantics. A full first 32-entry RPC cannot become
a 64-entry RPC; admitting another batch only prepares later bounded work. Faster
admission can increase storage queue residence, so position 1 alone is not an
acceptance criterion.

## Isolated experiment

Baseline: `def7971754b065af7724c43d8d5b6aa6120ac85b` (the previous R5 candidate,
not the earlier S1 checkpoint). Candidate: the separately committed first-round
accounting correction. The common harness must qualify both complete runtime
builds and matched JRaft 1.4.1 before measuring.

- Three variants: H_BEFORE, H_AFTER, JRAFT.
- Three rotated repetitions of default fixed work, retained-history fixed work,
  and diagnostic work: 27 steady cases.
- Twelve independent cold first writes: final H/J, probe-free/diagnostic, three
  fresh JVMs per cell. No cold P99 or capacity inference from three requests.
- Same account business/results, three replicas in one JVM, concurrency 64,
  per-peer W1, at most 32 entries / 49,152 bytes per RPC and original durability.
- Steady budget 2,700 seconds plus cold budget 600 seconds; no automatic timed
  retry. Full correctness/compatibility gates precede timing. CPU, heap allocation,
  physical work counts, observer limits and all 1–12 boundaries remain visible.
- New workflow push registration is non-timed; timing requires the explicit
  manual dispatch. Use the already validated mandatory complete-log export while
  artifact quota is unavailable; preserve original manifests and raw evidence.

Report before/after/J results from this run, including regressions and the target
status. Do not import old runner numbers as a causal baseline. Verify restored raw
hashes, regenerate statistics, independently audit request closure and E2E/resources,
then render and inspect both languages' figures. Source and current-code drift
must be explicit. Hosted evidence is not a production capacity/SLA claim.

## System-level question

The companion [systemic review](Write-Path-Systemic-Review-2026-11-14.md) examines
positions 1, 6, 9 and 12 as one dependency chain. The present experiment corrects
one shared progress-accounting rule; it does not bundle additional storage,
network, notification or buffer changes and then claim an isolated benefit.
Reaching the 2x target remains unproven. The implementation should not be adopted
as a latency improvement merely because its correctness tests pass.

## Verification record

The real-entry test fixture first reproduced exactly two expected failures among
11 cases with unchanged accounting: 32 rather than 128 admissions, and 8 rather
than 32 collected receipts. After the correction, five focused classes passed
61 cases. These counts establish work accounting and safety boundaries, not speed.
The exact before snapshot, log and XML are preserved in the dated publication
directory alongside the after receipt.

The final local command was:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem ./gradlew -PincludeBenchmark=true :hyperraft-runtime:test :hyperraft-integration-test:test :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:singleWriteTest --continue --no-daemon --console=plain
```

Result: BUILD SUCCESSFUL in 20m 33s; 451 test executions, zero failures/errors/
skips: Runtime 235, integration 203, native normal-stage 6, native single-write 7.
This was a targeted incremental build, not a fresh full clean build. An earlier
invocation misspelled the integration project name and stopped before executing
tests; its NOT RUN log is retained rather than reported as a code failure.
Native probes passed on the changed method shape, without changing timing
boundaries or Java probe code.

Architecture and independent source review: PASS. No new protocol state, queues,
workers, public API, wire format or persistent format. Existing budget ownership,
capacity/control barriers and durable success conditions remain. Pattern review:
reuse the budget Policy Object and local one-use progress; no new State/Strategy
family is justified. `git diff --check`: PASS.

Evidence: [local suite receipt](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/local-gates/receipt.json),
[before regression](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/regression-before/receipt.json),
[focused after regression](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/regression-after/receipt.json).
At production checkpoint `9259590`, the remote comparison and reconstruction
were NOT RUN. Its local proof made no latency claim; the completed isolated
comparison is recorded below.

### Pre-measurement Actions failure and observer correction

Run [43547256270](https://github.com/smartscity/HyperRaft/actions/runs/43547256270)
used common source `267d7f37ecfcebc1eca98a08e316354a29fb74c0`. Its clean build
passed in 16m24s, 153 catalogue gates passed with no missing/misclassified cases,
and 259 Python tests passed. The later native-fixture startup validator failed;
compatibility, steady and cold timing were all skipped. The job's old archive
policy also failed before emitting a backup, so the exact remote JFR cause is
unavailable. Its full log, run metadata and qualification boundary are preserved.

[Startup coverage and failure-evidence correction](Benchmark-Startup-Coverage-2026-11-14.md)
fixes the recording/qualification mismatch and explicit failure export. ClassLoad
is now unfiltered for cold atomic diagnostics; four native fixtures use fresh
JVMs, and strict stable-start/P95/presence checks remain. This changes the cold
observer profile, not normal-write stage boundaries or the production algorithm.
Complete candidate `72a08eb08432acd0b8e33b1ecb585f8a9c32be08` includes the
test-classpath setting. Final common source `6739eb622fac7f9d0dcf5053389494b4eb43dacb`
changes only the dispatch pin after that checkpoint. Production identity against
`9259590bd818c899b218687e4e76368071274e44` passed without relaxing the build-drift guard.


### Completed isolated Actions comparison

[Run 43551596129](https://github.com/smartscity/HyperRaft/actions/runs/43551596129)
completed successfully on the source above. Full clean build: 18m22s. Archived
JUnit contains 913 records: 908 passed, five skipped in the ordinary
benchmark test task, zero failures/errors; dedicated native tasks passed their
cases. Integration 203, Runtime 235, normal-stage six and single-write seven all
passed. Python 274 and catalogue 153 (131 active, 22 architecture) passed; missing
and misclassified counts are zero. See the exact XML/source accounting in
[remote verification](../benchmark/analysis/2026-11-14-owner-turn-progress/publication/actions-43551596129/verification.json).

All 27 steady and 12 cold cases completed. The full job-log archive restored 432
files with matching hashes. Five regenerated analysis files match their original
remote bytes. Independent steady checks passed 131,868 checks; the separate
source/cold audit passed 1,620 checks over all twelve cold requests. These prove
the stated evidence checks, not universal protocol safety or production capacity.

| Agent-free workload | Before Mean / P99 ms | After Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|---:|
| default | 22.597 / 61.728 | 21.881 / 61.226 | 12.008 / 29.178 |
| history | 14.883 / 26.638 | 13.062 / 25.139 | 7.927 / 15.990 |

Pooled Mean improves 3.17% / 12.23%, and P99 improves 0.81% / 5.63%.
Default Mean still regresses in one of three rotations, as does history P99;
three rotations do not prove a stable hardware-independent improvement. Both
JRaft comparisons remain NOT_MET. Current heap allocation remains higher than
JRaft; aggregate GC time rises slightly rather than falling.

The diagnostic position-1 improvement is nearly exactly offset by longer 9A:
within each variant, the same request cohort's admission plus accepted-to-first-send
Mean is 18.085 -> 18.088 ms. Earlier admission did not advance first sending in
these samples. Position 12 now has lower Mean/P99 than JRaft; priorities must
follow the actual 9A and result-notification/dispatch gaps rather than old ranks.
Diagnostic shares must not be projected onto agent-free E2E.

Detailed bilingual twelve-position/child reports:
[Chinese](../benchmark/analysis/2026-11-14-owner-turn-progress/README.zh-CN.md) /
[English](../benchmark/analysis/2026-11-14-owner-turn-progress/README.en.md).
Architecture/pattern review remains PASS: the one-use progress correction retains
existing budget, ownership, bounds and all commit/Apply/term/durability barriers.
No further production optimization, merge, release or deployment is included.
