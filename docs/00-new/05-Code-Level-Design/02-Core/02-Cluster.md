# Cluster

```java
public record Cluster(ClusterId clusterId) {}

public record Node(NodeId nodeId) {}

public record Group(GroupId groupId) {}

public record Replica(
        GroupId groupId,
        NodeId nodeId
) {}
```

`Replica = Group × Node`.
