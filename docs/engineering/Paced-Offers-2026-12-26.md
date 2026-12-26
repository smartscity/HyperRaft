# Replication during a paced commit

## Design and pre-change audit

Use T (0fb9972) as the reference and integrate against main (9942f59).
The [pipeline contract](Write-Pipeline-2026-12-13.md) requires an already
durable predecessor. The [adaptive credit](Adaptive-Publication-Credit-2026-12-13.md)
limits waiting for its acknowledgement. A separate opt-in can let the
followers start their work within that interval while keeping the leader's
storage slot available to publish the preceding commit with the next batch.
There is no new delay. Never send a prefix that depends on pending local I/O.

The structural scan covered 712 main Java files. No screened runtime, server,
Aeron or FileChannel import was found in Core or Consensus.

| Priority and audit categories | Scope |
|---|---|
| P0 B G K M | The existing leader reservation owns the immutable successor and byte credit. Submit that binding once or fail the lifetime. No released index may be reused. Peer responses cannot promote a suffix before its own local durability. |
| P1 A C D E N O | Let the existing session and window own peer bounds and ACK correlation. Keep heartbeat probes within the durable prefix. Do not add branches to the replica event loop or any new storage work. |
| P1 F H L | Select one policy during assembly. Retain shutdown, control barriers, typed failure, membership, epoch and overload handling. |
| P2 I J P | No protocol metrics, wire changes, new durable state, background workers or timers. Keep the experimental startup flag visible in the harness. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
|---|---|---|
| Reservation policy | Strategy, policy object, factory | Select at assembly, reuse the dispatcher-owned reservation and the adaptive credit. Do not add a second clock. |
| Peer correlation | Specification, value object, state | The existing window owns range checks. The existing deferred durable acknowledgement owns later progress. No new state machine. |
| Admission and shutdown | Command, composite, template method | Reuse the bounded publication, dispatcher pipeline and stop paths. No new command queue or control chain. |
| Ownership | Abstract factory, builder, facade, adapter, decorator, observer | No new public API, managed subsystem, infrastructure or callback is needed. Preserve the transport adapter and measurement boundaries. |

Validate in-order and reordered ACKs, no credit, priority barriers, shutdown,
storage failure, expiry and unchanged defaults. Compare both histories at
64 in flight, 32 entries per batch and two data requests per peer. Report
all paired rounds and never relax durable commit or applied business results.

## Implementation and review

The assembler selects one reservation policy. A pipeline with adaptive
credit can opt in with `-Dhyperraft.experimental.pacedOffers=true`.
Multiple reservations take precedence. A single dispatcher owns the held
batch, the attempt and the admission checks. The check uses the original
deadline and a full batch behind an already durable prefix. It never waits
for arrivals or gives a new timeout to a later offer. An unavailable peer
window leaves replication to the normal scheduling path.

A successful transport offer is only a scheduling hint. The contiguous
request window stops its check at the exact previous boundary. A delayed
or rejected suffix cannot withdraw the previous offer. An earlier failed
offer still blocks that prefix. Heartbeats cannot reference a locally
unpublished index. The session defers a cumulative acknowledgement above
the durable index. Only the existing commit path can publish progress
after the quorum and term checks. Receipt ownership stays with the
reservation until submission, rejection or stop. A failed publication
cannot authorize the deferred match.

The design review retained the existing strategy selection and session
state. There is no new queue, executor, recovery format, API, wire field
or state-machine callback. Existing leadership and membership owners
continue to arbitrate control work. The benchmark records the new
startup property. It does not change runtime defaults.

## Evidence and decision

[Paired results](../benchmark/analysis/2026-12-26-paced-offers/final-report.en.md)
show mixed throughput and increased standalone leader metadata forces.
Keep the [T options](../benchmark/analysis/2026-12-26-paced-offers/T.args)
as the comparison profile. Leave early sends off by default. Reassess only
with matched hosts and request-level correlation before recommending a
change. Stable throughput above 1.5 times JRaft was not demonstrated.

The dispatcher and publication tests exercise both ACK orders, a deferred
success, failed storage, reopening, priority work, shutdown, a full peer
window, a partial batch, startup selection and bounded expiry. These
examples do not prove arbitrary interleavings or distributed fault tolerance.
