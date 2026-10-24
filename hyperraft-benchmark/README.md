# HyperRaft continuous Benchmark

Phase 1 reuses the existing Java harness and adds Actions scheduling, persisted
matrices, sharding/resumption, raw evidence, compatible comparisons and history.
The module remains opt-in; normal `./gradlew clean build` does not run timed
benchmarks. The 2026-10-24 request resumes this work. Older interrupted runs and
the earlier README's pass statements are historical, not current validation.

**Available topologies: same JVM and independent Client + 3/5 Server JVMs, both
using real Aeron UDP.** Local process Smoke still shares physical CPU and disk.
SSH deployment/collection is implemented; cross-machine execution is NOT_VERIFIED.
See the [distributed runbook](DISTRIBUTED.md), [audit and ownership](../docs/engineering/Benchmark-Platform.md)
and [execution evidence](evidence/README.md).

## Run locally

Use Java 21 (CI pins Temurin `21.0.12.1+1` using Adoptium SemVer
`21.0.12+101.0.LTS`), Python 3.10+ and the Gradle wrapper. `setup-java`
requires this SemVer identifier; the four-component JDK release name is not
a valid `java-version` input. The actual runtime version is retained in results.
No third-party Python dependencies are needed; Linux and macOS are supported.
From the repository root:

```bash
# Existing commands remain available. This quick command runs real requests.
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkQuick

# Build the same harness as an executable. Building does not run a timed matrix.
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:installDist
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py' -v

# Inspect the complete plan and its wall-time upper bound before running.
python3 -B scripts/benchmark/benchmark.py plan \
  --suite hyperraft-benchmark/config/quick.json --output /tmp/quick-plan.json

# Each case launches a fresh JVM and uses a unique directory below data-root.
python3 -B scripts/benchmark/benchmark.py run \
  --suite hyperraft-benchmark/config/quick.json \
  --output benchmark-results/local-quick --data-root /tmp/hyperraft-data \
  --budget-seconds 900
python3 -B scripts/benchmark/benchmark.py merge \
  --inputs benchmark-results/local-quick --output benchmark-results/local-report --smoke
```

The script uses the installed executable. `installDist` stamps production-source
and binary checksums; stale source or modified JARs are rejected before execution.
It also records the full source tree hash and checks source/binary provenance
again at completion, invalidating retained attempts if either changed.
Keep output under ignored `benchmark-results/` or outside the repository.
JVM defaults are `-Xms1g -Xmx1g` and required Aeron module access. Actual JVM
arguments are recorded and must match for comparison. Do not use JVM option
environment variables containing credentials: JVM arguments become artifacts.

For a direct Gradle invocation of one persisted `.properties` case:

```bash
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkCase \
  -PbenchmarkCaseFile=/absolute/path/case.properties \
  -PbenchmarkOutput=/absolute/path/reports -PbenchmarkData=/absolute/path/data
```

The scheduler writes the exact properties automatically in every attempt.
Legacy `benchmarkBaseline`, `benchmarkProbe100` and `benchmarkProbe512` remain
available. The legacy baseline derives capacity rates adaptively; CI uses fixed
rates so the same offered workload can be repeated across versions. Do not
compare runs with different target rates, or treat a fixed rate as sustainable
capacity merely because it was configured.
The legacy `medianResults` field selects a representative iteration by median
TPS; its latency fields belong to that iteration. The platform report described
below computes independent medians for each metric from all complete raw samples.

## Workflows and fixed lab

| Workflow | Trigger / hardware | Scope |
| --- | --- | --- |
| `benchmark-quick.yml` | PR or manual; Ubuntu 24.04 hosted | Existing same-JVM quick plus independent 3/5-Server process shards (each 5 s warmup + 10 s measurement); functional Smoke |
| `benchmark-nightly.yml` | Daily 03:17 Singapore time or manual; dedicated self-hosted | 18 iterations, 45 minutes total timed workload plus lifecycle; 4 serial shards |
| `benchmark-release.yml` | Manual; dedicated self-hosted | 94 iterations, 4 h 23 min total timed workload plus lifecycle; 4 serial shards; includes 30-minute soak |

Workflows are supplied as code. They have **not been pushed, enabled or executed
on GitHub** by this change. A red correctness/process job is not a performance
threshold failure; performance differences only produce advisory report rows.
PR jobs never run on self-hosted hardware and use read-only tokens without stored
checkout credentials. Reports go to artifacts and `GITHUB_STEP_SUMMARY`; no PR
comment or release is posted.

Action dependencies are pinned to verified full commit SHAs. The fixed Linux
JDK release is [Temurin 21.0.12.1+1](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.12.1%2B1).

