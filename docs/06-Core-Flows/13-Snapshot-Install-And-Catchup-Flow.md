# Snapshot Install And Catchup Flow

## Goal

Recover a new or far-behind Follower.

```mermaid
sequenceDiagram
    participant L as Leader
    participant F as Follower
    participant SC as SnapshotCoordinator
    participant SM as StateMachine
    participant RP as Replication

    L->>F: snapshot required
    L->>SC: select snapshot
    SC-->>F: transfer snapshot
    F->>SC: install(snapshot)
    SC->>SM: restore(snapshot)
    SM-->>SC: restored
    F->>RP: resume from snapshot index + 1
    RP-->>F: catch up
```
