# Client Startup and Routing Flow

Status: retained future proposal. The generic TransportClient, ConnectionManager,
RpcClient and authoritative Group-move publication path below are not implemented
by the current Client. The [Client contract](../05-Code-Level-Design/09-Client/01-Client.md)
owns its actual builder, Aeron channel, bootstrap routing and timeout defaults.
This alignment approves none of the proposal's open routing-source decisions.

## Connection establishment

```mermaid
sequenceDiagram
    participant A as Application
    participant C as HyperRaftClient
    participant D as HyperRaftDiscovery
    participant P as TransportProvider
    participant CM as ConnectionManager
    participant TC as TransportClient
    participant CN as Connection
    participant RPC as RpcClient

    A->>C: create(discovery, transportConfig, applicationPayloadCodecs)
    C->>C: assemble business codecs with built-in Core codecs; validate IDs
    C->>P: select provider by transportConfig.provider()
    P-->>C: createClient(transportConfig)
    A->>C: start()
    C->>D: registry()
    D-->>C: static Registry snapshot
    C->>CM: connectRegistered(Registry)
    loop each registered Node Endpoint, with bounded concurrency
        CM->>TC: connect(endpoint)
        TC-->>CM: Connection or failure
        CM->>RPC: construct once with Connection and ProtocolCodec
        RPC->>CN: arm receive() loop
        CM->>CM: cache Connection + RpcClient by NodeId + Endpoint
    end
    alt all required local connections active
        CM-->>C: ready connection view
        C-->>A: Client ready
    else connection failed
        CM->>CN: close acquired connections
        C-->>A: start failed; Client unavailable
    end
```

Registry contains static Cluster/Node topology and Transport provider names, not Group assignments, Replica roles, or connection handles. `ConnectionManager` controls connection caching, reconnect, and release; Transport creates physical Aeron channels. Each cached Connection has one `RpcClient` matching responses on its receive loop. A locally active connection is not a remote liveness test. No request creates a connection.

## Request and Group move

```mermaid
sequenceDiagram
    participant A as Application
    participant C as HyperRaftClient
    participant R as ClientRouter
    participant CM as ConnectionManager
    participant RPC as RpcClient
    participant CC as Client Connection
    participant SC as Server Connection
    participant SRPC as RpcServer
    participant S as Target Server

    A->>C: execute(groupId, command)
    C->>R: selectWrite(groupId, Registry)
    R-->>C: current ClusterId and Leader NodeId from one Router state
    C->>CM: requireConnected(nodeId, Registry Endpoint)
    CM-->>C: RpcClient bound to existing Connection
    C->>RPC: request(Request<Command> with MessageHeader(requestId, clusterId, groupId), timeout)
    RPC->>CC: send(encoded Request byte[])
    CC->>SC: transport delivers complete message
    SC-->>SRPC: receive() Request byte[]
    SRPC->>S: handle decoded Request<Command>
    S-->>SRPC: Response<WriteResult> or NOT_LEADER
    SRPC->>SC: send(encoded Response byte[])
    SC->>CC: transport delivers complete message
    CC-->>RPC: receive() Response byte[]
    RPC-->>C: match requestId and complete future
    opt Group moved or Leader changed
        R->>R: replace current Group state atomically
        C->>R: selectWrite(groupId, latest Registry)
        R-->>C: new ClusterId and Leader NodeId
        C->>CM: requireConnected(new nodeId, Registry Endpoint)
        CM-->>C: existing RpcClient or unavailable
    end
```

A Group move changes Router state, not Registry topology. If destination Nodes already occur in the Registry, their connections and RPC clients were established at startup and can be reused. If topology adds a Node later, `ConnectionManager` connects it before the new Registry snapshot and corresponding Router target become eligible. A stale request can receive rejection from the Server; retries are bounded, and ambiguous writes are not reported as rolled back. A local RPC timeout fails its pending future without inventing a wire response. `LINEARIZABLE` queries use the Leader and ReadIndex; `LOCAL` queries may use a ready Follower, Learner, or Leader.

The source of the first Group assignment and subsequent move updates is the [open routing-source decision](../05-Code-Level-Design/09-Client/01-Client.md#open-routing-source-decision). The diagram begins only after a current Router state is available; it does not imply a new wire request.
