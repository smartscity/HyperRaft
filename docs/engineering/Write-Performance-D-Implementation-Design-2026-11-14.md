# Useful write notifications and immediate receipt delivery

Status: **D1 AND D2 IMPLEMENTED; INDEPENDENT SCOPED CORRECTNESS PASS**.

This is the implementation design for stage S5 of the approved
[five-stage work](Write-Performance-Five-Implementation-2026-11-14.md), following
[performance-plan D](Write-Path-Performance-Plan-2026-11-14.md#7-改造-d结果就绪才唤醒本张收条完成即交付).
S4 completed combined validation and commit
`7cb2363aed4fc67d30f616b49e9455772fb64c65` before S5 began. This document is excluded
from the S4 commit and belongs to S5.
D1 Server, affected Runtime and real typed-write integration validation passed;
the full clean build and timed comparison remain **NOT RUN** at this checkpoint.
D1 is committed as `fed249f4909690f3ff77d1a797f792cde2fd53eb` (`H_NOTICE`).
D2 Server and real typed-write/business-result validation passed independently;
D2 is committed as `6250c5545ee04ca9fbf02440cd4e68b22abe5e2e` (`H_AFTER`).
D2 timing remains **NOT RUN**.

## Scope and existing behavior

D1 removes premature receipt checks. D2 delivers the first terminal receipt
before retiring later receipts. They are separate production checkpoints with
separate correctness evidence and timed comparisons: **H_NOTICE** after D1,
**H_AFTER** after D2.

The S5 entry baseline already had per-entry Apply publication, remembered
completion notifications, indexed deadline heaps, coalesced ready receipts and
Groups, and eight-receipt retirement/delivery chunks. S5 preserves these owners
and improves the work they perform; D2 changes normal delivery to one terminal
receipt at a time. It does not introduce an INSTALL queue, a
new callback pool, per-Group workers, a public status, a wire/storage format, or
an alternative commit/Apply contract.

Owning contracts remain [Server delivery](../05-Code-Level-Design/10-Server/01-Server.md#normal-write-result-delivery)
and the [write flow](../06-Core-Flows/07-Write-Flow.md). Update those contracts with
the verified implementation; this task document does not replace them.

## Objects, ownership and patterns

| Owner | Responsibility and invariant | Change |
|---|---|---|
| `WriteReceipt` | Original-term/deadline-scoped outcome; append future; application subscription and local notification closure | Filter useful notifications and inspect initial state after subscription; retain outcome precedence |
| `WriteNotice` | At most one queued reference per live receipt; closed notices cannot requeue | Reuse unchanged coalescing and closure ownership |
| `PendingWrites` | Admission credits, receipt deadline membership, ready consumption, unique terminal removal and accounting | Own failed-registration cleanup; return after the first successful terminal retirement in D2 |
| `GroupWrites` | Group admission checks, runtime view suppliers and outcome classification | Supply live views; distinguish post-append registration failure from pre-admission rejection |
| `WriteResultStripe` | Existing admission/retirement serialization, bounded Group scheduling and delivery outside its monitor | Deliver the single collected result before continuing to later receipts |
| `WriteApplication` / Apply owners | Exact entry binding, result encoding and publication after eligible Apply progress | Retain late-subscription memory but allow subsequent infrastructure signals; no success, commit or Apply semantic change |
| `WriteRegistrationFailure` | Package-private exception identifying failed local registration after receipt creation/append attempt | Preserve original cause and cleanup evidence; no new public failure status |

| Problem | Pattern decision | Reason |
|---|---|---|
| Asynchronous result readiness | Reuse Observer and coalesced mailbox | Producers signal infrastructure work only; they never invoke user continuations |
| Terminal work and delivery | Reuse bounded pipeline and existing `Runnable` delivery command | Keep the existing owner and measured boundaries without another queue or per-receipt wrapper |
| Failure classification | Typed package-private exception | An accepted command must not be misreported as retryable admission backpressure |
| Additional State / Strategy / Factory | Not introduced | Existing receipt/deadline/lifecycle ownership already provides arbitration; no new policy variation or object graph |

No related mutable state is added to Runtime, Server or Coordinator classes.
Suppliers are method collaborators, not retained receipt fields. Any local
registration bookkeeping serves exception-safe cleanup, not a second lifecycle
state machine.

## D1: notify only when a receipt may be terminal

The registration sequence remains under the existing stripe serialization:

1. Reserve the pending-write credit and create the receipt/application binding.
2. Register its deadline and accepted/inflight accounting.
3. Create the notice and subscribe to application publication.
4. Subscribe to append completion. Failure always signals; successful append
   signals only when `application.completionPublished()` is true. That flag may
   represent Apply publication **or terminal invalidation**, not success itself.
5. Only after both subscriptions are installed, read `Supplier<ReplicaView>` and
   `Supplier<ApplyView>`. Signal if the original term no longer matches, the
   replica is not a running Leader, or Apply has failed.
6. Preserve the separate admission wake that updates the dispatcher's earliest
   deadline, even when no receipt-ready notice is needed.

Do not evaluate the view suppliers before calling the subscription method: that
would reopen the check-before-subscribe race. A publication before subscription
is remembered by `ApplyResultNotification`. `ReplicaDiagnostics` publishes its
new read model before invalidating local writes; the post-subscription check and
remembered publication together cover invalidation before reservation, before
subscription and after subscription.

Application publication before append-future publication is permitted. The first
notice may still find the append incomplete; the later successful append then
signals because publication has already occurred. Notifications remain hints:
`WriteReceipt.outcome` still performs the complete terminal decision.

### Later publication must survive an earlier consumed invalidation

The old notification implementation suppressed every publication after the first.
That loses progress when `ReplicaDiagnostics` publishes a new Leader view, a
valid new-term request reserves its result, and the preceding transition's
invalidation then reaches that reservation. The result owner can consume both
the invalidation and append-completion notices before actual Apply. Actual Apply
must publish another signal; otherwise the receipt can remain pending until its
deadline despite valid progress.

The approved D1 correction changes `ApplyResultNotification.publish` to signal
on every non-closed publication. Its `published` bit still remembers prior progress
for late subscription; it is not a terminal-delivery bit. `WriteNotice` coalesces
queued signals and permits a new signal after consumption. `PendingWrites`
retains exactly-once terminal removal. Closing detaches the subscriber, so late
publication cannot revive a retired result. No new state, enum or callback worker
is required, and user callbacks never execute from this Runtime notification.

### Registration failure after append was attempted

The receipt constructor already attempts append. Consequently, a subsequent
subscription or view-supplier failure cannot be treated as proof that the command
was not accepted. The existing broad `RuntimeFailure` admission handler must not
classify this new failure path as `BACKPRESSURE`.

| Failure boundary | Local action | External/error behavior |
|---|---|---|
| Receipt factory fails before returning a receipt | Return the reserved pending-write credit; preserve existing application cleanup | Preserve existing pre-admission `RuntimeFailure` classification |
| Receipt exists; registration/subscription/post-subscription read throws `RuntimeException` | `PendingWrites` withdraws this local registration and releases its resources | Throw package-private `WriteRegistrationFailure` with the original cause; `GroupWrites` records the failure and schedules `UNKNOWN_OUTCOME` outside the monitor |
| Registration throws `Error` | Attempt the same owned cleanup | Rethrow the original `Error`; do not turn it into a business rejection |
| An independent cleanup operation also fails | Attempt the remaining cleanup operations | Attach cleanup failures as suppressed evidence; never replace or silently discard the primary failure |

Cleanup belongs to `PendingWrites`, not to the producer or callback:

1. Withdraw the receipt's deadline membership as the unique cleanup claim when
   that membership was installed. A failed earlier registration still owns its
   initially reserved credit and application until explicitly released.
2. Close both application and notice. Both closures must be attempted even if one
   fails; closed notices cannot revive the receipt or retain a ready reference.
3. Return the pending-write credit exactly once and balance the registration's
   queue/client inflight accounting. Track which admission actions occurred so
   cleanup does not account for an uninstalled receipt twice.
4. Preserve the original exception and any secondary cleanup evidence.

If an observer admission call itself throws, its partial side effects are not
generically observable; accounting compensation in that exceptional case is
best effort and its failure evidence is retained. Do not claim arbitrary observer
failures have exact counter balance. For failures in the new post-subscription
suppliers after normal accounting, the tests must prove exact local resource and
accounting release.

**Never call `append.cancel`, undo an accepted log entry, or cancel committed
business Apply.** Closing the local result slot ends local waiting only. A later
append or Apply notification cannot generate another response for the closed
receipt. The failure response uses existing `UNKNOWN_OUTCOME`; it does not invite
an automatic retry based on a false pre-admission rejection.

`GroupWrites` must catch the typed registration failure separately from the old
factory/admission `RuntimeFailure` path. Preserve the original cause in recorded
failure evidence. The response is collected for delivery outside the stripe
monitor, as with existing admission responses; no sink is invoked during cleanup.

## D2: retire one terminal receipt, leave the monitor, deliver

`PendingWrites` may inspect several nonterminal notices under one monitor
acquisition, up to the caller's remaining examination budget. As soon as the
first receipt is successfully retired, it returns. Its result is held in the
existing per-turn delivery list, with capacity one for the normal path.

```text
result lane, within the existing turn allowance:
    under the stripe monitor:
        check that this Group identity is still registered
        examine at most the remaining receipt budget
        on the first terminal receipt:
            preserve the original outcome decision
            remove deadline membership exactly once
            close local waiting state and return credits/accounting
            add its existing delivery command and stop examining
        preserve the common epilogue: signal remaining ready receipts
        update the Group's next deadline
    outside the monitor:
        deliver and clear the one collected command
    subtract examined receipts from the remaining allowance
    repeat only while productive and within the allowance
```

Keep the existing bounds of 64 examined receipts per selected Group and 16 Group
selections per turn. Count examinations, including nonterminal notices, rather
than only successful responses. Keep ready/deadline scheduling and coalescing;
do not scan all requests. Do not allocate a new result object or list for each
receipt. The shutdown path may retain its bounded collection of remaining
deliveries and execute them outside lifecycle/stripe monitors.

Stopping at the first terminal receipt must not bypass the common
`!ready.isEmpty()` wake epilogue. Otherwise, after a Group consumes its 64-receipt
turn allowance, remaining ready receipts could wait until a deadline instead of
being rescheduled. Use a common epilogue or equivalent guarded exit. A regression
test must complete more than 64 ready receipts across turns using notifications,
without waiting for their deadlines, while retaining the 16-Group fairness bound.

The existing `WRITE_RETIRE_*`, `WRITE_RETIRE_DELIVERY_ENQUEUE` and
`WRITE_RESULT_DELIVER` observations remain associated with the same receipt.
The one-element list is a local handoff to the delivery phase, not a new worker
queue. Timing documentation must not describe it as an additional asynchronous
queue.

## Races, callback isolation and semantic boundaries

- `PendingWrites` remains the unique terminal owner. READY, timeout and term
  change all feed the existing outcome rule; successful deadline removal is the
  unique claim for terminal cleanup. No second CAS-based completion state is
  introduced.
- Preserve existing outcome precedence, including append failure, qualified
  success/result encoding failure, Apply failure and unknown outcome. Success
  checks the original term, running Leader, published Apply progress and deadline
  **when the terminal decision is made**. No new guarantee is added about the
  later time at which the sink actually executes.
- Sinks and `CompletableFuture.complete` stay outside State, protocol and storage
  workers, and outside the stripe monitor. Synchronous future continuations can
  block the result lane; D2 does not claim to eliminate that waiting.
- A callback may submit another write, unhost/unregister a drained Group or stop
  the tracker. Check Group identity again after each callback before resuming
  retirement. Preserve the existing managed-executor self-close behavior.
- Credits return before delivery, allowing callback reentry. Pending receipts
  remain bounded; normal delivery adds at most the in-progress delivery per lane,
  without a new accumulation queue. User retention of returned values is outside
  the receipt owner's lifetime.
- If a callback stops the tracker, the already decided receipt retains its
  result. Other receipts not yet decided follow the existing stop rule; do not
  pre-decide the old chunk's later receipts merely to preserve their old timing.
- Callback exceptions must not prevent subsequent deliveries. A slow callback
  must not retain the admission monitor or prevent later business Apply.

## Independent verification and adoption

| Checkpoint | Required correctness evidence | Measurement |
|---|---|---|
| D1 / H_NOTICE | Useful-notice behavior; all subscription/term orderings; failed-registration cleanup/classification; existing result semantics | Compare against S4 and unchanged H/J controls using the common qualified harness |
| D2 / H_AFTER | First-terminal delivery; bounded nonterminal examinations; reentrant lifecycle, credit and callback isolation; same outcome rules | Compare against H_NOTICE and unchanged H/J controls; do not infer D2 benefit from D1 |

Required deterministic cases:

- Normal admission and successful append before publication do not queue a ready
  receipt; append failure still signals promptly.
- Publication before subscription and before append-future publication cannot
  lose completion. Cover term/lifecycle/Apply failure before reservation, before
  subscription and after subscription; view reads occur after installation.
- A valid new-term reservation receives the preceding transition's invalidation,
  consumes it and the append notice, then real committed Apply signals again and
  produces exactly one success. Capture the old implementation's deterministic
  failure before applying the Runtime notification fix.
- Throw independently from each post-subscription view supplier. Verify empty
  pending/deadline/ready state, reusable capacity, detached local application,
  uncancelled append and no duplicate late response. A supplied `RuntimeFailure`
  must produce post-append `UNKNOWN_OUTCOME`, not `BACKPRESSURE`.
- Inject secondary cleanup failure: other cleanup attempts proceed and primary
  cause/suppressed evidence survive. An injected `AssertionError` is cleaned up
  and rethrown as the same Error, not converted to a wire status.
- Several ready receipts: one normal drain retires at most the first terminal
  receipt. Nonterminal examination consumes budget. READY/timeout/duplicate
  notices release one credit and generate one result.
- Callback throw, reentrant write, unregister and stop; early-deadline wake,
  Group fairness and saturation remain bounded.

Real-entry coverage reuses `TypedWriteIntegrationTest` and
`TypedBusinessResultIntegrationTest`: success after Apply, step-down, timeout and
late Apply, original-term fence, shutdown, encoding/Apply failure, and callback
execution off State. Strengthen the existing 32-ready-receipt test to observe
31 remaining receipts at the first delivery; merely asserting more than zero
also passes the old eight-receipt implementation.

Run targeted failure/ordering tests, the full Server suite and real
typed-write/business-result integration for each checkpoint. D1 also runs the
affected Runtime Apply/result suites; D2 changes only Server retirement and
delivery, so its affected scope does not add a Runtime rerun. Preserve failure logs and exact source identity. The final combined
build, probe qualification and Actions matrix remain separate gates.

D2 increases monitor acquisition frequency for terminal receipts. Adopt it as a
performance improvement only if E2E/P99 and CPU/allocation evidence supports that
conclusion. Preserve bilingual overview and positions 1–12/substeps, distinguish
waiting from own work, and retain unknown attribution. Do not add overlapping
spans or transfer diagnostic time directly into agent-free E2E. No speedup is
claimed by this design document.

## D1 checkpoint evidence

The implementation follows the approved scope above. The lost-notification case
first failed against the original Runtime notification (one test, one expected
failure), then passed after the repeated-publication fix. Final scoped runs:
Server 51, affected Runtime 14, real typed-write/business-result integration 43;
all passed with zero failures/errors/skips. These 108 final executions exclude
the retained earlier failed runs and are not a full repository build.

[Verification, raw logs/XML and source hashes](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d1/verification.md)
and [architecture/source review](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d1/source-review.md)
separate actual tests from the two read-only reviews. D1 is committed as
`fed249f4909690f3ff77d1a797f792cde2fd53eb` and awaits the H_NOTICE comparison.
D2 has an independent implementation and evidence checkpoint below.


## D2 checkpoint evidence

The stricter real-entry first-delivery test first failed on H_NOTICE: the first
callback saw 24 of 32 receipts pending, exposing the old eight-receipt cleanup
chunk. The D2 implementation now delivers after the first terminal cleanup, and
the same test observes exactly 31 pending. Both ready and expired receipts stop
at one successful terminal removal; neither path skips the remaining-ready wake.

Final D2 scoped runs passed: **60 Server + 44 typed-write/business-result
integration = 104 executions**, zero failures/errors/skips. The initial six
failures in the new deterministic fixture came from starting State before Replica
recovery construction; correcting fixture startup ordering required no production
change. All failed runs remain alongside the final evidence.

The deterministic real-State/storage fixture verifies 64 examined receipts per
Group, 16 Group selections per turn, quiet-Group fairness and a 340-receipt tail
that completes next turn. A real three-node 129-receipt backlog completes through
notifications well before its 2-minute deadlines. Reentry, returned credit,
throwing callbacks, unregister/replacement and callback-triggered stop also pass.

[Verification, raw logs/XML and source hashes](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d2/verification.md)
and [architecture/source review](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d2/source-review.md)
separate execution evidence from review. Root's read-only review and implementation
self-review passed. D2 is ready for its own H_AFTER checkpoint; the final combined
build and independent timed comparison remain **NOT RUN**, and no speedup is claimed.
