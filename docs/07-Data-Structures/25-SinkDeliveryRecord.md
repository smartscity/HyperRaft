# SinkDeliveryRecord

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Target Sink |
| `position` | `EventPosition` | Yes | Stable source position |
| `eventHandle` | buffer handle / offset | Yes | Borrowed/preallocated payload reference |
| `generation` | `long` | Yes | Stale-handle fencing generation |

Package placement: `hyperraft-sink/spi`; low-latency runtime: `hyperraft-sink/realtime`; Kafka: `hyperraft-sink/adapter/kafka`.
