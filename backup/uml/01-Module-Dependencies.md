# Module Dependencies UML

One and only one `hyperraft-sink` module; Kafka adapter is optional and must not impose Kafka on core/non-Kafka consumers.

```mermaid
flowchart TB
 CONTROL[hyperraft-control] --> CLIENT[hyperraft-client]
 CLIENT --> API[hyperraft-api]
 CLIENT --> TRANSPORT[hyperraft-transport]
 RT[hyperraft-runtime] --> CORE[hyperraft-core]
 RT --> API
 RT --> CODEC[hyperraft-codec]
 RT --> STORAGE[hyperraft-storage]
 RT --> TRANSPORT
 RT --> OBS[hyperraft-observability]
 RT --> SINK[hyperraft-sink]
 SINK --> API
 STORAGE --> CODEC
 TRANSPORT --> CODEC
```

Business `MatchPushSink` is implemented in the application's repository against Sink SPI + Client SDK. `hyperraft-core` must not depend on Spring MVC, Kafka, Prometheus or control/runtime implementations. Runtime calls Sink SPI through post-apply queues, not within Raft Core.
