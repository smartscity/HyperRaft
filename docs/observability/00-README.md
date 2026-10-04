# Observability

This phase enables optional node-local Prometheus metrics, bounded Group gauges,
on-demand diagnostics, and derived health. It does not change Raft decisions,
durability, or the business StateMachine API. The definitive metric declarations
are in [`metric-catalog.json`](../../hyperraft-observability/src/main/resources/metric-catalog.json).

## Documents

| Responsibility | Document |
| --- | --- |
| Fixed JRaft and Aeron research | [Reference analysis](01-JRaft-Aeron-Reference-Analysis.md) |
| Names, units, cardinality, emitted coverage | [Metric model](02-Metric-Model.md) |
| Raft, replication, runtime queues | [Protocol and runtime](03-Protocol-Runtime.md) |
| Storage, state, read, Snapshot, recovery, and Sink scope | [Data path](04-Data-Path.md) |
| Aeron, JVM, exporter, diagnostics, health | [Infrastructure](05-Infrastructure.md) |
| SLI, alert policy, dashboard usage, and runbooks | [Operations](06-Operations.md) |
| Verified Gates and unresolved coverage | [Acceptance status](07-Acceptance-Status.md) |

The [module architecture](../04-Module-Architecture/11-Observability.md) owns
dependency direction. The [code-level design](../05-Code-Level-Design/11-Observability/00-Overview.md)
owns object responsibility and lifecycle. Grafana dashboards and Prometheus
rules live in `deploy/`.

## Enablement

The existing `ServerConfig` constructor keeps metrics disabled. To opt in,
supply `ObservationSettings.enabled(new InetSocketAddress("127.0.0.1", 9400))`
to the constructor with the final observation setting. Bind address and port
must be configured per process. Port `0` is supported for tests; read the
actual address from `HyperRaftServer.metricsAddress()` after startup.

`GET /metrics`, `GET /health`, and `GET /diagnostics` share one bounded
listener. Programmatic `HyperRaftServer.diagnostics()` remains available when
the listener is disabled. Restrict listener reachability with deployment
network policy or a trusted proxy; it does not serve client traffic.

## Verification

Run `JAVA_HOME=<Java 21 home> ./gradlew clean build --offline` and
`python3 deploy/grafana/validate_dashboards.py`. The real Aeron acceptance
test is `ObservabilityAeronAcceptanceTest`. No benchmark is part of this phase.
