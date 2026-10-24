# Read flow

Current read consistency values are `LINEARIZABLE` and `LOCAL` in Core
`ReadConsistency`. `QueryCompletionTracker` retains bounded per-Group request
work. `ReadIndexCoordinator` owns the batched quorum round;
`ApplyCoordinator` serializes the business query with apply on the Group's
shared State stripe.

```mermaid
sequenceDiagram
    participant Client as HyperRaftClient / ClientQueries
    participant Server as QueryCompletionTracker
    participant Replica as Replica Agent / ReadIndexCoordinator
    participant State as ApplyCoordinator / StateStripe
    participant Machine as StateMachine

    Client->>Server: QueryRequest(LINEARIZABLE)
    Server->>Replica: request ReadIndex
    Replica->>Replica: verify Leader current-term commit and quorum
    Replica-->>Server: safe committed barrier
    Server->>Server: wait appliedIndex >= barrier
    Server->>State: submit bounded query
    State->>Machine: query without mutation
    Machine-->>State: result
    State-->>Server: result
    Server-->>Client: QueryResponse
```

A `LOCAL` query skips the ReadIndex quorum step and executes against the
local applied state, so it may be stale. It never claims linearizability.
A `LINEARIZABLE` query cannot succeed without the quorum barrier and applied
index catch-up. The query callback may not mutate business state or perform
external blocking I/O. Timeout requests cooperative interruption; a callback
still running after timeout retains its bounded process slot until it exits.
Shutdown returns a terminal failure for admitted pending requests. These are
Client/Server and State owners' completion rules, not Discovery decisions.

The current [ReadIndex design](../05-Code-Level-Design/08-Runtime/06-Read-Index.md)
also covers Snapshot compaction: confirmation is anchored at the committed
index and its log term. The current-term correlated-voter quorum and applied
barrier remain required. SnapshotReadIndexIntegrationTest covers reads at the
snapshot boundary and after another write; it does not prove all fault timings.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Read Flow

## Goal

Validate `LINEARIZABLE` and `LOCAL` reads for a Group assigned to one Cluster.

For the current Query + ReadIndex MVP, `HyperRaftClient` sends Query frames over the existing `AeronWriteClient` streams. `AeronWriteServer` dispatches them to `QueryCompletionTracker`; `ReplicaRuntime` owns a Group-local `ReadIndexCoordinator`; `ApplyCoordinator` runs the Query on the State stripe. The diagrams below retain the later generic transport names (`RpcClient`, `RpcServer`, `ReadFlow`, and `ReadIndexService`). The active ReadIndex rules are in the [ReadIndex design](../05-Code-Level-Design/08-Runtime/06-Read-Index.md).

## LINEARIZABLE Read

```mermaid
sequenceDiagram
    participant C as HyperRaftClient
    participant R as ClientRouter
    participant CM as ConnectionManager
    participant RPC as RpcClient
    participant CC as Client Connection
    participant SC as Server Connection
    participant SRPC as RpcServer
    participant G as Group Leader Replica Runtime
    participant RF as ReadFlow
    participant RI as ReadIndexService
    participant SE as StateExecutor
    participant SM as StateMachine

    C->>C: pin active Registry snapshot
    C->>R: selectQuery(groupId, LINEARIZABLE, Registry)
    R-->>C: current clusterId and Leader nodeId
    C->>CM: requireConnected(nodeId, Registry Endpoint)
    CM-->>C: RpcClient bound to existing Connection

    C->>RPC: request(Request<Query>, timeout)
    RPC->>CC: send(encoded Request byte[])
    CC->>SC: transport delivers complete message
    SC-->>SRPC: receive() Request byte[], decode
    SRPC->>G: handle read Request
    G->>RF: execute(query, LINEARIZABLE)

    RF->>RI: readIndex(timeout), join compatible Group/term batch
    RI-->>RF: asynchronously complete valid readIndex

    RF->>RF: wait appliedIndex >= readIndex

    RF->>SE: query(stateMachine, query)
    SE->>SM: query(query)
    SM-->>SE: result
    SE-->>RF: result
    RF-->>G: result
    G-->>SRPC: Response<result>
    SRPC->>SC: send(encoded Response byte[])
    SC->>CC: transport delivers complete message
    CC-->>RPC: receive() Response byte[]
    RPC-->>C: match requestId and complete future
```

