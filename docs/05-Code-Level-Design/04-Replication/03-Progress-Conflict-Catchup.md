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

When nextIndex reaches or crosses the compacted boundary, Runtime's existing
Snapshot transfer flow must complete before ordinary catch-up resumes. Peer
progress itself owns neither network sessions nor Snapshot file handles.
