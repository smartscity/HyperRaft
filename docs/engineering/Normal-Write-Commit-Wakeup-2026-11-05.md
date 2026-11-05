# COMMIT_ONLY follow-up: bounded completion wakeup

User authorization: continue from COMMIT_ONLY, optimize admission and remaining
commit dispatch, align JRaft window/batch settings, execute hosted Benchmark and
preserve earlier bilingual reports. No merge/release/deployment.

Owners: ReplicaStorage owns one durable operation; StorageCompletionSignal owns
only a volatile reference to the existing owner thread. Completing a Future only
unparks that thread, never executes protocol callbacks. ReplicaAgent retains
single-owner mutation. LeaderAppendFlow checks existing quorum eligibility before
local receipt delivery; it neither changes indices nor bypasses persistence.

| Problem | Pattern | Decision |
|---|---|---|
| Completion notification | Observer / signal | Reuse Future callback; one cohesive signal owner |
| Protocol execution | Command / existing owner | Preserve owner-only continuation and storage barrier |
| Admission | Existing bounded mailbox | Do not introduce pipelined reservation without further design |
| New state/strategy/factory/builder | Not introduced | No new protocol state, algorithm mode or resource construction |
| Adapter/decorator | Benchmark adapter | Align JRaft options in opt-in harness, not production Core |
| Abstract Factory/Facade/Composite/Chain/Specification | Not introduced | No corresponding variation or lifecycle expansion |

Before coding review: no new executor, thread, queue, public API, persistent or
wire format. Completion-before-park uses LockSupport's retained permit. Stopping
clears the signal's owner; late completion cannot run a stopped continuation.
Failed I/O still follows existing fatal/recoverable failure rules. Multi-Group
fairness retains one bounded pass per replica. Existing source inventory and
architecture gates remain applicable; no unrelated refactor is included.

Validation: owner wakeup and callback-thread tests, storage failure and pending
operation tests, native stage fixtures, complete build/gates, and aligned native
settings assertions. Compare COMMIT_ONLY, wake-only, ordering-only, combined and
JRaft at window 1 / batch 32; add candidate/JRaft window 2 controls. Three ordered
rounds, empty/history probe-free 4096 requests and diagnostic 2048, separate 512
warmup fleet, Java 21/1 GiB/three replicas in one hosted JVM. 63 cases, 4200-second
measurement budget; child 120s, workflow 120min. No automatic timed retry.

Local correctness PASS: clean build completed in 31m23s (100 tasks), 763 standard
JUnit tests / zero failures/errors / four skips, including 198 integration tests.
Six native probes and 87 Python analysis tests pass; all 153 gates pass. Both
engines correlate 128/128 requests. Source inventory: 660 production Java files;
limited Core infrastructure-import scan has no findings (not a whole-protocol proof).
Two thread snapshots diagnose only local correctness, never timed measurement.
New hosted Benchmark NOT_RUN pending dispatch.

Final architecture review: one cohesive signal owns a volatile reference to the
existing worker; ReplicaStorage adds only its final signal collaborator. No new
thread, pool, queue, mutable protocol fields, public runtime API or format. Owner
continuations retain failure/stop semantics, ordinary admission retains its busy
barrier, and each shared-dispatch pass stays bounded. Observer/Command ownership
is reused; a new strategy hierarchy or executor factory is unnecessary because
neither an algorithm mode nor a worker is added. Native options are exposed only
through the package-private Benchmark evidence interface.

## Pre-measurement rejection-path correction

Run 42038325457 was cancelled during correctness; measurement and report steps
were skipped. Review found that an early commit submission rejection could throw
before delivering the durable local append receipts. A deterministic eight-receipt
fault test reproduces the failure. LeaderAppendFlow now completes those receipts
exceptionally before propagating the fatal owner failure. This does not turn
durable append into committed success. The prior 31m23s full build predates this
correction; final full correctness must be re-established remotely before timing.

Corrected Runtime suite: 148 tests PASS, zero failures/errors/skips, 2m09s.
Final corrected-source full build and Benchmark remain pending remote validation.
