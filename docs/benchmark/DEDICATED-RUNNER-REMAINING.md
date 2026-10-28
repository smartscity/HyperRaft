# Dedicated Runner work remaining — 2026-10-27

Rechecked **2026-10-28**: repository Runner settings still show **There are no
runners configured**. No Runner was registered, variables changed or measurement
queued. [Read-only readiness receipt](evidence/2026-10-28-control-timeout/runner-readiness.json).

The existing suites also exceed the earlier ten-minute diagnostic allowance:
Nightly has 6 scenarios / 18 iterations / **45 minutes** of warmup + measurement;
Release has 32 scenarios / 94 iterations / **263 minutes** of warmup + measurement.
These are offline plan totals, excluding setup/drain/cleanup, **not execution
results**. Both workflows serialize their four shards (`max-parallel: 1`).
Even after hardware is supplied, their full execution needs an explicit longer
budget; they must not be silently dispatched as another short diagnostic.

The GitHub repository Runner page was inspected again during the diagnostic
follow-up and showed **There are no runners configured**. No dedicated workload
was queued. A hosted, instrumented, single-JVM diagnostic cannot close these items.

| Item | Status | Missing condition / acceptance |
|---|---|---|
| Existing `Benchmark nightly` | NOT_RUN | Exclusive runner with labels `self-hosted, linux, x64, hyperraft-benchmark`; lab variables below |
| Existing `Benchmark release` | NOT_RUN | Same runner and variables; reviewed suite/time budget; no service release is implied |
| Formal comparable baseline | NOT_RUN / BASELINE_ESTABLISHED=false | Frozen source/JAR hashes, fixed CPU/RAM/kernel/JDK/disk/NIC, at least 3 valid samples, variance/outliers, pinned report artifact |
| Capacity and 1/10/100 Group hot/cold matrix | NOT_RUN | Stable hardware, sustainable open-loop offered load, per-Group TPS/tails, queue/backlog and failure accounting; bounded correctness tests do not prove capacity isolation |
| SOFA JRaft fair ABBA comparison | NOT_RUN for formal acceptance | Same business command, payload, client concurrency, durability/success boundary; alternating runs on fixed hardware; existing minimal adapter checks are insufficient |
| Separate machines / real network | NOT_RUN | At least 3 identified machines, dedicated disks and network; actual native entrypoints, topology and clock methodology |
| Disk/network fault under sustained load | NOT_RUN | Controlled latency/loss/partition/disk fault resources and workload budget; verify successful-write history, ambiguous outcomes and recovery |
| Long soak / recovery stability | NOT_RUN | Explicit longer run budget and dedicated machines; leak/backlog/GC/disk growth plus crash/recovery evidence |
| 500 Group measurement | NOT_RUN / unsupported suite scale | Explicit bounded-resource implementation and correctness coverage first, then dedicated measurement; a runner alone does not enable it |

Existing Nightly/Release require `BENCHMARK_LAB_ENABLED=true`,
`BENCHMARK_HARDWARE_ID`, `BENCHMARK_ENVIRONMENT_ID`, `BENCHMARK_STORAGE_ID`,
`BENCHMARK_DATA_ROOT`. Variable values were not inspected or changed. Baseline
comparison additionally needs its run ID, artifact attempt and full commit SHA
or release tag. Physical topology and cleanup must be verified before declaring
any distributed/fault acceptance.

The authorized additional Quick diagnostic has already completed. The 2026-10-28
continuation prioritizes code/correctness and grants no new timed-run budget.
The rows above remain deferred until the environment and execution budget exist.
