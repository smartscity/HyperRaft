# Sink UML

```mermaid
flowchart LR
 subgraph ACCOUNT[Account Group]
  ASM[Account StateMachine] -->|deterministic emit| EM[EventEmitter]
  ASM -->|committed mutation| STATE[Account State]
  EM --> ENV[Runtime EventPosition + EventEnvelope]
  ENV --> DS[Durable/reconstructible Event Source]
 end
 DS --> RTQ[[Realtime notification queue]] --> RSA[RealTimeSinkAgent]
 RSA --> SPI[MatchPushSink / EventSink SPI] --> SDK[HyperRaftGroup SDK]
 SDK -->|Aeron UDP Client Protocol / idempotent MatchCommand| MATCH[Independent Matching Group consensus]
 DS --> ASQ[[Async notification queue]] --> ASA[AsyncSinkAgent]
 ASA --> KAF[Kafka Sink adapter] -->|Kafka Producer Protocol| K[Kafka]
 RSA --> RTC[Realtime durable SinkCursor]
 ASA --> ASC[Async durable SinkCursor]
```

Matching is not an Account follower or learner. Each Sink has independent retry/cursor; downstream acceptance must be durably confirmed before checkpoint. Queues are not durable event sources.
