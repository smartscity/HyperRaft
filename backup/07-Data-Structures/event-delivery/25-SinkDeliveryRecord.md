# SinkDeliveryRecord

**Purpose and usage.** **Ephemeral bounded handoff/in-flight record** used by the RealTimeSinkAgent or AsyncSinkAgent to send an eligible subscribed output; it is never the recovery source or the EventSink SPI argument. **Module:** `hyperraft-sink/runtime` (internal). See `../../flows/08-Publish-Sink-Flow.md` and `../../uml/11-Sink-Runtime-Classes.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Which registered sink receives the output |
| `position` | `EventPosition` | Yes | Stable output identity |
| `outputHandle` | owned/pinned handle | Yes | Bounded reference into verified recoverable EventEnvelope data |
| `generation` | `long` | Yes | Slot/handle generation for stale-ref fencing |

The queue holds a notification, **not** persistent payload. A borrowed handle must remain pinned throughout asynchronous use or be copied into adapter-owned memory; do not release/reuse a RingBuffer slot while any outstanding callback still references it. On full queue, defer notification and rescan the durable output source without losing cursor continuity. Retries rebuild from the source after ownership changes; no Queue/Record is authoritative storage.
