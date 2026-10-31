# Normal-write optimization: staged execution and evidence

## Authorization and immutable constraints

The user's 2026-10-31 implementation request authorizes sequential Phase A–F:
code-path audit, reproducible baseline, bounded Apply/log-read optimization,
replication/admission/storage investigation, correctness tests, repeated timed
comparisons on GitHub Actions, per-phase retain/revert decisions and a Chinese
final report. This explicitly supersedes earlier one-run/no-repeat restrictions
for this task. Existing test-branch Actions delivery is reused; no merge, tag,
release, deployment, weakened durability or hidden contract change is included.

The reference is source `d301fd779fdf8e6f6a351de2ec889f8811866240`, Actions
41167409525. It is a hosted diagnostic observation, not a formal capacity baseline.
Original reports, raw artifacts and the subsequent twelve-position review remain
immutable evidence. Unrelated RECORD/SBE worktree changes remain untouched.

Owning constraints: [log port](../05-Code-Level-Design/05-Storage/01-Log.md),
[format/recovery](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md),
[state/storage ownership](../05-Code-Level-Design/08-Runtime/03-State-Storage.md),
[freeze compatibility](v1.0-Architecture-Freeze-Review.md), and the mandatory
architecture constitution/design-pattern policy. No on-disk/wire/API contract
change is presumed; a proposed incompatible change gets its own design decision.

## Phase ledger

| Phase | Scope | State | Retain decision |
|---|---|---|---|
| A | Boundary audit, code/thread diagrams, original-condition repetitions | IN_PROGRESS | No optimization yet |
| B | Bounded log-owner recent entries and safe Apply retrieval | NOT_RUN | Evidence required |
| C | Pre-send waiting, peer flow control and replication scheduling | NOT_RUN | Evidence required |
| D | Commit publication and WAL lifecycle, preserving recovery | NOT_RUN | Evidence required |
| E | Admission/owner scheduling | NOT_RUN | Evidence required |
| F | Cross-scenario correctness, repeated comparisons, final report | NOT_RUN | Evidence required |

No phase silently inherits a performance PASS from its predecessor. A failed or
noise-level experiment is retained as evidence but does not justify accumulating
an unproven implementation. Changes are committed separately after their relevant
correctness gates; measured hashes identify the exact candidate.

## Phase A measurement budget

Reproduce the original conditions before adding new measurement dimensions:
three repetitions of H/J/J/H on one hosted Ubuntu runner, three embedded replicas,
one Group, 64 inflight, one request per log entry, 1 GiB JVM heap, native durability
and committed Leader Apply completion. Each sample has a separate 5-second warmup
fleet and fresh 10-second measured fleet. Twelve measured samples, 180 seconds of
configured warmup/measurement, at most 300 seconds per four-case repetition and
a 20-minute job limit including builds, correctness fixtures, export and reporting.
Expected execution is 8–15 minutes; preserve partial data and stop on first failure.

Stage-only JFR excludes asynchronous sampling. Reject native diagnostic dumps,
failed processes, source drift, trace truncation, incomplete request correlation,
history/replica failures and missing or differing required environment fields.
Record each repetition and its distributions separately; summarize run-level
dispersion rather than averaging percentiles into a new percentile. A lower mean
without controlled workload/history and tail evidence is not acceptance.

Later phase comparisons must run previous and candidate sources with the same
harness/settings on the same runner, rotate order and repeat at least three times.
Each phase will state its exact scenario list, bounds and invalidation checks
before dispatch. No unbounded Cartesian-product matrix or automatic failed-run
restart is implied. Hosted results remain distinct from dedicated-machine capacity.

## Initial responsibility and pattern review

| Concern | Owner / boundary | Pattern decision |
|---|---|---|
| Repetition and provenance | Existing benchmark scripts and Actions workflow | Reuse orchestration pipeline; no second benchmark framework |
| Trace intervals / summaries | Existing offline correlator; separate repeated-run summary | Observer data and statistical reducer; no protocol metrics state |
| Recent immutable logs (candidate B) | Storage-local cohesive cache owner under FileLogStorage | Bounded cache/value ownership; no map added to Runtime |
| Group ordering | Existing ApplyGroup / CommittedApply / StateStripe | Reuse serial Command/coalescing model |
| Peer inflight and identity | Existing LeaderReplicationSession, subject to C audit | Evaluate cohesive inflight window owner before any expansion |
| Format / durable bounds | Existing DurableLogMetadata and segment owners | Preserve Adapter and atomic-publication contracts |

State/Strategy/Factory/Builder are not needed for the Phase A workflow extension.
Production ownership, lifecycle and failure arguments for each candidate will be
recorded before that candidate is implemented. Cache memory, entries, invalidation,
poisoning, close/reopen and snapshots must be explicit; persistence stays the
recovery source. No per-Group worker, unmanaged executor or unbounded queue.

## Required final evidence

Actual sequence, thread/queue and overlapping critical-path Mermaid diagrams;
twelve-position original/candidate/JRaft Mean/P50/P99 comparison; per-phase mean
waterfall with only measured values; code-to-mechanism-to-measurement arguments;
correctness/failure matrix and actual results; repeats and dispersion; explicit
unknown CPU/off-CPU/I/O/queue splits where probes are insufficient. Final report
must distinguish retained gains, rejected experiments, unresolved causes and
remaining hardware/workload constraints.
