# Aeron Types

```java
public final class AeronTransportProvider implements TransportProvider {

    public String name();

    public TransportClient createClient(
            TransportConfig config);

    public TransportServer createServer(
            TransportConfig config);
}

public final class AeronTransportClient
        implements TransportClient {
}

public final class AeronTransportServer
        implements TransportServer {
}

final class AeronPeerTransport {
}

final class AeronChannel {

    String channelUri();

    int streamId();
}

final class AeronChannelManager {

    AeronChannel clientChannel(
            Endpoint endpoint);

    AeronChannel peerChannel(
            NodeId nodeId);
}

final class AeronProtocolCodec
        implements ProtocolEncoder, ProtocolDecoder {

    public int encode(
            Request<?> request,
            byte[] target,
            int offset);

    public int encode(
            Response<?> response,
            byte[] target,
            int offset);

    public Request<?> decodeRequest(
            byte[] source,
            int offset,
            int length);

    public Response<?> decodeResponse(
            byte[] source,
            int offset,
            int length);
}
```

`Endpoint` uses the shared Core type.

`AeronProtocolCodec` implements the transport-neutral `ProtocolEncoder` / `ProtocolDecoder` contracts.

Aeron does not define its own protocol envelope.