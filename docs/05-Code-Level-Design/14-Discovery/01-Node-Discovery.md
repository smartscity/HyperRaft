# Node Discovery

```java
// io.hyperraft.discovery
public interface NodeDiscovery {
    Collection<Node> nodes();
    Optional<Node> find(NodeId nodeId);
}

public final class ConfigNodeDiscovery implements NodeDiscovery {
    public ConfigNodeDiscovery(Collection<Node> configuredNodes);
    @Override public Collection<Node> nodes();
    @Override public Optional<Node> find(NodeId nodeId);
}
```

`Node` and `NodeId` are Core types; `Node.endpoint()` returns the Core `Endpoint`. `ConfigNodeDiscovery` validates unique `NodeId` values and usable Endpoints, then exposes an immutable Node collection. Discovery resolves only Node identities and addresses; it does not resolve `GroupId` to a Leader, route Groups, change membership, or perform Transport/Consensus work.

Future Nacos, Etcd, and Consul implementations live in separate adapter modules, not in `hyperraft-discovery` or Core. Registry-specific configuration belongs to those adapters, not to `TransportConfig`.
