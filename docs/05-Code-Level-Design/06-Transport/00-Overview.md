# 05.06 hyperraft-transport

```text
io.hyperraft.transport
├── spi
├── client
├── connection
├── server
└── rpc
    ├── codec
    └── handler
```

`TransportClient.connect(Endpoint)` creates an active [`Connection`](02-Endpoint-Client-Server.md). `Connection` moves complete encoded messages as `byte[]`; it never handles `Request`, `Response`, or `requestId`. [RPC](03-Message-Codec-Handler.md) encodes/decodes the shared protocol envelopes and matches responses. Connection caching and reconnection belong to its owner, not to `TransportClient`. RPC and Transport are packages in this module; there is no `hyperraft-rpc` Gradle module.

Business payloads use application-supplied `PayloadCodec<T>` registrations; the framework supplies Core and Raft payload codecs. The shared envelope codec depends on the registration contract, never on an Aeron, Consensus, Replication, or application implementation.

RPC uses the shared envelopes from:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

The current MVP default Command/Query codecs retain their existing public paths
under `io.hyperraft.transport.codec`. Their shared record encoding implementation
is in `codec.record`, reached through `RecordPayloadCodec.command()` / `query()`.
Schema caching, dialects, scalar strategies, and nullable decoration are
package-private. This preserves the existing wire versions and field layouts.
