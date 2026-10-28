# Control process timeout evidence follow-up

## Latest verified result

Source `8a5fce18fa4650b2dd6581680ae2b09e0360ddf9` is IMPLEMENTED /
LOCAL_VERIFIED / CI_VERIFIED. Quick run `40726327428` passed 692 Java tests
including 198 integration and all 153 gates; Build run `40726328238` passed
Maven, Gradle and both signed offline rehearsals (656 tests each). All final
results have zero failures/errors/skips, on first attempts for this source.
[Full remote evidence and artifacts](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md).

The deterministic publication, admission and view regressions fail with their
old behavior and pass with the corrected owners. HTTP request consumption is
contract-verified; the exact historical TLS stall mechanism remains unproven.
Earlier recovery/TIMEOUT_NOW failures are not silently attributed to these fixes.
No new timed Benchmark ran; the historical 849 ms write outlier remains unexplained.
The sections below retain the investigation sequence and intermediate statuses.

## Leadership view publication race

Source `2bda727`, snapshot job `122941331819`, observed retryAdmission ALLOWED
with resolution UNRESOLVED in `LeadershipControlTest`. The view reads an intent,
then work activity, then the reservation holder separately; a recovery can publish
its durable resolution and release admission between these reads. The returned
view can combine an old intent with a new admission state.

Ownership/design gate: the existing LeadershipTransferLedger already serializes
durable intent publication and reservation release. It should return an immutable
intent/blocker pair under that same monitor. Control then projects that pair and
separately samples activity. No protocol, persistence, wire field or send budget
changes are needed. This is a snapshot Value Object, not a new state owner. A
controlled test pauses the existing view between its intent and activity reads,
publishes release through the ledger, and verifies a coherent conservative view.
The controlled test fails on the old projection with BLOCKED expected / ALLOWED
actual, then passes with the ledger snapshot. Final local verification of the
admission and view changes: 128 Control tests plus four real integration cases,
zero failures/errors/skips in 2m 5s. Three admission regressions also failed on
the old owner; five admission cases now cover resubmission, global/Node bounds,
stale cleanup and caller cancellation. Remote verification follows.

## Rebalance completion publication race

Adjacent admission review: a result callback can resubmit before the worker's
finally block releases its old admission. `ActiveRebalances` must reclaim an
already-completed entry before same-target deduplication and capacity checks.
The existing synchronized owner and identity-checked release retain both Group
and Node limits; the former worker's later release cannot remove a replacement.
No new queue, retry policy or state field is needed. Deterministic callback tests
cover successful/failed resubmission and stale cleanup versus new admission.
Reclaim only owner-published terminal results; cancellation of the public future
alone must not free a still-running worker admission. Reclaim is a bounded scan
of the existing active domain collection, with no pending work queue.

Source `ebc64d3`, release job `122931960356`, independently reproduced
`RebalanceExecutorTest#learnerMigrationConvergesAfterCatchUpWithoutPrematureRemoval`:
the future returned successfully but the status remained ACTING. Inspection shows
`GroupRebalanceOperation` completed the future before publishing terminal status.
This is a separate confirmed ordering defect, not an explanation of the HTTP
timeout, the historical recovery failure or the 849 ms write tail.

Ownership/design gate: retain target, future and diagnostic phase in the existing
operation object. Serialize state transitions on that object, elect one terminal
outcome from the existing phase, publish the immutable terminal status first,
then complete the future outside the monitor. Observations/retries cannot overwrite
a terminal status. Never execute inline future callbacks under the operation lock:
callbacks may enter ActiveRebalances while shutdown holds its admission lock.
No extra mutable field, protocol state, worker or public API is needed. The existing
Value Object and operation lifecycle suffice; a new State hierarchy would add no
distinct behavior to these diagnostic phases. Verify callback-visible success,
typed/unexpected failure, terminal absorption and competing completion/shutdown.

All four publication regressions fail on the old implementation and pass after
the correction. Final local run: 122 Control tests and three actual recovery/
process-fault integration cases, zero failures/errors/skips, 1m 42s. No test
deadline or success assertion was relaxed. Remote corrected-source validation
follows; this local result is not full CI proof.

## Confirmed live failure and compatible HTTP correction

Source `e5a338a`, release job `122905943586` in run `40713818502`, failed repetition
6 at request index 17. The complete pre-deadline child dump shows all eight Admin
workers idle in their bounded queue and HTTP-Dispatcher in selector wait; the
parent HttpClient selector is waiting and its workers idle. This is not the
earlier incomplete-upload/drain stack. It demonstrates a stalled exchange while
the application handlers are idle, not a Raft operation or saturated HTTP worker.
The exact JDK/TLS buffering race is not proven by this snapshot alone.

