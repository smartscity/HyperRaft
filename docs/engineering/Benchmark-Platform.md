# Continuous Benchmark platform

## Scope and authorization

The 2026-10-24 follow-up request authorizes reviewing and completing the local
uncommitted platform, correctness tests, a separate commit, pushing a test branch
and GitHub Actions testing. The existing no-Benchmark instruction remains in
effect: timed Smoke and full measurements are NOT RUN in this delivery. The v1.0
architecture freeze and correctness contracts still apply. Merging main, release
and deployment to external machines are not authorized.

Phase 1 delivers Actions scheduling around the existing `hyperraft-benchmark`,
isolated iteration directories, explicit matrices, sharding/resumption, raw
results, environment compatibility checks, history and Markdown/HTML reports.
The execution topology remains **same JVM, shared CPU, loopback UDP**. Nightly
and release are scheduling profiles, not evidence of hardware isolation.

## Audit of the starting implementation (c71bf11)

| Existing owner | Reused capability | Gap / correction |
| --- | --- | --- |
| BenchmarkMain | quick, baseline, probes; adaptive capacity and soak | Monolithic sequential matrix; no selectable persisted jobs |
| BenchmarkScenario | bounded load configuration | No independent invocation from a CI manifest |
| BenchmarkRunner | async public Client writes; closed/open loop; replica verification | Open-loop tail schedules could be omitted; legacy unmanaged pools; allocation delta omitted terminated threads |
| BenchmarkCluster | 3/5 real servers, independent replica directories, embedded Aeron UDP | Shared JVM/CPU/driver; no remote lifecycle, read, failure or recovery workloads |
| LatencyHistogram | bounded 8192 bins, six percentiles | Raw bins not saved; sub-128 ns decoding lost precision |
| BenchmarkReporter | raw iteration JSON, environment, medians, soak windows | macOS-only CPU probe; measured disk not necessarily report disk; old whole-image storage description; no comparison/HTML |
| Gradle tasks/tests | explicit module opt-in, correctness and saturation cases | No Actions; historical README pass is not current evidence |

Existing matrix: payload 32..16384 B, concurrency 1..64, inflight 1..512,
1/10/100 Groups, hot/cold writes, 3/5 replicas, apply-stripe fairness,
adaptive open-loop capacity and 30-minute soak. Reads, mixed workloads,
configurable batch size, intentional failover, Snapshot/recovery and 1000
Groups are **NOT_IMPLEMENTED** benchmark capabilities. Their production
features or integration tests do not count as performance experiments.

The [2026-10-29 continuation](Benchmark-Multi-Group-Adapter-2026-10-29.md)
extends the current case ceiling to 500 Groups and native JRaft to 3/5 nodes
with shared listeners and globally bounded client admission. Historical scopes
below describe their original increments. Current same-JVM support does not
implement the distributed launcher or establish a formal baseline.

## Ownership and patterns

### Minimal JRaft quick comparison (2026-10-25)

The user authorized adding a simple SOFA JRaft comparison after the hosted
HyperRaft quick run. This increment is limited to a three-replica, one-Group
Counter write smoke. It reuses the existing load driver, accounting, histogram,
raw results and isolated process scheduler. It does not authorize a formal
capacity verdict or the distributed/fault matrix below.

Benchmark-only Target and Client ports isolate engine lifecycle, native request
transport and observations (Adapter). Each adapter owns its servers, clients,
bounded workers and cleanup; the Runner owns workload and measurement. Shared
Counter state and payload encoding keep business input identical. Production
Core/Runtime/Server contracts are unchanged. No generic consensus abstraction or
new module is required. Engine selection uses a small factory (Strategy/Factory),
and Actions schedules independent JVMs sequentially on the same runner (Pipeline).

SOFA JRaft is pinned to 1.4.1, with native Bolt TCP, RocksDB log storage,
`sync=true`, `syncMeta=true`, and success only after state-machine application.
HyperRaft retains native Aeron UDP and its existing durable WAL. Both cases use
the same 32-byte encoded Counter input, 4 clients, 8 inflight requests, 10-second
warmup and 20-second measurement. All replica counters must converge. Native
metrics without equivalent evidence remain UNKNOWN. Transport/storage differences
are explicit; the report is a paired smoke observation, not a speedup/SLA verdict.

Acceptance covers actual native RPC, apply-before-success, all-replica agreement,
bounded admission/failure handling, shutdown, unchanged HyperRaft framework tests,
artifact integrity and a paired quick run. Failed/missing samples cannot yield a
successful comparison. Timed results are recorded only after actual execution.
Local paired execution and review evidence are recorded in the
[2026-10-25 acceptance](Benchmark-JRaft-Quick-Acceptance-2026-10-25.md).

