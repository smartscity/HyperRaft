# Sharing a follower commit publication with adjacent data

## Scope and evidence

Start at `cc64a96`. In the [empty-history](../benchmark/analysis/2026-12-13-write-pipeline/evidence/empty/summary.json)
and [preloaded](../benchmark/analysis/2026-12-13-write-pipeline/evidence/history/summary.json)
pipeline cases, the two follower nodes together recorded 1 and 27 METADATA
forces in the empty-history rounds, then 7 and 5 with preloaded state.
These counts do not show which requests overlapped in the inbox. Actual
pairing frequency and latency impact require separate measurement.

The [existing pipeline](Write-Pipeline-2026-12-13.md) already shares a
publication between two ordinary data RPCs. This experiment additionally
allows one empty RPC that independently advances commit progress, paired with
one data RPC in either order. Sample `hyperraft.experimental.followerCoalescing`
at assembly. The existing pipeline and its required storage capability must
also be enabled. The default remains unchanged.

## Design and audit before implementation

The screen covered 681 tracked production Java files. Core and Consensus had
no direct imports of Storage, Runtime, Server, Transport or Observability.
`ReplicaAssembler` constructs the flow. Only Runtime owns this scheduling
decision. The [follower algorithm](../05-Code-Level-Design/04-Replication/02-Follower.md)
and the [journal durability boundary](../05-Code-Level-Design/05-Storage/08-Publication-Journal.md)
retain their current owners.

| Priority and audit areas | Responsibility and constraints |
| --- | --- |
| P0 B G K M | The dispatcher checks term, leader, snapshot state and priority. The inbox transfers at most its current head. One existing worker operation inspects and persists both requests. |
| P1 A C D E N O | The immutable batch retains the two original requests. Its eligibility policy tests each RPC against its own matched prefix. No additional pending slot, timer, collection or mutable state on the flow. |
| P1 F H L | Reuse the assembly setting, peer decoder, storage port and failure path. No new wire type, public API, file version or error encoding. |
| P2 I J P | Keep logical observation per RPC and physical observation per actual force. The existing value object and admission predicate cover both orders without separate handlers. |

## Eligibility and progress

For request *r*, let *matched* equal the previous index plus entry count.
Let *eligible* equal the smaller of the leader's commit and *matched*. The
first request must start exactly at the known durable tail with matching
term. The next request must extend the first request's exact matched index
and term. An empty request preserves both values of its previous position.
Both requests must name the same leader, term and source, with distinct IDs.
Every data request must satisfy the existing current-term DATA policy,
including the 32-entry and 48 KiB bounds.

| Head already dispatched | Next queued RPC | Additional requirement |
| --- | --- | --- |
| Data | Data | Existing pipeline rule |
| Empty | Data | The empty RPC's eligible index exceeds the local commit |
| Data | Empty | The empty RPC's eligible index exceeds both local commit and the data RPC's eligible index |

The dispatcher never waits for the second RPC. Empty probes without new
commit progress, two empty requests, mismatches, skipped positions, control
work and missing successors retain the original path. A read confirmation
can be an empty RPC. A qualifying confirmation still receives its original
ID and matched position after durability. Neither a successful reply nor a
commit is held for a future message.

The combined inspection receives the larger of the two **independently capped**
eligible indexes. Ordinary follower inspection preserves any higher local
commit. The worker performs one `replaceSuffix`. A successful publication
precedes the Apply notification and both per-ID responses in original order.
On failure neither request receives success, even if the first request alone
could advance commit. Stopping the owner drains accepted work without issuing
late acknowledgements.

## Acceptance

Exercise both orders against a fresh journal, verify one DATA force and
reopen the exact persisted commit and suffix. Check a missing or late
successor, inactive options, a redundant heartbeat, both caps, wrong
prefix, priority, malformed input and failure during combined publication.
The physical work can include extra forces at checkpoint or rotation.
The experiment makes no guarantee about their frequency.

## Focused verification and review

The JUnit XML for `FollowerAppendBatchTest` recorded 13 passing cases,
zero skipped and zero failures or errors. The two successful mixed-order
tests observed a single DATA force each, two correlated replies and the
expected bounds on reopen. The failed publication case injected a change
in the journal length after storage admission. Neither RPC received a reply
and both recovered bounds remained zero. This fixture exercises dispatcher
and storage ordering with a manually driven worker. It does not measure
production pairing frequency, State worker throughput or power-loss behavior.

The nested pairing policy reuses `PublicationBatchPolicy` for all data
requests. The existing batch value and queue-head predicate own the matched
ranges and selection. A second storage implementation or a new handler
hierarchy would duplicate the same inspection and mutation. The flow adds
one immutable setting. No mutable state was added to Core or the dispatcher.
Selection remains bounded to two messages and preserves existing callback,
credit and lifecycle ownership.
