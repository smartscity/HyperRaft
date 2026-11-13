# Admission, replication and State path follow-up

Status: IMPLEMENTED AND MEASURED; recovery-run correctness and raw validation passed;
the performance target is NOT_MET. The final candidate is slower than matched
JRaft and is not qualified for performance adoption. The failed first export is
retained below. Current bilingual results:
[Chinese](../benchmark/analysis/2026-11-14-path-optimization/README.zh-CN.md) /
[English](../benchmark/analysis/2026-11-14-path-optimization/README.en.md).
The earlier baseline report remains immutable:
[2026-11-13 delivery stages](../benchmark/analysis/2026-11-13-delivery-stages/README.zh-CN.md).
User acceptance: at the same concurrency, business and durable success contract,
E2E Mean <= 50% of matched JRaft and P99 <= matched JRaft. CPU/heap allocation
must also be reported. Meeting these targets requires new measurements, not source inference.

## Evidence and ownership before changes

B position 1 = 4.621ms (J 0.801); corrected inbox residence 3.620ms.
Position 8 = 16.907ms (J 10.341): first-ACK follower persistence 7.167ms,
return/leader consumption 5.815ms, outbound/receive 3.112ms.
Position 9 = 35.826ms (J 13.754): before send 18.166ms,
replication 16.907ms, ACK to dispatch 0.752ms. These are overlapping views,
not four independent resource costs. Position 12 = 23.892ms (J 6.713),
including State handoff/preceding work 12.966ms. Local default append batches
shrank from 13.100 entries to 8.253 across the previous changes.

ApplyGroup owns per-entry applied progress. ApplyProgressPublication owns one
immutable publication; it must still publish before notifying each completed
result. Its current hot path formats an Instant, constructs the public DTO,
then the DTO parses that same timestamp and validates strings again. Move display
conversion to sampling while retaining publication identity/time/revision.

LeaderReplicationFlow owns accepted-memory replication and session/window
ownership. Immediate prepareAppend/sendAppend currently consumes a peer window
before later appends within the same already-bounded owner turn are admitted.
Coalesce replication intentions through the existing LeaderProgressBatch and
capture the immutable send batch at turn completion. Preserve prompt commit
flushes, FIFO protocol/control barriers, W1 and entry/byte limits. No extra timer,
sleep, queue or worker; do not wait for a future arrival to fill a batch. Outside
an owner turn preserve immediate behavior. Failure cancels scheduling intentions,
not request/durability ownership. This targets actual batches and repeated peer
persistence, rather than increasing configuration limits.

PendingApplyResults remains the exact-entry result owner. Any lookup optimization
must retain equality checks for term, kind and payload; index alone cannot certify
that a result belongs to an entry.

| Problem | Pattern decision | Reason |
|---|---|---|
| Admin progress publication | Immutable Snapshot / read-side Adapter | Move presentation cost, not the progress boundary |
| Replication batch formation | Existing bounded-turn coalescing policy | One owner, reuse already bounded turn, no speculative new queue |
| Result association | Existing bounded domain ledger | Preserve exact entry ownership with cheaper candidate lookup |
| Strategy/State/Factory | No additional family | No new algorithm configuration, lifecycle or assembly axis |

Validate timestamp/revision/concurrent sampling; exact entry mismatch, release,
failure and stop; same-turn replication merge, no premature success, no crossing
term/control barriers, window/byte bounds, cancellation, retries and idle liveness.
Run Runtime and real integration regressions, then review architecture and probes.

## Review and bounded comparison

The independent source review found no new owner, queue, executor, public API,
wire type or persistent format. The final pump reports real progress through the
existing protocol facade; an empty queue skips this extra pump, while a full
window does not count as progress. The result ledger still uses full entry
equality, including payload bytes, after selecting a bucket with scalar fields.
It still allocates a small lookup wrapper; this is not a zero-allocation claim.

Compare three complete HyperRaft checkpoints (previous B, State cost reduction,
then replication coalescing) and matched JRaft. Run three repetitions of default
fixed work, retained-history fixed work and diagnostic work: 36 sustained cases.
Add 12 independent cold first writes from the final common harness. The explicit
matrix has a 3,600-second sustained budget and a 600-second cold budget, with no
automatic timed retry. All variants keep concurrency 64, W1, batch upper bound 32
and the durable Apply/result contract. Source pins, runtime jars, common harness,
dependencies, request closure and observer-interference gates must qualify before
accepting numbers. The old report and dispatch are immutable.

