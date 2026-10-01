# Alerting and SLO Signals
Alerts should derive from symptoms and sustained thresholds, not single transient samples.

Core signals:
- availability / request success;
- submit/query latency;
- leader absence / election churn;
- replication lag and commit stall;
- commit→apply lag;
- fsync latency/error;
- queue saturation/backpressure;
- Snapshot/recovery failure;
- Sink Cursor lag/delivery failure;
- transport disconnect/backpressure;
- disk capacity and JVM pause pressure.

Suggested SLO dimensions are availability, end-to-end latency, durability progress, recovery time, and publish freshness. Exact production thresholds remain deployment policy.
