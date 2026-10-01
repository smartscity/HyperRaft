# Snapshot / Sink / Recovery Runtime

```java
public final class SnapshotCoordinator {
    public CompletionStage<Snapshot> capture(GroupId groupId);
    public void restore(Snapshot snapshot);
    public void install(Snapshot snapshot);
}

public final class SinkRuntime {
    public void accept(GroupId groupId, LogEntry entry);
    public void start();
    public void stop();
}

interface DeliveryFlow {
    CompletionStage<Void> deliver(Sink sink, LogEntry entry);
}

interface RetryFlow {
    CompletionStage<Void> retry(Sink sink);
}

interface ReplayFlow {
    CompletionStage<Void> replay(Sink sink, long fromIndex);
}

public final class RecoveryCoordinator {
    public ReplicaRuntime recover(Replica replica);
}
```
