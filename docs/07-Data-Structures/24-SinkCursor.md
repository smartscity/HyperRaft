# SinkCursor

Recoverable delivery progress for one Sink and source Group.

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Sink identity |
| `groupId` | `GroupId` | Yes | Source Group |
| `index` | `long` | Yes | Last durably acknowledged source index |
| `ordinal` | `int` | Yes | Last durably acknowledged Event ordinal |
