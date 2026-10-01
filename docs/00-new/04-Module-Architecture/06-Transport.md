# 04.06 hyperraft-transport

## Responsibility

Owns transport-neutral communication contracts and SPI.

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
├── server
│   └── TransportServer
│
├── codec
│   ├── ProtocolEncoder
│   └── ProtocolDecoder
│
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

Shared endpoint model remains in:

```text
io.hyperraft.core.endpoint
└── Endpoint
```

`TransportConfig` is an empty SPI configuration interface. A provider binds its own strong configuration type; the transport module owns neither a property-map configuration nor a second Endpoint. Discovery/registry settings remain with the Client discovery implementation, not in TransportConfig.

## Dependencies

```text
hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```
