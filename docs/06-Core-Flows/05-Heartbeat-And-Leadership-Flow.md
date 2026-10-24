# Heartbeat And Leadership Flow

## Goal

Maintain Leader authority, prevent unnecessary elections, propagate commit state, and connect Leader heartbeat loss to the PreVote election path.

```mermaid
sequenceDiagram
    participant L as Group-local Leader Replica
    participant LR as LeaderReplication
    participant F as Group-local Follower Replica
    participant FR as FollowerReplication
    participant RR as ReplicaRuntime

    loop While role = LEADER
        L->>L: heartbeat interval elapsed
        L->>LR: next(progress, leaderCommit)
        LR-->>L: Replication(entries = empty, leaderCommit)

        L->>F: Request<Replication>
        F->>FR: accept(replication)

        alt replication term < currentTerm
            FR-->>F: ReplicationResult(rejected, currentTerm)
            F-->>L: Response<ReplicationResult>
        else valid leader term
            F->>RR: refresh leader and reset election timeout
            FR-->>F: ReplicationResult(success, currentTerm)
            F-->>L: Response<ReplicationResult>
        end

        alt response term > leader currentTerm
            L->>L: update currentTerm
            L->>L: role = FOLLOWER
        end
    end
```

## Heartbeat Loss To Election

```mermaid
sequenceDiagram
    participant F as Group-local Follower Replica
    participant RR as ReplicaRuntime

    alt valid heartbeat received before election timeout
        F->>RR: refresh leader and reset election timeout
    else no valid heartbeat before election timeout
        RR->>F: election timeout
        F->>F: preVote()
        Note over F: Election continues in 04-Election-Flow.md<br/>using Vote with phase = PRE_VOTE
    end
```

## Key Invariants

- Heartbeat is not a separate wire protocol message; it reuses `Replication` with empty `entries`.
- Heartbeat targets only effective participant Replicas of this Group; it never targets a Node merely because desired Placement selected it. LEARNER Replicas receive replication but do not vote.
- The Leader sends heartbeat replication periodically while its Replica role is `LEADER`.
- Heartbeat may carry `leaderCommit`.
- A valid heartbeat refreshes the Follower's Leader state and resets its election timeout.
- A stale-term heartbeat must be rejected.
- A stale-term heartbeat must not refresh Leader state.
- A stale-term heartbeat must not reset the election timeout.
- If no valid heartbeat arrives before the election timeout expires, the Follower starts `preVote()`.
- `preVote()` is an election method, not a separate Replica role or a separate PreVote domain entity.
- The PreVote protocol path reuses `Vote` with `phase = PRE_VOTE`.
- The full PreVote and formal election sequence is defined in `04-Election-Flow.md`.
- A Follower must never advance `commitIndex` beyond the log position it has locally persisted.
- A higher-term response causes the Leader to update its term and step down to `FOLLOWER`.
- Heartbeat success does not itself commit a new log entry; commit decisions remain governed by Raft replication quorum rules.
- Heartbeat scheduling stops when the Replica is no longer Leader.
