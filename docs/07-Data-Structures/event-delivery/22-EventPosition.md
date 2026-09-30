# EventPosition

**Purpose and usage.** Uniquely **locates a business event**, not a commit marker or the Raft log itself; runtime assigns it after deterministic application of a committed entry. It travels inside `EventEnvelope`, becomes a downstream idempotency key, and is the position stored by `SinkCursor`. **Module:** `hyperraft-api`. See `../../flows/08-Publish-Sink-Flow.md` and `../../uml/10-Sink.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Source Group |
| `logIndex` | `long` | Yes | Committed Raft entry that generated this event |
| `eventSequence` | `int` | Yes | Zero-based deterministic emit order within one entry |

`(groupId, logIndex, eventSequence)` identifies one event within the retained Group log history. Entries can generate zero events; `commitIndex` and `appliedIndex` are different progress values. A position is metadata, not a notification. Stable deterministic event bytes must be durable or provably reconstructible before eligible delivery.
