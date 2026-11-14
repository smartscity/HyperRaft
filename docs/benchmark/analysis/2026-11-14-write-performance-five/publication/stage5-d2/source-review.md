# D2 source and architecture review

Status: **PASS for this bounded source review**. This is read-only review
evidence, separate from executed test logs and timed measurement.

- Root reviewed the two production files: ready and deadline paths share the
  first-successful-terminal limit and common remaining-ready wake. Normal
  retirement cannot fall through and collect a second expired receipt.
- Root reviewed all five affected Java files and the real 129-request backlog
  integration entry; 2-minute request deadlines cannot explain its prompt progress.
- Root reviewed the deterministic stripe-test design: 1,300 hot receipts and
  one quiet Group exercise the 64-receipt selection limit, 16-selection turn,
  and 340-receipt next-turn tail; the 2-minute deadline excludes timeout progress.
- Implementation self-review retained ownership: `PendingWrites` owns deadline
  membership and terminal cleanup; `WriteResultStripe` owns serialization,
  bounded Group selection and delivery. No new retained state, queue, executor,
  public API, wire/storage format or cross-module responsibility was introduced.
- Delivery commands and the existing coalesced Observer/mailbox are reused.
  No additional State, Strategy or INSTALL abstraction is needed because the
  terminal policy and owning lifecycle do not change. The existing one-item
  local list is reused through the turn, not allocated once per receipt.
- Retirement releases credit/accounting before delivery. The monitor is released
  before the callback, and Group identity is checked before further work. Stop
  keeps the decided result and retires remaining undecided receipts using the
  existing unknown-outcome rule without cancelling committed Apply.
- All seven retirement observation boundaries retain their existing receipt
  association and meanings; this local list is not an asynchronous dispatch hop.

The source review does not establish a latency, CPU or allocation improvement.
Each terminal now reacquires the monitor before the next retirement. A slow
callback can still block its shared result lane; no new callback pool was added.
The final common-harness build and H_NOTICE/H_AFTER timing remain separate gates.
