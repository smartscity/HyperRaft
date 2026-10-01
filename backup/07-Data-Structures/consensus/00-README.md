# Consensus Data Structures

Per-Group Raft log, voter membership, replication and protocol messages.

| Definition | Purpose |
|---|---|
| [`Log`](10-Log.md) | See **Purpose and usage** in the definition. |
| [`LogEntry`](11-LogEntry.md) | See **Purpose and usage** in the definition. |
| [`GroupMembership`](14-GroupMembership.md) | Effective Stable/Joint rule and configuration-log position. |
| [`Members`](15-Members.md) | One immutable voter/learner list. |
| [`PeerReplicationProgress`](16-PeerReplicationProgress.md) | See **Purpose and usage** in the definition. |
| [`Replication`](17-Replication.md) | Replication/heartbeat request body. |
| [`ReplicationResult`](18-ReplicationResult.md) | Durable follower response body. |
| [`Vote` and `VoteResult`](19-Vote.md) | Election request/result bodies. |
