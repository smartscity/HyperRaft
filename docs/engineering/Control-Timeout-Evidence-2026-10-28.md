# Control process timeout evidence follow-up

Latest source `5ffc2ab` is not all-green: snapshot rehearsal reproduced the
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

## Local implementation and review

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

## First remote follow-up and rejected hypothesis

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
