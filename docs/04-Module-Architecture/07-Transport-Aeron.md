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
│   └── AeronTransportClient
│
├── server
│   └── AeronTransportServer
│
├── peer
│   └── AeronPeerTransport
│
├── channel
│   ├── AeronChannel
│   └── AeronChannelManager
│
└── codec
    └── AeronProtocolCodec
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

`AeronTransportClient.prepare(Endpoint)` delegates local channel creation/reuse to `AeronChannelManager`. Subsequent sends use that prepared channel; a request never creates an Aeron channel. Startup preparation need not mean the remote subscriber is online, and channel failure remains visible to Client/Runtime for bounded retry or recovery.

`AeronProtocolCodec` encodes and decodes the shared protocol envelopes:

```text
Request<T>
Response<T>
```

It does not define another Request / Response model.

## Dependencies

```text
hyperraft-transport-aeron
├── hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
├── Aeron
└── hyperraft-observability
```
