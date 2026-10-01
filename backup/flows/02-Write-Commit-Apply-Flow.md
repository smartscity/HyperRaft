# Write / Commit / Apply Flow

One Command traverses a correlated `Request<Command<?>>`, Leader WAL force, durable voter quorum, Raft Commit, StateAgent Apply/finalization and `LogPosition` completion. [StateMachine](../07-Data-Structures/application/16-StateMachine.md) has a `void apply`; [LogPosition](../07-Data-Structures/request/01-LogPosition.md) contains Group/index/term only. The diagram omits physical frame/lease detail; see [handoff ownership](../14-Code-Level-Design/10-Queue-Buffer-Ownership.md).

```mermaid
sequenceDiagram
    autonumber
    participant C as Client SDK
    participant L as Leader ReplicaAgent
    participant LS as Leader StorageAgent
    participant LSA as Leader StateAgent
    participant SM as StateMachine
    participant ES as Event Source
    participant F as Follower ReplicaAgent
    participant FS as Follower StorageAgent
    participant FSA as Follower StateAgent

    C->>L: Request<Command> (Header, body)
    L->>L: validate, reserve credits, append entry N in term T
    par Leader local force
        L->>LS: bounded append/force work for N
        LS-->>L: local durable N, generation
    and Follower replication
        L->>F: Request<Replication> (prev prefix, entry N, leaderCommit)
        F->>F: verify term, matching prefix and commit ceiling
        F->>FS: truncate/append/force as required
        FS-->>F: durable matching prefix through N
        F-->>L: Response<ReplicationResult> success matchIndex N
    end
    L->>L: verify response context, local force, durable majority, current-term rule
    alt Commit N
        L->>L: advance commitIndex to N
        L->>F: Request<Replication> empty entries, leaderCommit N
        F->>F: advance only to min(leaderCommit, verified prefix, local durable index)
        F->>FSA: dispatch committed range in order
        L->>LSA: dispatch committed range in order
        LSA->>SM: void apply(Command)
        SM-->>LSA: return without business Response
        opt Full v1 event-enabled Group
            LSA->>ES: finalize staged deterministic events for N
            ES-->>LSA: recoverable boundary confirmed
        end
        LSA-->>L: appliedIndex N, original LogPosition
        L-->>C: Response<LogPosition> after Commit and Apply/finalization
        FSA->>FSA: ordered void apply after leaderCommit and local durability
    else No durable quorum or invalid current-term candidate
        L->>L: continue bounded replication without success response
    end
```

`matchIndex` is peer replication/durability progress; `commitIndex` is Raft commit; `appliedIndex` is deterministic StateMachine progress. An append ACK is not commit; commit is not Apply; Apply is not external Sink delivery. The Leader propagates `leaderCommit` as soon as Commit advances, independent of client Apply. Each Follower validates the current Leader's matching prefix and local force before advancing its own commit ceiling. Stale exchange/generation responses cannot raise matchIndex or resurrect old authority.

A client timeout or lost response after admission is `RequestStatus.UNKNOWN`; it does not undo the Log entry. For a repeated identical IdempotencyKey, the new Log entry does not repeat business effects/Runtime outputs and the successful ACK returns the **original** completed LogPosition. Same key with different canonical bytes is an authoritative conflict. Full v1 output finalization precedes finalized appliedIndex and client success for output-enabled Groups; external Sink delivery remains asynchronous. MVP0 has no active Sink output and completes after Leader Apply.
