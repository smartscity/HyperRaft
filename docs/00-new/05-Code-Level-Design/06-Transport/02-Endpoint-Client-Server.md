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

Both `TransportClient` target arguments and `TransportServer.endpoint()` use that exact Core type. `NodeDiscovery` supplies `Node(NodeId, Endpoint)` to Client routing; Transport consumes the selected Endpoint and does not own discovery or registry settings. `hyperraft-transport` does not define another `Endpoint`.
