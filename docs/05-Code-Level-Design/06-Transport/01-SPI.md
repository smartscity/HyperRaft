# Peer transport SPI

`PeerTransportProvider<C extends TransportConfig>` supplies a provider name,
a concrete configuration type, and `create(Endpoint, C)`. The current Aeron
provider is selected at Server assembly. `PeerTransport` starts with a
`PeerInbound` callback and shared executor, sends `PeerMessage` to a Core
`Endpoint` with an asynchronous completion, and closes its own native
resources. `PeerInbound` admits decoded messages into the bounded Replica
inbox; it does not execute consensus on the transport poller.

A provider owns implementation channels, queues, offer retries and close
order. Transport contracts contain no Aeron class, FileChannel, Group
membership mutation, or business StateMachine. The SPI is for the existing
Aeron provider and an actual alternate transport boundary, not a generic
service locator. Client Write/Query RPC is a separate current Aeron adapter,
not an implementation of this peer SPI.

## Compatible prepared sends (2026-11-14)

`sendEncoded(Endpoint, PeerProtocolCodec.Encoding)` is an additive default method.
Existing providers materialize a defensive `PeerMessage` and call their existing
`send`; Aeron retains the immutable encoding directly in its existing bounded
outbound queue. Completion still means local publication, not a remote ACK.
`PeerHeader` owns the five required envelope values. `PayloadEncoding` supplies
an exact bounded length and deterministic target writes; it must retain only
immutable owned data, never borrowed caller buffers. A plan may be written again
after backpressure. Cancellation does not revoke accepted publication work.
No inbound API, wire version, new queue, worker or pooled payload is introduced.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# SPI

```java
// io.hyperraft.transport.spi
import io.hyperraft.core.endpoint.Endpoint;

public interface TransportConfig {
    String provider();
}

public interface TransportProvider<C extends TransportConfig> {
    String name();
    TransportClient createClient(C config);
    TransportServer createServer(Endpoint endpoint, C config);
}
```

`TransportConfig.provider()` selects the one active provider by `name()`. `ServiceLoader` discovers provider implementations; Client and Server require one name match. Because their config fields have the `TransportConfig` static type, the selected generic provider is invoked through one localized cast at assembly. A concrete config type mismatch fails creation before traffic starts. If Client and Server coexist in one process, their provider names must match; a second provider cannot be activated concurrently. Implementations retain strongly typed config records. `Endpoint` is `io.hyperraft.core.endpoint.Endpoint`; the SPI config carries no registry/discovery settings or property map.

Provider selection concerns native communication only. `TransportProvider` neither creates nor selects a `ProtocolCodec` or `PayloadCodec`; [RPC assembly](03-Message-Codec-Handler.md) registers the application and framework payload codecs independently of Aeron/gRPC/HTTP provider choice.

</details>
