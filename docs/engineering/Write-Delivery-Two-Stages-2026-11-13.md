# Two independent result-delivery changes

Status: IMPLEMENTED and VERIFIED. Full hosted correctness and measurement qualification PASS; performance adoption NOT ACCEPTED. B remains an experimental checkpoint, not a recommended baseline or release.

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

## Hosted acceptance completed

Run [43429919913](https://github.com/smartscity/HyperRaft/actions/runs/43429919913),
job 131900561321, measured/common-harness source
`044d6ce9412a59d603031fadb1d6715c646f6bd3`.
D `cbbb09838134b5d508fc12a475762b887f079e60`,
A `19d09954f5926dfcf3f90356bce0cbe443f2ff7f`,
B `89c171ec6c92a31142f6a4ca12d71f3ca4ae0bed`.
The explicit dispatch contains 48 cases and a 4200-second aggregate timed budget.
The full hosted clean prerequisite began 2026-11-13 13:00:50 UTC and passed in 17m56s. All 36 sustained and 12 cold cases completed, with no timed retry. Final workflow conclusion: success.
Local report-layout/prose improvements after dispatch change no Java/build inputs;
final publication must bind their generator hash separately to the measured raw data.


## Final measured acceptance

[Chinese report](../benchmark/analysis/2026-11-13-delivery-stages/README.zh-CN.md),
[English report](../benchmark/analysis/2026-11-13-delivery-stages/README.en.md),
[publication evidence](../benchmark/analysis/2026-11-13-delivery-stages/publication.md).

- Java: 891 JUnit entries, 886 passed, zero failure/error, five ordinary-task native skips; the dedicated native tasks execute those methods. 203 integration tests passed. ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0.
- Hosted Python 197 PASS; final offline Python 200 PASS; eight physical-counter failure/missing-value checks PASS.
- Timed populations: 36 sustained in 605.771s, 12 cold in 150.009s. Complete raw revalidation PASS; original 24-file and current 28-file report replays byte-identical within their respective generators. Eight bilingual figures rendered and visually checked.
- A eliminates observed later Apply from visible-to-notification (2.039ms to zero). Position 5 falls 13.763 to 2.761ms in diagnostics, but position 12 grows 11.355 to 22.852ms. Fixed-default Mean improves 8.13%; history Mean/P99 regress in all three repetitions; CPU/heap rise.
- B lowers retired-to-delivery 0.941 to 0.535ms but increases notification-to-decision 1.169 to 2.358ms. Position 5 regresses to 3.586ms; fixed-default Mean/P99 regress 34.25%/133.90% versus A. This implementation is not accepted as a performance improvement.
- Final B versus J fixed-default Mean: 26.331 versus 9.457ms; P99: 232.740 versus 38.107ms. Neither zero-copy claims nor a green workflow supersede these measured regressions.
- Remaining wait is explicitly partitioned into observed later Apply/earlier notices, same-worker retirement/callbacks, own receipt work and unattributed remainder. These are wall observations, not pure CPU, GC or scheduler attribution.

Architecture/pattern final review: existing ApplyGroup/ApplyProgressPublication retain applied-state ownership, PendingWrites retains receipt/deadline/credit ownership, and WriteResultStripe retains bounded lifecycle/worker ownership. Existing Observer and bounded pipeline are reused; no new mutable production owner fields, protocol/storage format, public API or pool. Per-entry admin publication is a confirmed cost candidate, not an already verified remedy. Further publication/batching/dispatch work is NOT_RUN. No merge, release or deployment.
