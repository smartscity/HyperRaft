# RPC / Codec / Handler

## Current wire and application codec owners

`PeerProtocolCodec.prepare` produces an immutable `Encoding` plan with the exact
frame length and `writeTo(ByteBuffer)` operation. This transport-neutral bridge
allows an adapter to supply managed destination storage; it owns no Aeron types.
The existing `encode(PeerMessage)` delegates to the same plan, retaining byte-for-byte
compatibility. The plan owns encoded identity fields and retains the immutable
PeerMessage. Package-private payload copying avoids an intermediate clone without
exposing the owned array; the public constructor and payload accessor still clone.
Writing rejects insufficient destination space before mutation, advances only the
frame region and restores the destination's byte order. Peer v1 and bound-ticket
v2 framing and payload limits remain unchanged.

The 2026-11-14 compatible extension also prepares a `PeerHeader` and immutable
`PayloadEncoding` without first materializing a `PeerMessage` payload. Runtime's
replication plan retains existing immutable Replication/LogEntry values;
LogEntry copies its bytes into a caller's ByteBuffer without exposing its array.
Existing constructors and payload getters remain defensive. The envelope checks
length before admission, confines writes to the payload region and checks exact
consumption. Legacy encoding and transport fallback use the same plan. Aeron
owns the existing claim/direct-frame lifetime; plans own no native resources.
Actual payload encoding can now occur on the outbound owner: the Runtime SENT
marker remains a handoff marker, not proof of publication or eliminated work.

An optional [SBE application codec](04-SBE-Application-Codecs.md) supplies the
same Command/Query interfaces using application-owned generated message adapters.
Selection is explicit at assembly; default record codecs remain the default.

PeerProtocolCodec uses peer frame v1; WriteRpcCodec uses write frame v4;
QueryRpcCodec uses query frame v2; AdminRpcCodec uses admin frame v5. The current
write response includes the encoded business R, bounded by MAX_RESULT_BYTES
(32 KiB). Old write frames are rejected rather than silently downgraded.
CommandCodec owns both command and typed write-result encoding/decoding;
QueryCodec owns query/result encoding. The default implementations share the
record result dialect through RecordResultCodec. These existing contracts are
covered by the current compatibility tests; no wire version changes here.

The unimplemented [R3-S1.2 Admin/transfer wire proposal](05-S1-Admin-And-Transfer-Wire.md)
defines Admin v6 and guarded TimeoutNow over Peer v2, capability negotiation,
and explicit rejection of the old transfer entry points. It does not change
the current versions stated above or authorize implementation.

The generic ProtocolCodec/PayloadCodec/RpcClient/RpcServer sections below are
retained future sketches. They are not the current peer SPI or Client RPC
implementation. [Peer SPI](01-SPI.md) and the concrete codecs own current
boundaries; [typed-result review](../../engineering/Typed-Write-Result-Review.md)
records result ownership and compatibility.

The Query + ReadIndex MVP extends the implemented Aeron Client RPC path with a distinct Query request/response frame version. Its envelope carries request ID, Cluster ID, Group ID, reply Endpoint, `ReadConsistency`, a positive relative `timeoutNanos`, and bounded opaque Query bytes. The Client sends its remaining request budget; the Server caps that budget by its configured read timeout and tracks a monotonic local deadline. Each side enforces its own deadline. One application `QueryCodec` is shared by Client and Server; `DefaultQueryCodec` uses a versioned deterministic binary format for record Queries and supported result values. A successful result carries its concrete result type name and payload. Business Query decoding occurs on the State stripe immediately before `StateMachine.query`. The generic `PayloadCodec<T>`/`ProtocolCodec` design below remains a later-phase sketch and is not introduced by this MVP.