Provision one Linux x64 runner with labels `self-hosted, linux, x64,
hyperraft-benchmark`. Restrict this runner to trusted repository workflows.
Use one runner agent on its machine, a stable JDK/kernel, fixed CPU affinity,
governor/turbo/SMT settings, no competing workloads, stable local storage and
network. Reserve sufficient memory, disk and file descriptors. The preflight
records load/FD/free-space facts and requires at least 1024 FDs and 2 GiB free;
these are a minimum admission check, not a proven bound for a large matrix.
The data-root has a nonblocking exclusive lock; all lab workflows also share a
concurrency group. Four shards run serially to avoid measuring each other's CPU
and disk contention. Distinct servers currently use distinct directories on
that same disk, **not independent devices**.

Set repository variables before enabling the lab:

| Variable | Meaning |
| --- | --- |
| `BENCHMARK_LAB_ENABLED` | `true` enables nightly/release jobs; otherwise they are skipped |
| `BENCHMARK_HARDWARE_ID` | Physical machine inventory ID; change when hardware changes |
| `BENCHMARK_ENVIRONMENT_ID` | Reviewed OS/kernel/JDK/affinity/governor/network configuration revision |
| `BENCHMARK_STORAGE_ID` | Physical device/model/firmware/mount-options inventory revision |
| `BENCHMARK_DATA_ROOT` | Absolute writable benchmark-only path on the intended device, outside checkout |
| `BENCHMARK_ARCHIVE_ROOT` | Optional absolute persistent archive path outside checkout and data root; back it up |
| `BENCHMARK_<PROFILE>_BASELINE_RUN_ID` | GitHub run containing the selected complete report; omit to collect only |
| `BENCHMARK_<PROFILE>_BASELINE_REF` | Full commit SHA or release tag corresponding to that report |
| `BENCHMARK_<PROFILE>_BASELINE_ATTEMPT` | Artifact attempt number, default `1` |

`<PROFILE>` is `QUICK`, `NIGHTLY` or `RELEASE`, keeping the three baseline
series independent. Manual workflow inputs override these variables.

Operator IDs supplement observed CPU, memory, OS, JDK/JVM, filesystem and disk
facts. They do not prove isolation. Unknown fields or different IDs produce
`NOT_COMPARABLE`, never a regression verdict. A machine replacement requires a
new baseline series. The same-JVM limitation remains even on dedicated hardware.

GitHub artifacts are retained for 90 days here; retention is not permanent
history. See [GitHub artifact retention/download](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts).
With `BENCHMARK_ARCHIVE_ROOT` set, each shard also writes an immutable copy under
`<archive>/<run-id>-<attempt>/shard-N`, then rebuilds that run's report and the
archive's `history/history.json` / `history.html`. The archive path is not
published. Set backup/retention policies according to available storage; the
harness never deletes historical raw evidence automatically.

## Shards, failures and resumption

A plan fixes scenario settings, repetition IDs, timeouts and shard count. All
repetitions of one scenario stay on one shard. To run shard 2 of 4 locally:

```bash
python3 -B scripts/benchmark/benchmark.py run \
  --suite hyperraft-benchmark/config/nightly.json --shards 4 --shard 2 \
  --output benchmark-results/nightly/shard-2 --data-root /mnt/benchmark/data \
  --budget-seconds 19800 --dedicated
```

Set the three inventory IDs and `BENCHMARK_RUNNER_CLASS=self-hosted-dedicated`
for dedicated local runs. Dedicated runs require a clean tree. Every iteration
is written immediately with a unique attempt ID, logs, raw JSON, histogram bins,
environment and SHA-256 manifest. A timeout/interruption terminates only the
owned child process group, cleans its unique data directory and retains partial
artifacts. Shell hard-kill/machine failure can leave that run's temporary data;
clean only its recorded `hyperraft-ci-*` directory after confirming the process
has stopped. Persistent archive and source directories must never be cleanup
roots.

