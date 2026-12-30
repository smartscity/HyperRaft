# Coordinated write service, 2026-12-27

## Ownership

* Use the transport-owned shared media thread and peer poller as a bidirectional
  handoff. The poller notifies the media driver after successful publication.
  The driver notifies the poller on progress. Producer signals and watchdogs
  remain. Neither direction grants protocol credit. An abort retains input.
  Keep overrides, external drivers and conservative dispatch unchanged.
* Keep one dispatch owner. Completion can wake a roster wholly blocked on
  follower writes. Preserve heartbeat and read cadence for other rosters.
  Observe a matching duplicate-tail ACK ahead of a waiting carrier without
  bypassing votes, control, wrong terms or untracked read probes.
* Carry a qualified prefix when the next full reservation already exists.
  If a tail commit is already queued, allow exactly one contiguous reservation
  to join until storage claims the operation. Dispatcher binds and retains
  receipts before handoff. The worker forces either the standalone commit or
  one combined append qualified only through the old tail. A single atomic
  decision fixes ownership. No grace period. If storage wins, normal tail
  commit and subsequent ordered append remain. No I/O on protocol or poller.
* Use bounded committed reads on the State stripe without changing per-entry
  execution or failure position. Drain issued receipt prefixes without
  repeatedly rebuilding the same view for every incomplete command.
* Gate on races, cancellation, failure before and after force, epoch/term
  fencing, read barrier, duplicate replies and full history after catch-up.
  No new public API, role, worker, durable schema or wire format. Keep the
  existing journal generation limit. No unbounded ready or inflight queues.

## Implementation review

The opt-in `hyperraft.experimental.coordinatedWrites` policy was evaluated
on top of the nine switches in the parent launcher. No production defaults
were changed. The local account comparison launcher enables this experiment.
The ten-switch run includes receipt inspection in the benchmark adapter, so
its throughput change cannot be attributed solely to the engine.

* **Transport.** The shared embedded driver's idle strategy gets one producer
  hint after positive publication. Each side registers before testing a pending
  bit. Early signals coalesce. The media watchdog backs off from 32 to 250 µs
  for timer and UDP work. The subscription poller retains its 1 ms watchdog.
  Existing overrides, external drivers and ABORT/retry retain their owners.
  Driver progress never acknowledges a log position.
* **Replica.** The dispatcher owns the reservations, pending operation and
  callbacks. A single tail slot contains an immutable fallback command and an
  atomic reference. Replacing the reference once transfers the bound batch.
  The worker atomically removes one command. The writer never polls a queue
  for potential future requests. Term changes and destructive operations still
  cross the existing barrier. Same-term ACKs must match tracked flights.
  Joining cannot qualify the newly appended suffix. The previous commit is
  published only after force. A stop rejects receipts and drains accepted I/O.
* **Apply and result.** Up to 32 already committed entries share a bounded
  read. A miss falls back to the existing point read. State order and the exact
  failure position remain authoritative. A poll sweep can delay observation of
  newly ready results to the next pass. Success separately rechecks leadership,
  term, deadline, commit, applied index, request identity and result coding.
  The append future means local durability, never business completion.
* **Bounds and patterns.** A Strategy decorates an existing idle loop. A
  one-shot Command owns the storage handoff. Neither needs a thread, ring,
  message type, persistent layout or public API. A second reservation cannot
  bind against an occupied slot. A joined slot reuses the existing payload
  allocation and byte credits. The read cursor retains at most 32 references.
  No dedicated per-group executor or copied journal is introduced. Exact
  retained heap per group was not measured. A new global scheduler was
  rejected because it would mix protocol and media ownership.
* **Instrumentation.** The optional dispatcher submission stamp on a successful
  join follows ownership transfer and may trail worker acquisition. The
  diagnostic overlay instead brackets the atomic attempt and verifies that
  persistence actually ran. It never counts a submission as a durable index.

[English report](../benchmark/analysis/2026-12-30-media-continuity/final-report.en.md) · [中文报告](../benchmark/analysis/2026-12-30-media-continuity/final-report.zh-CN.md)
