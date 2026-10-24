# HyperRaftDiscovery and Registry

```java
// io.hyperraft.discovery
public interface HyperRaftDiscovery {
    Registry registry();
}

public record Registry(
        Map<ClusterId, Set<NodeId>> clusterNodes,
        Map<NodeId, Node> nodes,
        Map<NodeId, String> transportProviders
) {}
```

`Registry` is one immutable snapshot of **topology facts**: which Nodes belong to each Cluster, each Node's Core `NodeId` and `Endpoint`, and the Transport provider name each Node advertises. `Node` remains the single Core `Node(NodeId, Endpoint)` type; no second Endpoint or Node role field is introduced. Every NodeId is unique, every Cluster member has a Node entry, and every provider name is nonblank. Snapshot construction defensively copies all maps and sets. A Discovery implementation may atomically publish a newer snapshot when topology or an Endpoint changes.

`HyperRaftDiscovery.registry()` returns the current local snapshot. It does not perform per-request routing or decide which Replica serves a request. A locally configured implementation can be supplied as `() -> configuredRegistry`; future Nacos, Etcd, and Consul adapters remain separate modules. Registry-specific addresses, credentials, and watch policies belong to those adapters, never to `TransportConfig`.

Registry excludes `GroupId -> ClusterId`, Leader/Follower/Learner role, Raft term, desired Placement, and live connection handles. The Client's internal `ClientRouter` owns dynamic Group routing state; the Client's `ConnectionManager` owns connection caching and release. Runtime and Server may use `registry().nodes().get(nodeId).endpoint()` to resolve an effective Membership peer, but they never treat Registry topology as authority to add a membership participant or elect a Leader.

The per-Node `transportProviders` value names the provider (for example, `"aeron"`); Aeron stream IDs and MTU remain in local `AeronTransportConfig`. A Client process activates one Transport provider, so it rejects a Registry Node it cannot communicate with rather than silently switching providers.
