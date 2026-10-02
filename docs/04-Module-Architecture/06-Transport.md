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
├── connection
│   └── Connection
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

`TransportConfig.provider()` names the selected `TransportProvider<C extends TransportConfig>.name()`. Each provider receives its own strongly typed configuration through `createClient(C)` or `createServer(Endpoint, C)`. Client and Server select one active provider per process by name and fail startup if the selected provider/configuration pair is incompatible. The transport module owns neither a property-map configuration nor a second Endpoint. Node discovery belongs to `hyperraft-discovery`; registry settings belong to future Discovery adapters.

Routing/Discovery supplies the target Core `Endpoint` to Transport. `MessageHeader` carries `requestId`, `clusterId`, and nullable `groupId`; it has no target Node or Endpoint.

`TransportClient.connect(Endpoint)` creates a low-level connection asynchronously and returns a `Connection`. Request sending belongs to `Connection`, while caching, reuse, reconnect decisions, and release belong to the Client's `ConnectionManager` or Runtime's existing peer connection owner. `TransportClient` does not read Registry, discover Nodes, coordinate startup, or choose Group routes. A request uses an existing connection and never establishes one on its hot path. Closing a `Connection` releases its channel resources.

## Dependencies

```text
hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```
