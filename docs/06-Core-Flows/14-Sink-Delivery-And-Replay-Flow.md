# Sink Delivery And Replay Flow

Status: future design only. No Sink delivery or replay runtime is implemented.
The [approved Observability exceptions](../observability/07-Acceptance-Status.md)
remain in effect; this flow is not implementation approval.

## Goal

Validate post-apply delivery and replay.

```mermaid
sequenceDiagram
    participant G as GroupRuntime
    participant SR as SinkRuntime
    participant DF as DeliveryFlow
    participant S as Sink
    participant D as Downstream

    G->>SR: accept(groupId, applied LogEntry)
    SR->>SR: create ordered Delivery Record
    SR->>DF: deliver(sink, Delivery Record)
    DF->>S: deliver
    S->>D: output
    D-->>S: ACK
    S-->>DF: acknowledged
```

`StateMachine.apply()` only changes business state. After apply, `SinkRuntime.accept(groupId, entry)` derives Command Derived Output from the committed Command and Group/log position, then owns type filtering, ordered Delivery Records, cursor, retry, replay, and backpressure. The downstream ACK advances delivery state; it is separate from append ACK, quorum commit, and apply completion.

```mermaid
flowchart LR
    F[Delivery failure] --> R[RetryFlow.retry]
    C[Recovery / ownership change] --> P[ReplayFlow.replay]
```
