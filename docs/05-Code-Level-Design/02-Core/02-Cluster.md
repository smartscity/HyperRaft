# Cluster, Node, and Replica identities

`ClusterId`, `NodeId`, and `GroupId` are validated String value records in
`io.hyperraft.core.identity`; [Identity design](01-Identity.md) owns their
validation. `io.hyperraft.core.cluster.Node` is exactly
`Node(NodeId nodeId, Endpoint endpoint)`. The single Core
`io.hyperraft.core.endpoint.Endpoint` record contains host and port. Discovery
uses these values to publish Cluster membership and Node addresses.

`Cluster`, `Group`, and `Replica` are domain concepts, not separate public
Core Java records in the current baseline. One runtime Replica is the local
realization of one `(GroupId, NodeId)` pair. Effective Raft Membership and the
local hosted-replica catalog determine which Nodes host a Group; topology
Registry and desired Placement do not create a Replica by themselves.

Core `Node` contains no role, term, health, metrics, hosted-replica set,
connection, Aeron stream ID, or runtime state. A Node may host many Group
replicas, each with its own role and election.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Cluster

```java
public record Cluster(ClusterId clusterId) {}

// io.hyperraft.core.endpoint — the only Endpoint declaration
public record Endpoint(
        String host,
        int port
) {}

// io.hyperraft.core.cluster
public record Node(
        NodeId nodeId,
        Endpoint endpoint
) {}

public record Group(GroupId groupId) {}

public record Replica(
        GroupId groupId,
        NodeId nodeId
) {}
```

## Relationships

```text
Cluster
├── Node
└── Group

Node
└── Endpoint

Group × Node
└── Replica
```

## Semantics

```text
ClusterId
= stable Cluster identity

NodeId
= stable logical Node identity

Endpoint
= shared stable address model (host, port) for reaching a Node

GroupId
= stable Group identity

Replica
= one Group running on one Node
```

`Replica` identity is:

```text
(GroupId, NodeId)
```

## Boundary

`Node` does not contain:

```text
role
term
health
metrics
replicas
leaderCount
connection
runtime state
```

These belong to Runtime or Observability.

`Node.endpoint` is the address supplied by discovery and consumed by Transport. `Endpoint` has exactly one definition in `io.hyperraft.core.endpoint`; neither Transport nor Aeron declares a second address type. `Node` contains no registry configuration, Aeron stream IDs, or MTU length.

</details>
