# D1 source, architecture and design-pattern review

Status: **PASS, scoped read-only review**. The root reviewer and independent
`design_pipeline` reviewer both reported no remaining blocker for the final D1
production behavior. These reviews are not execution evidence; the actual
51 Server, 14 affected Runtime and 43 typed integration results are recorded in
[verification.md](verification.md). The reviewed files and source snapshot are
identified in [source-hashes.json](source-hashes.json).

## Ownership and safety

- `WriteReceipt` retains original-term/deadline outcome decisions. Its new view
  suppliers are evaluated after both subscriptions are installed and are not
  stored as new mutable receipt state.
- `PendingWrites` still owns credits, deadline membership, ready consumption,
  accounting and unique retirement. Its failed-registration cleanup ends local
  waiting only; it does not cancel append or committed Apply.
- Package-private `WriteRegistrationFailure` separates a failure after append
  was attempted from a pre-admission Runtime rejection. The former maps to
  existing UNKNOWN_OUTCOME and retains its cause; Error is not converted into
  a wire result. Cleanup exceptions are suppressed without replacing the cause.
- Application-publication memory and mailbox coalescing are separate. Repeated
  infrastructure publication repairs the consumed-invalidation/actual-Apply
  race. Closing detaches notification, while the receipt's existing deadline
  removal still owns exactly-once terminal delivery.
- State/protocol producers only signal infrastructure work. User sinks and
  synchronous future continuations remain off those workers and outside the
  stripe admission monitor. No new result pool, Group thread or INSTALL queue
  is introduced.

## Pattern and boundary review

Reuse Observer, the bounded coalesced mailbox, and the existing terminal pipeline.
Use a typed internal exception for an existing semantic distinction; do not add
a public status or broad event bus. No extra State/Strategy/Factory is needed:
there is no new policy choice or object graph, and terminal state already has a
single owner. No core class gained three related mutable fields. No new module,
public method, wire type, persistent format or durability boundary was added.

The ordinary D1 change does not alter D2 chunking, receipt turn budgets or its
remaining-ready epilogue. The D2 design explicitly requires preserving that wake
and testing more than 64 ready receipts across turns, as well as real first-result
delivery before the other 31 receipts are retired. Those tests and that change
are **NOT RUN / NOT IMPLEMENTED** in D1.

## Limits retained

- If an observer admission method itself throws partway through its side
  effects, compensation is best effort; the review does not claim transactional
  metrics for arbitrary observer failures. Primary/suppressed evidence remains.
- Slow callbacks can still delay other work on their result lane. Neither this
  review nor the tests prove that the measured N3/N5 gap is eliminated.
- Term/deadline checks remain decision-time checks, not a new promise that the
  later sink invocation precedes a deadline or step-down.
- The scoped tests and reviews are not full Raft correctness proof, final clean
  build qualification, or a performance-adoption result. Benchmark: **NOT RUN**.
