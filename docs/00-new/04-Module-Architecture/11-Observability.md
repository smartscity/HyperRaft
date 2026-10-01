# 04.11 hyperraft-observability

## Responsibility

Owns HyperRaft metrics, health, diagnostics, and local observability export.

## Package Layout

```text
io.hyperraft.observability
├── metrics
│   ├── MetricsRegistry
│   ├── Counter
│   ├── Gauge
│   └── Histogram
│
├── export
│   └── HttpMetricsExporter
│
├── health
│   └── HealthStatus
│
└── diagnostics
    └── DiagnosticSnapshot
```

## Boundary

Does not contain:

```text
Consensus logic
Runtime scheduling
Storage implementation
Transport implementation
Control Plane orchestration
Business logic
Client communication
```

Each Server exposes local observability data directly.

Typical metrics endpoint:

```text
GET /metrics
```

Prometheus or another collector scrapes each Server instance directly.

## Dependencies

```text
hyperraft-observability
├── hyperraft-core
└── hyperraft-tools
```

Runtime, Storage, Transport, Consensus, Replication, and Sink modules may record metrics through `hyperraft-observability`.