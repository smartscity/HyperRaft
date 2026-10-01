# HyperRaftClient

```java
// io.hyperraft.client
public record ClientConfig(
        ClusterId clusterId,
        NodeDiscovery discovery,
        TransportConfig transport
) {}

// io.hyperraft.client.discovery
public interface NodeDiscovery {
    Collection<Node> nodes();
    Optional<Node> find(NodeId nodeId);
}

public final class ConfigNodeDiscovery implements NodeDiscovery {
    public ConfigNodeDiscovery(Collection<Node> configuredNodes);
    @Override public Collection<Node> nodes();
    @Override public Optional<Node> find(NodeId nodeId);
}

// io.hyperraft.client
public final class HyperRaftClient implements AutoCloseable {
    public static HyperRaftClient create(ClientConfig config);

    public CompletionStage<WriteResult> submit(
            GroupId groupId,
            Command command);

    public <R> CompletionStage<R> query(
            GroupId groupId,
            Query<R> query,
            ReadConsistency consistency);

    public ControlClient control();

    @Override
    public void close();
}

public interface GroupRouter {
    Endpoint route(GroupId groupId);
}

public interface RetryPolicy {
    boolean shouldRetry(int attempt, Throwable failure);
    Duration nextDelay(int attempt);
}

public interface ControlClient {
    CompletionStage<Void> changeMembership(
            GroupId groupId,
            MembershipChange change);

    CompletionStage<Void> transferLeadership(
            GroupId groupId,
            NodeId targetNodeId);
}
```

Internally, Client operations are wrapped as:

```text
Request<Command>
Request<Query<?>>
Request<MembershipChange>
```

and receive `Response<T>`.

The public Client API does not expose transport envelopes.

`ConfigNodeDiscovery` takes locally configured Core `Node` values, validates unique `NodeId` values and usable `Node.endpoint()`, and returns an immutable Node collection. Future `NacosNodeDiscovery`, `EtcdNodeDiscovery`, and `ConsulNodeDiscovery` belong to the same discovery package, not to TransportConfig. No registry URL, credential, namespace, or watch policy is a TransportConfig field.

`HyperRaftClient.create(ClientConfig)` validates the cluster ID, discovery, and concrete transport config. It loads `TransportProvider` implementations through the JDK `ServiceLoader`; because this three-field ClientConfig has no provider selector, exactly one provider must be installed for this Client. The provider validates that the supplied config is its `C`, creates the `TransportClient`, and the Client builds the existing `GroupRouter`. Missing, multiple, or mismatched providers fail creation before the first request; Client does not depend directly on Aeron. `GroupRouter` uses discovered `Node` values to resolve the shared Core Endpoint and may refresh that routing after leadership changes.

```text
HyperRaftClient.create(ClientConfig)
  → NodeDiscovery.nodes()/find(NodeId)
  → Node(NodeId, core.endpoint.Endpoint)
  → GroupRouter.route(GroupId)
  → TransportProvider<C extends TransportConfig>.createClient(C)
  → TransportClient.request(core.endpoint.Endpoint, Request<?>)
```