| Owner | State, lifecycle and invariant | Pattern decision |
| --- | --- | --- |
| BenchmarkCase | immutable Properties-to-Scenario adapter; one iteration identity | Adapter/Value Object; preserves existing Runner |
| BenchmarkExecution | create unique data root, run, close, persist invalid outcome | Reused orchestration/Cluster factory; no new load engine |
| BenchmarkEnvironment | actual JVM/OS/storage/contract evidence | Adapter; no state in Raft objects |
| BenchmarkExecutors | named bounded submitter/pacer handles | ExecutorFactory template; caller-runs preserves bounded admission |
| Python plan | deterministic case/repetition IDs and shard assignment | Value Object; fixed input rates for cross-version comparison |
| Python run | serial child processes, deadline, attempt evidence, resume eligibility | Pipeline; no workload or protocol implementation |
| Python report | complete samples, raw checksums, compatibility, per-metric median/range | Policy; failures never become improvements |

State/Abstract Factory/Builder/Command/Chain/Decorator/Composite/Observer were
evaluated: no new protocol state transitions, related implementation families,
queue work hierarchy, recursive lifecycle or observer bus is needed in this
phase. Simple explicit plans and a subprocess pipeline suffice. Existing
Core/Runtime/Server/Client owners, public API, wire and storage formats remain
unchanged. No per-Group workers or metrics fields are introduced in Core.

The UML shows collaboration and lifetime ownership; the Java records own their
field definitions. Python schedules processes and consumes artifacts through the
CLI, without accessing Raft internals.

```mermaid
classDiagram
    BenchmarkMain ..> BenchmarkCase : parse immutable case
    BenchmarkCase *-- BenchmarkScenario
    BenchmarkMain ..> BenchmarkExecution : run one iteration
    BenchmarkExecution ..> BenchmarkTarget : create and close
    BenchmarkTarget <|.. BenchmarkCluster
    BenchmarkTarget <|.. JraftBenchmarkCluster
    BenchmarkRunner ..> BenchmarkWriteClient : shared load
    JraftBenchmarkCluster *-- JraftBenchmarkNode : node lifecycle
    JraftBenchmarkNode *-- JraftBenchmarkReplica : independent Group storage
    BenchmarkExecution ..> BenchmarkRunner : execute public Client writes
    BenchmarkExecution ..> BenchmarkReporter : persist result
    BenchmarkReporter ..> BenchmarkEnvironment : capture actual data root
    BenchmarkRunner ..> BenchmarkExecutors : create bounded lanes
    ExecutorFactory <|-- BenchmarkExecutors
    BenchmarkExecutors ..> ManagedExecutor : return owned handle
    BenchmarkRunner ..> ManagedExecutor : close accepted work
    BenchmarkRunner ..> LatencyHistogram : capture successful latency
```

## Measurement contract

- Writes succeed only after majority durable replication and successful apply.
  Current segmented WAL/atomic durable metadata semantics are owned by
  [Storage](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).
- `submitted = succeeded + failed + backpressured`; `failed` includes
  UNKNOWN_OUTCOME and other failures. All must reconcile before comparison.
- Open-loop success latency starts at intended send time. Scheduled but unsent
  work is separately reported and invalidates a steady-state sample. No failed
  request enters success latency or successful TPS. Histograms are bounded,
  approximate and saved as sparse bins for independent recomputation.
- Elapsed time includes drain; warmup and priming are excluded. CPU/GC refer to
  the entire shared JVM. Unavailable allocation/force/queue latency stays
  UNKNOWN. Commit-to-apply backlog is an entry count, not latency.
- Compare only matching scenario configuration, harness measurement version,
  JDK/JVM, OS, CPU/memory, physical environment/storage IDs, filesystem, Aeron,
  topology, isolation and durability/consistency. Unknown required metadata,
  dirty sources, missing iterations, mixed machines, failures and partial
  artifacts cannot yield a performance verdict. Hosted smoke is advisory.
- Fixed rates are inputs to CI matrices; the legacy adaptive baseline remains
  available, but different discovered rates must not be directly compared.
- Repetitions use median and min/max independently per metric; never select
  the P99 of the median-TPS run. This is descriptive evidence, not a confidence
  interval or a capacity/SLA claim.

## Staged remaining implementation