```java
// io.hyperraft.transport.rpc.codec
public interface PayloadCodec<T> {
    String typeId();
    Class<T> javaType();
    byte[] encode(T value);
    T decode(byte[] payload);
}

public final class ProtocolCodec {
    public ProtocolCodec(Collection<PayloadCodec<?>> payloadCodecs);
    public byte[] encodeRequest(Request<?> request);
    public byte[] encodeResponse(Response<?> response);
    public Request<?> decodeRequest(byte[] message);
    public Response<?> decodeResponse(byte[] message);
}

// io.hyperraft.transport.rpc
public final class RpcClient implements AutoCloseable {
    public RpcClient(Connection connection, ProtocolCodec codec);
    public CompletionStage<Response<?>> request(
            Request<?> request,
            Duration timeout);
    @Override public void close();
}

public final class RpcServer implements AutoCloseable {
    public RpcServer(
            TransportServer transportServer,
            ProtocolCodec codec,
            RequestHandler handler);
    public void start();
    @Override public void close();
}

// io.hyperraft.transport.rpc.handler
public interface RequestHandler {
    CompletionStage<Response<?>> handle(Request<?> request);
}
```

Package layout:

```text
io.hyperraft.transport.rpc
├── RpcClient
├── RpcServer
├── codec
│   ├── PayloadCodec<T>
│   └── ProtocolCodec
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

`hyperraft-transport` does not define another `Message`, `Request`, or `Response` model. `ProtocolCodec` is one transport-neutral envelope implementation. It knows only the Core `Request`/`Response`/`MessageHeader` fields, `ResponseStatus`, and the registered `PayloadCodec<?>` contracts; it has no static dependency on Consensus, Replication, Runtime, or business classes. Aeron, gRPC, and HTTP adapters do not each define a different HyperRaft protocol codec. The encoded `byte[]` is exactly one complete protocol message. The Core protocol remains the source of truth for the envelope; the Transport SPI only carries bytes.

Each `PayloadCodec<T>` owns one concrete payload type and one stable, nonempty wire `typeId()`. `javaType()` is the exact Java type accepted by `encode`; `decode` reconstructs that same type from independent payload bytes. `ProtocolCodec` maps outbound values by exact registered Java type and inbound values by wire type ID. It writes the type ID and payload bytes **outside** the unchanged `MessageHeader` fields; it handles a null body with an explicit null marker without calling a PayloadCodec. Duplicate type IDs or Java types fail assembly. Unregistered types, malformed payloads, and codec failures fail the affected RPC; there is no silent fallback to Java class names or reflection. The same business type IDs and encodings must be registered on Client and Server. Codec instances are shared across connections and Groups, so they must be thread-safe and hold no Group mutable state.

The application supplies codecs for its concrete `Command`, `Query`, and query-result types when creating Client and Server. `ProtocolCodec` registers the framework codecs for Core shared payloads, which `hyperraft-transport` may depend on. Runtime/Server assembly adds framework codecs for Raft `Vote`, `VoteResult`, `Replication`, and `ReplicationResult`, because it already depends on their owning modules. Those implementations are internal classes, not new public transport types. Assembly combines business and framework codecs into one `ProtocolCodec` and rejects collisions before traffic. This preserves the dependency direction: `hyperraft-transport` never imports Consensus or Replication. Payload encoding executes outside deterministic StateMachine apply.

`RpcClient` is created once per active `Connection`; its constructor arms the first `Connection.receive()` and it owns the bounded pending-request table and single receive loop. Before `send`, it registers `request.header().requestId()`; duplicate pending IDs fail immediately. A response with the matching ID completes the corresponding future, even if responses arrive out of order. Send failure, connection close, or timeout removes and fails the pending request. Late responses after timeout are discarded; a timeout or uncertain send failure does not establish that a write was rolled back. An RPC timeout is a locally failed future, not a fabricated wire `ResponseStatus.TIMEOUT`. The existing wire enum is unchanged. Router refresh and retry across a new Leader remain in the Client, which has the routing state; `RpcClient` never chooses another Node or silently resends a Command. `RpcClient.close()` stops new requests and fails pending futures; the Client `ConnectionManager` or Runtime peer owner owns and then closes the borrowed `Connection`, which terminates its outstanding `receive()`.

`RpcServer.start()` starts its `TransportServer` after Replica readiness, then repeatedly calls `accept()` and starts one `receive()` loop per accepted logical connection. For each complete message it decodes a `Request`, calls the supplied `RequestHandler`, encodes the returned `Response` with the same request header, and calls `Connection.send(byte[])`. It bounds admitted requests and does not block an Aeron poller or Hot Path Agent while a handler runs. `close()` stops admission, terminates pending RPC work according to the Server shutdown contract, and closes the TransportServer.

```mermaid
classDiagram
    class TransportClient {
        <<interface>>
        +connect(Endpoint) CompletionStage~Connection~
    }
    class Connection {
        <<interface>>
        +send(byte[]) CompletionStage~Void~
        +receive() CompletionStage~byte[]~
        +close() void
    }
    class TransportServer {
        <<interface>>
        +start() void
        +accept() CompletionStage~Connection~
        +stop() void
    }
    class RpcClient {
        +request(Request, Duration) CompletionStage~Response~
        +close() void
    }
    class RpcServer {
        +start() void
        +close() void
    }
    class ProtocolCodec {
        +ProtocolCodec(Collection~PayloadCodec~)
        +encodeRequest(Request) byte[]
        +encodeResponse(Response) byte[]
        +decodeRequest(byte[]) Request
        +decodeResponse(byte[]) Response
    }
    class RequestHandler {
        <<interface>>
        +handle(Request) CompletionStage~Response~
    }
    class PayloadCodec {
        <<interface>>
        +typeId() String
        +javaType() Class
        +encode(value) byte[]
        +decode(byte[]) Object
    }
    TransportClient --> Connection : creates
    TransportServer --> Connection : accepts
    RpcClient --> Connection : sends and receives
    RpcClient --> ProtocolCodec : encodes and decodes
    RpcServer --> TransportServer : starts and accepts
    RpcServer --> ProtocolCodec : encodes and decodes
    RpcServer --> RequestHandler : dispatches
    ProtocolCodec --> PayloadCodec : delegates payloads
