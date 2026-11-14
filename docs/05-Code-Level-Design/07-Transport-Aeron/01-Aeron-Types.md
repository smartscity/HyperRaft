# Aeron Types

## Current peer publication ownership

The current peer configuration remains
`AeronTransportConfig(directory, peerStreamId, outboundCapacity,
sendTimeoutMillis, embeddedDriver)`. The declarations below this section are
retained earlier sketches; this section and the module architecture describe the
implemented peer path.

`AeronPeerTransport` owns startup, reception and native transport shutdown.
`AeronPeerOutbound` owns accepted send count, deadlines, publication reuse, queued
encoding plans and exactly one terminal completion. Its monitor is also the
transport lifecycle lock. Drain releases the monitor between individual attempts;
it does not monopolize admission for an entire outbound queue. All publication
use and frame access occur under that monitor, including close. Existing shared
workers drive polling; no new thread or executor is introduced.

`AeronFrameSender` chooses by the complete encoded frame length and the actual
publication `maxPayloadLength()`. A fitting frame writes its immutable
`PeerProtocolCodec.Encoding` directly into `BufferClaim` storage. Each successful
claim commits on completed encoding or aborts on every exceptional exit. An
oversized frame uses a direct lease and fragmented `Publication.offer`. Backpressure,
not-connected and administrative retry codes preserve the frame and original
deadline. Success remains local publication acceptance, not delivery, persistence,
Raft commit or Apply. Cancellation of the returned future does not prematurely
release an accepted frame. Closed publications, maximum position, timeout and
shutdown fail accepted work and release its frame.

`DirectFramePool` owns at most `min(outboundCapacity, 32)` native buffers. Each is
at most `PeerProtocolCodec.MAX_FRAME_BYTES` (68,634 bytes), so active plus cached
storage is at most 2,196,288 bytes per transport. One 4 KiB buffer is prepared before
send admission opens; the rest are allocated only as needed. Growth frees an idle
buffer before replacement. Exhausting pool slots defers the offer without allocating
more storage. Returned buffers are reused, and close explicitly frees idle buffers;
an outstanding lease, if any, is freed when returned. The queue separately retains
at most `outboundCapacity` immutable messages. The byte bound is the sum of direct
buffer capacities; allocator bookkeeping/alignment, Aeron's own term buffers and
driver allocations are excluded. Inbound decoding retains an owned byte copy
because Runtime may keep a message after the Aeron receive callback returns.

The codec plan is infrastructure-neutral. Public PeerMessage construction and
payload access keep defensive copies. No wire bytes, public PeerTransport methods,
configuration fields, Core dependencies or durability/Apply semantics change.

## Shared receive/publication duty (2026-11-14)

`AeronPeerDuty` owns the ControlledFragmentAssembler and the single-caller native
work gate. `AeronPeerTransport.openDuty` opens resources but submits no task;
legacy start runs the identical duty in its supplied shared executor. A new
accepted send publishes readiness before the caller may park. The legacy loop
retains a 100 microsecond maximum requested idle wait; Server's shared shard owns
its own wait policy. Receive ABORT retains the existing fragment admission rules
and does not count a backpressured attempt as progress.

`AeronPeerOutbound` retains one bounded scheduling queue, ordered by each original
PendingSend's next eligible attempt and stable admission order. Drain performs at
most its positive allowance; a retry moves the same pending identity to a deadline
100 microseconds later, capped by its original absolute expiry. Only a dequeued
item's scheduling key may change. The queue head supplies the next deadline
without scanning all blocked sends. Fresh/unattempted output remains eligible;
blocked peers cannot prevent another eligible target or expired send from running.
Queue credits, admitted/drained observation counts, cancellation, native frame
leases and local-publication success semantics remain unchanged.

Transport close first closes admission and settles queued work. The duty gate
prevents new native calls and delays native resource release until any active call
leaves. In the normal Server lifecycle the shard has already exited, so release
is synchronous. Legacy completion callbacks may reenter close without joining
their own worker or freeing a frame/native subscription during active use.

`AeronPeerGeneration` owns one mode, native handles and the actual release outcome.
Each legacy task captures its generation. Legacy start may open a replacement only
after all prior native calls have exited and resource release succeeded; a failed
release retains the failure and cannot authorize restart. New driven opening is
single-use and cannot switch to legacy mode. A stale queued task has no path to a
later generation's handles. Close before the first opening remains the existing
no-op. Observation binding may be replaced after successful generation release.

## Retained earlier type sketches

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
