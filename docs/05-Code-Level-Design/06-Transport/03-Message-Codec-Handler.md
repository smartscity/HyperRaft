# Codec / Handler

```java
public interface ProtocolEncoder {

    int encode(
            Request<?> request,
            byte[] target,
            int offset);

    int encode(
            Response<?> response,
            byte[] target,
            int offset);
}

public interface ProtocolDecoder {

    Request<?> decodeRequest(
            byte[] source,
            int offset,
            int length);

    Response<?> decodeResponse(
            byte[] source,
            int offset,
            int length);
}

public interface RequestHandler {

    CompletionStage<Response<?>> handle(
            Request<?> request);
}
```

Package layout:

```text
io.hyperraft.transport
├── codec
│   ├── ProtocolEncoder
│   └── ProtocolDecoder
│
└── handler
    └── RequestHandler
```

Shared protocol models come from:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

`hyperraft-transport` does not define another `Message`, `Request`, or `Response` model.

For `Response<VoteResult>`, the codec follows the [Election payload contract](../03-Consensus/01-Election.md): responder term and granted flag only. It must not serialize an election rejection reason. The shared `MessageHeader(requestId, clusterId, groupId)` is unchanged.
