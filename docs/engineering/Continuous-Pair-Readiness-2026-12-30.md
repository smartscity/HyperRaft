# Publication and peer readiness across a durable prefix

## Design and safety review

One optional event-driven policy, selected on the coordinated two-flight
pipeline. Use the existing inbox, active storage operation and per-peer
windows as the ready set. Do not mirror their mutable cursors. Events are
the live quorum decision and a validated reply freeing the exact prefix.
There is no extra wake, deadline, speculative second local operation,
transport queue or background thread.

* The inbox inspects at most two complete 32-entry batches under its
  admission monitor. Both term pins and independent 48 KiB ceilings
  must pass before either transfers. A pending ordinary read may allow
  this whole pair in place of an already due standalone commit. No single
  substitution, no waiting for arrivals, no repeated substitution before
  the read service pass. Snapshot deferral protects the pass immediately.
* An accepted publication remains the sole owner of both batches while
  the worker is active. Only a validated exact previous data response may
  expose that publication to the newly empty window. Recheck term, cursor,
  identity, durable predecessor, credit and snapshot status. Use the
  correlated request's last immutable entry for the prefix term. No
  blocking lookup from the protocol thread. Report the old durable
  commit, issue two independent requests and retain existing timeout,
  rejection and retry behavior. Late, partial or excess claims fall back.
* No ready-set action can change commit eligibility. The same dispatcher
  qualifies the current-term durable majority. The worker samples only
  previously durable indices before sealing the journal frame. Later ACKs
  enter the next decision. No mutation of frozen bytes. Local failure,
  stepdown or shutdown settles existing owners. Read barriers, ordered
  Apply, retry identity, deduplication, snapshot recovery and receipts
  retain their original boundaries.

Use a single immutable batch value and queue state transitions instead of
a new persistent queue or a second scheduler. Extra state is constant
per Group plus bounded temporary references to 64 already admitted
requests. No extra payload retention outside existing peer and storage
limits. No public, wire, persistence or Core change.

[English report](../benchmark/analysis/2026-12-30-media-continuity/final-report.en.md) · [中文报告](../benchmark/analysis/2026-12-30-media-continuity/final-report.zh-CN.md)
