# Write / Commit / Apply Flow

## Goal

Describe one business Command through Leader durability, Follower replication, Leader commit, Leader apply, commit propagation to Followers, and Follower apply.

## Complete Flow

```mermaid
sequenceDiagram
    autonumber
    participant C as hyperraft-client
    participant L as Leader ReplicaAgent
    participant LS as Leader StorageAgent
    participant LSA as Leader StateAgent
    participant SM as StateMachine
    participant STATE as Application State

    box Follower Replica 1
        participant F1 as Follower1 ReplicaAgent
        participant FS1 as Follower1 StorageAgent
        participant SA1 as Follower1 StateAgent
    end

    box Follower Replica 2
        participant F2 as Follower2 ReplicaAgent
        participant FS2 as Follower2 StorageAgent
        participant SA2 as Follower2 StateAgent
    end

    C->>L: submit(Command)
    L->>L: create LogEntry(index=N, term=T)

    par Leader local durability
        L->>LS: append / durability work
        LS-->>L: durable(N)
    and Follower 1 replication
        L->>F1: AppendEntries(entry N, leaderCommit=N-1)
        F1->>FS1: append + durability
        FS1-->>F1: durable(N)
        F1-->>L: ACK matchIndex=N
    and Follower 2 replication
        L->>F2: AppendEntries(entry N, leaderCommit=N-1)
        F2->>FS2: append + durability
        FS2-->>F2: durable(N)
        F2-->>L: ACK matchIndex=N
    end

    L->>L: check Raft + durability commit conditions

    alt conditions satisfied
        L->>L: commitIndex = N
        L->>LSA: committed range (..., N]
        LSA->>SM: apply(State, Command)
        SM->>STATE: mutate authoritative State
        SM-->>LSA: Response / ApplicationEvent(s)
        LSA->>LSA: appliedIndex = N
        LSA-->>L: State Progress
        L-->>C: Response according to API contract

        par propagate commit to Follower 1
            L->>F1: heartbeat / AppendEntries(leaderCommit=N)
            F1->>F1: commitIndex = min(N, lastLogIndex)
            F1->>SA1: committed range
            SA1->>SA1: StateMachine.apply in Log order
            SA1-->>F1: appliedIndex=N
        and propagate commit to Follower 2
            L->>F2: heartbeat / AppendEntries(leaderCommit=N)
            F2->>F2: commitIndex = min(N, lastLogIndex)
            F2->>SA2: committed range
            SA2->>SA2: StateMachine.apply in Log order
            SA2-->>F2: appliedIndex=N
        end
    else not satisfied
        L->>L: continue replication / wait for progress
    end
```

## Progress Model

```text
matchIndex   = peer replication/durability progress
commitIndex  = Raft committed progress
appliedIndex = StateMachine execution progress
```

Follower may receive and durably store entries before they are committed. It applies them only after `leaderCommit` advances its local `commitIndex`.

## Rules

- local durability and Follower replication may proceed in parallel;
- Follower ACK follows the configured durability contract;
- Leader self progress is counted only after local durability completes;
- commit advancement obeys the Raft current-term commit rule;
- StateAgent receives only committed work;
- StateMachine applies strictly in Log order;
- Sink delivery is after committed execution and is not part of quorum.