Code inspection confirms that early rejection routes never consume their bodies
before replying. The [JDK HttpExchange contract](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.httpserver/com/sun/net/httpserver/HttpExchange.html)
recommends consuming the request before closure and warns that otherwise the
connection may become unusable for subsequent exchanges. Move bounded request
consumption before sending a final response, including bodyless rejection paths.
The existing 16 KiB JSON limit, status/body and authorization ordering remain;
unread oversized bodies disable connection reuse rather than being drained
without a bound. This addresses a confirmed connection-lifecycle hazard; it is
not a claim that every historical timeout has the same cause.

Ownership review: package-private `AdminRequestBody` owns the existing bounded
JSON read and bounded discard policy. `AdminApiHandler` delegates body work and
retains routing/error mapping. The component is stateless between requests and
uses the existing ObjectMapper; no protocol state, worker, queue, public API or
format changes. This is a concrete HTTP adapter, not a new strategy framework.
Verify empty/exact-limit/oversized/invalid bodies, status and reuse behavior,
the unchanged real TLS rejection repetitions, and complete remote correctness.

Local correction verification: all 116 Control tests plus 11 integration
invocations (eight rejection lifecycles, Control Admin and both Rebalance process
cases) passed in 1m 59s, zero failures/errors/skips. Three new real-HTTP request
policy tests cover empty/exact-limit/oversized ignored content, connection-close
signalling and unchanged JSON type/shape/size rejection. Architecture review:
bounded consumption is owned by the HTTP adapter; routing/auth/error mapping and
Raft durability/state are unchanged. The first corrected-source Build run `40718369237` passed Maven and both
rehearsals, but Gradle failed the independent
`RebalancePlanRecoveryAeronTest` final COMPLETED assertion (line 114). Its old
Gradle job did not retain XML, so the actual returned operation state is unavailable;
this failure remains UNKNOWN, not attributed to HTTP. The existing CI workflow
now retains Gradle XML/HTML and Maven Surefire evidence with `if: always()`.
No new timed Benchmark was run.

An additional raw-socket regression verifies response ordering: removing the
pre-response body consumption makes the assertion fail; restoring it passes all
117 Control tests. It is a deliberately incomplete upload used only to prove
the ordering contract, not to reproduce the complete-body TLS race. A separate
oversized-JSON regression sends only the first 16 KiB + 1 byte of a larger
declared body and requires an immediate 400/Connection-close response. The
HTTP adapter skips a second discard once its read policy has disabled reuse;
no extra per-request state or new lifecycle abstraction is introduced.
Final local verification passes 118 Control tests and nine integration invocations
(eight TLS lifecycles plus Rebalance recovery), zero failures/errors/skips in
1m 30s. The historical recovery failure did not reproduce locally; it is not
claimed fixed. Corrected-source full remote verification follows.

Source `5ffc2ab` verification was not all-green: snapshot rehearsal reproduced the
blocking complete-body rejection timeout; release rehearsal failed while waiting
for exactly one delayed TIMEOUT_NOW (before process termination, not while
electing a restart Leader). The latter generic `views=[]` message describes the
fixture's default Group, not the two governed Groups used by this test.

Next diagnostic ownership: one test-owned bounded ManagedExecutor observes only
the blocking request, on the existing test thread, after three seconds. A latch
ends observation promptly on normal completion; the observer never resends,
cancels or changes the HTTP request. It closes before fixture teardown. This
retains the original blocking call path while obtaining pre-timeout child stacks.
For TIMEOUT_NOW, preserve the 30-second/exactly-one condition and include actual
Group views, delayed count and read-only operation state on failure. No election
budget or production retry change is justified by the current evidence.

Because the complete-body timeout has recurred across different hosted sources
but remains intermittent, the rejection regression uses eight fixed repetitions
with independent process/client lifecycles, each retaining 32 requests and the
same ten-second request deadline. This expands connection-lifecycle correctness
coverage; it does not emit performance metrics or retry a failed invocation.
Every failed repetition remains a test failure and retains its diagnostic output.

Scope: continue the unresolved correctness risk from the Benchmark acceptance;
no additional timed Benchmark, deployment or protocol change. The historical
release rehearsal on source `0a2d232`, run `40461393788`, attempt 1 timed out at
the legacy Drain HTTP call. Its original artifact `12714193944` was downloaded
on 2026-10-28 and SHA-256 verified as
`5369b691fd5eed69c77b2270a7077236a4ddd01c59b6fd2089e641913b2e15b0`.
The XML contains `HttpTimeoutException` and an empty child-process diagnostic
tail. The same-source retry passed. Historical cause remains UNKNOWN.

## Ownership and implementation gate

Owning API: [Control Admin API](../05-Code-Level-Design/12-Control-Plane/05-Admin-API.md)
and [S2 plan API](../05-Code-Level-Design/12-Control-Plane/19-Rebalance-Plan-API.md).
The enabled S2 legacy Drain route checks local authorization and immediately
rejects with UPGRADE_REQUIRED. There is no Raft operation on that branch; an empty
exception log does not establish whether the request reached the handler.

