# Cluster

```java
public record Cluster(ClusterId clusterId) {}

public record Endpoint(
        String host,
        int port
) {}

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
= current reachable network address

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

`Endpoint` should be shared by both `Node` and Transport.