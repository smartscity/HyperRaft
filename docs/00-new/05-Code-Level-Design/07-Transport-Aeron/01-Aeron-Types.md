# Aeron Types

```java
// io.hyperraft.transport.aeron.config
public record AeronTransportConfig(
        int clientStreamId,
        int peerStreamId,
        int mtuLength
) implements TransportConfig {

    @Override
    public String provider() {
        return "aeron";
    }

    public static AeronTransportConfig defaults() {
        return new AeronTransportConfig(1001, 2001, 1408);
    }
}

// io.hyperraft.transport.aeron.spi
public final class AeronTransportProvider implements TransportProvider {

    public String name() {
        return "aeron";
    }

    public boolean supports(TransportConfig config) {
        return config instanceof AeronTransportConfig;
    }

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

    AeronChannelManager(AeronTransportConfig config);

    AeronChannel clientChannel(
            Endpoint endpoint);

    AeronChannel peerChannel(
            Node node);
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

`Endpoint` is `io.hyperraft.core.endpoint.Endpoint`; `Node` is `io.hyperraft.core.cluster.Node`. `AeronChannelManager` uses the passed `Node.endpoint()` (or a routed Core Endpoint for Client calls) plus its `AeronTransportConfig` to construct channel URIs and stream/MTU settings. It does not resolve NodeId through a registry or create another Endpoint type.

`AeronTransportConfig.defaults()` supplies local startup defaults. Local configuration may override the three values before provider creation; `clientStreamId`, `peerStreamId`, and `mtuLength` are never registry fields or members of `Node`. `AeronTransportProvider.supports(config)` accepts only `AeronTransportConfig`; both `createClient` and `createServer` reject unsupported configs before using Aeron-specific fields.

`AeronTransportProvider.name()` returns `"aeron"`, matching `AeronTransportConfig.provider()`. Aeron remains the default Transport through `AeronTransportConfig.defaults()`; Client and Server depend only on the Transport SPI when selecting it.

`AeronProtocolCodec` implements the transport-neutral `ProtocolEncoder` / `ProtocolDecoder` contracts.

Aeron does not define its own protocol envelope.
