# 05.06 hyperraft-transport

```text
io.hyperraft.transport
├── spi
├── client
├── connection
├── server
├── codec
└── handler
```

`TransportClient.connect(Endpoint)` creates an active [`Connection`](02-Endpoint-Client-Server.md); the connection sends requests. Connection caching and reconnection belong to its owner, not to `TransportClient`.

Transport uses the shared envelopes from:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```
