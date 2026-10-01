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

## Purpose and usage

Protocol and sink value vocabularies; avoid importing whole enum packages across module boundaries. **Domain:** `runtime`. **Module:** `hyperraft-api/core/sink by owning enum`. **Where used:** [`08-Publish-Sink-Flow.md`](../../flows/08-Publish-Sink-Flow.md). See the [domain index](00-README.md) for neighboring structures.
