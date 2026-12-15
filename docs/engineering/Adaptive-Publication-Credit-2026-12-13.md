# Adaptive publication credit

## Decision before implementation

Keep the [fixed pipeline](Write-Pipeline-2026-12-13.md) as a control.
The earlier local comparison found a higher preloaded P99 and a longer
admission-to-send interval in a separate diagnostic population. Neither
observation isolates ACK pacing. Change only the decision to defer the
next physical append, with an independent assembly-time opt-in gated by
the existing pipeline. No new wire, disk, quorum or client contract.

The structural screen covered 680 production Java files at the start of
this change. It found no screened runtime, server, Aeron or file imports
in Core or Consensus and no no-argument linked blocking queue construction.
This is a targeted structural check.

| Priority and review categories | Object and boundary |
| --- | --- |
| P0 B G K M | The replication session owns peer identities, ACK validation and retries. Existing membership and commit owners alone decide real progress. An offer never proves durability. |
| P1 A C D E N O | A dispatcher-owned credit selects the pacing policy. Keep the learned interval and cached eligibility together. No new timer, worker, unbounded history or repeated polling of every peer. |
| P1 F H L | Assembly selects one credit shared by the append and replication flows. The existing peer adapter returns its send stage. A failed, cancelled, incomplete or unobservable offer cannot justify adaptive pacing. |
| P2 I J P | Use the monotonic clock and an explicit bounded estimator. No protocol counters, tracing dependencies or benchmark-specific branches. |

## Pattern opportunities

| Problem | Candidate | Decision |
| --- | --- | --- |
| Fixed and adaptive waits | Strategy and Policy Object | Select once at assembly. Keep one deadline owner and reuse the existing Factory and peer Adapter. |
| Prospective majority | Specification and Value Object | Cache an immutable assessment by membership, term, tail and session revision. Reuse the existing stable or joint quorum predicate. |
| Offer and ACK processing | State, Observer, Decorator | Keep the window lifecycle. Observe the existing transport future only on the dispatcher. No callback mutates protocol state. |
| Construction and scheduling | Builder, Abstract Factory, Facade, Command, Template Method, Chain of Responsibility, Composite | Existing assembly, dispatcher and publication already own these boundaries. No additional framework or queue is needed. |

## Eligibility and adaptation

* Only a successful local publication with no qualified commit and no
  new storage operation can acquire a credit. A voter already at the
  durable tail counts toward feasibility. At least one further current
  voter must have a contiguous outstanding data window through that tail,
  with successful local offers. Together they must be able to satisfy the
  effective configuration, including both Joint majorities. A local offer
  proves neither delivery nor remote persistence. Pure learners, probes,
  old terms, known failures and unoffered or retired attempts cannot help.
* Evaluate prospective progress on changes. An idle dispatcher checks
  the existing deadline and cached assessment. A retry has its own local
  offer status and the original Raft correlation ID. Losing leadership or
  changing configuration discards prior learning. Duplicate replies and
  partial progress cannot restart or extend a live interval.
* Start with the fixed limit of one heartbeat or 64 ms, whichever is
  shorter. Sample residual time from local collection to an on-time
  quorum-qualified ACK for that same tail. Keep the slowest observation
  in each block of four qualifying samples. Only a complete block permits
  a one-eighth contraction. Keep twice the peak and an 8 ms floor within
  the original cap. A slower sample increases the next budget immediately
  if necessary. Expiry resets the next budget to the cap and clears
  incomplete observations to avoid learning solely from fast replies.
  These are experimental scheduling choices, not latency guarantees.
* Expiry, control work and unavailable peer credit allow ordinary progress.
  A qualified commit is submitted immediately, with a ready successor or
  independently. Existing term, failure, Apply, membership, retry, stop
  and recovery rules remain in force.

## Revision after the first trial

The first policy reduced the budget by up to one eighth on each fast
reply and allowed a 50% margin. Empty-history leader metadata forces
increased from 6 and 8 under the fixed policy to 13 and 16 under the
adaptive policy. Both rounds lost throughput. Premature expiry could
break a chain of shared publications. These counters alone cannot
establish how often a timer actually expired.

Use a small dispatcher-owned estimator with one peak and a count. It
retains no samples, payloads or peer references. A run of consistently
fast replies can shorten a future wait. A single fast reply cannot.
The eligibility Strategy, epoch boundary, immediate processing of a
qualified prefix and the original hard limits stay fixed. Recheck both
histories with new same-build controls. Keep the first evidence separate.

## Validation plan

Use deterministic clocks and the real replication session to cover the
fixed control, fast and slow samples, expiry, duplicates, retries, failed
or incomplete offers, learners, Joint membership, snapshots and term loss.
Compare fixed and adaptive modes separately under the same paired histories.
Check mean, P99, admission-to-send and independent commits before accepting
any performance hypothesis.

## Architecture and design pattern review

The [Aeron peer adapter](../../hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerTransport.java)
completes its offer future only after a positive publication result.
Backpressure and disconnection may leave the offer queued until timeout.
The adaptive policy observes at most one future per bounded, live attempt.
It registers no protocol callback on the poller. An older attempt cannot
make a renewed one eligible. The session still accepts the original
correlation ID when Raft's ordinary reply checks succeed.

The fixed and adaptive strategies share a single dispatcher-owned
deadline. A successful offer cannot revert under ordinary completion,
so a positive assessment can be reused until a window or epoch changes.
A negative assessment does not hold admission. Session revisions invalidate
the assessment after progress, conflict, tracking, retry, lifecycle and
membership changes. The assembler supplies the same policy to both flows.
No existing owner acquired three mutable fields or a new role branch.
The membership model, storage barriers and client response paths are
unchanged. Verification and performance results belong to the combined
change's validation record.
