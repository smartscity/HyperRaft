# EventPosition

**Purpose and usage.** Runtime-assigned identity of one automatic output from a successfully applied committed Command. It travels in `EventEnvelope`, is the downstream idempotency key, and is stored by `SinkCursor`. **Module:** `hyperraft-api`; StateMachine never sees it. See [Publish Flow](../../flows/08-Publish-Sink-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Source Group |
| `logIndex` | `long` | Yes | Original committed Command entry |
| `eventSequence` | `int` | Yes | Always `0` in this one-output-per-Command design; reserved in the existing position schema |

Only a new, successfully applied Command creates an output. Protocol entries and idempotent duplicate entries create none. The original `(groupId, logIndex, 0)` remains stable across recovery/replay. The EventJournal records finalized empty intervals so scans can cross entries without outputs. Output is eligible only after its bytes are durable or provably reconstructible.
