# AppendEntriesRequest

Logical protocol fields; physical wire layout belongs to Codec.

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Leader term |
| `leaderId` | `NodeId` | Yes | Current Leader identity |
| `prevLogIndex` | `long` | Yes | Index immediately before entries |
| `prevLogTerm` | `long` | Yes | Term at prevLogIndex |
| `entries` | borrowed/batched `LogEntry` view | Yes | Zero or more entries; empty for heartbeat |
| `leaderCommit` | `long` | Yes | Leader current committed index |
