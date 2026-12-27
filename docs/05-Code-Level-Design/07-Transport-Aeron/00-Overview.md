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
lets the peer poller wait for local sends and close. The producer admits
the offer before signalling. When the driver is external or has an explicit
idle strategy the poller arms under the outbound lock. Four consecutive
empty polls request 100 µs each, then a quiet poll requests 250 µs.

For an embedded SHARED driver with no idle override, `PeerDriverProgress`
decorates the default idle strategy. Driver work, accepted local sends and
close issue coalesced hints. The sole poller clears earlier hints before
checking both directions, registers as waiter before the final check and
clears its reference on return. A signal before parking leaves a flag or
permit. A quiet poll requests at most 1 ms before checking again even if
the driver emits no hint. A hint carries no message, credit or ACK.
Controlled poll still admits at most 100 fragments per pass. An abort or
unsettled offer keeps its original retry cadence. Disabled efficient
dispatch keeps the existing fixed pause.

The server RPC loop requests a 1 ms pause only on an idle pass with no
connected subscription and no queued responses. Response admission and
close wake this poller under the outbound lock. A connected subscription
retains the 100 µs idle pause. Maintenance still runs on every pass.
These intervals are requested pauses. Thread scheduling can delay a new
connection, inbound traffic or a maintenance tick further.

## Earlier connection model

`AeronConnection` adapts native Publication/Subscription communication to complete-message `byte[]` send/receive. The shared [RPC codec](../06-Transport/03-Message-Codec-Handler.md) belongs to `hyperraft-transport`, not to the Aeron adapter.
