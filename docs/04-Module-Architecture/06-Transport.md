# 04.06 hyperraft-transport

## Responsibility

Owns transport-neutral peer contracts, RPC request/response values, typed
status codes, bounded wire codecs, and application payload codecs. Physical
Aeron channels belong to Transport-Aeron; Client routing, Server handling,
and Raft decisions belong to their respective modules.

| Package | Current role |
| --- | --- |
| `io.hyperraft.transport.peer` | `PeerTransport`, `PeerInbound`, `PeerMessage`, `PeerTransportProvider`, `TransportConfig`, peer admission and `PeerProtocolCodec`. |
| `io.hyperraft.transport.rpc` | Write/Query/Admin request and response values, statuses, and versioned wire codecs. |
| `io.hyperraft.transport.codec` and `.codec.record` | `CommandCodec`, `QueryCodec`, paired startup selection (`ApplicationCodecs`, `CodecFormat`), bounded default record payload encoders and protocol text. |
| `io.hyperraft.transport.codec.sbe` | Optional application SBE adapters, immutable request/result bindings and bounded payload validation. |

A provider creates one `PeerTransport` from a local Core `Endpoint` and its
concrete `TransportConfig`. `PeerTransport.send` completes or fails accepted
work; it does not own Group membership truth. Wire codec versions and size
limits are owned by their codec classes. The module has no direct dependency
on Observability, Client, Runtime, or Aeron. Direct HyperRaft dependencies
are Core and Tools; see the [Package Map](13-Package-Map.md).

The SBE package exposes Agrona buffers only at the application codec adapter
boundary. Business schemas and generated accessors belong to the application;
Core, Consensus and StateMachine APIs remain infrastructure-free. Selection uses
`ApplicationCodecs` at startup, with `SbeSchemaProvider` discovering application
mappings independently of the transport SPI. Explicit Codec injection remains
available. Default
record codecs and outer Peer/RPC formats remain unchanged. The owning contract is
[SBE application codecs](../05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md).

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.06 hyperraft-transport

## Responsibility

Owns transport-neutral message transmission and the shared request/response RPC boundary. These are separate packages in the existing module, not separate Gradle modules.

## Package Layout

```text
io.hyperraft.transport
├── spi
│   ├── TransportConfig
│   └── TransportProvider<C extends TransportConfig>
│
├── client
│   └── TransportClient
│
├── connection
│   └── Connection
│
├── server
│   └── TransportServer
│
└── rpc
    ├── RpcClient
    ├── RpcServer
    ├── codec
    │   ├── PayloadCodec<T>
    │   └── ProtocolCodec
    └── handler
        └── RequestHandler
```

## Boundary

Does not contain:

```text
Request / Response protocol model
Endpoint domain model
Aeron implementation
gRPC implementation
Netty implementation
Transport-specific Frame in the shared SPI
Consensus logic
Storage logic
Runtime orchestration
```

Shared protocol models remain in:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

Shared endpoint model remains in:

```text
io.hyperraft.core.endpoint
└── Endpoint
```

`TransportConfig.provider()` names the selected `TransportProvider<C extends TransportConfig>.name()`. Each provider receives its own strongly typed configuration through `createClient(C)` or `createServer(Endpoint, C)`. Client and Server select one active provider per process by name and fail startup if the selected provider/configuration pair is incompatible. The transport module owns neither a property-map configuration nor a second Endpoint. Node discovery belongs to `hyperraft-discovery`; registry settings belong to future Discovery adapters.

Routing/Discovery supplies the target Core `Endpoint` to Transport. `MessageHeader` carries `requestId`, `clusterId`, and nullable `groupId`; it has no target Node or Endpoint.

`TransportClient.connect(Endpoint)` creates a provider connection asynchronously. `Connection.send(byte[])` and `Connection.receive()` move one complete encoded protocol message at a time; `TransportServer.accept()` yields an inbound logical connection. These three SPI types do not inspect `Request`, `Response`, `requestId`, `Command`, or `Query`. They own neither routing nor request matching. A transport-specific frame, Aeron fragment, HTTP body, or gRPC message is adapted to this complete-message boundary inside its provider.

`RpcClient` owns pending request matching, timeout, and response decoding for one `Connection`; `RpcServer` decodes accepted requests and delegates to `RequestHandler`. One transport-neutral `ProtocolCodec` encodes the shared Core envelope and delegates concrete bodies through registered `PayloadCodec<T>` implementations. The application supplies codecs for its Command, Query, and query-result types; Transport RPC contains Core payload codecs, while Runtime/Server assembly supplies Raft codecs from modules that own those types. Transport does not import Consensus, Replication, Runtime, or business code. Routing-dependent retries remain with the Client's existing retry policy. Connection caching, reuse, reconnection, and release belong to the Client's `ConnectionManager` or Runtime's existing peer connection owner. A request uses an existing connection and never establishes one on its hot path. The [Transport contract](../05-Code-Level-Design/06-Transport/02-Endpoint-Client-Server.md) and [RPC contract](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) own the signatures and lifecycle rules.

## Dependencies

```text
hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```

</details>
