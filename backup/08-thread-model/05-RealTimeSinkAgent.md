# RealTimeSinkAgent

`RealTimeSinkAgent` owns latency-priority delivery of Runtime outputs from successfully applied Commands to external real-time consumers.

Real-time means low-latency delivery priority. It does not mean StateAgent blocks waiting for the downstream system.

## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.realTimeSinkAgents` | `1` when enabled | Real-time Sink threads per Node |
| `hyperraft.runtime.realTimeSinkAgent.batchSize` | `32` | Maximum subscribed outputs consumed per bounded duty-cycle batch |
| `hyperraft.runtime.realTimeSinkAgent.maxInflight` | `256` | Maximum bounded downstream in-flight deliveries |

## Owns

| Work | Ownership |
|---|---|
| Real-time Sink queue consumption | Exclusive |
| low-latency adapter invocation | Execution owner |
| retry / reconnect | Exclusive |
| Real-time Sink Cursor | Exclusive |
| downstream acknowledgement | Exclusive |

## Account → Matching Example

```mermaid
flowchart LR
    SA["Account StateAgent"] --> Q[["Real-time Sink Queue"]]
    Q --> RSA["RealTimeSinkAgent"]
    RSA --> MPS["MatchPushSink"]
    MPS --> HC["hyperraft-client"]
    HC --> MC["Independent Matching Cluster"]
```

`MatchPushSink` subscribes to `PLACE_ORDER` and `CANCEL_ORDER` Command types; Runtime skips unrelated types before this queue. A successful Apply output does not prove an order was accepted by business logic. The Matching Cluster is not an Account Follower or Learner. It owns its own Raft Log, Leader, Followers, commitIndex, StateMachine, and State.

## Rules

- consume only subscribed, recoverable outputs from committed/applied Commands;
- never mutate source Application State;
- never participate in source Group quorum;
- never block StateAgent on downstream network acknowledgement;
- queue-full behavior is explicit and bounded;
- retry uses stable EventPosition and Sink Cursor;
- only the fenced owner for a `(source Group, sinkId)` may deliver or checkpoint; other replicas may reconstruct the same deterministic outputs but cannot publish them concurrently;
- no Leader-only `sendMatchFlag`-style correctness marker.

## Unified resource policy

The notification queue budget is defined in `12-Queue-Handoff.md`; downstream max in-flight is `256`. Source and Cursor remain durable when notification is deferred. Runtime records are never public SPI objects. Values are benchmark-to-validate starting points, not independently tunable promises.

## Delivery Source and Cursor

The bounded Real-time Sink Queue is a low-latency notification path, not the source of truth.

```mermaid
flowchart LR
    SRC["Durable / Reconstructible Output Source"]
    NQ[["Real-time Notification Queue"]]
    A["RealTimeSinkAgent"]
    S["Real-time Sink Adapter"]
    ACK("Downstream ACK")
    CUR["SinkCursor"]

    SRC -. "EventPosition notification" .-> NQ
    NQ --> A
    SRC -->|"rescan from Cursor"| A
    A --> S --> ACK --> CUR
```

On notification overflow, the output source remains intact and the Agent rescans from `SinkCursor + 1`. Cursor advancement occurs only after the delivery contract's acknowledgement condition is satisfied.

For Account → Matching, the Matching Cluster receives a new business Command through its own client/consensus path. It is never counted in the Account quorum.
