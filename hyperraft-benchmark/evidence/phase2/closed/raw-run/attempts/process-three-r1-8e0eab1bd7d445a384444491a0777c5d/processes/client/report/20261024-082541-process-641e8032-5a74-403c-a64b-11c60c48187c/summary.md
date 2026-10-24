# HyperRaft Baseline

Environment: `Mac OS X 26.5.1/Intel(R) Core(TM) i7-9750H CPU @ 2.60GHz/2/17179869184/21.0.12.1+1-LTS/apfs`

| Scenario | Nodes | Groups | Payload | Clients | Inflight | TPS | P50 µs | P95 µs | P99 µs | P99.9 µs | Valid |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
|process-three|3|1|32|1|1|3.54|283115|339738|406847|406847|true|

Storage: segmented WAL force and atomic durable metadata; majority quorum; success after apply.
Diagnostic stage latency and Aeron byte counters: UNKNOWN (not instrumented).
Sustainable TPS: UNKNOWN. The capacity point must satisfy all three stability checks.
