# 04.11 hyperraft-observability

## Responsibility

Owns typed observation contracts, the bounded metric catalog and registry,
immutable diagnostic views, derived health, and local export. It does not own
the protocol events being observed.

## Package Layout

```text
io.hyperraft.observability
├── ObservabilityConfig
├── metrics
│   ├── MetricCatalog / MetricDescriptor / CardinalityPolicy
│   ├── NodeObservation / GroupObservationHandle
│   └── bound Counter / Gauge / Histogram handles
├── diagnostics
│   ├── DiagnosticContributor
│   └── immutable diagnostic snapshots
├── health
│   ├── HealthPolicy
│   └── derived health views
├── export
│   ├── Prometheus exporter
│   └── JVM binders
└── ServerObservability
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

Metric recording uses prebound handles and may not block, perform I/O, or
register dynamically on protocol hot paths. Diagnostics are read-only snapshots,
not metric labels. Health is derived and cannot alter Raft state. The Aeron
`CountersReader` adapter lives in `hyperraft-transport-aeron`; Aeron types do
not enter this module's public contracts. No exporter or worker is created per
Group. The [code-level ownership model](../05-Code-Level-Design/11-Observability/00-Overview.md)
defines lifecycle and cardinality.

## Dependencies

```text
hyperraft-observability
├── hyperraft-core
├── hyperraft-tools
└── metrics/export libraries (implementation only)
```

Runtime, Storage, Transport, Transport-Aeron, Client, Server, and Control Plane
may record through `hyperraft-observability`. Pure Core and Consensus rules do
not depend on it; Runtime observes their decisions. This replaces the older
package-map suggestion that Consensus itself import Observability.
