# 04.06 hyperraft-transport

## Responsibility

Owns transport-neutral communication contracts and SPI.

## Package Layout

```text
io.hyperraft.transport
├── spi
│   └── TransportProvider
│
├── endpoint
│   └── Endpoint
│
├── client
│   └── TransportClient
│
├── server
│   └── TransportServer
│
├── codec
│   ├── MessageEncoder
│   └── MessageDecoder
│
└── handler
    └── MessageHandler
```

## Boundary

Does not contain:

```text
Request / Response protocol model
Aeron implementation
gRPC implementation
Netty implementation
Transport-specific Connection
Transport-specific Frame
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

## Dependencies

```text
hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```