The 2x target is evaluated against same-run matched JRaft, separately for both
fixed-work populations. Each must meet Mean <= 50% of JRaft and P99 <= JRaft;
per-repetition directions and CPU/allocation remain visible. Diagnostic spans
explain positions, not the uninstrumented end-to-end acceptance. This is still a
hosted same-JVM loopback comparison, not multi-host capacity or a performance SLA.

At the implementation checkpoint, the initial Runtime full test passed. The first new four-test run found a fixture
expectation error: a remote ACK for an unpersisted entry may confirm the earlier
durable NO_OP prefix. Corrected the expected match from 0 to 1; no production
durability condition was loosened. Subsequent local and remote verification is
recorded below; this initial checkpoint was not a final acceptance result.

Probe review: preparation is now intentionally deferred within a turn. Existing
PREPARE observations describe the peer state at admission; an empty immediate
offer is not proof of window blockage and can be intentional deferral. The new
report does not attribute these reason counts as exclusive causes. TRACK, SENT,
transport publication and correlated ACK still define actual sends and positions
8/9; the original twelve timing endpoints remain unchanged. Atomic method advice
does not depend on the old void return type of finishTurn.

## Local verification and checkpoint status

The first full Java 21 offline clean build executed 901 JUnit entries in 30m32s:
895 passed, one failed, five ordinary-task native skips. The failure was JRaft
PRECOMPUTED startup (`Address already in use`) before business assertions; it is
retained, not reclassified as PASS. The 203 integration tests, 224 Runtime tests,
12 Server tests and 13 dedicated native probe tests passed. Inventory gates were
131/131 ACTIVE and 22/22 ARCHITECTURE, MISSING_TEST=0.

After the final empty-peer-queue guard, targeted Runtime regressions, all four
admission/shutdown variants from the failed method, and both dedicated native
probe tasks passed in 2m05s. This is a targeted recovery, not a second full clean
build. Full clean acceptance of the final snapshot remains assigned to Actions
before any timed case. Local first-build and recovery logs/JUnit are separately
retained under `/tmp/hyperraft-path-local-first` and
`/tmp/hyperraft-path-local-recovery`. No timed Benchmark has run at this checkpoint.

Python reducers/report qualification: 222 tests passed. Workflow shell/Python
syntax, diff checks and independent architecture/pattern review passed. Temporary
historical-data format fixtures rendered all six localized figures successfully;
they are not new measurements or final report figures. Final measured publication
will record its own source, run, raw hashes, gate results and render evidence.

## Remote attempt 1 and evidence delivery recovery

