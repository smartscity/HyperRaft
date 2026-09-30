# Event and Sink Delivery Data Structures

## ApplicationEvent

Immutable/deterministic output derived from committed application execution.

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Source Group |
| `index` | `long` | Yes | Committed Log index that produced the Event |
| `ordinal` | `int` | Yes | Event order within one committed index |
| `type` | application-defined | Yes | Event semantic type |
| `payload` | bytes / borrowed view | Yes | Event payload |

`(groupId, index, ordinal)` is the stable delivery position.

## EventPosition

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Source Group |
| `index` | `long` | Yes | Source committed Log index |
| `ordinal` | `int` | Yes | Event ordinal within the index |

## SinkConfiguration

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Stable Sink identity |
| `mode` | `SinkMode` | Yes | `REAL_TIME` or `ASYNC` |
| `enabled` | `boolean` | Yes | Whether delivery is enabled |
| `target` | TBD | Yes | Logical target such as Matching profile or Kafka topic |
| `partitionKey` | TBD | No | Application-defined partitioning strategy |

## SinkCursor

Recoverable delivery progress for one Sink and source Group.

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Sink identity |
| `groupId` | `GroupId` | Yes | Source Group |
| `index` | `long` | Yes | Last durably acknowledged source index |
| `ordinal` | `int` | Yes | Last durably acknowledged Event ordinal |

## SinkDeliveryRecord

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Target Sink |
| `position` | `EventPosition` | Yes | Stable source position |
| `eventHandle` | buffer handle / offset | Yes | Borrowed/preallocated payload reference |
| `generation` | `long` | Yes | Stale-handle fencing generation |

## Package Placement

Sink contracts and delivery records belong to `hyperraft-sink/spi`; low-latency delivery runtime belongs to `hyperraft-sink/realtime`; Kafka-specific structures remain under `hyperraft-sink/adapter/kafka`.
