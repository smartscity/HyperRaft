# Observability contracts

The active phase replaces the provisional string-key `MetricsRegistry` sketch.
The object model and lifecycle are owned by [00-Overview](00-Overview.md).
The authoritative Metric Catalog is a versioned resource in the Observability
module; it defines names, kinds, base units, help text, allowed dimensions,
cardinality tiers, and shared histogram bucket policies. Code refers to typed
metric identities, never a caller-provided metric name. A build/test contract
checks the catalog against the Java identities and dashboard queries.

## Recording API

An assembly-time binder accepts a typed metric identity and a validated,
immutable label set, then returns a prebound counter, gauge, or histogram
handle. The hot path only invokes `increment`, `add`, `set`, or `record` on a
retained handle. Duration owners measure monotonic nanoseconds and convert to
seconds before recording. Distribution handles use their catalog unit.
Counters ignore nonpositive deltas; gauges can move in either direction.

The binder admits only catalog-declared label keys. Bounded dimensions such as
result, queue, agent, and operation type are validated against closed catalog
value sets. Resource
labels are fixed by the Server or an admitted Group handle. Group metric
creation and removal are paired with Replica lifecycle. No peer identity,
request ID, endpoint, exception message, or arbitrary text can pass through a
recording API as a label. A no-op binder produces Null Object handles when
metrics are disabled.

The registry may use Micrometer for histogram/JVM/Prometheus integration, but
Micrometer types stay inside `hyperraft-observability`. A recording failure is
contained at the handle boundary. The exporter reads only registry state; it
does not invoke a protocol owner. `PrometheusHttpServer` owns a bounded listener
and start/stop/port lifecycle. One Server binds one local exporter.

## Diagnostics and health

`DiagnosticContributor` returns a value copied from an already published
Replica view. `DiagnosticRegistry` gathers at most 1024 such values on demand;
a contributor failure makes node health UNKNOWN. It never returns a live
mutable collection or blocks on a protocol owner. The snapshot can include
detail that does not belong in metrics.

`HealthPolicy` derives HEALTHY, DEGRADED, UNHEALTHY, or UNKNOWN from published
signals. UNKNOWN means the input evidence is absent or unreadable, not zero.
Health evaluation is read-only and has no effect on elections, commit, or
admission. A Control/MGT health view can consume this result through an
explicit management boundary; Prometheus scrape is not the health API.
