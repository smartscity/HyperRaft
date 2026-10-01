# AsyncSinkAgent


## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.asyncSinkAgents` | `1` when enabled | Async Sink threads per Node |
| `hyperraft.runtime.asyncSinkAgent.batchSize` | `256` | Maximum subscribed outputs published per bounded batch |

Kafka/client-library internal threads are external threads; AsyncSinkAgent owns HyperRaft publish ordering/cursor semantics.

`AsyncSinkAgent` isolates asynchronous downstream publishing from StateAgent and Raft protocol execution.

| Work | Ownership |
|---|---|
| bounded subscribed-output queue consumption | Exclusive |
| Sink adapter invocation | Execution owner |
| retry/backoff | Exclusive |
| publish Cursor | Exclusive |
| acknowledgement processing | Exclusive |

```mermaid
flowchart LR
    E["Durable / Reconstructible Runtime Output"] --> Q[["Bounded Sink Notification Queue"]]
    Q --> A["AsyncSinkAgent"]
    A --> S["Sink Adapter"]
    S --> K["Kafka / Downstream"]
    K --> ACK["Ack"]
    ACK --> C["Advance Cursor"]
```

Kafka/network acknowledgement never blocks StateAgent. Adapter-specific compression belongs here or inside the adapter.

## Unified resource policy

The notification queue budget is defined in `12-Queue-Handoff.md`; max in-flight is `512`. Kafka completion is asynchronous. Notifications may be deferred and recovered by cursor scan. Values are benchmark-to-validate starting points, not independently tunable promises.

## Overflow / Replay

Queue occupancy does not define delivery correctness.

If notification cannot be enqueued, AsyncSinkAgent later scans the reliable output source from its Cursor. StateAgent never waits for Kafka capacity.

Cursor advances only after the adapter-specific acknowledgement contract is complete; for Kafka this includes the configured producer/transaction acknowledgement.

Only the fenced delivery owner for a `(source Group, sinkId)` may publish or checkpoint. Other replicas can reconstruct outputs for takeover but cannot independently send the same source stream.
