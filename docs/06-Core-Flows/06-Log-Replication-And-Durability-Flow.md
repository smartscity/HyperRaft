# Log Replication And Durability Flow

## Goal

Validate Leader-to-Follower replication and durability boundary.

```mermaid
sequenceDiagram
    participant L as Leader
    participant LR as LeaderReplication
    participant D as NodeDiscovery (hyperraft-discovery)
    participant T as Transport
    participant F as Follower
    participant FR as FollowerReplication
    participant SC as StorageCoordinator
    participant LS as LogStorage
    participant PT as ReplicationProgressTracker

    L->>LR: next(progress, leaderCommit)
    LR-->>L: Replication
    L->>D: find(peer Member.nodeId)
    D-->>L: Node(endpoint)
    L->>T: request(Endpoint, Request<Replication>)
    T->>F: deliver
    F->>FR: accept(replication)

    alt accepted
        FR-->>F: ReplicationResult(accepted)
        F->>SC: append(entries)
        SC->>LS: append(entries)
        opt StorageConfig.sync() is true
            SC->>LS: sync()
        end
        F-->>L: Response<ReplicationResult>
        L->>PT: advance(nodeId, matchIndex)
    else conflict
        FR-->>F: ReplicationResult(conflict)
        F-->>L: Response<ReplicationResult>
        L->>PT: rewind(nodeId, nextIndex)
    end
```

## Key Invariants

```text
append != commit
commit != apply
```

ACK timing must match the intended durability boundary.

`StorageConfig.sync()` controls whether append requires `LogStorage.sync()` before the response. The recommended default is `true`; when false, the response must not be described as a durable sync acknowledgement.

Runtime uses `io.hyperraft.discovery.NodeDiscovery` for the peer address; Replication still owns progress and does not depend on Discovery.
The peer `Member` comes from `io.hyperraft.core.membership.model`.