## LOCAL Read

```mermaid
sequenceDiagram
    participant C as HyperRaftClient
    participant R as ClientRouter
    participant CM as ConnectionManager
    participant RPC as RpcClient
    participant CC as Client Connection
    participant SC as Server Connection
    participant SRPC as RpcServer
    participant F as Local GroupRuntime
    participant RF as ReadFlow
    participant SE as StateExecutor
    participant SM as StateMachine

    C->>C: pin active Registry snapshot
    C->>R: selectQuery(groupId, LOCAL, Registry)
    R-->>C: current clusterId and ready Replica nodeId
    C->>CM: requireConnected(nodeId, Registry Endpoint)
    CM-->>C: RpcClient bound to existing Connection

    C->>RPC: request(Request<Query>, timeout)
    RPC->>CC: send(encoded Request byte[])
    CC->>SC: transport delivers complete message
    SC-->>SRPC: receive() Request byte[], decode
    SRPC->>F: handle read Request
    alt current Node does not host Group Replica
        F-->>SRPC: GROUP_NOT_HOSTED
    else local Replica exists and is ready
        F->>RF: execute(query, LOCAL)
        RF->>SE: query(stateMachine, query)
        SE->>SM: query(query)
        SM-->>SE: potentially stale result
        SE-->>RF: potentially stale result
        RF-->>F: potentially stale result
        F-->>SRPC: potentially stale result
    end
    SRPC->>SC: send(encoded Response byte[])
    SC->>CC: transport delivers complete message
    CC-->>RPC: receive() Response byte[]
    RPC-->>C: match requestId and complete future
```

## Read Components

- `ReadFlow` selects the read path according to `ReadConsistency`.
- `ReadIndexService` establishes the safe ReadIndex required by `LINEARIZABLE` reads.
- `StateExecutor` executes the query against the local `StateMachine`.
- `StateMachine` manages isolated business state and returns the actual query result; the application defines state-resource lifecycle.

## Key Invariants

- `LINEARIZABLE` read must establish a valid ReadIndex before reading local state.
- `LINEARIZABLE` read must wait until `appliedIndex >= readIndex`.
- After the ReadIndex condition is satisfied, the actual query reads directly from the local `StateMachine`.
- `LOCAL` read requires a ready local Group Replica and does not establish a ReadIndex.
- `LOCAL` read may return stale data and executes against that Replica's StateMachine.
- An unhosted Group returns `GROUP_NOT_HOSTED` without creating storage or a StateMachine.
- For `LOCAL`, the Router may select a ready Follower, Learner, or Leader from its current Group state; the receiving Server checks its own ready Replica. `LOCAL` does not require a ReadIndex or a Leader-only read on the Server.
- `ReadIndexService` is responsible only for ReadIndex safety semantics; it does not execute business queries.
- The internal [ReadIndexService](../05-Code-Level-Design/08-Runtime/06-Read-Index.md) batches compatible reads on the owning ReplicaAgent, bounds pending admission, and fails stale, timed-out, or leadership-invalidated reads. `ReadFlow` waits for StateAgent apply progress without blocking the ReplicaAgent.
- `StateExecutor` does not decide read consistency.
- `io.hyperraft.discovery.Registry` supplies static Cluster/Node topology and Endpoints only.
- Client `ClientRouter` owns dynamic Group assignment and request-specific Replica selection. `MessageHeader.clusterId` and the selected Node come from one pinned Router state; `ConnectionManager` supplies the `RpcClient` bound to the active `Connection` for that Node's Registry Endpoint. Transport never decodes the read Request.
- Discovery does not decide read consistency or the serving Replica.
- `LINEARIZABLE` and `LOCAL` describe consistency semantics, not storage implementation.

</details>
