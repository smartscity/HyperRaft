# HyperRaft Benchmark Baseline

The [2026-10-27 baseline register](../docs/benchmark/BASELINE.md) and
[real Actions acceptance](../docs/benchmark/GITHUB-ACTIONS-ACCEPTANCE.md) distinguish
source candidates, current Quick evidence and the unexecuted dedicated baseline.

Current scope: the [continuous Benchmark platform](../docs/engineering/Benchmark-Platform.md)
adds persisted case plans, Actions scheduling, raw evidence and compatible-result
reports. Current validation is recorded in the
[completion report](../docs/engineering/Benchmark-Platform-Acceptance-2026-10-24.md).

The [2026-10-29 Multi-Group increment](../docs/engineering/Benchmark-Multi-Group-Adapter-2026-10-29.md)
adds 3/5-node JRaft Group routing through one listener per node and one total
client inflight budget. Persisted cases accept up to 500 Groups; the explicit
`config/density-500.json` profile contains 1/10/100/500 Groups. It is not added to
hosted quick or automatically executed. Native JRaft threads/RocksDB resources
still scale per replica; validate the intended machine's resource budget before
running. Configuration support and bounded Apply correctness do not prove
500-Group end-to-end capacity.

Historical baseline evidence is **Deprecated as current acceptance evidence**:
a prior full run stopped after 57 of 97 iterations. No completed formal baseline
or sustainable TPS has been established. The
[2026-10-25 hosted quick run](https://github.com/smartscity/HyperRaft/actions/runs/40171201983)
completed with valid raw evidence; formal Benchmark remains NOT RUN.

This module drives the public `HyperRaftClient.execute` API through the real Aeron write and peer transports, Raft replication, `FileLogStorage`, commit, Apply Pipeline, and a deterministic Counter StateMachine. Every iteration creates new three or five node server instances in one JVM, with distinct disk directories and Group state. The embedded Aeron MediaDriver uses UDP publications and subscriptions. There are no fake Raft components.

The user supplied Benchmark Baseline plan is this module's phase construction plan. The relevant repository design is [Client](../docs/05-Code-Level-Design/09-Client/01-Client.md), [Write Flow](../docs/06-Core-Flows/07-Write-Flow.md), [Replication and Durability](../docs/06-Core-Flows/06-Log-Replication-And-Durability-Flow.md), and [Runtime](../docs/04-Module-Architecture/08-Runtime.md). Module ownership follows the [package map](../docs/04-Module-Architecture/13-Package-Map.md).

## Commands

The benchmark module is excluded from the default Gradle project graph. Normal
`./gradlew clean build` builds business modules without compiling or testing the
benchmark module. This task validates framework correctness only. Timed commands
below require separate authorization. Opt in with `-PincludeBenchmark=true`:

```bash
./gradlew clean build
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkQuick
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
Election timeouts are 3–6 seconds below 100 Groups and 30–60 seconds for 100 or more Groups; heartbeats remain 100 ms. The longer 100-Group setting gives the shared dispatcher and durable election metadata writes time to complete during startup. The chosen policy is recorded in every environment report. Startup/election is excluded from steady-state measurement.

## Measurement and validity

The Counter command's encoded payload is exactly the configured byte count. Padding bytes are deterministic and pre-generated outside the timed loop. Each request's latency begins immediately before `execute`; open-loop latency begins at its *intended* send time so producer lag is counted. Closed-loop replenishes completed request slots; open-loop schedules independent of completions. An 8,192-bin bounded concurrent histogram records p50, p90, p95, p99, p99.9, and max. Throughput uses the elapsed measurement and drain interval, so completions after submission stops are included without inflating the rate.
Warmup is bounded to eight in-flight writes; open-loop target rates above 4 TPS warm up at 4 TPS. This prevents overload probes from failing during warmup before their measurement starts. The report keeps the measurement configuration and includes this fixed warmup policy.

Each iteration records submitted, successful, failed, and backpressured rates separately, including `UNKNOWN_OUTCOME` and other failures. It waits for Client completions and checks all healthy replica counters against successful writes including warmup and route priming. When a Client outcome is unknown after timeout, every replica must still agree on a value between confirmed successes and confirmed successes plus unknown outcomes for that Group. This does not turn an uncertain write into a success: that iteration remains invalid and is excluded from medians. Counter values outside this bound, failed replicas, leader/election changes, and unexpected failure types fail the formal task. Deliberately overloaded 512-inflight and high target-rate capacity points may be invalid without masking a valid steady-state baseline; the baseline lists every such invalid iteration explicitly. No performance threshold is a unit-test assertion.
The report also splits every measurement into three equal windows. A 30-minute soak therefore reports 10-minute throughput, P99, heap, GC count, pending writes, and Apply backlog so drift is visible.

Reports are written under `benchmark-results/<UTC timestamp>-<mode>/` with `environment.json`, `summary.json`, `summary.md`, and one raw JSON file per iteration. A completed formal run writes `benchmark-baseline.json` in this module, marking any excluded overload iterations. The baseline keeps a median only when all planned iterations of that scenario are valid. Reminder thresholds are TPS down 10%, P99 up 15%, CPU up 15%, allocation up 20%; they are advisory and do not gate `build`.

The normal storage policy is unchanged: `FileLogStorage` uses a segmented WAL with force and atomic durable metadata; exact ordering belongs to the [storage design](../docs/05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md). There is no `sync=false` benchmark mode. JVM GC notifications measure the maximum individual pause; standard GC MXBeans supply counts and total pause time. The report uses its own request results and public state views; it does not add transport or replication metrics to production components.

## Continuous platform commands

The `run` command below executes a timed Benchmark and requires separate approval;
planning and correctness tests do not start that measurement.

```bash
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py' -v
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:test :hyperraft-benchmark:installDist
python3 -B scripts/benchmark/benchmark.py plan --suite hyperraft-benchmark/config/quick.json --output benchmark-results/quick/plan.json
python3 -B scripts/benchmark/benchmark.py run --suite hyperraft-benchmark/config/quick.json --output benchmark-results/quick --data-root /tmp/hyperraft-benchmark-data --budget-seconds 900
python3 -B scripts/benchmark/benchmark.py merge --inputs benchmark-results/quick --output benchmark-results/report --smoke
```

Each attempt persists its case, source fingerprint, process log, raw histogram,
environment and checksummed receipt. `--resume` requires matching source, plan
and known environment. A missing/failed iteration remains incomplete; mixed
environments cannot produce valid medians. Baseline comparison requires both
`--baseline` and the exact `--baseline-commit`. History is available through
`benchmark.py history`; Markdown/HTML are descriptive, with UNKNOWN retained.

The quick Actions workflow runs full correctness/framework verification on pull
requests. The bounded Smoke and measurement report jobs run only on an explicitly
authorized manual dispatch with `run_benchmark=true`. Nightly uses six scenarios;
release uses 32 scenarios. Both lab profiles require `BENCHMARK_LAB_ENABLED=true`,
a labelled self-hosted runner, physical environment/storage IDs and a data root.
They are opt-in scheduling capabilities, not executed formal baseline evidence.

## Minimal SOFA JRaft comparison

Local implementation and actual paired quick evidence are recorded in the
[2026-10-25 acceptance](../docs/engineering/Benchmark-JRaft-Quick-Acceptance-2026-10-25.md).

`Benchmark HyperRaft vs JRaft quick` is a separate manually dispatched Actions
workflow. Clicking **Run workflow** explicitly starts timed measurement; it does
not require the older quick workflow's checkbox. It runs the adapters sequentially
on one runner, each in a fresh JVM and isolated data directories. The shared
Counter codec, load driver and histogram use three replicas, one Group, 32-byte
input, four clients, eight inflight writes, 10-second warmup and 20-second
measurement, once per engine.

```bash
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:test :hyperraft-benchmark:installDist
python3 -B scripts/benchmark/compare_quick.py --output benchmark-results/comparison --data-root /tmp/hyperraft-jraft-comparison
```

SOFA JRaft is pinned to 1.4.1. Native Bolt TCP and RocksDB sync log/metadata are
preserved; HyperRaft retains Aeron UDP and its existing durable WAL. Both return
success after application and verify all replica counters. Unknown native metrics
remain UNKNOWN. No automatic write retry, durability relaxation, performance
threshold or speedup verdict is introduced. `comparison.md` and `comparison.json`
show paired smoke observations; per-engine artifacts retain raw histograms,
checksums, source fingerprints, environment and process logs. A failed or partial
engine makes the pair invalid. This is not the dedicated/multi-machine or
restart/failover performance comparison described in the longer-term design.

The current multi-Group adapter adds a benchmark-only transport envelope of
`4 + ASCII Group-name length` bytes around the configured Counter payload.
Only the original Counter bytes enter the replicated log. Environment metadata
records `group-envelope-v1`, shared node listeners and global inflight admission;
old native adapter measurements must not be silently treated as equivalent.
The pinned native Disruptors/RocksDB/internal threads remain JRaft-owned.

## RECORD / SBE over fixed Aeron

The existing `Benchmark quick` workflow accepts `profile=codec-comparison`
with `run_benchmark=true`. It runs four short ABBA native write cases and
codec-only JMH; the raw and report artifacts retain exact wire sizes, environment,
counts, latency bins and allocation samples. Diagnostics are disabled for this
profile so both codecs receive identical uninstrumented timing. See the
[scope and budget](../docs/engineering/Benchmark-Record-SBE-2026-10-29.md).
This is a codec comparison on the same Aeron stack, not a transport comparison
or permission for automatic timed execution.
