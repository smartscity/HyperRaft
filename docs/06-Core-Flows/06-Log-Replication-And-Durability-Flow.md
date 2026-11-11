# Log Replication And Durability Flow

The current Storage publication order and binary format are owned by
[Segmented Log Format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).

## Goal

Validate Leader-to-Follower replication and durability boundary.

```mermaid
sequenceDiagram
    participant L as Group Leader Replica
    participant LR as LeaderReplication
    participant D as HyperRaftDiscovery Registry
    participant P as Peer connection owner
    participant RPC as RpcClient
    participant CC as Leader Connection
    participant SC as Follower Connection
    participant SRPC as Follower RpcServer
    participant F as Group Follower Replica
    participant FR as FollowerReplication
    participant ST as ReplicaStorage shared I/O worker
    participant LS as LogStorage
    participant SG as Active LogSegment
    participant MD as LogMetadataJournal
    participant PT as ReplicationProgressTracker

    L->>LS: tryReadReplicationBatch (memory only, including prefix)
    alt stable durable cache hit
        LS-->>L: immutable batch and prefix identity
    else cache miss
        L->>ST: read bounded replication batch
        ST->>LS: entries on shared I/O worker
        LS-->>L: batch after I/O completion
    end
    L->>LR: next(progress, leaderCommit, batch)
    LR-->>L: Replication
    L->>D: registry().nodes().get(peer NodeId)
    D-->>L: Node(endpoint)
    Note over L,CC: Peer Connection was established before replication traffic
    L->>P: peer connection(peer NodeId)
    P-->>L: RpcClient bound to existing Connection
    L->>RPC: request(Request<Replication>, timeout)
    RPC->>CC: send(encoded Request byte[])
    CC->>SC: transport delivers complete message
    SC-->>SRPC: receive() Request byte[]
    SRPC->>F: handle decoded Replication
    F->>ST: inspect and persist replication
    ST->>FR: inspect against LogStorage

    alt accepted
        FR-->>ST: accepted replacement and commit boundary
        ST->>LS: replaceSuffix / append batch / commit
        LS->>SG: sequential record writes
        SG->>SG: force touched segment bytes
        LS->>MD: append and force durable bounds record
        MD-->>ST: durable completion
        ST-->>F: completion on Replica owner
        F-->>SRPC: Response<ReplicationResult>
        SRPC->>SC: send(encoded Response byte[])
        SC->>CC: transport delivers complete message
        CC-->>RPC: receive() Response byte[]
        RPC-->>L: matched ReplicationResult
        L->>PT: advance(nodeId, matchIndex)
    else conflict
        FR-->>ST: ReplicationResult(conflict)
        ST-->>F: completion on Replica owner
        F-->>SRPC: Response<ReplicationResult>
        SRPC->>SC: send(encoded Response byte[])
        SC->>CC: transport delivers complete message
        CC-->>RPC: receive() Response byte[]
        RPC-->>L: matched ReplicationResult
        L->>PT: rewind(nodeId, nextIndex)
    end
```

## Key Invariants

```text
append != commit
commit != apply
```

An accepted replication response follows successful force of the acknowledged
records and their durable journal metadata publication. There is no unsafe
`sync = false` path. An append response is not proof of quorum commit or
StateMachine apply. The arrows show completion ordering; disk I/O runs on the
shared storage executor rather than the Replica protocol owner.

The diagram shows the durable-cache/cold-read source. In the 2026-11-11 revision,
the Leader may instead use its bounded, immutable accepted-memory prefix for
subsequent sends while local storage is pending. A valid remote ACK can release
the sending window immediately; consensus match progress is still capped by the
Leader's local durable index. An eligible commit has its own durable journal
publication before Apply. Sending an entry is not granting a local durable vote.
Versioned migration, journal checkpoint and recovery ordering remain owned by
the linked storage format. This revision is implemented but unverified; no
execution gates or Benchmark ran for these changes.

Runtime uses `io.hyperraft.discovery.HyperRaftDiscovery.registry().nodes()` for the peer address; Replication still owns progress and does not depend on Discovery. Peer connection establishment belongs to Runtime's join/recovery path through the peer connection owner, not the per-entry replication hot path. Aeron's internal `AeronPeerTransport` implements that side without a Runtime dependency on Aeron types.
The peer connection owner also binds one `RpcClient` to each active `Connection`. RPC encodes and matches replication Request/Response; Transport moves complete `byte[]` messages and does not parse `Replication`.
Peer NodeIds come from `GroupMembership.configuration().participants()`; voter eligibility and quorum use that same effective configuration.
