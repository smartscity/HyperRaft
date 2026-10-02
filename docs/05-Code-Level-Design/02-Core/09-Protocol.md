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
        ClusterId clusterId,
        GroupId groupId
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

`MessageHeader` contains `requestId`, `clusterId`, and `groupId`. `groupId != null` identifies a Group-scoped request; `groupId == null` identifies a Cluster/Node-scoped request. It contains no sender or target Node ID; the sender identity needed for Raft decisions is carried by the payload, and Routing/Transport selects the target Core `Endpoint` outside the header.

For a Client Group request, the internal `ClientRouter` supplies the observed current `clusterId` and target `NodeId` from one Group routing state. `ConnectionManager` provides an existing `Connection` for that Node's Registry Endpoint; the connection sends. The receiving Server validates the header Cluster and its own Replica role. Registry topology is not encoded into the request, and neither Registry nor Transport selects a Leader. This refactor adds no route DTO or new wire field.

Protocol-specific payloads such as `Vote`, `VoteResult`, `Replication`, `Command`, and `MembershipChange` remain in their owning modules. The [Election contract](../03-Consensus/01-Election.md) defines the only Vote response fields: responder `term` and `granted`.