1. **Distributed HyperRaft adapter**: extract shared Counter business logic and
   byte workload from BenchmarkCluster; a benchmark-only deployment manifest
   defines 3/5 Server JVMs and >=1 Client JVM, endpoint/CPU affinity, data and
   Aeron directories, pinned artifacts/config SHA and telemetry paths. Remote
   launcher owns SSH host-key verification, readiness, exact run-scoped PIDs,
   stop/kill, cleanup and collection; never mutate unrelated processes. Separate
   client machines/CPU sets and storage devices are mandatory for isolation.
   Runner consumes a narrow endpoint/verification port; cluster lifecycle stays
   in adapters. Do not duplicate Raft code. Acceptance: actual independent
   processes on three machines, external clients, business counters/digests,
   UDP endpoints, versions, resource evidence and cleanup.
2. **Workload extensions**: typed read queries (LINEARIZABLE), deterministic
   read/write mix and data scale; batching only through an actually supported
   setting; fault schedule controls leader kill/rejoin and Snapshot/recovery.
   Fault outcomes have separate validity policy and recovery timing; they must
   not disable the steady-state leadership guard. Scale 1→10→100→250→500→1000
   with startup timeout, open FD/thread/heap/free-space evidence and explicit
   resource budgets. No automatic 1000-Group allocation in phase 1.
3. **JRaft adapter design**: a separate benchmark adapter depends on a pinned
   [SOFAJRaft](https://github.com/sofastack/sofa-jraft) release; same deterministic
   Counter command, encoded size, data volume, replicas/Groups, open schedule,
   warmup and completion-after-apply rule. Prove sync log persistence and
   linearizable reads, disabling neither side's correctness options. Native
   transports may differ and must be labelled; adapter cannot claim Aeron parity.
   Compare only after restart/failover and business digest checks pass under
   matched hardware/network/storage. JRaft dependency/launcher and measurements
   are NOT_IMPLEMENTED / NOT_RUN in phase 1.

## Acceptance

Exercise compatible/incompatible comparisons, partial/malformed results,
duplicate shards, attempt selection, failed-count exclusion, resume provenance,
open-loop accounting, raw histogram reconstruction and resource cleanup.
Run benchmark framework tests and normal clean build/integration gates. Review
the final diff for ownership and pattern regressions. Actual evidence belongs
in `hyperraft-benchmark/evidence/`, with source fingerprints and limitations.
Timed real-UDP Smoke and formal measurement acceptance remain pending separate
execution authorization; framework correctness tests do not substitute for them.

## Completion audit and CI contract

The completion audit found three gaps: mixed-environment samples could still
produce a VALID median; quick CI only built the executable without running Java
tests; the module README and package map still described the previous paused
phase and whole-image log format. Reporting policy now refuses such mixed
medians, platform contract tests cover persisted cases and raw histograms, and
the owning documents describe the current bounded phase. Direct Java case input
also applies the same Phase 1 resource caps as the Python planner before any
servers are created.

| Problem | Pattern | Decision |
|---|---|---|
| Evidence compatibility | Policy | Keep validation and aggregation in `reporting.py`; no runtime state |
| Case configuration | Adapter / Value Object | Reuse immutable `BenchmarkCase` and strict input fields |
| Accepted load resources | Template Method / Factory | Reuse `ExecutorFactory` and owned managed handles |
| CI scheduling | Pipeline | Separate correctness verification, timed Smoke and reporting jobs |

Quick uses hosted Ubuntu, Java 21 and one 3-node/1-Group, 32-byte, 4-client,
8-inflight case: 10 seconds warmup, 20 seconds measurement, one repetition,
900-second scheduler budget. Verification separately runs the full clean build
with the Benchmark framework included and checks all current gates. Pull requests
run verification only; measurement requires a manual dispatch with
`run_benchmark=true`. This delivery leaves that input disabled. JVM/CPU is shared
within a case; an authorized Smoke validates execution and evidence integrity,
not capacity. Java 21 patch releases are resolved by setup-java;
the actual full runtime version is captured and incompatible versions cannot be
compared. Nightly/release remain opt-in lab profiles and are not acceptance evidence
until actually executed on provisioned runners.

```mermaid
flowchart LR
    PR[Pull request or manual run] --> V[Full build and framework tests]
    Manual[Manual run with run_benchmark enabled] --> M[Build harness and persist quick plan]
    M --> R[Existing BenchmarkRunner]
    R --> E[Raw result and environment artifacts]
    E --> C[Validate checksums and compatibility]
    C --> H[Markdown and HTML reports]
    V --> G[JUnit evidence and current gates]
```

Final current-run evidence and limits are recorded in
[the completion report](Benchmark-Platform-Acceptance-2026-10-24.md).
