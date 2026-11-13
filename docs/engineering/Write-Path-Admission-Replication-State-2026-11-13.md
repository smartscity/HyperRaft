# Admission, replication and State path follow-up

Status: IMPLEMENTING; no new performance claim. Baseline report remains immutable:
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

Initial Runtime full test passed. The first new four-test run found a fixture
expectation error: a remote ACK for an unpersisted entry may confirm the earlier
durable NO_OP prefix. Corrected the expected match from 0 to 1; no production
durability condition was loosened. Final clean build and all new tests are pending.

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
