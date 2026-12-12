# 05.07 hyperraft-transport-aeron

```text
io.hyperraft.transport.aeron
├── spi
├── config
├── client
├── server
└── peer
```

## Current peer transport

`AeronPeerTransport` serializes native publication registration and offers
with close. Producers share a separate admission lock with the stop boundary.
A stalled native offer cannot hold that lock. The single consumer snapshots
reserved credits between offers for a bounded pass. A retry retains its credit.
Closing stops admission before draining and failing queued work.

## Earlier connection model

`AeronConnection` adapts native Publication/Subscription communication to complete-message `byte[]` send/receive. The shared [RPC codec](../06-Transport/03-Message-Codec-Handler.md) belongs to `hyperraft-transport`, not to the Aeron adapter.
