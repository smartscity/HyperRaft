# HyperRaft / SOFA JRaft quick comparison

Paired smoke: **SMOKE_VALID**. Formal performance comparison: **NOT_COMPARABLE**.
Source: `e9343b0a23027d757d02d89d1fea55d6e59ac111`; dirty: `True`.

Same runner, sequential independent JVMs, three replicas in each JVM, shared client/server CPU.
Both use the same Counter payload and load, majority durable commit and success after apply.
HyperRaft: Aeron UDP / segmented durable WAL. JRaft 1.4.1: Bolt TCP / RocksDB sync log and metadata.
One repetition per engine; fixed order; no speedup, regression, capacity or SLA verdict.

| Engine | Sample | Success TPS | P50 ms | P99 ms | P99.9 ms | Failed | Backpressure | Unknown |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| hyperraft | VALID | 8.340 | 947.913 | 1358.954 | 1442.841 | 0 | 0 | 0 |
| jraft | VALID | 43.765 | 186.647 | 244.318 | 264.241 | 0 | 0 | 0 |
