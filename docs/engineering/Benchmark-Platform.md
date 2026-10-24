# Continuous Benchmark platform

## Scope and authorization

The 2026-10-24 request authorizes Benchmark platform implementation and actual
Smoke validation. It supersedes the earlier Benchmark pause for this task only;
the v1.0 architecture freeze and correctness contracts still apply. The subsequent
2026-10-24 request explicitly authorizes pushing `codex/benchmark-platform`,
creating a Draft PR and fixing/rerunning its GitHub-hosted UDP Smoke. Merge,
release, deployment to lab machines and formal performance claims remain outside
that authorization.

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

## Ownership and patterns

| Owner | State, lifecycle and invariant | Pattern decision |
| --- | --- | --- |
| BenchmarkCase | immutable Properties-to-Scenario adapter; one iteration identity | Adapter/Value Object; preserves existing Runner |
| BenchmarkExecution | create unique data root, run, close, persist invalid outcome | Reused orchestration/Cluster factory; no new load engine |
| BenchmarkEnvironment | actual JVM/OS/storage/contract evidence | Adapter; no state in Raft objects |
| BenchmarkExecutors | named bounded submitter/pacer handles | ExecutorFactory template; caller-runs preserves bounded admission |
| Python plan | deterministic case/repetition IDs and shard assignment | Value Object; fixed input rates for cross-version comparison |
| Python run | serial child processes, deadline, attempt evidence, resume eligibility | Pipeline; no workload or protocol implementation |
| Build stamp | source-code and installed JAR/script checksums; fail closed on stale binaries | Build artifact adapter; no production API changes |
| Python report | complete samples, raw checksums, compatibility, per-metric median/range | Policy; failures never become improvements |

State/Abstract Factory/Builder/Command/Chain/Decorator/Composite/Observer were
evaluated: no new protocol state transitions, related implementation families,
queue work hierarchy, recursive lifecycle or observer bus is needed in this
phase. Simple explicit plans and a subprocess pipeline suffice. Existing
Core/Runtime/Server/Client owners, public API, wire and storage formats remain
unchanged. No per-Group workers or metrics fields are introduced in Core.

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

### Hosted Concurrency / Inflight diagnostic (2026-10-24)

The user authorized analysis of run 40079102079 and an actual Actions gradient,
with unchanged durability/consistency and no merge. Original evidence and
limits are in [the hosted analysis](../../hyperraft-benchmark/evidence/hosted-smoke-analysis.md).
This adds an opt-in diagnostic recipe, not a replacement load framework.

`process-gradient.json` owns the six C/I points (1/1, 1/8, 1/32, 2/8, 4/8,
4/32), crossed with 3/5 Servers. `gradient.py` adapts that standard suite into
two complete reversed-order blocks and delegates to `execute_processes` and
the existing raw-evidence validator. Each fresh Actions allocation runs all
24 cases serially. The second allocation starts in the opposite order. Each
case has 10 s warmup and 20 s measurement; existing warmup inflight cap 8 remains
recorded. Expected duration is 20–30 minutes per allocation; launcher budget
3300 s, job timeout 65 minutes, with original per-case cleanup reservations.
Budget exhaustion/failure preserves evidence and is not a successful point.

`HostTelemetry` owns a bounded JSONL sink, next-sample deadline and sample count.
The existing launcher polling loop calls it at 1 Hz: no new thread, executor,
JVM field or protocol-path I/O. Local Linux `/proc` CPU/pressure and visible
cgroup-root counters are observations only; absent metrics remain UNKNOWN.
The sampler records real host CPU count/affinity separately from JVM ergonomics.
Offline analysis selects samples inside the Client's existing wall-clock phase
markers and reports coverage; clock/window edges are approximate. SSH is rejected
for this sampler because controller CPU cannot describe remote Servers.

