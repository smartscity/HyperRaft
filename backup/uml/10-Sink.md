# Sink UML — Logical Event Delivery

One coherent view of delivery objects; field-level definitions live in `../07-Data-Structures/event-delivery/`. The runtime record's lifecycle belongs to `11-Sink-Runtime-Classes.md`.

```mermaid
flowchart TB
    SM[Application StateMachine apply completes] --> RUN[StateAgent forms output from Command]
    RUN --> POS[Runtime-assigned EventPosition]
    POS --> ENV[Versioned EventEnvelope]
    ENV --> DS[(Durable or reconstructible Event Source)]
    SC[SinkConfiguration with commandTypes] --> RT[RealTimeSinkAgent]
    SC --> AS[AsyncSinkAgent]
    SC --> FILTER[Runtime type filter]
    DS --> FILTER
    FILTER --> RT
    FILTER --> AS
    CUR1[(SinkCursor - Matching)] --> RT
    CUR2[(SinkCursor - Kafka)] --> AS
    RT --> REC1[Transient SinkDeliveryRecord]
    AS --> REC2[Transient SinkDeliveryRecord]
    REC1 --> SPI[MatchPushSink / EventSink SPI]
    SPI -->|Aeron UDP client and idempotent command| MATCH[Independent Matching Group]
    REC2 --> KAF[Optional Kafka adapter]
    KAF -->|Kafka Producer Protocol| KB[Kafka]
    MATCH -.->|confirmed acceptance| CUR1
    KB -.->|ACK under selected policy| CUR2
```

Dashed ACK arrows represent Agent-verified durable checkpoint updates, **not direct external writes to Cursor**. Neither sink participates in Account Group quorum. Queues are bounded notifications, never durable storage.
