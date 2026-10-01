# HyperRaft Module Architecture

## 5. Module Architecture

All modules belong to the HyperRaft repository unless explicitly separated later.

`hyperraft-client` is one SDK/library with Business API and Control API capability boundaries.

```mermaid
flowchart TB
    subgraph REPO["HyperRaft Repository"]
        API["hyperraft-api"]
        CLIENT["hyperraft-client<br/>SDK"]
        CORE["hyperraft-core"]
        RT["hyperraft-runtime"]
        CODEC["hyperraft-codec"]
        STORAGE["hyperraft-storage"]
        TRANSPORT["hyperraft-transport"]
        CONTROL["hyperraft-control"]
        OBS["hyperraft-observability"]
        SINK["hyperraft-sink<br/>spi / realtime / async / adapter"]
    end

    CONTROL -->|"embed / Java API<br/>Control API"| CLIENT

    CLIENT --> API
    CLIENT --> TRANSPORT

    RT --> CORE
    RT --> CODEC
    RT --> STORAGE
    RT --> TRANSPORT
    RT --> OBS
    RT --> SINK

    STORAGE --> CODEC
    TRANSPORT --> CODEC

    
```

## 6. Module Responsibilities

| Module | Responsibility |
|---|---|
| `hyperraft-api` | Stable public contracts shared across Client/Runtime boundaries |
| `hyperraft-client` | Official SDK: Business API, authorized Control API, routing, discovery, transport, timeout/retry |
| `hyperraft-core` | Pure Raft domain semantics and protocol algorithms |
| `hyperraft-runtime` | Agent execution and Group/Replica runtime coordination |
| `hyperraft-codec` | Wire/storage physical encoding |
| `hyperraft-storage` | Log/Snapshot physical persistence |
| `hyperraft-transport` | Client/peer network transport |
| `hyperraft-control` | Dashboard, Admin API, management workflows, release/cluster operations |
| `hyperraft-observability` | Metrics registry/export integration |
| `hyperraft-sink` | Sink SPI, Real-time delivery runtime, and external adapters such as Kafka |

## hyperraft-sink Package Boundary

```text
hyperraft-sink
├── spi/
├── realtime/
├── async/
└── adapter/
    └── kafka/
```

- `spi/` owns stable Sink contracts and delivery semantics.
- `async/` owns bounded async delivery orchestration and per-Sink cursor/replay.
- `realtime/` owns low-latency Real-time Sink runtime such as `RealTimeSinkAgent` and reliable cursor/replay support.
- `adapter/kafka/` owns Kafka-specific client, batching, transaction and compression integration.
- `spi/` must not depend on Kafka or MatchClient-specific implementations.
