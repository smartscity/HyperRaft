# Phase-2 independent-process evidence

Actual local execution on 2026-10-24, based on branch `codex/benchmark-platform`
at `41a5ce011467893c8ba61625f2b67c96c8a9f644` plus the uncommitted phase-2 changes.
No result is relabelled as a clean-commit, hosted, multi-machine or formal baseline.
The final source snapshot was identical across the three measured cases:

- Full source tree SHA-256: `85bc13959a78a627b4be2a065ac7af754163357d2509c990489dc9bbac4f6367`.
- Java/build-source SHA-256: `ffae6d20883eb11eea6ed8629215e8bd663eb5ce41bc8fc3dbe89870c1c19d14`.
- Measurement contract: `hyperraft-counter-process-v1`.
- Final installed binaries: [36-file manifest](benchmark-build.json).

Only evidence and documentation were added after these runs. The installed
artifact/source fingerprint is checked again before committing. Earlier
exploratory Smoke runs are not the final acceptance dataset.

## Actual Smoke results

Each case used 5 s warmup and 10 s measurement, one independent Client JVM,
3 or 5 independent Server JVMs, a separate MediaDriver/directory per process,
real loopback Aeron UDP and the unchanged durable-write/apply contract.

| Case | Groups / bytes | Load | Success | Failure / backpressure / unknown | Missed schedules | Elapsed including drain | TPS | P99 / P99.9 ms |
| --- | --- | --- | ---: | --- | ---: | ---: | ---: | ---: |
| process-three | 1 / 32 | closed; 1 submitter, 1 inflight | 36 | 0 / 0 / 0 | 0 | 10.168097958 s | 3.540485 | 406.847488 / 406.847488 |
| process-five | 1 / 32 | closed; 1 submitter, 1 inflight | 26 | 0 / 0 / 0 | 0 | 10.534673024 s | 2.468041 | 717.225984 / 717.225984 |
| process-open-two-groups | 2 / 128 | open; 2 submitters, 4 inflight, 2 requests/s | 20 | 0 / 0 / 0 | 0 | 10.028883477 s | 1.994240 | 249.561088 / 249.561088 |

Open-loop scheduled=submitted=succeeded=20. Latency starts at intended send
time; zero scheduled slots were silently omitted. No failed request contributes
to successful TPS or latency bins. These very small tail samples are descriptive
only, not percentile confidence, sustainable capacity, performance improvement
or a regression claim.

The actual process identities were:

| Case | Server PIDs | Client PID |
| --- | --- | --- |
| process-three | 32838, 32839, 32840 | 32916 |
| process-five | 32949, 32950, 32952, 32955, 32964 | 33076 |
| process-open-two-groups | 33256, 33257, 33259 | 33331 |

Every Server's unauthenticated diagnostics request returned 403; its token
request returned 200. The Client verified all replicas before and after load.
The offline collector independently reconciled each replica's final counter
against its pre-measurement counter plus that Group's successful requests,
checked complete identities and stable measurement leadership, reconstructed
Histogram percentiles, and verified every artifact checksum. All 14 JVMs exited
normally; no forced kill was required. Their data directories were removed,
leaving only `.benchmark.lock` in the data root.

Hardware was one development Intel i7-9750H Mac, 16 GiB RAM, APFS, Temurin
21.0.12.1+1. Each JVM used an effective 128/512 MiB initial/max heap and
ActiveProcessorCount=2. The latter is a JVM ergonomics cap, not CPU affinity.
CPU and persistence hardware were shared; isolation remains UNKNOWN. Report
CPU/GC/allocation refers to the Client JVM; per-Server snapshots/deltas have
their own explicit scope and are retained in each `process-metrics.json`.

## Reviewable artifacts

- Closed-loop: [Markdown](closed/report/report.md), [HTML](closed/report/report.html), [raw evidence](closed/raw-run/).
- Open-loop: [Markdown](open/report/report.md), [HTML](open/report/report.html), [raw evidence](open/raw-run/).
- [History](history/history.html) and [comparison refusal](comparison-refusal.json).
- [Machine-readable validation](validation.json), [clean module build](clean-build.log), [JUnit XML](benchmark-tests/), [Python tests](python-tests.log).
- [Deployment dry-run](deployment-plan-NOT_RUN.json): example inventory validation only, no host contacted.

The immutable local archive was created and its report/history rebuilt from raw
evidence. Attempting formal self-comparison returned NOT_COMPARABLE because the
source was dirty and physical/environment/storage IDs and isolation were unknown.
No baseline was promoted. Both closed and open reports passed offline collection.

## Build, ownership and remaining limits

- Final Benchmark module clean build, all 26 Java tests and installDist: PASS,
  4m 40s, zero failures/errors/skips. Existing tests include real UDP, open/closed
  loop, backpressure, unknown outcomes, and 100 Groups in the same-JVM topology.
- Python platform/lifecycle/provenance tests: 32 PASS, including a real owned
  child timeout/reap and real local bootstrap subprocess directory protection.
  Synthetic policy fixtures are not performance measurements.
- Three workflows: actionlint 1.7.12 PASS. Optional shellcheck/pyflakes unavailable.
- Full project incremental build with Benchmark enabled: PASS, 23s; 3 tasks
  executed, 75 UP-TO-DATE. Normal production tests/gates were **not rerun** and
  their earlier counts are not claimed as fresh phase-2 executions.
- Architecture/design-pattern review: shared Counter and verifier; local/remote
  target and host adapters; dedicated process assembly; bounded owned lifecycle.
  Runner gains no mutable state. No production module, public production API,
  persistence format or Raft wire contract changes. No per-Group worker is added.

Hosted Actions execution, Linux affinity enforcement, SSH transport execution,
multi-machine correctness/isolation, distinct persistence devices and independent
process scale beyond two Groups are NOT_VERIFIED. Multiple Client JVMs, JRaft,
formal performance matrices, soak, intentional failover and Snapshot/recovery
workloads, 1000 Groups and force/queue latency collection remain deferred.
The ordinary release/nightly profiles still use same-JVM execution. No push,
tag, release, remote deployment or hosted workflow dispatch occurred.
