# Stage 4 Runtime scheduling validation

Status: **component verification PASS; final combined gate pending**. This record
describes the Runtime-owned source snapshot after the three review fixes below.
It does not claim Stage 4 integration or Benchmark acceptance. The root task owns
the combined Runtime / Server / integration run and its final counts.

## Executed evidence

| Run | Source / result | Evidence |
|---|---|---|
| Initial sandbox invocation | **BLOCKED before tests**: existing Gradle wrapper lock under `~/.gradle` was outside the sandbox write roots | `first-pass.log` |
| First full Runtime run | **FAIL**: 253 tests, 252 passed, 1 failed. New follower Snapshot test incorrectly queued its blocker behind the State stripe's long-running executor task | `runtime-tests-1.log`, `xml-first/` |
| Full Runtime after fixture correction | **PASS**: 253 tests, 44 suites, 0 failures/errors/skips. This is the pre-review source snapshot | `runtime-tests-2.log`, `xml-pre-review/` |
| Review-focused run 1 | **FAIL**: 33 tests, 31 passed, 2 failed. New Snapshot fixtures advanced log compaction before publishing the membership baseline; the existing boundary check rejected them | `runtime-review-focused.log`, `xml-review-focused-1/` |
| Review-focused run 2 | **PASS**: 33 tests, 6 suites, 0 failures/errors/skips. Fixtures use the existing save → baseline → compact order; all three production review fixes are included | `runtime-review-focused-2.log`, `xml-review-focused-final/` |

The 253 and 33 counts overlap and **must not be added**. The final combined run
must regenerate the full Runtime result against this final source snapshot.

Java: `/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem`.
Gradle uses the existing default `~/.gradle` cache. Escalation was used only after
the wrapper lock denial. Runs were serialized with the other component owners.

Full component command:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-runtime:test --console=plain
```

Final focused command:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-runtime:test \
  --tests '*ReplicaDispatcherTest' \
  --tests '*ReplicaScheduleTest' \
  --tests '*LeaderSnapshotLifecycleTest' \
  --tests '*SnapshotDispatchScheduleTest' \
  --tests '*FollowerSnapshotLifecycleTest' \
  --tests '*ArchitectureBoundaryTest' --console=plain
```

## What the tests establish

| Behavior | Evidence |
|---|---|
| Deduplicated ready ticket, fair tail rotation, signal during RUNNING surviving deadline calculation | `ReplicaScheduleTest` |
| One indexed timer per registration; detach and late signals cannot revive it; wake callback outside schedule monitor | `ReplicaScheduleTest` |
| Real election, durable append, ReadIndex, typed transfer confirmation and governed membership progress without a full-roster scan | `ReplicaDispatcherTest` |
| Dynamic add/remove; accepted ingress is explicitly failed by Replica retirement; dispatcher close does not acquire the protocol-owner monitor | `ReplicaDispatcherTest` |
| Legacy close-before-start; queued accepted task is not considered exited; external cancellation cannot forge the proof; restart only after real exit | `ReplicaDispatcherTest` |
| Rejected task can safely retry; driven ownership cannot reopen or change mode; a throwing close wake callback cannot leave a completed owner with an incomplete exit proof | `ReplicaDispatcherTest` |
| Follower State freeze and restore completion make the real dispatcher runnable; stop still drains accepted storage ownership | `FollowerSnapshotLifecycleTest` |
| Leader failed publication signals readiness but cannot retry before the bounded eligibility time; old-term terminal ACK remains ignored; pinned reader closes once | `LeaderSnapshotLifecycleTest` |
| Real Replica with transport continuously returning failed futures does not re-send on every ready turn; it retries later without failing the term/session | `SnapshotDispatchScheduleTest` |
| An actual retained Append flight becomes overdue across compaction; both pending Snapshot selection and WAITING Snapshot suppress that ineligible timer without clearing the flight | `SnapshotDispatchScheduleTest` |
| Existing module direction and actual generation/duty owners remain enforced rather than retaining unused string-matching stubs | `ArchitectureBoundaryTest` |

Read sealing/expiry, transfer deadlines and prepared-governance eligibility also
have owner-level tests in the full Runtime suite. The final combined run, not the
focused subset, determines their final-source status.

## Review findings corrected before final qualification

1. **Snapshot publication failure could self-signal indefinitely.** Failure used
   to publish `now` as its deadline and `retryAfterFailure()` retried immediately.
   The session now owns `failureRetryAt = attempt time + existing heartbeat
   interval`. Both the deadline getter and retry execution enforce it. This is
   bounded failure backoff, not synchronization to the global heartbeat phase.
   Chunk timeout, correlation, terminal ACK qualification and term fencing stay
   at their existing owners.
2. **An expired Append timer could remain due while Snapshot owns that peer.**
   Deadline aggregation now excludes both `needsSnapshot` and `transferring`
   peers. Flights remain retained until the existing ACK, installation or epoch
   cleanup; filtering a timer does not release correctness-critical ownership.
3. **A throwing caller wake callback could prevent no-task exit completion.**
   `ReplicaDispatchGeneration.close` now executes its actual-exit check in a
   `finally` block. The original wake failure still propagates; active duty and
   accepted independent tasks must still actually exit before proof completion.

## Limits

- **Benchmark: NOT RUN by this component owner.** No mean, P99, CPU, allocation or
  throughput improvement is inferred from these correctness tests.
- No new protocol, wire/disk schema, per-Group executor, diagnostic production
  hook or window/batch expansion is introduced by this Runtime change.
- The termination stage proves generation exit, not successful execution or
  storage drain. Server separately observes unexpected exit and owns retirement.
- The original exception from an independently submitted dispatcher task is not
  exposed through the normal exit-proof stage. This preserves its meaning as an
  exit proof; Server's failure reporting must not treat normal completion as a
  successful duty outcome.
