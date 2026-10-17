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

`MessageHeader` contains exactly `requestId`, `clusterId`, and `groupId`. A non-null `groupId` identifies a Group request; a null `groupId` identifies a Cluster/Node request. `clusterId` is required in both cases. `ClusterId` and `GroupId` follow the [Core String ID contract](01-Identity.md); `requestId` remains a long correlation value. There is no separate scope type. The header contains no sender or target Node ID; the sender identity needed for Raft decisions is carried by the payload, and Routing/Transport selects the target Core `Endpoint` outside the header.

For a Client Group request, the internal `ClientRouter` supplies the observed current `clusterId` and target `NodeId` from one Group routing state. `ConnectionManager` provides an existing `RpcClient` bound to that Node's active `Connection`. RPC encodes the envelope and matches the response by `requestId`; the Connection only moves the complete encoded `byte[]`. The receiving Server validates the header Cluster and its own Replica role. Registry topology is not encoded into the request, and neither Registry nor Transport selects a Leader. This refactor adds no route DTO or new wire field. The [RPC contract](../06-Transport/03-Message-Codec-Handler.md) owns encoding, pending-request matching, and local timeout behavior. A local timeout completes the RPC future exceptionally; it is not a wire `ResponseStatus.TIMEOUT` invented by Transport.

Protocol-specific payloads such as `Vote`, `VoteResult`, `Replication`, `Command`, and `MembershipChange` remain in their owning modules. The [Election contract](../03-Consensus/01-Election.md) defines the only Vote response fields: responder `term` and `granted`.

The encoded envelope has these logical fields; transport-specific frames are not part of it:

```text
Request bytes  = kind(request) + MessageHeader + payloadTypeId/null + payloadLength + payloadBytes
Response bytes = kind(response) + MessageHeader + ResponseStatus + payloadTypeId/null + payloadLength + payloadBytes
```

The header's three fields are unchanged. `payloadTypeId` identifies one registered concrete body type and is **outside** `MessageHeader`; a null body uses the null marker with zero payload bytes. The [PayloadCodec contract](../06-Transport/03-Message-Codec-Handler.md) owns mapping from a stable type ID to a concrete payload; applications register business types, and framework assembly registers Raft types above Transport. The exact binary field widths and compatibility version remain a separate wire-format decision before implementation.
