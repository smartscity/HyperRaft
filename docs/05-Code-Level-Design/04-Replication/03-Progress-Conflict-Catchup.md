# Progress, conflict and catch-up

`ReplicationProgress(NodeId, nextIndex, matchIndex)` is an immutable peer
position. Acknowledgement is monotonic and bounded by the Leader log; rewind
never crosses `matchIndex + 1`. `ReplicationProgressTracker` owns the effective
peer map, retains positions for surviving members and removes obsolete peers.

Current `ReplicationResult` carries term, success, matchIndex and conflictIndex.
Runtime correlates it with the active request and caps progress at that
request's sent-through index. `FollowerReplication` supplies the first local
index of a conflicting term, or a retained-prefix/short-log hint. There is no
separate current `LogConflict` or `ConflictResolver` abstraction.

For a rejected request, the peer may have compacted beyond the requested
prefix. A hint can advance only the probe cursor when the proposed prefix is
strictly after that request's previous index and inside the Leader's local
durable range, including its snapshot boundary. Clear the speculative window
and probe that prefix. At the durable tail the probe can be empty. Until an
eligible success proves the match, the hint contributes no commit vote.
Short-log and term conflicts still rewind from the discarded window's base.

When nextIndex reaches or crosses the compacted boundary, Runtime's existing
Snapshot transfer flow must complete before ordinary catch-up resumes. Peer
progress itself owns neither network sessions nor Snapshot file handles.

## Two requests in one physical publication

The [optional pipeline](../08-Runtime/02-Replica.md#shared-publication-pipeline)
keeps separate per-peer correlation IDs. The second RPC can follow the first
only while that exact first request ends the active window and capacity allows.
Its prefix comes from the first request's immutable final entry. Both requests
carry the prior published commit index. When capacity is unavailable, normal
catch-up sends the missing suffix later. Each early success is capped to the
matching request. The largest validated claim for the same peer and term is
sufficient because the local publication exposes the full range together.
Only published positions advance peer match and current-term quorum.

`PublicationBatchPolicy` checks continuity, current-term DATA entries and
per-request count and byte limits. A follower may pair only two already
queued adjacent requests from the same Leader with distinct IDs. The first
must extend the exact local tail. The second must extend the first with
matching index and term. Cap each Leader commit at the end of that individual
request before taking the maximum. A merged inspection is local to Storage
handoff. Reply separately with each request's own match limit only after
successful publication. Conflicts, probes, older entries, configuration
changes and unpaired requests retain ordinary inspection and recovery.
