# 04.11 hyperraft-observability

## Responsibility

Owns the typed, bounded metric catalog and registry, fixed observation
facets, immutable diagnostics, derived health, and Server-local Prometheus
exporter. It never owns or changes Raft, Storage, or Client protocol truth.

Current package roots are `io.hyperraft.observability.catalog`, `.metric`,
`.diagnostic`, `.health`, and `.export`, composed by
`ServerObservability`. Server, Runtime, and Transport-Aeron bind facets at
real event owners. Group gauges have a fixed per-node budget; request IDs,
peer IDs, payloads, errors, and dynamic endpoints are not metric labels.
The endpoint is Server-local; independent Client and Control Plane processes
are outside this phase's exporter boundary. No Sink runtime is present.

Recording uses prebound handles and performs no filesystem or network I/O on
protocol paths. Diagnostics are read-only snapshots; health does not alter
admission or leadership. Aeron native counters are adapted in
Transport-Aeron, so Aeron types do not enter this module's public contracts.
One bounded node sampler and one exporter serve all hosted Groups; no worker
or exporter is created per Group. The [code-level ownership model](../05-Code-Level-Design/11-Observability/00-Overview.md)
owns lifecycle details and the [Metric Catalog](../../hyperraft-observability/src/main/resources/metric-catalog.json)
owns metric identity.

Direct HyperRaft project dependencies are Core and Tools. Runtime, Server, and
Transport-Aeron depend on Observability; Core, Consensus, Replication, Storage,
Transport, Client, and Control Plane do not directly depend on it. The
[Package Map](13-Package-Map.md) owns dependency direction.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

</details>
