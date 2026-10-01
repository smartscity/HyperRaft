# Cardinality, Hot Path Cost and Extension
## Cardinality
No requestId, payload, exception text, file path, arbitrary user label, or unbounded downstream key in labels.

Group/peer metrics may be enabled only with bounded operational policy; exporter must support aggregation/disablement for large Group counts.

## Hot Path
Recording must be bounded and allocation-free where practical. No Prometheus object creation, string formatting, registry lookup, locking, or exporter IO on the per-entry Hot Path.

Prefer Agent-local counters/recorders with safe publication to exporter snapshots.

## Extension Boundary
Internal recording API is independent from exporter technology. Additional exporters/diagnostic consumers may be adapters.

A future Metrics SPI is allowed only when a concrete second backend requires it; do not invent an abstraction chain before that requirement.
