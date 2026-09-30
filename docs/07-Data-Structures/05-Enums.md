# Enum Definitions

## Enum Definitions

### Role

| Value | Description |
|---|---|
| `LEADER` | Leader Replica of the Group |
| `FOLLOWER` | Voting follower Replica |
| `CANDIDATE` | Replica participating in election |
| `LEARNER` | Non-voting Replica |

### EntryKind

`EntryKind` is finalized by `../09-Raft-Protocol.md`.

### SinkMode

| Value | Description |
|---|---|
| `REAL_TIME` | Latency-priority committed-event delivery through `RealTimeSinkAgent` |
| `ASYNC` | Throughput/retry-priority delivery through `AsyncSinkAgent` |

Both consume committed output and cannot mutate source Group authoritative State.
