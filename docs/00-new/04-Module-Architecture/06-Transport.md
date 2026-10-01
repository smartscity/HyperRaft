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
├── message
│   └── Message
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
Aeron implementation
gRPC implementation
Netty implementation
Transport-specific Connection
Transport-specific Frame
Consensus logic
Storage logic
Runtime orchestration
```

Transport-specific implementations belong to modules such as:

```text
hyperraft-transport-aeron
hyperraft-transport-grpc
hyperraft-transport-netty
```

## Dependencies

```text

hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```