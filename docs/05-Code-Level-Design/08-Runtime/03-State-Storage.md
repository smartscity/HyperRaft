# State / Storage Runtime

```java
public final class StateExecutor {
    public void apply(StateMachine<?> stateMachine, Command command);
    public <R> R query(StateMachine<?> stateMachine, Query<R> query);
}

public final class StorageCoordinator {
    public void append(LogEntry entry);
    public void append(List<LogEntry> entries);
    public void sync();
    public void saveMetadata(GroupId groupId, RaftMetadata metadata);
}
```