| Change boundary | Pattern decision | Reason |
| --- | --- | --- |
| Experiment ordering | Reuse persisted-plan Pipeline | No new workload scheduler or Raft state |
| Linux observations | Adapter with one owned sampling lifecycle | Isolate platform files; bounded and caller-driven |
| Diagnostic aggregation | Reuse evidence Policy; group by allocation | No failed-request TPS or hardware-pooled conclusion |

No core responsibility, mutable state, API, wire/storage format or Java workload
changes. State/Factory/Observer bus hierarchies were rejected because there is
one bounded optional sampler and no new object family or async lifecycle.
Each point requires both repetitions valid before metrics are shown. Raw host
samples are included in the original receipt checksum manifest. Reports retain
each allocation, iteration, invalid outcome, observed inflight, histogram mean
bounds, JVM CPU cores, host CPU/pressure and GC. Formal comparison stays
NOT_COMPARABLE: these controlled-within-allocation observations do not isolate
shared hypervisor contention, persistence force cost or dedicated-host capacity.

Actual acceptance: [Actions gradient evidence](../../hyperraft-benchmark/evidence/hosted-gradient-2026-10-24/README.md)
records all 48 cases valid, 279,456 successes and zero failure/backpressure/
UNKNOWN_OUTCOME. Offline reconstruction matched the uploaded report. The
same-allocation inflight effect is measurable; CPU/I/O contention and allocation
sensitivity are observed, while external-host attribution remains unverified.

### Phase 2 execution scope (2026-10-24)

The follow-up explicitly authorizes an independent Client plus 3/5 Server JVMs,
real Aeron UDP Smoke, deployment/collection tooling and a local commit on
`codex/benchmark-platform`. Push and Draft PR validation were authorized in the
subsequent request above. The user confirmed that no multi-machine
lab is available. Cross-machine execution remains NOT_VERIFIED. GitHub Actions
will run the local-process Smoke on a hosted runner; implementing that job does
not constitute an actual hosted run.

`CounterWorkload` owns the shared deterministic state machine and command.
`BenchmarkTarget` shares complete-replica, counter-bound and leadership checks;
`BenchmarkCluster` retains in-JVM lifecycle and `RemoteBenchmarkTarget` adapts
read-only diagnostics. Runner continues to own both load models, outcomes and
Histogram; no second load engine is introduced. `ReplicaSample` is immutable
observation, never consensus state. `BenchmarkDeployment` validates run-scoped
endpoints and resource bounds. `BenchmarkServerProcess` assembles one Server,
one driver and one distinct storage root; `BenchmarkClientProcess` contains
only the external Client workload. The launchers own processes, time budgets,
authenticated readiness, artifact collection and cleanup. No production API,
wire, storage format or Core/Runtime/Server fields change.

| Problem | Pattern decision | Reason |
| --- | --- | --- |
| Two target topologies | Adapter + shared verification template | Reuse workload and correctness checks |
| Process object graph | Composition root / Factory | Keep assembly out of Runner |
| Endpoint/configuration invariants | Value Object | Validate before resource allocation |
| Local versus SSH execution | Strategy | Isolate host transport and process ownership |
| Start/wait/collect/close | Pipeline and explicit owned process state | Bound time and preserve partial evidence |
| Read-only metrics | Observation adapter | No instrumentation state in Raft |

State hierarchy, Abstract Factory, Builder, Command hierarchy, Chain,
Decorator and recursive Composite are not needed: there is one stable
Counter command, immutable parsed deployment settings and a single bounded
launch sequence; platform subprocess handles own legal lifecycle transitions.
The shared public Client/Server facades, executor Factory and outcome policy
are reused. No generic event bus or per-Group thread is added.

The local target now shares complete-replica validation and immutable samples.
Its measurement version is `hyperraft-counter-v3`: observation overhead changed,
so it must not compare directly with phase-1 v2 results. Independent processes
use `hyperraft-counter-process-v1` and record Client-only resource scope plus
their remote observation policy. Business encoding and durability are unchanged.

