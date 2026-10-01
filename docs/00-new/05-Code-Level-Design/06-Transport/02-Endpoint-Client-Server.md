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

`hyperraft-transport` does not define another `Endpoint`.