`RebalanceControlProcessFixture` continues to own child lifetimes and HTTP calls.
A test-only `ProcessThreadDump` owns bounded JDK attach-command execution and its
result. Capture occurs on the existing caller thread after an HTTP timeout,
before fixture teardown. No worker pool, server state, request payload, credential,
system-property inventory or mutation retry is added. The original exception
must propagate even if capture fails. Capture can perturb a hung process, so it
is failure evidence only, never a performance measurement.

| Problem | Pattern candidate | Decision |
|---|---|---|
| JDK thread-dump command and lifecycle | Adapter / lifecycle owner | Test-only component owns command cleanup, deadline and bounded output |
| Capture outcome | Value Object | Explicit status and bounded text, no success inferred from absent output |
| Fixture failure hook | Existing fixture composition | Delegate on typed HTTP timeout; preserve the original exception and request count |
| Recovery/retry | Strategy / State | Not introduced: there is no new recovery policy or protocol transition |
| General diagnostic framework | Facade / Observer / Builder / Factory | Not introduced: one concrete test-boundary capture needs no registration or configurable object graph |

Verification: actual child JVM thread capture; exited target; excessive command
output; stuck command timeout; unchanged real TLS/HTTP Rebalance process tests.
Store evidence through existing JUnit XML/text artifact retention. Keep actual
local/remote outcomes and remaining environment prerequisites separate.

## Historical first diagnostic-only implementation and review

`ProcessThreadDump` limits child command output to 65,536 bytes and collection
to three seconds, followed by at most one second waiting for forced command
cleanup. It never terminates the target JVM. Parent evidence is capped at 128
threads, 32 frames each and 65,536 characters. Only the typed synchronous HTTP
timeout path invokes capture; the same original exception is rethrown without a
request resend. Existing concurrent asynchronous acceptance calls remain unchanged.
Future timeouts in those direct calls do not yet invoke this fixture hook.

Before changes, both existing Rebalance process tests passed in a 1m 6s Gradle
run. After changes, four actual child-JVM capture tests plus both unchanged real
Control process tests passed in 49s: 6 tests, zero failures/errors/skips. The old
HTTP timeout was NOT_REPRODUCED, not fixed or explained. Full current-source
remote verification is pending. This change is failure-evidence hardening only.

Architecture/pattern review: the Adapter owns attach-command cleanup and bounds;
the immutable capture value reports completeness; the fixture retains process
ownership and original failure semantics. No production code, dependency,
protocol state, worker pool, wire/API format or durability rule changed. No new
State/Strategy is needed because no recovery policy was added.

[Retained local and historical evidence](../benchmark/evidence/2026-10-28-control-timeout/sha256.json)
is separate from [prior remote acceptance](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md).

## Historical first remote follow-up and rejected hypothesis

Source `5dd8830` passed Quick correctness and Gradle/release rehearsal, but Maven
and snapshot rehearsal run `40701438183` both timed out in the existing
`ControlAdminAeronAcceptanceTest` legacy Rebalance rejection (line 266). No retry
has been used to erase these failures. The new diagnostic-command tests passed
on all those runners.

A controlled partial-upload experiment withheld the final byte of the request.
Its live child dump shows `AdminApiHandler.handle -> HttpsExchangeImpl.close ->
ExchangeImpl.close -> LeftOverInputStream.close/drain -> SocketDispatcher.read0`.
That is evidence of waiting for an incomplete upload, not yet proof of the
full-body CI failure. Explicitly closing the response stream before exchange
cleanup did not make this experiment pass and the production edit was reverted.
Local JDK 21 `Exchange.sendRequestBody` waits for `sendBodyAsync` before invoking
`getResponseAsync`; the unfinished publisher therefore also prevents the client
from consuming the response. This experimental test was replaced, not weakened
into a passing claim. Its red logs remain as investigation evidence only.

Next verification uses complete `{}` bodies for 32 consecutive real HTTPS
rejections, followed by health on the same client. The final regression alternates
16 original blocking `send` calls and 16 diagnostic `sendAsync` calls, preserving
coverage of both client entry points. The actual in-process legacy
rejection test now captures parent threads after five seconds without changing
its original ten-second HTTP deadline or sending another request. This places
live HTTP worker evidence before client cancellation, rather than inspecting
already-idle threads after timeout. No production fix is currently claimed.

The complete-body acceptance and existing Control Admin acceptance passed locally
in 1m 43s (2 tests, zero failures/errors/skips), with 32 consecutive real rejection
responses and subsequent health. The new test does not emit TPS/latency rankings
and is not a benchmark. The production tree is unchanged. Source `5dd8830` Quick
artifact independently totals 669 tests / 190 integration / zero failures/errors/
skips, but its separate Build workflow has two genuine HTTP-timeout failures;
overall current correctness acceptance is not called green on that evidence.
