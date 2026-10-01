# Architecture and Metric Model
```mermaid
flowchart LR
 RT["Runtime / Sink / Transport"] --> REC["Allocation-bounded Recorder"] --> REG["Metric Registry"] --> EXP["Exporter"] --> PROM["Prometheus"] --> G["Grafana"]
 RT --> DIAG["Diagnostic Snapshot"]
```
Types: Counter, Gauge, Histogram. Names use `hyperraft_` prefix.

Preferred bounded labels: `cluster`, `node`, optional bounded `group`, `agent`, bounded `peer`, `result`, `operation`. Never use requestId, payload, exception message, file path, or arbitrary user text as labels.
