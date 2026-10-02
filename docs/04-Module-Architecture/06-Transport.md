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

`TransportConfig.provider()` names the selected `TransportProvider<C extends TransportConfig>.name()`. Each provider receives its own strongly typed configuration through `createClient(C)` or `createServer(Endpoint, C)`. Client and Server select one active provider per process by name and fail startup if the selected provider/configuration pair is incompatible. The transport module owns neither a property-map configuration nor a second Endpoint. Node discovery belongs to `hyperraft-discovery`; registry settings belong to future Discovery adapters.

Routing/Discovery supplies the target Core `Endpoint` to Transport. `MessageHeader` carries `requestId`, `clusterId`, and nullable `groupId`; it has no target Node or Endpoint.

`TransportClient.prepare(Endpoint)` allocates provider channels asynchronously before request traffic. `request` and `send` reuse prepared channels and fail when the required channel is unavailable; they do not create one during a request. The owning Client or Runtime coordinates preparation and retry. Transport owns physical channel creation and communication, not Group routing or registry data.

## Dependencies

```text
hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```
