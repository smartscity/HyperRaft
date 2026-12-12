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