Initial acceptance budget: two scenarios (3 and 5 Servers), one Client process,
one Group, 32 B, closed loop, one submitter/one inflight, 5 s warmup + 10 s
measurement, one repetition each. The 7 min 15 s base case timeout covers election,
load and verification; the launcher additionally budgets cleanup per process
(45 s local, 240 s SSH) and 180 s possible SSH deployment overrun. Local JVMs cap heap at 512 MiB and runtime
processor count at 2; this controls resource demand, **not CPU affinity**.
Local physical CPU/storage are shared and formal isolation is UNKNOWN.
Unknown outcomes, failure, missed schedules, counter disagreement, server
identity changes or failed cleanup invalidate Smoke. CPU/GC/allocation in the
legacy result refer only to the Client JVM; per-Server phase snapshots are
retained separately with explicit scope and monotonic process-local timing.

Control observations use an authenticated, bounded read-only HTTP endpoint on
loopback or an explicitly configured isolated lab network. All business and
Raft traffic uses production Aeron UDP. Tokens are private transient files and
are excluded from collected artifacts. The HTTP adapter exposes no mutation
or shutdown API; owned process stop files and bounded lifetimes control exit.

The Server lifecycle publishes `ready.json` through BenchmarkReporter's
same-directory temporary file and atomic rename. A visible readiness file must
already be complete; unsupported atomic moves fail startup. This is a visibility
contract for the launcher, not a WAL/durability change. The caller owns temporary
file cleanup; no new thread, protocol state or public API is introduced.
Launchers retain strict run/PID/authentication checks. Actions run 40082029620
exposed the previous direct-write race before Client startup; the successful
48-case gradient on run 40080295650 remains evidence for its recorded snapshot.

The original stage boundaries below remain the acceptance roadmap. Phase 2 has
implemented the process/SSH adapters in item 1 and verified local 3/5-Server and
two-Group open-loop Smoke; real multi-machine acceptance remains NOT_VERIFIED.

1. **Distributed HyperRaft adapter and lab acceptance**: extract shared Counter business logic and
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
open-loop accounting, raw histogram reconstruction, real UDP Smoke and cleanup.
Run benchmark framework tests and normal clean build/integration gates. Review
the final diff for ownership and pattern regressions. Actual evidence belongs
in `hyperraft-benchmark/evidence/`, with source fingerprints and limitations.

## Phase-1 architecture and design-pattern review

- Core/Consensus/Runtime/Server/Client production sources are unchanged in this
  isolated patch. API, wire, storage formats and success semantics are preserved.
- BenchmarkRunner gains no mutable fields or protocol responsibility. Its new
  accounting checks guard measurement validity; executor creation delegates to
  the shared Tools template. BenchmarkReporter gains one immutable data-root
  reference and delegates environment capture to its owning adapter.
- BenchmarkCase owns input translation; BenchmarkExecution owns iteration
  resource lifetime. The Python pipeline owns process deadlines, manifest and
  artifact lifecycle. It never sends business requests or models Raft state.
- Factory/Adapter/Value Object/Policy/Pipeline are used at their actual change
  boundaries. The two new Main commands dispatch configuration/environment
  operations; they are not transitions of a growing protocol state machine.
  A new State hierarchy or generic event bus would not protect an invariant.
- Histograms and completion evidence stay in the benchmark module. No per-Group
  thread, unbounded work queue, cross-layer diagnostic state or speculative
  production adapter was added. Partial runs, unavailable metrics and unsupported
  scenarios retain explicit incomplete/unknown status.
- The new report contract deliberately rejects old evidence missing compatible
  metadata and raw bins. CI derives per-metric statistics from raw iterations;
  the legacy representative-iteration summary remains documented separately.
- Architecture review is based on the task diff. Passing tests support only
  their tested cases and do not prove all protocol/failure combinations.
