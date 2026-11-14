# D1 / H_NOTICE scoped verification

Status: **PASS for the scoped correctness gate**. D2, the final combined clean
build and timed Benchmark remain **NOT RUN**. No performance improvement is
claimed. Baseline: `7cb2363aed4fc67d30f616b49e9455772fb64c65`; the uncommitted D1
Java snapshot is identified by [source hashes and the exact task file list](source-hashes.json).
[Machine-readable summary](summary.json).

## Executed runs

| Run | Result | Evidence |
|---|---|---|
| First regression invocation | NOT RUN: sandbox denied the existing Gradle wrapper lock | [log](before/regression.log) |
| Lost-notification regression, original Runtime publisher | Expected FAIL: 1 test, 1 failure; actual Apply produced no new ready receipt | [log](before/regression-executed.log), [XML](before/xml/TEST-io.hyperraft.server.write.PendingWritesTest.xml), [pre-fix hashes](before/source-hashes.json) |
| First full Server run | FAIL: 51 tests, 1 failure; a new fixture withdrew State before stopping its still-live Replica and failed in teardown | [log](server/tests-1.log), [XML](server/xml-first/TEST-io.hyperraft.server.write.GroupWritesTest.xml) |
| Final full Server run | PASS: 51 tests, 0 failures/errors/skips | [log](server/tests-2.log), [summary](server/summary.json), `server/xml-final/` |
| First focused Runtime run | FAIL: 14 tests, 1 failure; an old one-shot assertion rejected the later failure-invalidation notification | [log](runtime/tests.log), [XML](runtime/xml-first/TEST-io.hyperraft.runtime.state.ApplyGroupTest.xml) |
| Final focused Runtime run | PASS: 14 tests, 0 failures/errors/skips | [log](runtime/tests-2.log), [summary](runtime/summary.json), `runtime/xml-final/` |
| Real typed-write and business-result integration | PASS: 43 tests, 0 failures/errors/skips; build successful in 3m11s | [log](integration/tests.log), [summary](integration/summary.json), `integration/xml-final/` |

The final runs contain **108 executions**. Earlier runs overlap and are not added
to that count. The invalid teardown fixture was replaced with the supported
Replica-stop ordering; supplier failures still have independent deterministic
resource-cleanup tests. The Runtime test still proves first-entry notification
before later business execution, then explicitly observes RUNNING followed by
APPLY_FAILED without rolling back the first applied index.

## Commands actually executed

Java: `/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem`. Commands used the
existing Gradle cache, with escalation after the preserved wrapper-lock denial.
Runs were serialized; no Benchmark task was invoked.

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-server:test \
  --tests '*PendingWritesTest.oldInvalidationAfterNewTermReservationCannotConsumeTheLaterApplyNotification' \
  --console=plain

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-server:test --console=plain

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-runtime:test --tests '*PendingApplyResultsTest' \
  --tests '*ApplyGroupTest' --console=plain

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-integration-test:test --tests '*TypedWriteIntegrationTest' \
  --tests '*TypedBusinessResultIntegrationTest' --console=plain
```

## What the evidence establishes

- Subscriptions precede both view reads; admission and successful append alone
  do not queue a ready receipt. Failures, invalidation and deadline wakeups remain.
- The deterministic lost-notification scenario consumes an earlier invalidation
  and append hint, then advances actual committed Apply through FileLogStorage,
  TypedStateMachineApplier and ApplyCoordinator. Actual Apply signals again and
  produces exactly one success with a Long.MAX_VALUE deadline. It is an ordering
  regression, not a complete election/fault-space proof.
- Queued publications coalesce, a consumed hint does not suppress later progress,
  and closure prevents late requeue. Original outcome precedence is retained.
- Supplier failures release deadline/ready/application/credit ownership. A
  post-append registration failure returns UNKNOWN_OUTCOME rather than
  BACKPRESSURE; original causes and secondary cleanup exceptions survive.
- Fatal Error propagates after cleanup. Append is not cancelled, and committed
  business Apply can continue after local registration failed.
- Existing real integration covers Apply-before-success, original-term fences,
  timeout and late Apply, step-down/shutdown, result/Apply failure, bounded
  admission and blocking callbacks off State.

The final scoped diff/whitespace and source-hash checks passed. See the separate
[architecture and source review](source-review.md). Arbitrary observer admission
exceptions have best-effort metric compensation, not a claimed transactional
counter guarantee. Callback blocking can still delay its result lane. D2 and
independent H_NOTICE/H_AFTER timing remain outstanding.
