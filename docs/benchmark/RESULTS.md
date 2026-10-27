# Measured results

**BENCHMARK_VERIFIED: one Hosted Quick; formal baseline NOT_RUN.**
[Run 40450313597](https://github.com/smartscity/HyperRaft/actions/runs/40450313597)
completed in **2m 22s** on 2026-10-27, under the ten-minute budget.
Source `f6ecd132c130118c6af38c0f47a9f38c36614871`, clean; three replicas in one
JVM, 1 Group, 32 B, 4 clients, inflight 8, warmup 10 s, measure 20 s, one sample.

| Success TPS | P50 µs | P95 µs | P99 µs | P99.9 µs | Max µs |
|---:|---:|---:|---:|---:|---:|
| 1011.993 | 7340.032 | 9371.648 | 13172.736 | 22675.456 | 849582.162 |

20,286/20,286 requests successful; failure, backpressure, UNKNOWN_OUTCOME and
schedule misses all zero. This is CLIENT_E2E success latency, including durable
quorum and apply before reply. Elapsed denominator including drain is 20.045583859 s.
CPU 36.713% of combined JVM capacity; allocation 26.18 MB/s; one GC, 5 ms pause.
Observed maximum latency is 849.582 ms and must remain visible alongside P99.9.

Actual hosted VM: Intel Xeon Platinum 8573C, 2 logical CPUs, 8,322,932,736 bytes
RAM, ext4, Temurin 21.0.12.1+1-LTS, 1 GiB heap. No physical host identity,
independent-client CPU or dedicated storage. No sustainable TPS, speedup or SLA
is established from this single short sample. Stage bottlenecks remain unproven.

Full configuration, raw histograms, checksum/recomputation results and artifact
links are in [remote acceptance](GITHUB-ACTIONS-ACCEPTANCE.md). The 27-iteration
minimal matrix, dedicated/distributed baseline and current JRaft comparison remain
NOT_RUN. Historical [2026-10-25 paired smoke](../engineering/Benchmark-JRaft-Quick-Acceptance-2026-10-25.md)
is retained separately; its dirty earlier snapshot and shared Mac cannot be
used to compute improvement against this hosted run.
