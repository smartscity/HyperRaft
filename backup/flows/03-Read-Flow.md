# Read Flow — Fresh ReadIndex Batching (v1 required)

A linearizable batch contains only requests admitted **before its own quorum-confirmation round begins**. Later arrivals must enter a subsequent round; a previous ACK cannot certify a newer arrival. Current-term commit prerequisite is an asynchronous readiness gate, not an instruction to append a new entry on every read. Leader leases are not used for v1 correctness.

```mermaid
sequenceDiagram
    autonumber
    participant App as Business App
    participant SDK as GroupClient / Router
    participant RA as Serving ReplicaAgent
    participant RB as ReadBatcher
    participant Peer as Effective Group Voters
    participant SA as StateAgent
    participant SM as StateMachine
    App->>SDK: query(Query, consistency, deadline)
    SDK->>RA: Request<Query<?>> with Header(scope, requestId, sessionGeneration)
    RA->>RA: validate consistency mode, role/policy, admission limit and deadline
    alt LINEARIZABLE on Leader with current-term entry committed
        RA->>RB: enqueue bounded PendingRead with term/ownership token
        RB->>RB: seal compatible batch, later arrivals use next batch
        RB->>RA: request fresh batch confirmation context
        RA->>RA: capture commitIndex as this batch's readIndex
        RA->>Peer: Request<ReadProbe> fresh barrier context, unique requestId per Peer
        Peer-->>RA: Response<ReadConfirmation> with matching context
        RA->>RA: count fresh effective quorum incl. self, check same Leader epoch
        alt fresh quorum and owner still valid
            RA-->>RB: ReadBarrier(captured readIndex, term, epoch)
            RB-->>RA: confirmed batch and barrier
            RA->>SA: enqueue reads with barrier + deadline (non-blocking)
            SA->>SA: park pending reads until appliedIndex reaches barrier
            alt applied in deadline and ownership token still valid
                SA->>SM: query(Query<?>) in StateAgent owner order
                SM-->>SA: business Result<?>
                SA->>SA: freeze/encode Result before next State mutation
                SA-->>RA: QueryCompletion(owned Result, observed index)
                RA->>RA: revalidate epoch and deadline before response
                alt still valid
                    RA-->>SDK: Response<QueryResult> with Result and consistency metadata
                else invalidated after execution
                    RA-->>SDK: retryable failure, discard result
                end
            else expired or ownership invalidated
                SA-->>RA: failure, discard pending read
                RA-->>SDK: timeout / NOT_LEADER / retryable error
            end
        else quorum unavailable, stale reply or epoch changed
            RA-->>RB: cancel batch without issuing a valid barrier
            RB-->>RA: fail affected pending reads
            RA-->>SDK: timeout / NOT_LEADER / unavailable
        end
    else LINEARIZABLE on Leader without a committed current-term entry
        RA->>RA: await current-term no-op or other entry commit asynchronously
        RA-->>SDK: queue within deadline or return NOT_READY / timeout
    else explicit non-linearizable mode
        RA->>SA: enqueue authorized stale read if policy and freshness evidence permit
        SA->>SM: read in StateAgent owner order
        SM-->>SA: business Result<?>
        SA-->>RA: owned Result with verified staleness metadata
        RA-->>SDK: Response<QueryResult> with verified staleness metadata
    else unsupported mode or wrong Leader
        RA-->>SDK: consistency error or NOT_LEADER
    end
    SDK-->>App: result or terminal error
```

**Implementation invariants:** `ReadBatcher` is scoped to Group/term/leader epoch/read policy; bound queue depth, batch size, flush delay and deadline. On transfer/term change fail all unconfirmed and unexecuted linearizable reads. Never block ReplicaAgent or StateAgent while waiting. Joint consensus requires fresh confirmations from both quorums. Bounded-staleness guarantees must be measurable (for example via explicit freshness proof); otherwise reject rather than labeling an arbitrary follower result bounded.
