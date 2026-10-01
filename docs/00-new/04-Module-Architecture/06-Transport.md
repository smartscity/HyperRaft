# 04.06 hyperraft-transport

## Responsibility

Transport abstraction and SPI.

## Initial Types

```text
Transport
TransportProvider
TransportServer
TransportClient
Connection
Endpoint
MessageHandler
Message / Frame Contract
```

## SPI

```text
TransportProvider
├── AeronTransportProvider
├── GrpcTransportProvider      // future
└── NettyTransportProvider     // future
```

## Boundary

Runtime and Client depend only on this abstraction.

Transport-specific APIs must not leak through this module.
