# Write Sequence UML

**Purpose:** show independently progressing Leader/Follower durability, current-term majority Commit, immediate leaderCommit propagation and void Apply before `LogPosition` completion. Protocol details remain in [Raft](../../docs/09-Raft-Protocol.md), [write flow](../flows/02-Write-Commit-Apply-Flow.md) and [StateMachine](../07-Data-Structures/application/16-StateMachine.md).

```mermaid
sequenceDiagram
    autonumber
    participant C as HyperRaft Client
    participant L as Leader ReplicaAgent
    participant LS as Leader StorageAgent
    participant SA as Leader StateAgent
    participant SM as StateMachine
    participant F1 as Follower 1 ReplicaAgent
    participant FS1 as Follower 1 StorageAgent
    participant F2 as Follower 2 ReplicaAgent
    C->>L: Request<Command> with Header and body
    alt Not Leader or admission rejected
        L-->>C: typed failure, NOT_ACCEPTED or REJECTED as proven
    else Admitted
        L->>L: assign LogEntry N in current term, reserve credits
        L->>LS: append/force work N
        L->>F1: Request<Replication> for N
        L->>F2: Request<Replication> for N
        F1->>F1: validate term and matching prefix
        alt Follower 1 accepts
            F1->>FS1: truncate/append/force as needed
            FS1-->>F1: durable matching prefix
            F1-->>L: Response<ReplicationResult> matchIndex N
        else Follower 1 rejects
            F1-->>L: conflict or higher term with correlated Header
        end
        LS-->>L: local durable completion N
        L->>L: validate request context, local force, durable majority and current-term rule
        alt Commit N is safe
            L->>L: commitIndex = N
            L->>F1: Request<Replication> empty entries, leaderCommit N
            L->>F2: Request<Replication> empty entries, leaderCommit N
            F1->>F1: commit <= min(leaderCommit, verified prefix, local durable index)
            L->>SA: contiguous committed StateWorkRecord
            SA->>SM: void apply(Command) in Log order
            SM-->>SA: return without business Response
            SA->>SA: event finalization if enabled, then appliedIndex N
            SA-->>L: StateProgressRecord with original LogPosition
            L-->>C: Response<LogPosition> after Commit and Apply
        else No quorum or old authority
            L->>L: continue bounded protocol work or report UNKNOWN at deadline
        end
    end
```

A three-voter MVP0 Group can commit on Leader plus one Follower durable ACK; it does not join both Follower branches. A stale requestId/session/logGeneration cannot raise matchIndex. Append ACK is not Commit, Commit is not Apply, and Apply is not external Sink delivery. Lost client response after admission is UNKNOWN; retry is safe only under the explicit idempotency contract. Full v1 Joint consensus uses both voter majorities, while MVP0 uses a fixed three-voter set.
