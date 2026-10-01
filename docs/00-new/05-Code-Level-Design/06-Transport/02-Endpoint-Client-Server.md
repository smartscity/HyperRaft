# Client / Server

```java
public interface TransportClient {

    CompletionStage<Response<?>> request(
            Endpoint endpoint,
            Request<?> request);

    void send(
            Endpoint endpoint,
            Request<?> request);

    void close();
}

public interface TransportServer {

    void start();

    void stop();

    Endpoint endpoint();
}
```

`Endpoint` uses the shared Core type:

```text
io.hyperraft.core.endpoint.Endpoint
```

Both `TransportClient` target arguments and `TransportServer.endpoint()` use that exact Core type. `io.hyperraft.discovery.NodeDiscovery` supplies `Node(NodeId, Endpoint)` to Client routing and Server/Runtime peer resolution; Transport consumes the selected Endpoint and does not own discovery or registry settings. `hyperraft-transport` does not define another `Endpoint` or depend on Discovery.

The target `Endpoint` is supplied to `TransportClient.request(Endpoint, Request<?>)` by Routing/Discovery, outside `MessageHeader`. The header contains `requestId`, `clusterId`, and nullable `groupId` only.
