# SinkCursor

**Purpose and usage.** Durable, **contiguous acknowledgement checkpoint** for one `(source Group, Sink)` pair; used to resume/replay reliably after restart or leader migration. Not the Raft `commitIndex`, not the most recently observed out-of-order ACK. **Module:** `hyperraft-sink/runtime`. See `../../flows/08-Publish-Sink-Flow.md` and `../../uml/10-Sink.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Sink identity |
| `groupId` | `GroupId` | Yes | Source Group; remains known before first event |
| `position` | `EventPosition?` | No | Last **contiguously and durably acknowledged** event; `null` means no event yet |

For non-null positions, `position.groupId == groupId`. The cursor store key is `(groupId, sinkId)`; the explicit `groupId` avoids a fictitious initial EventPosition. Empty-log intervals have no EventPosition; replay scans the durable event source to find the next existing event. Sink checkpoint must only advance after downstream durable acceptance and must be recoverable by the permitted active delivery owner; stale ownership must be fenced. Cursor and source retention/truncation policy must be coordinated.
