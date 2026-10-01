# 04.04 hyperraft-replication

## Responsibility

Leader-to-Follower log replication.

## Scope

```text
Append replication
Follower progress
nextIndex
matchIndex
Conflict detection
Conflict repair
Catch-up
Replication batching/window
```

Consensus defines safety rules; Replication performs synchronization.
