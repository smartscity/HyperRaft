# Enum Definitions

## Role

| Value | Description |
|---|---|
| `LEADER` | Leader Replica |
| `FOLLOWER` | Voting follower Replica |
| `CANDIDATE` | Replica participating in election |
| `LEARNER` | Non-voting Replica |

## EntryKind

`EntryKind` is finalized by `../09-Raft-Protocol.md`.

## SinkMode

| Value | Description |
|---|---|
| `REAL_TIME` | Latency-priority committed-event delivery |
| `ASYNC` | Throughput/retry-priority committed-event delivery |

Both consume committed output and cannot mutate source Group authoritative State.
