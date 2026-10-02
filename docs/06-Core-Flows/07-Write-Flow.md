# Write Flow

## Goal

Validate one Command from Client submission to commit and StateMachine apply.

```mermaid
sequenceDiagram
    participant B as Business Caller
    participant C as HyperRaftClient
    participant D as NodeDiscovery (hyperraft-discovery)
    participant GR as GroupRouter
    participant T as TransportClient
    participant G as GroupRuntime / Leader
    participant LS as LogStorage
    participant RP as Replication
    participant CP as Commit
    participant SE as StateExecutor
    participant SM as StateMachine
    participant SR as SinkRuntime

    B->>C: submit(groupId, command)
    C->>D: nodes()/find(NodeId)
    D-->>C: Node(endpoint)
    C->>GR: route(groupId)
    GR-->>C: Endpoint
    C->>T: request(Endpoint, Request<Command>)
    T->>G: request

    G->>LS: append(LogEntry)
    G->>RP: replicate
    RP-->>G: quorum ACK
    G->>CP: evaluate commit
    CP-->>G: committed

    G->>SE: apply(stateMachine, command)
    SE->>SM: apply(command)
    SM-->>SE: completed

    G-->>T: Response<WriteResult>
    T-->>C: response
    C-->>B: WriteResult

    G->>SR: accept(applied output)
```

## Validate

- Initial Group routing.
- `NOT_LEADER` + leader hint.
- GroupRouter refresh.
- Committed write with lost response.
- Retry / deduplication semantics.
- `NodeDiscovery` supplies Node addresses; `GroupRouter` alone maps `GroupId` to the current Leader route.
