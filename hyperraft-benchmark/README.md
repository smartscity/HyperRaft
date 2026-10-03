# HyperRaft Benchmark Baseline

Current status: the framework, `clean build`, and `benchmarkQuick` pass. The full
formal baseline is pending: the latest run was stopped after 57 of 97 planned
iterations at the user's request. Its raw results are diagnostic only; no
`benchmark-baseline.json` or sustainable TPS has been established. The matrix
alone requires at least four hours of timed warmup/measurement, plus a 30-minute
soak, cluster startup, and verification. Do not treat an interrupted summary as
a completed baseline.

This module drives the public `HyperRaftClient.execute` API through the real Aeron write and peer transports, Raft replication, `FileLogStorage`, commit, Apply Pipeline, and a deterministic Counter StateMachine. Every iteration creates new three or five node server instances in one JVM, with distinct disk directories and Group state. The embedded Aeron MediaDriver uses UDP publications and subscriptions. There are no fake Raft components.

The user supplied Benchmark Baseline plan is this module's phase construction plan. The relevant repository design is [Client](../docs/05-Code-Level-Design/09-Client/01-Client.md), [Write Flow](../docs/06-Core-Flows/07-Write-Flow.md), [Replication and Durability](../docs/06-Core-Flows/06-Log-Replication-And-Durability-Flow.md), and [Runtime](../docs/04-Module-Architecture/08-Runtime.md). The root `docs/00-README.md` mentioned by `AGENTS.md` does not currently exist.

## Commands

The benchmark module is excluded from the default Gradle project graph. Normal
`./gradlew clean build` builds business modules without compiling or testing the
benchmark module. Benchmark work remains paused; when intentionally resuming it,
opt in with `-PincludeBenchmark=true`:

```bash
./gradlew clean build
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkQuick
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkBaseline
```

Normal `build` does not run timed benchmarks. With the module enabled, `build`
also runs its framework correctness tests. `benchmarkQuick` runs one three-node,
one-Group, 32-byte iteration with four submitter threads, eight in-flight writes,
10 seconds warmup, and 20 seconds measurement. It is a smoke check, not a formal
performance result.

`benchmarkBaseline` runs the full matrix: single-Group latency; the 1, 2, 4, 8, 16, 32, 64 client-thread series up to twice the available processors; 1, 8, 32, 128, 512 in-flight series; 32, 128, 512, 1024, 4096, 16384-byte payloads; 1, 10, 100 Groups; an 80% hot Group; matched three/five-node throughput; one-stripe Apply fairness; eight open-loop capacity rates derived from stable closed-loop throughput; and a 30-minute ten-Group soak at 65% of measured sustainable rate. Main scenarios use three iterations, 30 seconds warmup, and 120 seconds measurement. The soak uses one 30-minute measurement. A formal run is intentionally long and must run on a stable, dedicated machine.
`benchmarkProbe100` runs one full-duration 100-Group diagnostic iteration before committing to a multi-hour full run. Its output is diagnostic, not a formal three-iteration baseline.
`benchmarkProbe512` runs one full-duration 512-inflight overload iteration to verify ambiguous completion accounting before a formal run.

Both tasks fix the benchmark JVM at `-Xms1g -Xmx1g` with the required Aeron Java module access. This initial fixed heap is a reproducibility choice, not GC tuning. The report captures actual JVM arguments, hardware, OS, disk/filesystem, Git state, JDK, Gradle, Aeron version, topology, payload, threads, and in-flight settings. Keep this JVM setting and machine constant when comparing runs. A capacity point is sustainable only when all three iterations are valid without failures or backpressure, the second-half P99 stays within 1.5 times the first-half P99, and sampled pending/apply backlogs do not grow materially. Capacity and soak rates use median throughput, never the fastest iteration.
Election timeouts are 3–6 seconds below 100 Groups and 30–60 seconds for 100 Groups; heartbeats remain 100 ms. The longer 100-Group setting gives the shared dispatcher and durable election metadata writes time to complete during startup. The chosen policy is recorded in every environment report. Startup/election is excluded from steady-state measurement.

## Measurement and validity

The Counter command's encoded payload is exactly the configured byte count. Padding bytes are deterministic and pre-generated outside the timed loop. Each request's latency begins immediately before `execute`; open-loop latency begins at its *intended* send time so producer lag is counted. Closed-loop replenishes completed request slots; open-loop schedules independent of completions. An 8,192-bin bounded concurrent histogram records p50, p90, p95, p99, p99.9, and max. Throughput uses the elapsed measurement and drain interval, so completions after submission stops are included without inflating the rate.
Warmup is bounded to eight in-flight writes; open-loop target rates above 4 TPS warm up at 4 TPS. This prevents overload probes from failing during warmup before their measurement starts. The report keeps the measurement configuration and includes this fixed warmup policy.

Each iteration records submitted, successful, failed, and backpressured rates separately, including `UNKNOWN_OUTCOME` and other failures. It waits for Client completions and checks all healthy replica counters against successful writes including warmup and route priming. When a Client outcome is unknown after timeout, every replica must still agree on a value between confirmed successes and confirmed successes plus unknown outcomes for that Group. This does not turn an uncertain write into a success: that iteration remains invalid and is excluded from medians. Counter values outside this bound, failed replicas, leader/election changes, and unexpected failure types fail the formal task. Deliberately overloaded 512-inflight and high target-rate capacity points may be invalid without masking a valid steady-state baseline; the baseline lists every such invalid iteration explicitly. No performance threshold is a unit-test assertion.
The report also splits every measurement into three equal windows. A 30-minute soak therefore reports 10-minute throughput, P99, heap, GC count, pending writes, and Apply backlog so drift is visible.

Reports are written under `benchmark-results/<UTC timestamp>-<mode>/` with `environment.json`, `summary.json`, `summary.md`, and one raw JSON file per iteration. A completed formal run writes `benchmark-baseline.json` in this module, marking any excluded overload iterations. The baseline keeps a median only when all planned iterations of that scenario are valid. Reminder thresholds are TPS down 10%, P99 up 15%, CPU up 15%, allocation up 20%; they are advisory and do not gate `build`.

The normal storage policy is unchanged: `FileLogStorage` rewrites its atomic log file and calls `force(true)` on the file and directory for append and commit. There is no `sync=false` benchmark mode. JVM GC notifications measure the maximum individual pause; standard GC MXBeans supply counts and total pause time. The report labels unsupported diagnostic metrics `UNKNOWN`; it does not invent per-stage timings or byte counters. Any future stage instrumentation must preserve the Raft wire and persistence contracts and be measured for overhead.
