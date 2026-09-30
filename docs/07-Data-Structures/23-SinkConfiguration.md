# SinkConfiguration

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Stable Sink identity |
| `mode` | `SinkMode` | Yes | REAL_TIME or ASYNC |
| `enabled` | `boolean` | Yes | Whether delivery is enabled |
| `target` | TBD | Yes | Logical target such as Matching profile or Kafka topic |
| `partitionKey` | TBD | No | Application-defined partitioning strategy |
