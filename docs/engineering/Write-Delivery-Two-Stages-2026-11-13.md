# Two independent result-delivery changes

Status: IMPLEMENTING; correctness and timed acceptance NOT_RUN.

The user authorizes two sequential structural changes, independent verification,
matched Actions/JRaft measurement and preserved bilingual 1–12 reports. Existing
commit, Apply, original-term, durability, deadline and failure checks are retained.

## Ownership and review

ApplyGroup owns ordered business Apply and the visible applied index. Its existing
PendingApplyResults/WriteApplication Observer publishes only a nonblocking ready
notice. WriteResultStripe owns serialized receipt retirement and invokes client
callbacks outside its monitor on existing shared result workers. PendingWrites
retains exactly-once removal, deadline indexing and credit ownership. No new
public API, wire/storage format, pool, Group thread or protocol state is required.

| Concern | Pattern decision | Reason |
|---|---|---|
| Completed entry notification | Reuse Observer | Existing one-shot infrastructure signal; no user callback on State |
| Receipt terminal work | Reuse bounded pipeline | Preserve decision/retirement/delivery ownership and limits |
| Timing | Existing observation port | DiagnosticSpan identities; no protocol fields or timed success decisions |
| State/Strategy/Factory/Builder | No additional abstraction | No new lifecycle, configured alternative or object graph |

## Checkpoints

D: unchanged batch behavior with a local-result-only WRITE_APPLY_ENTRY_VISIBLE
point after appliedIndex publication. Existing WRITE_RESULT_PUBLISHED,
SERVER_RESPONSE, WRITE_RETIRE_* and WRITE_RESULT_DELIVER identify the second
barrier without attributing all dispatch time to cleanup. Same probes in D/A/B.

A: publish administrative and applied progress, then notify each locally bound
completed entry before applying the next entry. Retain final batch observation and
progress publication; no success before that entry completes. Later batch failure
must not retroactively roll back an earlier completed entry.

B: retire a bounded chunk under the stripe lock, release it and deliver before
collecting more receipts. Keep total turn fairness bounded, deadline/ready
alternation, exactly-once retirement, reentrancy and callback isolation. No
arbitrary client callback may execute while the stripe monitor is held.

## Measurement contract

Separate per-request intervals: INSTALL end → visible-entry point → notification
start → response decision → retirement enqueue → delivery start → caller complete.
The notification-to-decision interval can overlap notification invocation; do not
force unrelated asynchronous call ends into a sequential partition. Retirement
enqueue-to-delivery contains later receipts and any preceding callbacks; report
those overlapping observations separately. Exact 5-parent closure is mandatory.
JRaft does not own either HyperRaft barrier: preserve N/A, compare its actual
result completion and E2E. Preserve all twelve parent boundaries and old reports.

Compare D, A, B and JRaft with the same final harness, W1, batch32, sync durability,
4096-request default/history fixed work and 2048-request diagnostics; three rotated
repetitions (36 sustained cases), plus 12 final H/J cold cases. Maximum timed
budget 3600 seconds plus 600 cold seconds, no automatic retry. Fresh full correctness
and native observer qualification precede timing. Same hosted runner, three
replicas per JVM; not a distributed-capacity claim. Include CPU, heap allocation,
Mean/P99, per-trial directions, stage5 children and full 1–12 bilingual reports.

## Verification requirements

Deterministically prove first-entry notification precedes later business work;
notification observes applied progress; subsequent failure preserves its failed
index and invalidates remaining waiters. Validate deadline, term change, close,
encoding failure, callback reentry/throw and exact-once outcomes through existing
and focused tests. Independently qualify new probe identity and sequential closure.
Architecture/pattern review and per-checkpoint gate evidence precede completion.

Checkpoint D: Runtime incremental test task PASS (3m04s), {'tests': 213, 'failures': 0, 'errors': 0, 'skipped': 0}. Three offline partition checks PASS. Native coverage/full build/timing NOT_RUN. No mutable fields, threading or completion changes; observation-port reuse reviewed.

Checkpoint A: focused State and typed-business integration PASS (2m41s). hyperraft-runtime: {'tests': 25, 'failures': 0, 'errors': 0, 'skipped': 0}; hyperraft-integration-test: {'tests': 4, 'failures': 0, 'errors': 0, 'skipped': 0}. First-entry notification before later business/failure is deterministic; notification observes published applied/admin progress. No result callbacks move onto State. Full gate/native/timing remain NOT_RUN.

Stage B implementation: eight receipts per retirement/delivery chunk, at most 64 examined receipts per selected Group and 16 Group selections per turn, as before. Callbacks run outside the admission monitor; reentrant unregister/stop is checked by Group identity before the next chunk. No new mutable owner state. Three repetition permutations have total positions 7 or 8, not exactly equal average ordering (impossible for four variants and three runs); retain this limitation.

Checkpoint B: final incremental native/build gate PASS (4m36s): {'hyperraft-server:test': {'tests': 12, 'failures': 0, 'errors': 0, 'skipped': 0}, 'hyperraft-integration-test:test': {'tests': 43, 'failures': 0, 'errors': 0, 'skipped': 0}, 'hyperraft-benchmark:normalStageTest': {'tests': 6, 'failures': 0, 'errors': 0, 'skipped': 0}, 'hyperraft-benchmark:singleWriteTest': {'tests': 7, 'failures': 0, 'errors': 0, 'skipped': 0}}. All 128 native requests have exact stage-5 closure. The reducer now derives Group from the same response request/index because AccountStage does not export Group. The first failed reducer attempt was an identity-schema error, not a timed execution. Full Actions/Benchmark remain NOT_RUN. Architecture review: no extra mutable owner fields, unchanged protocol/storage/wire APIs, one per-turn bounded delivery list, existing Observer and pipeline ownership.
