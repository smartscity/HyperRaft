# HyperRaft Observability(todo)
Observability is a full subsystem: metrics, health, diagnostics, export, dashboards, and SLO signals.

JRaft is a reference point for append/replication/FSM/ReadIndex/replicator metrics and diagnostic node/thread-pool snapshots. HyperRaft adapts those ideas to Agent/Queue/Aeron/Sink ownership.

| Order | Concern | Source of Truth |
|---:|---|---|
| 01 | Architecture / metric model / naming / labels | `01-Architecture-Metric-Model.md` |
| 02 | Raft / replication / commit | `02-Raft-Replication.md` |
| 03 | Agent / queue / backpressure | `03-Agent-Queue.md` |
| 04 | Storage / durability | `04-Storage-Durability.md` |
| 05 | StateMachine / apply / read | `05-State-Read.md` |
| 06 | Snapshot / recovery | `06-Snapshot-Recovery.md` |
| 07 | Sink / Event / Cursor | `07-Sink-Event.md` |
| 08 | Transport / Aeron | `08-Transport-Aeron.md` |
| 09 | JVM / process / system | `09-JVM-System.md` |
| 10 | Prometheus | `10-Prometheus.md` |
| 11 | Grafana / Dashboard | `11-Grafana-Dashboard.md` |
| 12 | Health / diagnostics | `12-Health-Diagnostics.md` |
| 13 | Alerts / SLO | `13-Alerting-SLO.md` |
| 14 | Cardinality / performance / SPI | `14-Cardinality-Performance-SPI.md` |
