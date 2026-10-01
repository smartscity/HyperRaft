# Read Flow

## Goal

Validate `LINEARIZABLE` and `FOLLOWER` reads.

```mermaid
sequenceDiagram
    participant C as HyperRaftClient
    participant D as NodeDiscovery (hyperraft-discovery)
    participant G as GroupRuntime
    participant RF as ReadFlow
    participant RB as ReadBarrier
    participant SE as StateExecutor
    participant SM as StateMachine

    C->>D: nodes()/find(NodeId)
    D-->>C: Node(endpoint)
    C->>G: read(query, LINEARIZABLE)
    G->>RF: execute(query, LINEARIZABLE)
    RF->>RB: establish barrier
    RB-->>RF: readIndex
    RF->>RF: wait appliedIndex >= readIndex
    RF->>SE: query(stateMachine, query)
    SE->>SM: query(query)
    SM-->>C: result
```

```mermaid
sequenceDiagram
    participant C as HyperRaftClient
    participant D as NodeDiscovery (hyperraft-discovery)
    participant F as Follower GroupRuntime
    participant RF as ReadFlow
    participant SE as StateExecutor
    participant SM as StateMachine

    C->>D: nodes()/find(NodeId)
    D-->>C: Node(endpoint)
    C->>F: read(query, FOLLOWER)
    F->>RF: execute(query, FOLLOWER)
    RF->>SE: query(stateMachine, query)
    SE->>SM: query(query)
    SM-->>C: potentially stale result
```

`io.hyperraft.discovery.NodeDiscovery` supplies Node Endpoints only. Client's `GroupRouter` retains Group and Leader routing responsibility; Discovery does not decide read consistency or the serving Replica.
