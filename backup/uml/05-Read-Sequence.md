# Read Sequence UML — Per-Group ReadIndex Batching

**Purpose:** detail the first-release leader linearizable-read batching path. `ReadBatcher` is **ReplicaAgent-owned state**, not a second component sending Raft messages or independently mutating consensus state. End-to-end follower stale reads belong to `../flows/03-Read-Flow.md`; normative safety rules belong to `../09-Raft-Protocol.md`.

```mermaid
sequenceDiagram
    autonumber
    participant C as HyperRaft Client
    participant R as ReplicaAgent
    participant B as ReadBatcher (RA-owned)
    participant P as Current membership voters
    participant S as StateAgent
    participant M as StateMachine

    C->>R: Request<Query<?>> with Header, LINEARIZABLE deadline
    alt Wrong leader, expired or queue full
        R-->>C: NOT_LEADER, DEADLINE or OVERLOADED
    else Eligible leader
        R->>R: verify current term and current-term committed entry prerequisite
        R->>B: enqueue PendingRead (bounded)
        B->>B: build compatible Group/term/policy batch
        B-->>R: sealed batch and context
        R->>R: capture commitIndex as readIndex before confirmation
        R->>P: Request<ReadProbe> fresh context, per-Peer requestId
        P-->>R: Response<ReadConfirmation> with matching context
        alt Valid current membership quorum before deadlines
            R->>R: validate term, batch generation and captured readIndex
            R->>S: enqueue queries with readIndex and deadlines
            S->>S: wait asynchronously on appliedIndex progress
            alt Applied, valid request and deadline
                S->>M: query(Query<?>) against private ordered application state
                M-->>S: business Result<?>
                S->>S: freeze/encode Result before next State mutation
                S-->>R: QueryCompletion with owned Result
                R->>R: revalidate leader epoch and deadline
                alt still valid
                    R-->>C: Response<QueryResult> with read consistency metadata
                else invalidated after execution
                    R-->>C: retryable failure, discard result
                end
            else Timeout or invalidated read
                S-->>R: QueryFailure
                R-->>C: deadline or retryable failure
            end
        else Quorum fails or leadership/term changes
            R->>B: invalidate affected pending batch
            R-->>C: timeout, NOT_LEADER or retryable failure
        end
    end
```

A confirmation only covers requests already sealed into that batch; later arrivals need another valid barrier. Every response must match its read context and current configuration (including both quorums in joint consensus). `appliedIndex` waiting must not block ReplicaAgent or StateAgent's apply progress; bound both pre-barrier and post-barrier pending work, cancel expired requests, and propagate leadership/epoch invalidation. Reusing heartbeats is allowed only when contextual quorum proof remains valid.
