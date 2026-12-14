# Paired append acknowledgement collection

## Evidence and pre-change audit

Start at `b111a0c`. In the [previous probe](../benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md)
the 64-outstanding workload did not expose two simultaneously reserved
batches. The next comparison should include 128 and 256 outstanding
transfers. The [existing pipeline](../05-Code-Level-Design/08-Runtime/02-Replica.md#shared-publication-pipeline)
permits one worker publication with two logical batches. With two
Followers and two available slots per peer this can generate four
responses. If both replies for the first batch and then both replies
for the second reach the inbox before collection, the old budget of two
leaves two replies ahead of the next publication. The dispatcher may
publish the first prefix separately although the rest of the evidence
and another full publication are already available. This is a specific
scheduling hypothesis. Its frequency under load is unknown.

A structural screen covered 688 tracked production Java files. It found
no screened infrastructure imports in Core or Consensus. Existing
`LeaderReplicationFlow`, `ReplicaInbox` and `ReplicaAgent` have 454, 426
and 331 lines. Keep protocol, queue arbitration and storage eligibility
with their current owners.

| Priority and categories | Decision |
| --- | --- |
| P0 B G K M | One dispatcher owns collection. Only a successful local operation can open the extra opportunity. Stop at the first ineligible message. Retain the existing ID, term, durable-prefix and voter checks. |
| P1 A D E N O | Use the existing publication as the immutable owner of its last index and pair shape. Keep the bounded peer queue unchanged. The dispatcher orchestrates collection without adding protocol fields. |
| P1 C F H L | Select through the existing startup policy. Reuse the existing admission and typed failure paths. Preserve public APIs, codecs, on-disk format, durable completion and recovery. |
| P2 I J P | No counters or probes in the protocol. Use a controlled queue and the file observer to distinguish merged and standalone publications. |

## Pattern opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| Pair shape and index | Composite and Value Object | Reuse the exact `LeaderPublication` already captured by the accepted I/O and continuation. Avoid an independent flag tracking the same pair. |
| Bounded collection | Policy Object and Specification | Extend the existing storage policy and inbox eligibility check. Collection volume varies on one dimension. A separate strategy hierarchy or State machine would duplicate the existing operation lifecycle. |
| Processing | Command and Pipeline | Keep the same response dispatch, local collection, quorum recheck and successor arbitration. No second callback chain or new persistence path. |
| Dependencies | Factory and Adapter | Use the existing replica assembly and storage capability. No public Facade, Builder or new abstract factory. |
| Evidence | Observer | Use existing file force observations. A tracing Decorator or a second handler chain would add work to the measured path. |

## Scope and acceptance

The startup property `hyperraft.experimental.pairedAcks` defaults to false.
The original two head successes remain the maximum for single-batch
publications and standalone commits. With the property enabled, only
the successful completion of a paired Leader append on a pipeline-capable
configuration can consume up to two additional head successes before
collection. Four caps the work even for larger groups. No waiting for
missing acknowledgements. A queued transfer, governance or membership
request bars extra collection. A non-successful, malformed or different
term at the head remains a barrier. Every accepted response still runs
the normal correlation and progress checks. An ignored duplicate can
consume a slot but cannot create a vote. Normal processing after the
collection retains its existing budget.

Compare a two-slot group with and without the option. Drive 128 and
256 outstanding requests through controlled file-worker completions
with two remote peers. Require exact receipt indices, force sequences,
bounded lookahead, local durability, no grant from an unconfirmed tail
and restart agreement. Check the extra budget, priority work and first
ineligible peer barrier separately. Use the matched benchmark for
latency, throughput and CPU conclusions only after correctness passes.

## Architecture and design pattern review

* `ReplicaStorage.Operation` refers to the exact publication instead of
  copying its last index. Its completion and failure callbacks already
  retained this object for the same lifetime. The submission still
  transfers the same bounded byte credits to the one worker. A commit
  or barrier has no publication. No mutable field was added.
* `ReplicaAgent` asks for the extra pass only after two ordinary
  successes. The single consumer checks transfer and governance queues
  before each additional extraction. `ReplicaInbox` checks the local
  membership and transfer queues under the same lock as the peer head,
  then dispatches outside that lock. Existing handlers retain their
  correlation, follower progress and current-term checks. There is no
  new lifecycle state, protocol branch or wire change.
* `PairedAcknowledgementTest` captures both original requests on each
  remote peer and injects ordered replies at the Dispatcher. The
  controlled test uses a real local journal and simulated remote peers.
  It does not model actual response latency or prove how often this
  ordering occurs on a network. The original zero-wait publication and
  per-peer data windows remain unchanged.

## Controlled result

All eight `PairedAcknowledgementTest` cases passed in the targeted
Java 21 run. The first 64 requests occupied indices 2 through 65
after the election no-op. In the disabled control the two replies
through index 33 left the two replies through 65 queued. The next
force persisted metadata through 33. With the option enabled, the next
data publication persisted the qualified prefix through 65. The new
entries remained uncommitted until separately confirmed.

The 128- and 256-outstanding scenarios took two and four data forces
respectively, each followed by one final metadata force. The tests
verified each local receipt and reopened the journal. Duplicate replies
exhausted the bound. Single-batch and queued-control cases retained the
original budget. A higher term interrupted collection after the first
two responses, allowing only the already reserved pair to follow the
active pair. The rest of the 256 requests failed on leadership loss.