Use `--resume <downloaded-raw-directory>` to reuse complete attempts with the
same full source fingerprint, plan and known environment. Failed attempts are
rerun. Earlier attempts stay available, and the latest attempt wins; the merger
never picks the fastest or silently falls back from a later failure to a prior
success. Hosted results with unknown hardware cannot be resumed as identical
hardware. In Actions, set `resume_run_id`, or use GitHub's re-run failed jobs for
shard-level retry. Artifacts include attempt numbers and are downloaded into
separate directories, following [Actions artifact inputs](https://github.com/actions/download-artifact).

```bash
python3 -B scripts/benchmark/benchmark.py merge \
  --inputs benchmark-results/nightly --output benchmark-results/nightly-report
```

Missing shards/iterations remain `INCOMPLETE` and return nonzero. Expected
capacity/512-inflight overload may complete the dataset with invalid performance
samples; those samples cannot contribute medians or performance improvement.
Each workflow job has a deadline and each subprocess has its own deadline. The
scheduler stops before an iteration whose upper-bound budget no longer fits.

## Baselines, comparison and history

Baseline selection uses a run artifact plus a pinned commit/release SHA, not
"latest successful" or the fastest prior result. Workflow manual inputs override
repository baseline variables. Tags are resolved to commits and checked against
the artifact. A branch is not accepted as a fixed baseline. Historical artifacts
from the original harness lack the raw evidence contract and cannot be compared.
Phase-2 local observation uses measurement v3, so phase-1 v2 measurements are
also not directly comparable. Independent processes have a separate v1 contract.

```bash
python3 -B scripts/benchmark/benchmark.py merge \
  --inputs benchmark-results/current --output benchmark-results/comparison \
  --baseline /absolute/path/baseline/summary.json \
  --baseline-commit FULL_40_CHARACTER_BASELINE_SHA
python3 -B scripts/benchmark/benchmark.py history \
  --inputs /absolute/path/run1/summary.json /absolute/path/run2/summary.json \
  --output benchmark-results/history
```

JSON, Markdown and self-contained HTML contain complete/invalid status and
independent per-metric median/min/max. Histories retain configuration and
hardware keys; series with different keys must not be connected as regressions.
Strict comparison needs >=3 valid independent repetitions on both versions;
the one-iteration soak is descriptive, not a statistically repeated comparison.
Thresholds are advisory: successful TPS -10%, P99 +15%, P99.9 +20%, CPU +15%,
allocation +20%. Hosted smoke hints use TPS -50% and other increases +100%, and
always retain the hosted-noise limitation. Neither threshold policy asserts
statistical significance. Reports also expose raw counts and unknown metrics.
For dedicated comparisons, P99 needs at least 1000 successes per repetition
and P99.9 needs 10000; sparse tail samples are displayed descriptively but their
regression deltas are omitted. These minimums are a sampling guard, not proof of
a confidence level. Extend durations consistently on both versions when needed.

## Metrics and correctness contract

| Field | Meaning |
| --- | --- |
| `submitted`, `succeeded`, `failed`, `backpressured` | Reconcile exactly; `failed = unknownOutcomes + otherFailures` |
| `successfulTps` | Successful responses / measurement-and-drain elapsed time |
| `scheduledRequests`, `scheduleMisses` | Open-loop intended request count and unsent tail; missed schedules invalidate steady-state samples |
| P50/P90/P95/P99/P99.9/Max | Success latency; open-loop starts at intended send time, including producer lag; closed-loop starts at execute |
| `latencyBuckets` | Sparse 8192-bin histogram with ~0.55% resolution; lower-bound estimates, exact maximum; never average percentiles across requests |
| `processCpuPercent` | Load-driver JVM CPU normalized by available processors: whole cluster for same-JVM, Client only for independent processes |
| GC count/pause/max | Load-driver JVM measurement-window counters/notifications; process mode retains separate Server snapshots |
| `allocationBytesPerSecond` | HotSpot total-thread allocated byte delta including terminated workload threads; UNKNOWN if unavailable |
| `maxApplyBacklog` | Sampled sum of commit-minus-applied entries, not commit-to-apply latency |
| Storage Force Latency / Queue Wait Time | UNKNOWN: production observers exist, but this benchmark does not yet collect their signals |

The business workload is a deterministic Counter. Command padding is generated
outside the timed loop. Every iteration primes routing, warms up, verifies all
replicas, measures, drains, then verifies counters and leadership again. Warmup
is capped at 8 inflight and 4 TPS for open-loop. Unknown writes are not retried as
confirmed failures: replicas must agree within the success-to-success+unknown
bound, and the sample remains invalid. Success requires majority durable commit
and leader apply; segmented WAL force plus atomic durable metadata remains
unchanged. No `sync=false`, stale-read substitution or benchmark correctness
shortcut is introduced.

## Remaining stages

Independent JVM launchers and SSH deployment/collection tools are delivered in
phase 2. Real multi-machine execution, hardware/storage isolation and Linux
hosted execution remain **NOT_VERIFIED** until actually run in those environments.
Multiple simultaneous Client JVMs, reads/mixed workloads, batch-size control,
intentional leader failure, Snapshot/recovery workloads, 1000 Groups and JRaft
remain **NOT_IMPLEMENTED**. The [staged adapter design](../docs/engineering/Benchmark-Platform.md#staged-remaining-implementation)
defines ownership, parity rules and real-environment acceptance. The current
scheduler rejects >100 Groups to prevent an unvalidated resource expansion;
future scaling is 1→10→100→250→500→1000 with measured resource gates.

The release workflow currently runs the complete **implemented write matrix**;
it does not imply these remaining experiments were delivered or validated.
