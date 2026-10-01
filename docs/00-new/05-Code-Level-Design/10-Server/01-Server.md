# HyperRaftServer

```java
import io.hyperraft.discovery.NodeDiscovery;

public final class HyperRaftServer implements AutoCloseable {

    public static HyperRaftServer create(
            ServerConfig config,
            ApplicationDefinition application);

    public void start();
    public void stop();

    @Override
    public void close();
}

public record ServerConfig(
        ClusterId clusterId,
        Node node,
        NodeDiscovery discovery,
        TransportConfig transport,
        StorageConfig storage,
        ObservabilityConfig observability
) {}

public interface StateMachineFactory {
    StateMachine<?> create(GroupId groupId);
}

public record StateMachineBinding(
        String applicationType,
        StateMachineFactory factory
) {}

public record ApplicationDefinition(
        List<StateMachineBinding> stateMachines
) {}
```

Server communication uses:

```text
Request<T>
Response<T>
```

`HyperRaftServer` does not define another protocol envelope.

`ServerConfig.discovery` imports `io.hyperraft.discovery.NodeDiscovery`; `ServerConfig.storage` is `io.hyperraft.storage.config.StorageConfig`. Server uses the local Core `Node` for its identity and listening Endpoint. Runtime uses the shared Discovery contract to resolve replication peer `NodeId` values to Core Endpoints. Server does not depend on Client.

`HyperRaftServer.create(ServerConfig, ApplicationDefinition)` validates its config, loads `ServiceLoader<TransportProvider>`, then selects the unique provider whose `name()` matches `config.transport().provider()` and whose `supports(config.transport())` succeeds. Server calls `createServer(config.transport())` directly; no generic capture cast is needed. Missing, duplicate-name, or unsupported providers fail startup. A caller can supply `AeronTransportConfig.defaults()` to select the default `"aeron"` provider without making Server depend directly on the Aeron implementation.

```text
HyperRaftServer.create(ServerConfig, ApplicationDefinition)
  → local Node(NodeId, core.endpoint.Endpoint)
  → io.hyperraft.discovery.NodeDiscovery
  → storage.config.StorageConfig
  → ServiceLoader<TransportProvider>: TransportConfig.provider() matches name() and supports(config)
  → TransportProvider.createServer(TransportConfig)
  → TransportServer
  → Runtime replication: NodeDiscovery.find(peer NodeId) → peer Node.endpoint()
```