```

For `Response<VoteResult>`, the codec follows the [Election payload contract](../03-Consensus/01-Election.md): responder term and granted flag only. It must not serialize an election rejection reason. The shared `MessageHeader(requestId, clusterId, groupId)` is unchanged.

## Current MVP shared wire fields

`io.hyperraft.transport.codec.ProtocolText` owns the shared bounded UTF-8 encoding
for Cluster/Group/Node identifiers and reply hosts in the implemented Peer, Write,
and Query envelopes, including Raft payload identifiers. Its limit is 1024 encoded
bytes. Encoding required text rejects empty values; decoding retains empty text
for absent leader hints, while required identity constructors enforce their own
validation. It delegates generic byte framing to Tools.

Each envelope owns its version and payload limit. Raft payload framing references
`PeerProtocolCodec.MAX_PAYLOAD_BYTES`; the default Command and Query codecs reference
their respective RPC payload limits. Equal numeric versions, persistent-format
limits, record type-name limits, and per-entry limits remain independently owned.
This factoring preserves the existing byte order, frame layouts, accepted bounds,
and null-hint representation.


## Active typed-write result wire migration (2026-10-09)

The current Aeron write adapter uses wire version 4 for both requests and responses;
version 1 is rejected, without downgrade or mixed-version rolling-upgrade support.
Command log payload version/bytes are unchanged. Query (2) and Admin (5) frames are unchanged.
The active WriteResponse is the bounded encoded representation of logical Response<R>:
framework status, correlation requestId, leader hint, framework logIndex/term, and
length-prefixed business body bytes. Only SUCCESS carries a body; R itself has no extra wrapper.
The future generic transport registration refactor is not activated by this migration.

CommandCodec owns encodeResult/decodeResult. Encoded business result is at most 32 KiB;
encoding failure/oversize returns RESULT_ENCODE_FAILED after successful apply, without rollback.
Client decoding failure is RESULT_DECODE_FAILED and never causes resubmission.
A server outbound queue is bounded in count and bytes; send rejection/loss remains ambiguous
at the client. No send/continuation executes on the State stripe.


The active typed-write path caps a result at 32 KiB, local result reservations at 4096
per Group (in addition to Server write admission), and each Aeron RPC outbound queue
at both its configured item count and 64 MiB retained payload bytes. Default record
result encoding checks cumulative output growth before extending its buffer. Custom
codecs must obey the bounded-output contract; an oversized or failed encoding returns
RESULT_ENCODE_FAILED after apply, without rolling back or reapplying the command.
