# 04.07 hyperraft-transport-aeron

## Responsibility

Default Aeron implementation of `hyperraft-transport`.

## Package Layout

```text
io.hyperraft.transport.aeron
├── spi
│   └── AeronTransportProvider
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
    └── AeronFrameCodec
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

`AeronFrameCodec` encodes and decodes the shared protocol envelopes:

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
