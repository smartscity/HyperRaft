# Stage 4 Transport/Aeron verification

Scope: compatible caller-driven peer duties, bounded publication attempts and generation-scoped native lifetime. This is source/build/correctness evidence; it is not a timed Benchmark result.

## Ownership and compatibility

- Additive `DrivenPeerTransport.openDuty(PeerInbound, Runnable)` returns `PeerTransportDuty.poll(int)`, `drain(int)` and `nextDeadlineNanos()`. Existing PeerTransport providers keep their original interface/default methods.
- `AeronPeerDuty` owns the assembler and the single-caller gate. Poll and drain reject concurrent/recursive calls, propagate unexpected failures and preserve fragment ABORT. Deferred native release runs only after active native use ends.
- `AeronPeerGeneration` owns a selected mode, native handles and release outcome. Each legacy task captures its generation. Legacy start can reopen only after successful prior native release; an old queued task, late failure or failed release cannot touch/authorize a replacement. New driven mode is single-use; close before any opening retains the former no-op behavior.
- `AeronPeerOutbound` keeps one count-bounded priority queue. The same PendingSend identity retains immutable frame/future/original expiry/admission order; only its eligible retry time changes while dequeued. Blocked sends retry after 100 microseconds, capped by original expiry. Fresh or quota-unattempted work remains eligible and queue-head lookup avoids scanning every blocked send.
- Existing credits, frame leases, cancellation, queue observation counts and success meaning remain unchanged. Success still means local publication, not remote delivery, durable ACK, commit or Apply.
- `AeronPeerWakeup` holds a pre-bind/pre-park wake permit for legacy execution. No executor, thread pool, per-Group worker, production diagnostic hook or alternate wire format was added.
- Existing `AeronFrameSender.trySend/claim/offer`, positive BufferClaim commit/offer boundary, Frame constructor and close remain unchanged for Benchmark instrumentation.

Pattern review: additive capability/Adapter, one Composite duty, centralized lifecycle State transitions and a generation/resource owner are applied. The bounded priority queue stays inside its existing accepted-send owner. No generic Manager or Runtime/Server protocol state was added to Transport.

## Executed validation

Java home: `/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem`.

```text
./gradlew :hyperraft-transport:test :hyperraft-transport-aeron:test --console=plain
```

| Run | Actual result | Evidence |
| --- | --- | --- |
| Initial implementation | BUILD SUCCESSFUL 11s; Transport 53 + Aeron 30 PASS | initial.log, initial-xml, initial-summary.json |
| Additional fairness/wakeup/failure gates | BUILD SUCCESSFUL 7s; Transport unchanged, Aeron 34 PASS | final.log, pre-compat-xml, pre-compat-summary.json |
| Legacy restart compatibility refinement | BUILD SUCCESSFUL 8s; Transport unchanged, final Aeron 36 PASS | generation.log, final-xml, final-summary.json |
| Final unique set | 89 PASS; 53 Transport + 36 Aeron; zero failures/errors/skips | final-summary.json |
| Whole Stage 4 Server/Runtime integration | Separately owned by root and Runtime agents | Not claimed by these module suites |
| Timed Benchmark | NOT_RUN in this subtask | Final Actions comparison remains separate |

Counts are unique final cases, not the sum of repeated suite runs. The final invocation reports Transport UP-TO-DATE: its 53 tests executed initially and its emitted implementation bytecode remained unchanged; Aeron final 36 tests executed against the generation refinement.

## Safety coverage

- Existing complete Transport/Aeron suites, including claim abort, direct/fragmented native wire equality, backpressure, original timeout, cancellation, callback reentry, active-offer close, throwing observation and credit release.
- Driven open submits no hidden peer task; duplicate active modes and driven reuse are rejected. Positive input/output allowances are respected.
- Native claim and fragmented offer deliver unchanged bytes under caller-driven polling; inbound ABORT is retried and successful admission is not duplicated.
- Single-caller guard, concurrent poll/drain rejection, reentrant close, deferred release and original-failure suppression.
- Controlled-clock attempt quota, stable fairness across peers and same-target successors, fresh send readiness, blocked-send non-spinning, original-expiry priority and exact admitted/drained/rejected counts.
- Wake before binding and immediately before park.
- Legacy restart after close, close-before-start, executor rejection, stale queued task isolation, actual blocked native poll preventing premature restart, and failed resource release refusing restart.

The queue's 100 microsecond retry interval is a scheduling bound, not an OS wake latency guarantee. No latency, CPU, allocation or throughput gain is asserted until the comparable final measurement.