[Actions 43465110984](https://github.com/smartscity/HyperRaft/actions/runs/43465110984)
ran the qualified harness `d684e0a3819a838223ee9e2ef4897a5b9954cd0a`.
The clean build, native prerequisites, 222 Python tests, all 36 sustained cases,
all 12 cold cases and the final validation steps succeeded. Artifact creation
then failed because GitHub's artifact storage quota was exhausted. The workflow
is **FAILURE**, the returned artifact list is empty, and no numerical performance
results were printed. The 2x acceptance remains **NOT_VERIFIED**. Actual remote
JUnit and gate counts are **UNKNOWN** because their files were not exported.
The complete console and API evidence are preserved in
[remote-attempt-1](../benchmark/analysis/2026-11-14-path-optimization/publication/remote-attempt-1/README.md).
This execution record does not replace a locally reproducible measurement.

The export repair owns only post-measurement evidence transport. A separate,
bounded archive adapter packages the files named by the original measurement
and cold manifests, including native recordings and process logs required by the
existing validators. It also preserves analysis JSON and provenance. A framed,
checksummed log copy is emitted before the normal artifact upload; restoration
must reject truncation, reordering, corruption, unsafe paths and size excesses.
Neither the original manifests nor the numerical validators are weakened.
Compression and export run after timing and cannot improve measured latency.
The adapter has no production state, executor, public API or protocol role.
No Strategy or new lifecycle abstraction is needed for this single transport.

The normal artifact export remains enabled by default. A manually dispatched
timed run may explicitly select log export alone while artifact quota is
exhausted. In that mode log backup is a required step, and failure is not ignored;
correctness-only runs cannot disable their artifact export. This does not turn
the failed first upload into success. The selected delivery mode, remote step
states and local recovery proof must accompany any subsequent report.

Before another timed run, verify the archive locally against historical raw
files and verify actual GitHub log delivery using synthetic data only. A small
delivery probe is not evidence that an arbitrarily large log will be retained;
the final restored archive must pass its own complete hashes and both original
validators. Keep the failed run and all historical reports/artifacts. No
automatic timed retry or artifact deletion is part of this repair.

Local export verification passed 234 Python tests. A complete historical fixture
roundtrip recovered all 492 selected files (2,089,125,482 original bytes;
186,535,328 compressed bytes) with exact hashes. Preset-1 compression took
90.43 seconds; restoration took 29.05 seconds. The original steady and cold
validators both passed, and all five reproduced analysis JSON files were
byte-identical to the historical originals. These are **OLD_FIXTURE_ONLY**
transport checks, not new performance results; their
[receipts](../benchmark/analysis/2026-11-14-path-optimization/publication/delivery-recovery/old-fixture-roundtrip.json)
retain this distinction.

The bounded recovery comparison is described separately in
[the export recovery request](../benchmark/dispatch/2026-11-14-path-export-recovery.json):
the same 48 cases, unchanged production/probes/checkpoints, a 4,200-second timed
budget, mandatory complete log export and no automatic repeat. Its remote
synthetic delivery prerequisite must pass before dispatching any new timed work.

[Delivery-only Actions 43475416994](https://github.com/smartscity/HyperRaft/actions/runs/43475416994)
passed with the entire build/measurement job skipped. Its complete 293,697,425-byte
raw job log was downloaded with consistent byte ranges and ETag, then restored
locally: all 17,760 chunks, the terminal marker, archive digest, four file digests
and the exact 192-MiB synthetic payload matched. This exposed GitHub inserting
UTF-8 BOMs before timestamps at log-block boundaries; the decoder now accepts
that prefix only, without rewriting the raw log or relaxing frame/digest checks.
The initial decoder rejection is preserved. Emission and measurement behavior
did not change. After the two regression additions, all 236 Python tests passed.
The synthetic run is delivery evidence only and contains zero timed cases.

## Recovery measurement and adoption decision

[Actions 43479903307](https://github.com/smartscity/HyperRaft/actions/runs/43479903307)
completed on the qualified common source
`cc881fb07940fc1566e9311b902b2c4e404bca7a`. Its production checkpoint remains
`711a1a799b8a726dd10f7061b4d51ab0ad0708dd`. The fresh Java 21 clean build passed
in 17m45s: 901 JUnit execution records, 896 passed, five ordinary-task native
skips, zero failures/errors; the dedicated native tasks passed 6/6 and 7/7.
All 236 Python tests and 131 ACTIVE plus 22 ARCHITECTURE gates passed, with
MISSING_TEST=0. The 36 sustained and 12 cold cases completed within the bounded
request. This is execution/correctness acceptance, not performance acceptance.

Artifact upload was explicitly disabled for this recovery run because of the
previous quota failure. Mandatory log export succeeded. The complete original
257,963,487-byte job log restored 482 files / 2,155,411,794 raw bytes. Frame,
archive, file and original-manifest checks passed. Both original numerical
validators passed again locally; all five derived JSON files were byte-identical
to the preserved remote originals. Independent cold/source checking also passed
1,648 checks. Evidence and exact scope are retained under
[publication](../benchmark/analysis/2026-11-14-path-optimization/publication/remote-recovery/README.md).
No historical artifact was deleted, and the failed first run remains a failure.

The final candidate's probe-free Mean / P99 is 29.777 / 270.288 ms for default
work and 22.793 / 201.620 ms for retained history. Matched JRaft is respectively
11.606 / 84.937 ms and 8.996 / 84.876 ms. Both workloads fail both acceptance
conditions; the Mean targets are 5.803 ms and 4.498 ms. No 2x success is claimed.

S1 reduces measured heap allocation in both workloads, but its latency benefit
is not consistent across workloads. Adding R5 increases both workloads' Mean,
P99 and CPU relative to S1. Fixed-work physical counts show slightly fewer data
forces and replication messages, so the regression cannot be explained as
simply doing more of those operations. Diagnostic send-batch samples and fixed
append-batch counters are different populations and retain retry/censoring limits.
The candidate stays on the experiment branch for reproduction; correctness PASS
does not qualify R5 for performance adoption or authorize release.

Source review confirms an unproven assumption behind R5: an idle turn admits
its first batch outside the inner progress loop, but the inner loop's work flag
does not include that admission. Without a completion or ACK, it can stop before
the next bounded round despite additional queued requests and storage credits.
Deferring transmission until turn end therefore does not guarantee additional
admissions. A full 32-entry first send also cannot become a 64-entry RPC. This
control flow is confirmed; its exclusive contribution to the measured regression
is UNKNOWN. The next isolated change should account for the outer admission in
the same turn's progress decision, with real-Agent idle/busy/ACK tests while
preserving the four-round, time, capacity and control-message limits. Existing
tests manually admit two batches and do not prove that the Agent will do so.
No additional implementation or timed retry is represented by that proposal.
