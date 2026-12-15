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

## Optional idle scheduling

The [efficient dispatch setting](../../03-Configuration/02-Cluster-And-Node.md#write-scheduling-experiments)
arms a peer poller wakeup under the same lock as local sends. The producer
publishes the offer before signalling. The permit survives a signal before
park. Close releases the waiter. Four consecutive empty polls keep the
100 µs pause, then a fully idle peer requests 250 µs. An abort or unsettled
offer restores the ordinary retry cadence. Remote arrivals still need a poll.

The server RPC loop requests a 1 ms pause only on an idle pass with no
connected subscription and no queued responses. Response admission and
close wake this poller under the outbound lock. A connected subscription
retains the 100 µs idle pause. Maintenance still runs on every pass.
These intervals are requested pauses. Thread scheduling can delay a new
connection, inbound traffic or a maintenance tick further.

## Earlier connection model

`AeronConnection` adapts native Publication/Subscription communication to complete-message `byte[]` send/receive. The shared [RPC codec](../06-Transport/03-Message-Codec-Handler.md) belongs to `hyperraft-transport`, not to the Aeron adapter.
