# HyperRaftServer

```java
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.storage.config.StorageConfig;

public final class HyperRaftServer implements AutoCloseable {

    public static HyperRaftServer create(
            ServerConfig config,
            StateMachineFactory stateMachineFactory);

    public void start();
    public void stop();

    @Override
    public void close();
}

public record ServerConfig(
        ClusterId clusterId,
        Node node,
        HyperRaftDiscovery discovery,
        TransportConfig transport,
        StorageConfig storage,
        ObservabilityConfig observability
) {}

// io.hyperraft.server.application
public interface StateMachineFactory {
    StateMachine<?> create(GroupId groupId);
}

```

Server communication uses:

```text
Request<T>
Response<T>
```

`HyperRaftServer` does not define another protocol envelope.

For a Group request, Server validates `MessageHeader.clusterId` against its own Cluster and checks the local Replica's role before serving a Leader-only operation. A stale Group assignment or Leader selection is rejected; the Client refreshes its internal `ClientRouter` state before retrying. An Endpoint alone never proves leadership.

One Server receives one shareable `StateMachineFactory` directly. `ServerConfig` contains neither desired Placement nor a Node-local `List<GroupId>`. Server scans local Raft storage and recovers effective `Membership` for existing Groups; only a local Node present in that Membership hosts a Replica. Registry topology cannot reconstruct current Group assignment. Explicitly authorized first creation uses the Control Plane's validated deterministic desired placement to persist one initial STABLE Membership. For each local Replica in effective Membership, Server calls `stateMachineFactory.create(groupId)` exactly once and hands that distinct `StateMachine` to Runtime for recovery and lifecycle. No StateMachine, Replica, or Group storage directory is created for an unhosted Group. A null or identity-reused instance fails startup before service opens; each instance owns private `ApplicationState`/MemoryDB. Runtime does not import the Server-owned factory type.

`ServerConfig.discovery` imports `io.hyperraft.discovery.HyperRaftDiscovery`; `ServerConfig.storage` is the fixed `io.hyperraft.storage.config.StorageConfig` record. Server uses the local Core `Node` for its identity and listening Endpoint. Runtime resolves effective replication peer `NodeId` values through `discovery.registry().nodes()` to Core Endpoints. Server does not depend on Client.

`HyperRaftServer.create(ServerConfig, StateMachineFactory)` validates its config. `ServiceLoader` discovers providers; Server selects the unique provider whose `name()` matches `config.transport().provider()`. At this dynamic assembly boundary, Server calls `createServer(config.node().endpoint(), concreteConfig)` using the selected provider's config type; an incompatible provider/config pairing fails startup. One process activates one Transport provider at a time. A caller can supply `AeronTransportConfig.defaults()` to select the default `"aeron"` provider without making Server depend directly on the Aeron implementation.

Server / Runtime directly initialize HyperRaft's segmented-file `LogStorage`, `MetadataStorage`, and `SnapshotStorage` from `config.storage()` before recovering local Replicas. This fixed first-version storage has no provider selection.

```text
HyperRaftServer.create(ServerConfig, StateMachineFactory)
  → local Node(NodeId, core.endpoint.Endpoint)
  → io.hyperraft.discovery.HyperRaftDiscovery.registry()
  → storage.config.StorageConfig → segmented-file LogStorage / MetadataStorage / SnapshotStorage
  → ServiceLoader: TransportConfig.provider() matches selected provider name()
  → selected TransportProvider<C>.createServer(node.endpoint(), C)
  → TransportServer
  → recover effective local Membership; separately authorized first creation persists initial Membership
  → for each hosted local Group/Replica: StateMachineFactory.create(groupId)
  → hand distinct StateMachine and private ApplicationState/MemoryDB to Runtime
  → Runtime replication: Registry.nodes().get(peer NodeId) → peer Node.endpoint()
```
