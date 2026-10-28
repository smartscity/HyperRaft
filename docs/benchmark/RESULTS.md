# Measured results

2026-10-28 offline extension: [correlated completion-boundary distributions](analysis/2026-10-28-completion-boundaries/README.md) now report Client-scope start to durable commit, Leader apply and Client completion for the same retained 11,812 requests. No new timed workload or performance optimization was run.

## Latest bounded diagnostic (separate environment, not a comparison)

[Run 40511174314](https://github.com/smartscity/HyperRaft/actions/runs/40511174314)
completed on 2026-10-27 in **3m 3s**. Source
`0a2d232eda648287c1bfe500ba232209844aae32`, clean; 3 replicas in one JVM,
1 Group, 32 B, 4 submitters sharing one Client, 8 total inflight, 10 s warmup,
20 s measurement, one sample. JFR diagnostics and physical observation enabled.
AMD EPYC 7763, 2 logical CPUs, 8,323,969,024 B RAM, ext4 `/dev/root`,
Temurin 21.0.12.1+1-LTS, 1 GiB heap. Physical host/disk identity UNKNOWN.

| Success TPS | P50 µs | P95 µs | P99 µs | P99.9 µs | Max µs |
|---:|---:|---:|---:|---:|---:|
| 590.026 | 12451.840 | 20578.304 | 31981.568 | 55312.384 | 83699.315 |

11,812 successes, zero failed/backpressured/unknown requests, schedule misses,
elections or term changes. Elapsed denominator including drain 20.019466128 s.
Process CPU 89.680% of two available CPUs; measured-window GC count/time zero.
All 11,812 requests have complete stage correlation. The inner trace timer's
mean is 13.341053 ms and maximum 83.692021 ms; its boundary differs from the outer
Benchmark timer above. [Full stage and slow-request analysis](BOTTLENECKS.md).

**BENCHMARK_VERIFIED (hosted diagnostic), BASELINE_ESTABLISHED=false**.
Historical 849.582162 ms is NOT_REPRODUCED / NOT_ATTRIBUTABLE. CPU and observation
settings differ from the earlier sample below: **NOT_COMPARABLE**. No TPS change,
profiling overhead, sustainable capacity or formal regression is inferred.
Raw/report artifacts and independently verified hashes are retained in
[remote acceptance](GITHUB-ACTIONS-ACCEPTANCE.md). No new timed run occurred in
the 2026-10-28 correctness/evidence follow-up.

## Earlier uninstrumented hosted Quick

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
