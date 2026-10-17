# Aeron Types

```java
import io.hyperraft.core.endpoint.Endpoint;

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
public final class AeronTransportProvider implements TransportProvider<AeronTransportConfig> {

    public String name() {
        return "aeron";
    }

    public TransportClient createClient(
            AeronTransportConfig config);

    public TransportServer createServer(
            Endpoint endpoint,
            AeronTransportConfig config);
}

public final class AeronTransportClient
        implements TransportClient {
    public CompletionStage<Connection> connect(Endpoint endpoint);
}

final class AeronConnection implements Connection {
    public CompletionStage<Void> send(byte[] message);
    public CompletionStage<byte[]> receive();
    public void close();
}

public final class AeronTransportServer
        implements TransportServer {
    public void start();
    public CompletionStage<Connection> accept();
    public void stop();
    public Endpoint endpoint();
}

final class AeronPeerTransport {
}

```

`Endpoint` is `io.hyperraft.core.endpoint.Endpoint`; `Node` is `io.hyperraft.core.cluster.Node`. The Aeron adapter uses the passed `Node.endpoint()` (or a routed Core Endpoint for Client calls) plus its `AeronTransportConfig` to construct native Publication/Subscription channels and stream/MTU settings. It does not resolve NodeId through a registry or create another Endpoint type.

`AeronTransportConfig.defaults()` supplies local startup defaults. Local configuration may override the three values before provider creation; `clientStreamId`, `peerStreamId`, and `mtuLength` are never registry fields or members of `Node`. `AeronTransportProvider` receives `AeronTransportConfig` through its generic SPI methods; `createServer` also receives the local Core `Endpoint` to bind.

`AeronTransportProvider.name()` returns `"aeron"`, matching `AeronTransportConfig.provider()`. Aeron remains the default Transport through `AeronTransportConfig.defaults()`; Client and Server depend only on the Transport SPI when selecting it.

`AeronTransportClient.connect(endpoint)` opens the response Subscription and request Publication before returning an `AeronConnection`. The Server's request Subscription accepts client Images; each accepted logical `AeronConnection` is associated with the response Publication for that Image. Native handles are released on close; no channel is allocated on a request path. `Connection.send(byte[])` offers one complete encoded protocol message, and `receive()` yields one complete message after Aeron fragment assembly. Offer/backpressure failure completes the send exceptionally when bounded admission cannot proceed; it never reports Raft success. The Client's `ConnectionManager` owns the connection cache and reconnection decisions. The existing `AeronPeerTransport` manages Runtime peer connection lifecycle without depending on the Client module.

Aeron does not parse `Request`, `Response`, `MessageHeader`, or `requestId`. The shared [ProtocolCodec](../06-Transport/03-Message-Codec-Handler.md) is owned by RPC in `hyperraft-transport`; no provider-specific protocol codec or second protocol envelope exists.
