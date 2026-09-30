# SinkConfiguration

**Purpose and usage.** Immutable **delivery registration and routing policy** for a specific Sink; loaded and validated when Sink Runtime starts or when a versioned configuration change takes effect, **not per event**. **Module:** `hyperraft-sink` configuration/SPI. See `../../flows/08-Publish-Sink-Flow.md`, `../../uml/10-Sink.md` and `../../06-Class-Design/04-Sink-Classes.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | `SinkId` | Yes | Stable destination/delivery identity |
| `mode` | `SinkMode` | Yes | `REAL_TIME` or `ASYNC` |
| `enabled` | `boolean` | Yes | Whether agent may schedule delivery |
| `target` | `SinkTarget` | Yes | Typed destination: `GroupSinkTarget(GroupId)` or `KafkaSinkTarget(topic, profileId)` |
| `partitioning` | `PartitioningPolicy?` | No | Registered deterministic key-extraction policy ID, or `NONE` |

`SinkTarget` is a tagged value; Kafka-specific connectivity/secrets stay in optional adapter settings, not core/event payload. Configuration is validated against registered adapters/codec schemas at startup; profile identifiers and routing relevant to deterministic replay are **versioned and persisted per source Group**, not independently drifted across replicas. Runtime enablement can be operational, but must not silently change a recorded destination's historical delivery meaning. Never persist an executable lambda or mutable partition-key callback in replicated metadata.
