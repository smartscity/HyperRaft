# Protocol

```java
public record Request<T>(
        MessageHeader header,
        T body
) {}

public record Response<T>(
        MessageHeader header,
        ResponseStatus status,
        T body
) {}

public record MessageHeader(
        long requestId,
        MessageScope scope
) {}

public sealed interface MessageScope
        permits ClusterScope, GroupScope {
}

public record ClusterScope(
        ClusterId clusterId
) implements MessageScope {
}

public record GroupScope(
        ClusterId clusterId,
        GroupId groupId
) implements MessageScope {
}

public enum ResponseStatus {
    OK,
    REJECTED,
    NOT_LEADER,
    TIMEOUT,
    ERROR
}
```

`Request<T>` / `Response<T>` are shared transport-neutral protocol envelopes.

`MessageHeader` contains request identity and either a cluster or Group scope. It contains no sender or target Node ID; the sender identity needed for Raft decisions is carried by the payload, and Routing/Transport selects the target Core `Endpoint` outside the header.

Protocol-specific payloads such as `Vote`, `Replication`, `Command`, and `MembershipChange` remain in their owning modules.
