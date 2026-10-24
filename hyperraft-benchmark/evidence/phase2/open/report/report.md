# HyperRaft Benchmark

Dataset: **COMPLETE**; samples: **VALID**.

Source: `41a5ce011467893c8ba61625f2b67c96c8a9f644`; dirty: `True`.

Topology: `independent-process-aeron-udp`; isolation: `UNKNOWN`. Descriptive evidence only.

| Scenario | Status | Repetitions | Success TPS median [min,max] | P99 ms | P99.9 ms | Failure | Backpressure | Unknown outcome |
|---|---|---:|---|---:|---:|---:|---:|---:|
| process-open-two-groups | VALID | 1/1 | 1.994 [1.994,1.994] | 249.561 | 249.561 | 0 | 0 | 0 |

Full percentiles, CPU, GC, allocation and commit-to-apply backlog (entries) are in summary.json.
Storage force latency and queue wait time: UNKNOWN (not collected by this harness).
Raw per-iteration histograms, logs and checksums are retained with every attempt.

Result CPU/GC/allocation: Client JVM only. Per-Server phase deltas are in process-metrics.json.
Independent processes do not prove independent hardware. Multi-machine execution: NOT_VERIFIED until run in a lab.
