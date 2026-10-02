# Sink Delivery And Replay Flow

## Goal

Validate post-apply delivery and replay.

```mermaid
sequenceDiagram
    participant G as GroupRuntime
    participant SR as SinkRuntime
    participant DF as DeliveryFlow
    participant S as Sink
    participant D as Downstream

    G->>SR: accept(applied entry)
    SR->>DF: deliver(sink, entry)
    DF->>S: deliver
    S->>D: output
    D-->>S: ACK
    S-->>DF: acknowledged
```

```mermaid
flowchart LR
    F[Delivery failure] --> R[RetryFlow.retry]
    C[Recovery / ownership change] --> P[ReplayFlow.replay]
```
