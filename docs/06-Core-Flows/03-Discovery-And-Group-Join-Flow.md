# Discovery And Group Join Flow

## Goal

Resolve peer Nodes and establish local Group participation.

```mermaid
flowchart LR
    M[GroupMembership<br/>participant NodeId] --> D[hyperraft-discovery.Registry.nodes]
    D --> N[Node<br/>NodeId + Endpoint]
    N --> T[Transport]
    G[Group] --> R[Replica]
    N --> R
```

```mermaid
sequenceDiagram
    participant RT as Runtime
    participant M as Membership
    participant D as HyperRaftDiscovery Registry
    participant P as Peer connection owner
    participant T as TransportClient
    participant RPC as RpcClient

    RT->>M: configuration().participants()
    loop each participant NodeId
        RT->>D: registry().nodes().get(member.nodeId)
        D-->>RT: Node(endpoint)
        RT->>P: establish peer connection(endpoint)
        P->>T: connect(endpoint)
        T-->>P: Connection
        P->>RPC: bind once to Connection and start receive()
    end
```

## Boundary

```text
Registry       = Cluster/Node topology and Endpoint facts
Membership     = effective consensus participants
ClientRouter   = Client-internal dynamic Group routing state
```

Discovery does not select a Leader, publish Replica roles, or change Group membership. Registry-specific adapters remain outside the `hyperraft-discovery` main module.

Runtime takes peer NodeIds from effective Membership, then Registry resolves their Endpoints from static topology. The Control Plane validates desired Cluster/Node topology under the [placement policy](../03-Configuration/04-Group-Placement.md); Registry can supply topology inputs but never determines effective Group Membership. Existing persisted Membership takes priority over initial bootstrap, and an unhosted Node creates no Replica. Desired Placement cannot add a peer to the effective Membership.

The peer connection owner reuses, reconnects, and closes peer connections and their associated `RpcClient` instances; Aeron implements its peer side through the existing internal `AeronPeerTransport`. Runtime does not import that concrete Aeron type. `TransportClient` only creates the connection from the selected Endpoint; it does not read Registry or Membership.
