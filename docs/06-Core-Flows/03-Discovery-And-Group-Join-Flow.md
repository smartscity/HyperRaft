# Discovery And Group Join Flow

## Goal

Resolve peer Nodes and establish local Group participation.

```mermaid
flowchart LR
    M[Membership<br/>Member.NodeId] --> D[hyperraft-discovery.NodeDiscovery]
    D --> N[Node<br/>NodeId + Endpoint]
    N --> T[Transport]
    G[Group] --> R[Replica]
    N --> R
```

```mermaid
sequenceDiagram
    participant RT as Runtime
    participant M as Membership
    participant D as NodeDiscovery (hyperraft-discovery)
    participant T as Transport

    RT->>M: currentMembers()
    loop each Member
        RT->>D: find(member.nodeId)
        D-->>RT: Node(endpoint)
        RT->>T: prepare peer reachability
    end
```

## Boundary

```text
NodeDiscovery = NodeId -> Node -> Endpoint (io.hyperraft.discovery)
Membership    = consensus participants (io.hyperraft.core.membership.model)
GroupRouter   = Client-side GroupId -> Leader routing
```

Discovery does not select a Leader or change Group membership. Registry-specific adapters remain outside the `hyperraft-discovery` main module.
