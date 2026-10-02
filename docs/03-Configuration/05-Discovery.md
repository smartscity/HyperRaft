# Discovery

## Goal

Resolve Node identity to network Endpoint without taking over Group placement or Raft membership.

## NodeDiscovery

```java
public interface NodeDiscovery {

    Collection<Node> nodes();

    Optional<Node> find(NodeId nodeId);
}
```

Responsibility:

```text
NodeId
    ↓
Node
    ↓
Endpoint
```

## Local Example

```text
1@127.0.0.1:8001
2@127.0.0.1:8002
3@127.0.0.1:8003
4@127.0.0.1:8004
5@127.0.0.1:8005
```

## Discovery Does Not Own

```text
GroupId -> ClusterId
Group placement
Replica placement
Leader selection
Membership
quorum
business key -> GroupId
```

Those belong to Placement, Consensus, or the business layer.

## Future Adapters

Future implementations may include:

```text
Nacos
Etcd
Consul
```

Registry-specific configuration remains in the adapter module.
