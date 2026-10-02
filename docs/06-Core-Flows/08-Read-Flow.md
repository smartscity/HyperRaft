# Read Flow

## Goal

Validate `LINEARIZABLE` and `FOLLOWER` reads.

## LINEARIZABLE Read

```mermaid
sequenceDiagram
    participant C as HyperRaftClient
    participant D as NodeDiscovery (hyperraft-discovery)
    participant G as GroupRuntime
    participant RF as ReadFlow
    participant RI as ReadIndexService
    participant SE as StateExecutor
    participant SM as StateMachine

    C->>D: nodes()/find(NodeId)
    D-->>C: Node(endpoint)

    C->>G: read(query, LINEARIZABLE)
    G->>RF: execute(query, LINEARIZABLE)

    RF->>RI: readIndex()
    RI-->>RF: readIndex

    RF->>RF: wait appliedIndex >= readIndex

    RF->>SE: query(stateMachine, query)
    SE->>SM: query(query)
    SM-->>SE: result
    SE-->>RF: result
    RF-->>G: result
    G-->>C: result
```

## FOLLOWER Read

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
    SM-->>SE: potentially stale result
    SE-->>RF: potentially stale result
    RF-->>F: potentially stale result
    F-->>C: potentially stale result
```

## Read Components

- `ReadFlow` selects the read path according to `ReadConsistency`.
- `ReadIndexService` establishes the safe ReadIndex required by `LINEARIZABLE` reads.
- `StateExecutor` executes the query against the local `StateMachine`.
- `StateMachine` owns the business state and returns the actual query result.

## Key Invariants

- `LINEARIZABLE` read must establish a valid ReadIndex before reading local state.
- `LINEARIZABLE` read must wait until `appliedIndex >= readIndex`.
- After the ReadIndex condition is satisfied, the actual query reads directly from the local `StateMachine`.
- `FOLLOWER` read does not establish a ReadIndex.
- `FOLLOWER` read may return stale data.
- `FOLLOWER` read executes directly against the local `StateMachine`.
- `ReadIndexService` is responsible only for ReadIndex safety semantics; it does not execute business queries.
- `StateExecutor` does not decide read consistency.
- `io.hyperraft.discovery.NodeDiscovery` supplies Node Endpoints only.
- Client `GroupRouter` retains Group and Leader routing responsibility.
- Discovery does not decide read consistency or the serving Replica.
- `LINEARIZABLE` and `FOLLOWER` describe consistency semantics, not storage implementation.
