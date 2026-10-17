# Leader Failover Flow

## Goal

Validate continuity after Leader loss.

```mermaid
sequenceDiagram
    participant C as Client
    participant L1 as Old Group Leader Replica
    participant F1 as Group VOTER Replica A (new Leader)
    participant F2 as Group VOTER Replica B
    participant R as ClientRouter
    participant CM as ConnectionManager
    participant RPC as RpcClient
    participant CN as Connection

    L1--xF1: unavailable
    L1--xF2: unavailable

    F1->>F1: election timeout
    F1->>F2: Request<Vote>
    F2-->>F1: VoteResult(term, granted)
    F1->>F1: become Leader

    C->>L1: request
    L1--xC: failure / NOT_LEADER
    C->>R: refresh current Group state
    R-->>C: current ClusterId and new Leader NodeId
    C->>CM: requireConnected(new Leader NodeId, Registry Endpoint)
    CM-->>C: RpcClient bound to existing Connection
    C->>RPC: request with MessageHeader(requestId, clusterId, groupId)
    RPC->>CN: send(encoded Request byte[])
    CN->>F1: deliver on existing channel
```

Election participants come from effective Group Membership. Client `ClientRouter` refreshes its Group-local Leader and Cluster state after a failure; it does not change the static Registry or create a connection. `ConnectionManager` supplies the `RpcClient` bound to an existing `Connection`, or reconnects outside the request path after failure. RPC handles request matching and local timeout; the receiving Server validates its own role and Cluster. Failover elects no Cluster-global or Node-global Leader.
