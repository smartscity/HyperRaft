# 04.07 hyperraft-transport-aeron

## Responsibility

Owns the current Aeron implementation of peer transport and Client RPC
channels. `AeronTransportProvider` creates an `AeronPeerTransport` from
`AeronTransportConfig`; `AeronWriteClient` and `AeronWriteServer` own Client
RPC subscriptions/publications. `RpcOutbound`, `RpcPublications`, and the
`AeronPeerOutbound` bound accepted offers. Aeron system counter
adaptation stays in this module.

Peer publication encoding and buffer ownership are composed by
`AeronFrameSender` and `DirectFramePool`; their count/byte bounds, claim/offer
selection and cleanup contract are owned by
[Aeron Types](../05-Code-Level-Design/07-Transport-Aeron/01-Aeron-Types.md).

The adapter owns MediaDriver, Aeron clients, subscriptions, publications,
publication retries and native close order. It reports completed sends,
failures, pressure and bounded queue states through Observability interfaces;
those metrics do not govern protocol admission. Native Aeron types do not enter
Core, Consensus, or Runtime public contracts. The provider uses the shared
Core `Endpoint` value from Transport rather than another address model.

Direct HyperRaft dependencies are Transport and Observability, plus the
external Aeron/Agrona libraries. The [Package Map](13-Package-Map.md) owns
canonical dependency direction.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.07 hyperraft-transport-aeron

## Responsibility

Default Aeron implementation of `hyperraft-transport`.

## Package Layout

```text
io.hyperraft.transport.aeron
├── spi
│   └── AeronTransportProvider
│
├── config
│   └── AeronTransportConfig
│
├── client
│   ├── AeronTransportClient
│   └── AeronConnection
│
├── server
│   └── AeronTransportServer
│
└── peer
    └── AeronPeerTransport
```

## Boundary

Aeron-specific types must not leak into:

```text
hyperraft-core
hyperraft-consensus
hyperraft-replication public API
hyperraft-runtime public API
hyperraft-client public API
```

This module implements `hyperraft-transport` contracts only.

`AeronTransportProvider` implements `TransportProvider<AeronTransportConfig>`. Its strongly typed configuration holds `clientStreamId`, `peerStreamId`, and `mtuLength`, with defaults `1001`, `2001`, and `1408`. Local/startup configuration supplies those values. They are not Node fields or registry data. Aeron constructs communication channels from the shared Core `Endpoint` and this configuration; it does not define another Endpoint.

`AeronTransportConfig.provider()` and `AeronTransportProvider.name()` both return `"aeron"`. `AeronTransportConfig.defaults()` is the default Transport configuration used at startup.

`AeronTransportClient.connect(Endpoint)` establishes the local request Publication and response Subscription for one logical `AeronConnection`; `AeronTransportServer.accept()` exposes an inbound logical connection associated with a request Image and its response Publication. The adapter uses Aeron's native Publication/Subscription/Image types directly. Aeron fragment assembly happens before `Connection.receive()` completes. `Connection.send(byte[])` offers a complete encoded message to the appropriate Publication. Aeron offer results and backpressure are handled within the adapter's bounded work; completion means local acceptance, not a Raft commit or remote response. Local channel readiness need not mean the remote subscriber is online. The Client's `ConnectionManager` and Runtime's existing peer connection owner manage reuse, reconnection, and close after in-flight use.

The shared `io.hyperraft.transport.rpc.codec.ProtocolCodec` encodes and decodes `Request<T>` / `Response<T>` before and after Aeron transmission. Aeron owns no protocol envelope or provider-specific protocol codec.

## Dependencies

```text
hyperraft-transport-aeron
├── hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
├── Aeron
└── hyperraft-observability
```

</details>
