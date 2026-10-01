# HyperRaftClient

```java
public final class HyperRaftClient implements AutoCloseable {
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
