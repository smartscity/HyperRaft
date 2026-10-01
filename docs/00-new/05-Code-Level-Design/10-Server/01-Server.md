# HyperRaftServer

```java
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
