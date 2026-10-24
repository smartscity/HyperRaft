# HyperRaft Benchmark

Dataset: **COMPLETE**; samples: **VALID**.

Source: `c71bf117c6673b760a6d944894bdaf5335dacb91`; dirty: `True`.

Same JVM / shared client-server CPU / real loopback Aeron UDP. Descriptive evidence only.

| Scenario | Status | Repetitions | Success TPS median [min,max] | P99 ms | P99.9 ms | Failure | Backpressure | Unknown outcome |
|---|---|---:|---|---:|---:|---:|---:|---:|
| quick | VALID | 1/1 | 8.153 [8.153,8.153] | 1526.727 | 1526.727 | 0 | 0 | 0 |

Full percentiles, CPU, GC, allocation and commit-to-apply backlog (entries) are in summary.json.
Storage force latency and queue wait time: UNKNOWN (not collected by this harness).
Raw per-iteration histograms, logs and checksums are retained with every attempt.
