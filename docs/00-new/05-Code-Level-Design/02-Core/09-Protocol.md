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
        ClusterId clusterId,
        GroupId groupId,
        NodeId sourceNodeId,
        NodeId targetNodeId,
        long requestId
) {}

public enum ResponseStatus {
    OK,
    REJECTED,
    NOT_LEADER,
    TIMEOUT,
    ERROR
}
```

`Request<T>` / `Response<T>` are shared transport-neutral protocol envelopes.

Protocol-specific payloads such as `Vote`, `Replication`, `Command`, and `MembershipChange` remain in their owning modules.
