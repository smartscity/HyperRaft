# Analysis of Actions run 40079102079

This analysis revalidated the downloaded raw receipts from the actual
[successful hosted run](https://github.com/smartscity/HyperRaft/actions/runs/40079102079).
It is not a rerun or an estimate of sustainable HyperRaft capacity. Branch
head was `0562a02`; the clean tested PR merge ref was `f9007d8796bfb609827b6a15a67f9e11db4243b7`.

| Observed value | 3 Servers | 5 Servers |
| --- | ---: | ---: |
| Submitted = successful | 950 | 385 |
| Elapsed including drain | 10.102333 s | 10.059602 s |
| Successful TPS | 94.037685 | 38.271892 |
| Histogram-bounded mean latency | [10.370727, 10.427881) ms | [25.227785, 25.370262) ms |
| Elapsed / success | 10.634035 ms | 26.128836 ms |
| P50 / P99 / P99.9 | 8.094 / 41.157 / 207.618 ms | 23.069 / 52.953 / 108.528 ms |
| Observed maximum Client inflight / pending writes | 1 / 1 | 1 / 1 |
| Maximum aggregate commit-to-apply backlog | 2 entries | 1 entry |
| Client CPU (normalized by 2 JVM processors) | 8.326% | 9.351% |
| Sum of Server CPU, in logical-core units | 1.179 | 1.704 |
| Client + Server CPU, approximate logical-core units | 1.345 | 1.891 |
| Client GC pauses | 0 ms | 19 ms |
| Individual Server GC pauses | 2, 3, 2 ms | 8, 8, 10, 17, 8 ms |
| First / second / third window TPS | 72.6 / 108.9 / 103.5 | 31.8 / 39.0 / 44.7 |
| CPU model | AMD EPYC 9V74 | AMD EPYC 7763 |

Both had one Client JVM, one submitter thread, **one total inflight request**,
one Group, 32 B, closed loop, 5 s warmup and 10 s measurement. All failures,
backpressure, UNKNOWN_OUTCOME, measurement elections and term changes were zero.
Every replica counter and normal process cleanup passed offline reconciliation.
No durability or consistency failure was hidden as improved throughput.

## What the evidence establishes

`BenchmarkRunner.closedTask` starts `inflight` asynchronous request chains.
Each chain submits its next request only after the prior completion. `clients`
controls the submitter executor size inside that one Client JVM; it does not
multiply the inflight window or create additional Client processes. At C=1/I=1
there is almost no pipeline: successful TPS is approximately the inverse of
mean write-completion latency plus submission/sampling/drain overhead. It is
not `1/P99` and is not the system's maximum TPS.

The saved histogram bins bound the mean without inventing an exact average:
sum(count * lowerBound) / successes <= mean < sum(count * (lowerBound + binWidth))
/ successes. Mean-latency occupancy is about 0.975..0.981 for 3 Servers and
0.966..0.971 for 5, consistent with one nearly continuously outstanding request.
The mean-latency difference explains most of the **observed serial-throughput**
difference; it does not identify the underlying cause of that latency difference.

The prior CPU column reports the Client JVM only. Its denominator is
`Runtime.availableProcessors()` (=2 because of ActiveProcessorCount). Server
`cpuCorePercent` has a one-core denominator. Convert the Client figure back to
core units before adding Server phase deltas. The clocks/phase edges differ
slightly, so these totals are approximate. **ActiveProcessorCount=2 is not proof
of the guest's actual CPU allocation, affinity or quota.** Original artifacts
did not retain host CPU pressure, steal or quota counters, so host saturation
or hypervisor contention cannot be proven from the 1.891-core total alone.

Both samples improved after their first window; short warmup, JIT/startup,
scheduling and storage warmup remain possible contributors. Small GC pauses,
stable leadership and low queue/backlog do not support a GC/failover/large
backlog explanation. Per-request force latency, scheduler wait and network
time were not collected, so no unique latency bottleneck can be assigned.

## Raw evidence and limits

- [3-Server raw artifact](https://github.com/smartscity/HyperRaft/actions/runs/40079102079/artifacts/12554291982), ZIP SHA-256 `6aff96854f22b78ec2f6ec663415461e40dde4ebc7ad647bc821b8351fa7ee49`.
- [5-Server raw artifact](https://github.com/smartscity/HyperRaft/actions/runs/40079102079/artifacts/12553793993), ZIP SHA-256 `c5cb17d14037804555ac704345ebd0c90538c45d10389fe23328dce22f139f7d`.
- [Original Markdown/HTML/JSON report](https://github.com/smartscity/HyperRaft/actions/runs/40079102079/artifacts/12554840575).

Different CPU models, separate allocations, one short repetition and shared
Client/Server CPU/storage confound a direct 3-versus-5 comparison. Formal
comparison remains NOT_COMPARABLE. The follow-up gradient holds both topologies
and all C/I points on each allocation, reverses block order and repeats the
whole matrix on a second allocation; it still has no dedicated-hardware control.
