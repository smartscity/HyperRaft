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
