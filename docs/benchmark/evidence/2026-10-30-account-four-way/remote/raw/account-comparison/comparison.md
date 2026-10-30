# Four-way account write comparison

**HOSTED_QUICK_OBSERVATION_COMPLETE**; formal baseline: **false**.

Same account model and encoding; 3 actual replicas / 1 JVM / 1 Group / 64 inflight.
Each sample: 5 s warmup on a separate fleet, then fresh state and 10 s measurement.
Embedded submit to result; native replication/disk included, client RPC excluded.
Success requires majority durable commit plus Leader apply. TPS includes final drain.
NORMAL: one Request per log, business computation during apply on every replica.
PRECOMPUTED: up to 32 ordered requests per result log; COW before append, results applied on replicas.
This compares complete strategies including business batching, not calculation placement alone.
JRaft is SOFA 1.4.1, not the Phoenix internal fork or its production account system.

| Order | Engine | Mode | TPS | P50 ms | P99 ms | P99.9 ms | Requests | Raft entries | Requests/entry | Status |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | HYPERRAFT | NORMAL | 686.702 | 94.896 | 179.306 | 203.424 | 6904 | 6904 | 1.000 | PASS |
| 2 | HYPERRAFT | PRECOMPUTED | 2904.734 | 20.972 | 37.224 | 82.313 | 29088 | 909 | 32.000 | PASS |
| 3 | JRAFT | NORMAL | 827.306 | 67.633 | 169.869 | 175.112 | 8313 | 8313 | 1.000 | PASS |
| 4 | JRAFT | PRECOMPUTED | 4558.482 | 11.600 | 75.497 | 160.432 | 45632 | 1426 | 32.000 | PASS |
| 5 | JRAFT | PRECOMPUTED | 4477.929 | 11.731 | 69.730 | 123.732 | 44832 | 1401 | 32.000 | PASS |
| 6 | JRAFT | NORMAL | 868.268 | 59.769 | 190.841 | 210.764 | 8787 | 8787 | 1.000 | PASS |
| 7 | HYPERRAFT | PRECOMPUTED | 2879.274 | 20.840 | 35.914 | 103.285 | 28832 | 901 | 32.000 | PASS |
| 8 | HYPERRAFT | NORMAL | 672.556 | 97.518 | 197.132 | 211.812 | 6756 | 6756 | 1.000 | PASS |

| Engine | Mode | Median TPS | TPS range | Median sample P50 ms | Median sample P99 ms |
|---|---|---:|---|---:|---:|
| HYPERRAFT | NORMAL | 679.629 | 672.556–686.702 | 96.207 | 188.219 |
| HYPERRAFT | PRECOMPUTED | 2892.004 | 2879.274–2904.734 | 20.906 | 36.569 |
| JRAFT | NORMAL | 847.787 | 827.306–868.268 | 63.701 | 180.355 |
| JRAFT | PRECOMPUTED | 4518.205 | 4477.929–4558.482 | 11.665 | 72.614 |

HyperRaft: Aeron + forced segmented WAL/durable metadata. JRaft: Bolt TCP + RocksDB sync/syncMeta.
Physical storage and transport differ. Shared hosted CPU/disk and two short samples do not prove capacity or superiority.
Receipt/outbox copies grow with successful history; faster cases end with larger histories.
Both start empty, but these timed samples are not fixed-state-cost microbenchmarks.
Formal dedicated/distributed comparison: NOT_COMPARABLE. Failure/recovery/long soak: NOT_RUN.
