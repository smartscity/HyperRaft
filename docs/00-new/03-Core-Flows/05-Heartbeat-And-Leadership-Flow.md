# Heartbeat And Leadership Flow

## Goal

Maintain leadership and propagate commit state.

```mermaid
sequenceDiagram
    participant L as Leader
    participant LR as LeaderReplication
    participant F as Follower
    participant FR as FollowerReplication
    participant RR as ReplicaRuntime

    L->>LR: next(progress, leaderCommit)
    LR-->>L: Replication(entries = empty)
    L->>F: Request<Replication>
    F->>FR: accept(replication)
    FR-->>F: ReplicationResult
    F->>RR: refresh leader/term timeout
    F-->>L: Response<ReplicationResult>
```

## Key Invariants

- Heartbeat reuses `Replication` with empty entries.
- Heartbeat may propagate `leaderCommit`.
- Higher term response causes Leader step-down.
