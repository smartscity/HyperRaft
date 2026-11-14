# D2 / H_AFTER scoped verification

Status: **PASS for the scoped correctness gate**. The final combined clean build and timed
Benchmark remain **NOT RUN**. No latency, CPU or allocation gain is claimed.
Baseline: `fed249f4909690f3ff77d1a797f792cde2fd53eb` (`H_NOTICE`).
The D2 Java snapshot is identified by [source hashes](source-hashes.json);
[exact task file list](task-files.txt) and [machine-readable summary](summary.json).

## Executed runs

| Run | Result | Evidence |
|---|---|---|
| Strict first-delivery regression against H_NOTICE | Expected FAIL: 1 test, 1 failure; first callback sees 24 pending instead of 31 because the old code retires eight first | [log](before/first-delivery.log), [XML](before/xml/TEST-io.hyperraft.integration.TypedWriteIntegrationTest.xml), [pre-change hashes](before/source-hashes.json) |
| First full Server run | FAIL: 60 tests, 6 failures; new fixture incorrectly started State before constructing Replica recovery | [log](server/tests-1.log), [XML](server/attempt-1-xml/TEST-io.hyperraft.server.write.WriteResultStripeTest.xml) |
| Final full Server run | PASS: 60 tests, 0 failures/errors/skips; build successful in 19s | [log](server/tests-2.log), [summary](server/summary.json), `server/xml/` |
| Real typed-write and business-result integration | PASS: 44 tests, 0 failures/errors/skips; build successful in 2m57s | [log](integration/tests.log), [summary](integration/summary.json), `integration/xml/` |

The fixture startup correction constructs all replicas before starting State and
protocol work. It does not change production code or relax a result assertion.
The final runs contain **104 executions** (60 Server + 44 integration). Earlier
runs overlap the final runs and are never added to that count. This is scoped
correctness verification, not a full repository build. D2 changes no Runtime
source; the affected D1 Runtime suites remain recorded at their own checkpoint.

## Commands actually executed

Java: `/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem`. Runs used the
existing Gradle cache and were serialized. No Benchmark task was invoked.

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-integration-test:test \
  --tests '*TypedWriteIntegrationTest.resultWorkerDeliversBeforeRetiringAllReadyReceipts' \
  --console=plain

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-server:test --console=plain

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
  ./gradlew :hyperraft-integration-test:test --tests '*TypedWriteIntegrationTest' \
  --tests '*TypedBusinessResultIntegrationTest' --console=plain
```

## Correctness evidence and limits

- Both ready and deadline paths retire at most one terminal receipt before
  delivery; the normal path retains its common remaining-ready wake. Nonterminal
  hints consume the existing examination allowance. Shutdown still collects its
  bounded pending set under the owner, then delivers outside the monitor.
- The deterministic stripe fixture uses real single-voter replicas, FileLogStorage
  and committed typed Apply, with explicit result-owner ticks. With 1,300 ready
  hot requests and one quiet Group, the quiet callback occurs after 64 hot results,
  the first turn delivers 960 hot results, and the second turn completes the 340
  tail. Seventeen distinct ready Groups take two turns. These demonstrate the
  examination/selection bounds and continued ready progress, not throughput.
- The owner releases admission credit before callback reentry. Callbacks execute
  outside its monitor. Tests cover admission reuse, throwing sinks, unregister
  and replacement of the same Group ID, and callback-triggered shutdown. The
  decided success survives stop; later undecided waiters return UNKNOWN_OUTCOME
  exactly once while their committed business Apply remains executed.
- Real three-node integration strengthens the first-of-32 response assertion to
  exactly 31 still pending and adds a 129-receipt ready backlog. The backlog has
  2-minute request deadlines and must finish within 20 seconds after unblocking,
  excluding deadline-based progress. Existing typed integration covers original
  term, Apply/result failure, shutdown, timeout, late Apply and callback isolation.

Scoped diff/whitespace, task-document links and five Java source-hash checks
passed. [Source and architecture review](source-review.md) is separate from test
execution.
D2 changes no public API, wire/storage format, commit/Apply or persistence rule.
Outcome eligibility is checked at terminal decision, without adding a guarantee
about later sink execution. A slow callback may still block its shared result
lane. More monitor acquisitions may cost CPU; only the independent H_NOTICE /
H_AFTER timed checkpoints can establish the net effect. The common-harness
window/body fairness correction must not be attributed to this production change.
