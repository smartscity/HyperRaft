# HyperRaftClient

```java
import io.hyperraft.core.membership.command.MembershipChange;
import io.hyperraft.discovery.NodeDiscovery;

// io.hyperraft.client
public record ClientConfig(
        ClusterId clusterId,
        NodeDiscovery discovery,
        TransportConfig transport
) {}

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

`ClientConfig.discovery` imports `io.hyperraft.discovery.NodeDiscovery`. The local implementation is defined in [Discovery](../14-Discovery/01-Node-Discovery.md); future registry-backed implementations belong to separate adapter modules. No registry URL, credential, namespace, or watch policy is a TransportConfig field. `ReadConsistency` comes from Core query and `MembershipChange` from `io.hyperraft.core.membership.command`.

`HyperRaftClient.create(ClientConfig)` validates the cluster ID, discovery, and concrete transport config. `ServiceLoader` discovers providers; Client selects the unique provider whose `name()` matches `config.transport().provider()`. At this dynamic assembly boundary, Client invokes `createClient` with the selected provider's concrete config type; an incompatible pairing fails creation before the first request. One process activates one provider at a time. A caller can supply `AeronTransportConfig.defaults()` to select the default `"aeron"` provider; Client does not depend directly on Aeron. `GroupRouter` uses discovered `Node` values and leader information to resolve `GroupId` to a Core Endpoint and may refresh that routing after leadership changes. Discovery itself does not perform Group routing.

```text
HyperRaftClient.create(ClientConfig)
  → io.hyperraft.discovery.NodeDiscovery.nodes()/find(NodeId)
  → Node(NodeId, core.endpoint.Endpoint)
  → GroupRouter.route(GroupId)
  → ServiceLoader: TransportConfig.provider() matches selected provider name()
  → selected TransportProvider<C>.createClient(C)
  → TransportClient.request(core.endpoint.Endpoint, Request<?>)
```
