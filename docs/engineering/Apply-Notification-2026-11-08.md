# Apply-driven write completion

Status: implemented and verified. Hosted first-write Benchmark: PASS, with
mixed observed performance results; no capacity or stable-speedup claim.

## Authorized scope and invariants

Replace normal-write completion polling in production RPC and the embedded account
Benchmark with notifications. Preserve local append durability, quorum commit,
ordered Apply, original Leader term, result encoding, deadline, and failure outcomes.
No wire or persistent-format change; no successful completion from append alone.
Old reports remain immutable. Compare the current default startup configuration
against the polling baseline and JRaft, including probe-free E2E and diagnostic
positions 1–12 with child spans. Diagnostic time is not probe-free latency.

## Ownership and collaboration

* `WriteApplication` retains result bytes and exact entry binding. Its completion
  signal only enqueues a bounded notification; it never completes a client future.
  `ApplyGroup` publishes applied progress before signaling. Apply failures signal
  all reserved local results, including reservations not yet bound to an entry.
* Replica read-model publication signals local writes when role, term or running
  status changes. This does not mutate consensus or cancel committed Apply.
* `PendingWrites` owns admission credits, deadlines and terminal receipt removal.
  A per-receipt coalesced notice permits at most one queued event per admitted
  receipt; closure removes stale events before returning its credit.
* `WriteResultDispatch` owns one managed worker per typed Server, shared across
  Groups. It sleeps until a notification or the nearest deadline. It does not
  repeatedly inspect commit/applied indexes. Result dispatch is isolated from
  State and protocol workers so encoding delivery/user continuations cannot
  block either owner. Executor construction uses the existing Tools factory.
* `WriteReceipt` preserves the existing terminal decision and validates it when
  consuming a notification. Append completion is also a signal, covering failure
  and the race in which Apply publication precedes append-future publication.
* Embedded normal writes use the same receipt/dispatcher as RPC, with an in-process
  response sink. This additive embedding entry point is needed to test the actual
  production completion path without adding client network time to the old fixture.

Observer notifications plus a bounded mailbox are appropriate here. Futures are
only completed on the result dispatcher (or synchronous admission rejection),
never by a State-stripe business callback. No new pool per Group, framework-wide
event bus, consensus state, result cache, or user callback in Apply is introduced.

## Acceptance

Verify success only after published Apply; pre/post-subscription races; append and
Apply failures; encode failure; original-term fencing; timeout and shutdown;
backpressure and exactly-once credit return; stale/duplicate notices; callbacks
off State workers; production native RPC and embedded result equivalence. Run the
full applicable build and correctness gates before a bounded GitHub Actions
comparison. Report benefits and regressions with UNKNOWN causes left explicit.


## Final architecture and compatibility review

Production RPC retains its existing append overload and terminal status precedence;
the embedded Benchmark retains its pre-existing expected-term append fence. This
avoids changing RPC failure classification during a role/term race as a side effect
of notification. Both result paths still check the original receipt term at terminal
observation. Local durability alone is never client success.

State/Replica publishers enqueue only; Server owns deadline/credit/dispatch state.
The ready queue is bounded by admitted credits, and closure removes a queued notice
before returning its credit. No new protocol state, persistent/wire type, module or
per-Group worker is introduced. A blocking embedded continuation can delay other
results on that Server but cannot block State Apply; the integration test verifies
this distinction. Observer plus bounded mailbox is the chosen pattern; a global
unbounded event bus and arbitrary State-thread futures are rejected.

Local full clean build completed before the final RPC-overload preservation review:
791 standard cases (786 passed, 5 conditional native placeholders skipped), plus
6 normal-stage and 7 single-write native cases passed; 201 integration cases,
168 Runtime cases and all 153 existing gates passed. Final targeted verification passed on the revised source: 8 native integration
cases (including earlier-deadline wakeup, original-term rejection, RPC step-down
and retry behavior) and 7 Server tests; native H/J atomic reductions also pass.
The first hosted full gate, Actions 42486524431, failed two cases (805 registered,
798 passed, 5 skipped). Measurement was correctly skipped. The old bounded
admission test assumed no completion without polling; its assertion now permits
credit reuse after completion, with a new native blocked-result test proving a
full 256-request window rejects request 257 and later returns credits. The other
failure was Rebalance transfer preparation rejecting PRECONDITION_CHANGED before
send; its exact cause remains UNKNOWN and its test/protocol are unchanged.
The corrected 9 Benchmark cases and unchanged Rebalance case pass locally.
Full failure evidence is retained under
`docs/benchmark/evidence/2026-11-08-notification/failed-42486524431`.
The subsequent full hosted gate and timed comparison pass at source `30e6fc7`,
[Actions 42488636855](https://github.com/smartscity/HyperRaft/actions/runs/42488636855).
The fresh clean build has 806 registered executions: 801 pass, 5 conditional
native placeholders skip, zero failures/errors; 202 integration tests and all
153 gates pass. All 136 Python tests and explicit native probe fixtures pass.
Production notification and timed harness code are unchanged from e849b16;
the correction adds deterministic admission testing and retains failed evidence.

The bounded matrix completes 24/24 independent first writes and 12/12 diagnostic
traces in 249.252 seconds. The artifact digest is verified; local independent
reduction reproduces hosted JSON byte-for-byte. Old reports remain unchanged.
H probe-free E2E averages 53.033 → 41.538 ms (-21.67%), while diagnostic position 5
regresses 5.649 → 7.270 ms (+28.70%). J probe-free E2E averages 12.944 ms in N.
Three cold samples and changed diagnostic coverage do not establish a stable
speedup or allocate the probe-free change to a specific stage. Notice handoff
averages 0.242 ms; cleanup and delivery dominate diagnostic position 5. First-use
notification/status classes and `PendingWrites.finish` wall/CPU evidence identify
next investigations, with unresolved residue retained as UNKNOWN.

Reports and exact validation:
[Chinese](../benchmark/analysis/2026-11-08-notification/README.zh-CN.md),
[English](../benchmark/analysis/2026-11-08-notification/README.en.md),
[verification](../benchmark/analysis/2026-11-08-notification/verification.md).
No protocol/durability boundary, persistent format, production RPC append fence
or frozen compatibility commitment is relaxed. The final architecture/pattern
review retains the same owned notification, bounded mailbox and shared managed
result-worker model. No merge, tag, release or deployment is performed.
