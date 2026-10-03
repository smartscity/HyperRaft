# Snapshot Install And Catchup Flow

## Goal

Recover a follower whose next required log entry is at or before the Leader's
compacted boundary, then resume incremental replication.

```mermaid
sequenceDiagram
    participant LR as LeaderReplicationSession
    participant LT as LeaderSnapshotFlow / transfer session
    participant PS as Peer transport
    participant FI as FollowerSnapshotFlow / install session
    participant IO as Shared storage worker
    participant SS as SnapshotStorage
    participant LS as LogStorage
    participant AS as ApplyCoordinator / State stripe

    LR->>LT: nextIndex <= log boundary
    LT->>IO: pin latest validated Snapshot reader
    loop one bounded chunk in flight
        IO-->>LT: sequential chunk read
        LT->>PS: InstallSnapshot(chunk, offset, identity)
        PS->>FI: deliver ordered chunk
        FI->>IO: append temporary bytes at expected offset
        IO-->>FI: verified next offset
        FI-->>LT: CONTINUE or RETRY
    end
    IO->>SS: validate complete payload and publish Snapshot
    FI->>AS: freeze apply and reject local queries
    FI->>IO: reconcile log boundary and prepare business image
    IO->>LS: retain matching suffix or discard conflicting uncommitted suffix
    FI->>AS: restore StateMachine and appliedIndex
    AS-->>FI: complete
    FI-->>LT: INSTALLED after durable activation
    LT->>LR: advance follower progress to Snapshot boundary
    LR->>PS: resume AppendEntries from boundary + 1
```

The Leader keeps one chunk in flight per follower and retries on timeout or
transport failure without advancing its offset on an unacknowledged send.
Duplicate chunks must match already staged bytes. A stale term or older
Snapshot cannot roll back the follower. Temporary bytes have no recovery
authority; a published Snapshot is restored during startup if installation was
interrupted before the success ACK. A Leader step-down discards its transfer
session and cannot advance replication progress from an old ACK.
